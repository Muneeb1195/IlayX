package com.bennybar.luli_for_reddit.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred

/**
 * Imperative bottom sheets and dialogs: call a suspend function, get the
 * result back. [OverlayHost] (at the app root) draws whatever is open and
 * dismisses any remaining overlays when the host leaves composition so
 * Activity-scoped lambdas never leak across teardown.
 */
object Overlays {
    internal class Entry(val id: Long, val content: @Composable (done: (Any?) -> Unit) -> Unit, val result: CompletableDeferred<Any?>)

    internal val stack = mutableStateListOf<Entry>()
    private var nextId = 0L

    /** The colours sheets and dialogs take while a screen sets them: Browse media's black (#476). */
    var colorScheme by mutableStateOf<ColorScheme?>(null)

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> show(content: @Composable (done: (T?) -> Unit) -> Unit): T? {
        val deferred = CompletableDeferred<Any?>()
        val entry = Entry(nextId++, { done -> content { done(it) } }, deferred)
        stack.add(entry)
        return try {
            deferred.await() as T?
        } finally {
            if (!deferred.isCompleted) deferred.cancel()
            stack.remove(entry)
        }
    }

    /** Fire-and-forget variant for sheets with no result. */
    fun launch(content: @Composable (done: () -> Unit) -> Unit) {
        val deferred = CompletableDeferred<Any?>()
        lateinit var entry: Entry
        entry = Entry(nextId++, { done -> content { done(null) } }, deferred)
        deferred.invokeOnCompletion { stack.remove(entry) }
        stack.add(entry)
    }

    fun dismissAll() {
        stack.toList().forEach { it.result.complete(null) }
        stack.clear()
        colorScheme = null
    }
}

@Composable
fun OverlayHost() {
    DisposableEffect(Unit) {
        onDispose { Overlays.dismissAll() }
    }
    val scheme = Overlays.colorScheme
    for (entry in Overlays.stack) {
        key(entry.id) {
            val content = @Composable {
                entry.content { result ->
                    entry.result.complete(result)
                    Overlays.stack.remove(entry)
                }
            }
            if (scheme != null) MaterialTheme(colorScheme = scheme, content = content) else content()
        }
    }
}

/**
 * Material 3 1.5.0 modal sheet state helper replacing the deprecated `rememberModalBottomSheetState`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun rememberIlaySheetState(
    skipPartiallyExpanded: Boolean = true,
    confirmValueChange: (SheetValue) -> Boolean = { true },
): SheetState = rememberBottomSheetState(
    initialValue = SheetValue.Hidden,
    enabledValues = if (skipPartiallyExpanded) {
        setOf(SheetValue.Hidden, SheetValue.Expanded)
    } else {
        setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
    },
    confirmValueChange = confirmValueChange,
)
