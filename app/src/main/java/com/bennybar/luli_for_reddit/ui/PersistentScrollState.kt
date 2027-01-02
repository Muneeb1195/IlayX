package com.bennybar.luli_for_reddit.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.state.ScrollAnchor
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Pure-JVM decision rule for deferred scroll restoration after async cache hydration
 * (for example, when Android recreates a process after backgrounding and cached items load
 * a few milliseconds after composition starts).
 */
internal fun computeDeferredScrollRestore(
    pending: ScrollAnchor?,
    currentIndex: Int,
    currentOffset: Int,
    itemCount: Int,
): ScrollAnchor? {
    if (pending == null || pending.isAtTop) return null
    if (itemCount <= 0) return null
    // If user already scrolled away from top, don't fight them.
    if (currentIndex > 0 || currentOffset > 0) return null
    val targetIdx = pending.index.coerceAtMost((itemCount - 1).coerceAtLeast(0))
    val targetOffset = if (targetIdx == pending.index) pending.offset else 0
    return ScrollAnchor(index = targetIdx, offset = targetOffset)
}

/**
 * Remembers a [LazyListState] whose `(firstVisibleItemIndex, firstVisibleItemScrollOffset)`
 * survives BOTH:
 * 1. In-app `NavHost` push/pop & tab switching (via [com.bennybar.luli_for_reddit.state.ScreenStateStore])
 * 2. Configuration changes & Android background process recreation (via `rememberSaveable`)
 *
 * When [itemCount] is provided (>= 0), never overwrites a saved scroll position while the list is
 * empty (`itemCount == 0`), and automatically restores the saved anchor once items hydrate.
 */
@Composable
fun rememberPersistentLazyListState(
    key: String,
    itemCount: Int = -1,
): LazyListState {
    val store = app.screenState
    val inMemory = store.getScroll(key)

    var savedIndex by rememberSaveable("ps_idx_$key") { mutableIntStateOf(inMemory?.index ?: 0) }
    var savedOffset by rememberSaveable("ps_off_$key") { mutableIntStateOf(inMemory?.offset ?: 0) }

    val initial = remember(key) {
        val mem = store.getScroll(key)
        when {
            mem != null && (!mem.isAtTop || (savedIndex == 0 && savedOffset == 0)) -> mem
            savedIndex > 0 || savedOffset > 0 -> ScrollAnchor(savedIndex, savedOffset)
            else -> ScrollAnchor(0, 0)
        }
    }

    val listState = remember(key) {
        LazyListState(
            firstVisibleItemIndex = initial.index,
            firstVisibleItemScrollOffset = initial.offset,
        )
    }

    // Tracks a non-zero saved anchor that may need deferred restoration if the list starts empty
    // (e.g. after background process death while Room cache hydrates).
    var pendingRestore by remember(key) {
        mutableStateOf(initial.takeUnless { it.isAtTop })
    }

    LaunchedEffect(key, itemCount) {
        if (itemCount <= 0) return@LaunchedEffect
        val target = computeDeferredScrollRestore(
            pending = pendingRestore,
            currentIndex = listState.firstVisibleItemIndex,
            currentOffset = listState.firstVisibleItemScrollOffset,
            itemCount = itemCount,
        )
        if (target != null) {
            listState.scrollToItem(target.index, target.offset)
        }
        pendingRestore = null
    }

    val latestItemCount by rememberUpdatedState(itemCount)
    LaunchedEffect(key, listState) {
        snapshotFlow {
            Triple(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                listState.layoutInfo.totalItemsCount,
            )
        }
            .distinctUntilChanged()
            .collect { (idx, off, total) ->
                // Ignore empty-list ticks so an unhydrated list never clobbers a saved position.
                if (total <= 0) return@collect
                // If a deferred restore is still pending on the first populated frame, wait for it.
                if (pendingRestore != null && (idx == 0 && off == 0 || latestItemCount <= 0)) return@collect
                savedIndex = idx
                savedOffset = off
                store.saveScroll(key, idx, off)
            }
    }

    DisposableEffect(key, listState) {
        onDispose {
            if (listState.layoutInfo.totalItemsCount > 0) {
                val idx = listState.firstVisibleItemIndex
                val off = listState.firstVisibleItemScrollOffset
                if (pendingRestore != null && idx == 0 && off == 0) return@onDispose
                savedIndex = idx
                savedOffset = off
                store.saveScroll(key, idx, off)
            }
        }
    }

    return listState
}
