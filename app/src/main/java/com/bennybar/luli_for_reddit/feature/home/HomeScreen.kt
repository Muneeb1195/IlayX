package com.bennybar.luli_for_reddit.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.about.UpdateAvailablePill
import com.bennybar.luli_for_reddit.feature.inbox.InboxScreen
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.ui.PullToRefreshActivity
import kotlinx.coroutines.flow.MutableSharedFlow

/** Back swipe easing shared with MediaApi. */
val BackSwipeEasing = FastOutSlowInEasing

/** Optional side-drawer hook consumed by BloomTopBar. */
val LocalSideBar = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Fires when the active bottom tab is re-tapped so the screen can scroll to top. */
val LocalScrollToTop = staticCompositionLocalOf<MutableSharedFlow<Int>?> { null }

/** Whether the enclosing Home tab is currently the active foreground tab. */
val LocalTabActive = compositionLocalOf { true }

/** Whether the floating bottom pill bar is currently visible (used to glide FABs cleanly). */
val LocalBottomBarVisible = compositionLocalOf { true }

/** Optional hook to immediately reveal the floating bottom pill bar (e.g., on feed/filter switches). */
val LocalResetBottomBar = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * Bloom Material 3 Expressive Home Shell with warm tab caching, zero-hitch GPU-accelerated
 * sliding pill navigation bar, continuous drag-to-switch gestures, scroll-hide animation,
 * and optional side drawer.
 */
@Composable
fun HomeScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val tabIndex by app.feed.openTab.collectAsStateWithLifecycle()
    val unread by app.inbox.unreadCount.collectAsStateWithLifecycle()
    val scrollToTop = remember { MutableSharedFlow<Int>(extraBufferCapacity = 1) }
    val saveableStateHolder = rememberSaveableStateHolder()

    var savedTab by rememberSaveable { mutableIntStateOf(tabIndex.coerceIn(0, 3)) }
    var savedHistoryCsv by rememberSaveable { mutableStateOf("") }
    val tabHistory = remember {
        mutableStateListOf<Int>().apply {
            if (savedHistoryCsv.isNotBlank()) {
                savedHistoryCsv.split(',').mapNotNull { it.toIntOrNull() }.forEach { add(it) }
            }
        }
    }

    // Reconcile saved bottom tab after process recreation without clobbering an explicit
    // external tab override (such as tapping an inbox notification on launch).
    LaunchedEffect(Unit) {
        val resolved = resolveInitialHomeTab(
            liveOpenTab = app.feed.openTab.value,
            savedTab = savedTab,
        )
        if (app.feed.openTab.value != resolved) app.feed.openTab.value = resolved
        if (savedTab != resolved) savedTab = resolved
    }
    LaunchedEffect(tabIndex) {
        val clamped = tabIndex.coerceIn(0, 3)
        if (savedTab != clamped) savedTab = clamped
    }

    val safeTab = tabIndex.coerceIn(0, 3)

    // Lazily mount each tab on first visit and keep it warmly composed to prevent frame hitches on switch.
    val mountedTabs = remember { mutableStateListOf(safeTab) }
    LaunchedEffect(safeTab) {
        if (safeTab !in mountedTabs) mountedTabs.add(safeTab)
    }

    val showBottomBar = settings.navStyle != 1 // 0 = bottom bar, 1 = drawer only, 2 = both
    val drawerEnabled = settings.navStyle != 0

    var barVisible by remember { mutableStateOf(true) }
    val scrollThreshold = with(LocalDensity.current) { 36.dp.toPx() }
    // Plain non-snapshot holder: nothing reads scrollAccum during composition, avoiding per-pixel snapshot writes.
    val scrollAccum = remember { FloatArray(1) }

    val barScrollConnection = remember(scrollThreshold, showBottomBar) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!showBottomBar || PullToRefreshActivity.pulling) {
                    scrollAccum[0] = 0f
                    return Offset.Zero
                }
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
                    if ((consumed.y < 0f) != (scrollAccum[0] < 0f)) scrollAccum[0] = 0f
                    scrollAccum[0] += consumed.y
                    if (scrollAccum[0] < -scrollThreshold) barVisible = false
                    else if (scrollAccum[0] > scrollThreshold) barVisible = true
                }
                return Offset.Zero
            }
        }
    }

    fun selectTab(idx: Int, recordHistory: Boolean = true) {
        val clampedIdx = idx.coerceIn(0, 3)
        val current = tabIndex.coerceIn(0, 3)
        if (clampedIdx == current && settings.backScrollsToTop) {
            scrollToTop.tryEmit(clampedIdx)
        } else {
            if (recordHistory) {
                if (clampedIdx == 0) {
                    tabHistory.clear()
                } else if (current != clampedIdx) {
                    tabHistory.remove(current)
                    tabHistory.add(current)
                    while (tabHistory.size > 8) tabHistory.removeAt(0)
                }
                savedHistoryCsv = tabHistory.joinToString(",")
            }
            savedTab = clampedIdx
            if (clampedIdx !in mountedTabs) mountedTabs.add(clampedIdx)
            app.feed.openTab.value = clampedIdx
        }
        scrollAccum[0] = 0f
        barVisible = true
    }

    // Back on Explore / Inbox / Profile steps back through tabHistory to Home unless backLeavesApp is enabled.
    BackHandler(enabled = !settings.backLeavesApp && safeTab != 0) {
        val prev = if (tabHistory.isNotEmpty()) tabHistory.removeAt(tabHistory.lastIndex) else 0
        savedHistoryCsv = tabHistory.joinToString(",")
        selectTab(prev, recordHistory = false)
    }

    LaunchedEffect(nav, showBottomBar, barVisible) {
        nav.snackbarBottomPadding = when {
            !showBottomBar -> 12.dp
            barVisible -> 80.dp
            else -> 12.dp
        }
    }
    DisposableEffect(nav) {
        onDispose { nav.snackbarBottomPadding = 0.dp }
    }

    val bottomSpace = if (showBottomBar) 88.dp else 20.dp
    val resetBottomBar = remember {
        {
            scrollAccum[0] = 0f
            barVisible = true
        }
    }

    SideBarPage(
        route = Route.Home,
        enabled = drawerEnabled,
        onTab = { selectTab(it) },
        selectedTab = safeTab,
    ) {
        CompositionLocalProvider(
            LocalScrollToTop provides scrollToTop,
            LocalBottomBarVisible provides (showBottomBar && barVisible),
            LocalResetBottomBar provides resetBottomBar,
        ) {
            Box(Modifier.fillMaxSize().nestedScroll(barScrollConnection)) {
                Box(Modifier.fillMaxSize()) {
                    for (tabId in 0..3) {
                        if (tabId !in mountedTabs) continue
                        val isSelected = tabId == safeTab
                        val tabAlphaState = animateFloatAsState(
                            targetValue = if (isSelected) 1f else 0f,
                            animationSpec = tween(durationMillis = if (isSelected) 150 else 100),
                            label = "homeTabAlpha_$tabId",
                        )
                        val isVisibleInLayout by remember(isSelected, tabAlphaState) {
                            derivedStateOf { isSelected || tabAlphaState.value > 0.01f }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(if (isSelected) 1f else 0f)
                                .layout { measurable, constraints ->
                                    if (!isVisibleInLayout) {
                                        // Keep tab warmly composed with zero draw/touch/accessibility footprint.
                                        layout(0, 0) {}
                                    } else {
                                        val placeable = measurable.measure(constraints)
                                        layout(placeable.width, placeable.height) {
                                            placeable.placeRelative(0, 0)
                                        }
                                    }
                                }
                                .graphicsLayer { alpha = tabAlphaState.value }
                                .background(MaterialTheme.colorScheme.surface),
                        ) {
                            CompositionLocalProvider(LocalTabActive provides isSelected) {
                                saveableStateHolder.SaveableStateProvider(key = "home_tab_$tabId") {
                                    when (tabId) {
                                        0 -> FrontpageTab(bottomBarSpace = bottomSpace)
                                        1 -> ExploreTab(bottomBarSpace = bottomSpace)
                                        2 -> InboxScreen(pushed = false, bottomBarSpace = bottomSpace)
                                        else -> AccountTab(bottomBarSpace = bottomSpace)
                                    }
                                }
                            }
                        }
                    }
                }

                if (safeTab == 0) {
                    UpdateAvailablePill(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 58.dp, start = 16.dp, end = 16.dp),
                    )
                }

                // Compact floating Bloom pill navigation bar: only the active tab expands its label
                AnimatedVisibility(
                    visible = showBottomBar && barVisible,
                    enter = slideInVertically(
                        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f),
                    ) { it } + fadeIn(tween(150)),
                    exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(140)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp, start = 16.dp, end = 16.dp),
                ) {
                    BloomPillNavBar(
                        selectedIndex = safeTab,
                        unread = unread,
                        showLabels = settings.navLabels,
                        outlined = settings.navOutline,
                        onSelect = { selectTab(it) },
                    )
                }
            }
        }
    }
}
