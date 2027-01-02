package com.bennybar.luli_for_reddit.feature.markdown

import androidx.collection.MutableObjectList
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.text.contextmenu.builder.TextContextMenuBuilderScope
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app

internal const val SPOILER_BOX = "spoilerBox"
internal const val SPOILER_HIDDEN = "hidden"
internal const val SPOILER_SHOWN = "shown"

/**
 * A selection whose menu has "Quote" beside Copy (#337). Compose doesn't hand
 * out the selected text, so Quote runs the menu's own Copy into a stand-in
 * clipboard that passes the text to [onQuote] instead (the real clipboard is
 * left alone); Copy itself still copies.
 */
@Composable
internal fun QuotableSelection(modifier: Modifier, onQuote: (String) -> Unit, content: @Composable () -> Unit) {
    val real = LocalClipboard.current
    val latest by rememberUpdatedState(onQuote)
    val quoting = remember(real) { QuoteClipboard(real) }
    CompositionLocalProvider(LocalClipboard provides quoting) {
        SelectionContainer(
            modifier
                .appendTextContextMenuComponents {
                    quoting.copyItem = null // found again by the filter below, on every showing
                    item(QuoteMenuKey, "Quote") {
                        val copy = quoting.copyItem
                        if (copy != null) {
                            quoting.onText = { latest(it) }
                            copy.onClick(this)
                            quoting.onText = null
                        }
                        close()
                    }
                    moveLastToFront()
                }
                // Filters run after every builder: the place to find this showing's Copy.
                .filterTextContextMenuComponents { c ->
                    if (c.key === TextContextMenuKeys.CopyKey && c is TextContextMenuItem) quoting.copyItem = c
                    true
                },
        ) { content() }
    }
}

private object QuoteMenuKey

/**
 * Quote first in the menu, before Copy (#363). Compose only appends: the selection's own
 * items (Copy, Select all, Ask Gemini…) are already in the list when this builder runs, and
 * the menu shows them in list order. So the item just added moves to the front of the
 * builder's list, found by its contents rather than its (minified) field name. If that
 * ever fails, Quote simply stays last.
 */
private fun TextContextMenuBuilderScope.moveLastToFront() {
    runCatching {
        for (field in javaClass.declaredFields) {
            field.isAccessible = true
            val list = field.get(this) as? MutableObjectList<*> ?: continue
            if (list.isEmpty() || list.last() !is TextContextMenuItem) continue
            @Suppress("UNCHECKED_CAST")
            val items = list as MutableObjectList<Any?>
            items.add(0, items.removeAt(items.lastIndex))
            return
        }
    }
}

/** The clipboard, except while Quote runs Copy: then the text goes to [onText]. */
private class QuoteClipboard(private val real: Clipboard) : Clipboard {
    var copyItem: TextContextMenuItem? = null
    var onText: ((String) -> Unit)? = null

    override suspend fun getClipEntry(): ClipEntry? = real.getClipEntry()

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val to = onText ?: return real.setClipEntry(clipEntry)
        onText = null
        val data = clipEntry?.clipData ?: return
        if (data.itemCount > 0) data.getItemAt(0).text?.toString()?.let(to)
    }

    override val nativeClipboard get() = real.nativeClipboard
}

/**
 * A block's text. On a link the press is the link's own (#451): a tap opens it as
 * before, a long press offers Copy / Share / Open in browser (the address is often
 * hidden behind its words) instead of starting a text selection.
 */
@Composable
internal fun MdText(
    s: AnnotatedString,
    ctx: MdContext,
    style: TextStyle,
    modifier: Modifier = Modifier,
    softWrap: Boolean = true,
) {
    val hasLinks = remember(s) { s.getLinkAnnotations(0, s.length).any { it.hrefTag() != null } }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    if (!hasLinks) {
        Text(s, modifier.spoilerBoxes(s, ctx) { layout }, style = style, softWrap = softWrap, onTextLayout = { layout = it })
        return
    }
    val latest by rememberUpdatedState(s)
    val onLink by rememberUpdatedState(ctx.onLink)
    val haptic = LocalHapticFeedback.current
    Text(
        s,
        modifier.spoilerBoxes(s, ctx) { layout }.pointerInput(Unit) {
            awaitEachGesture {
                // Before the text's own link and selection handling see it.
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val href = layout?.let { linkAt(latest, it, down.position) } ?: return@awaitEachGesture
                down.consume()
                var tapped = false
                val held = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) {
                            c.consume()
                            tapped = true
                            break
                        }
                        // A scroll or a swipe starting on the link: let it go. The moves before that
                        // aren't taken either: the row's swipe gave up at the first taken one (#546).
                        if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    }
                } == null
                when {
                    tapped -> onLink(href)
                    held -> {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        app.navigatorOrNull?.showLinkActionsSheet(href)
                        // The rest of this press is the sheet's opening, not a tap on the link.
                        do {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            e.changes.forEach { it.consume() }
                        } while (e.changes.any { it.pressed })
                    }
                }
            }
        },
        style = style,
        softWrap = softWrap,
        onTextLayout = { layout = it },
    )
}

/**
 * Spoilers' boxes behind [s]'s text, one rounded box per line a spoiler covers (#517):
 * solid until tapped, a light tint once shown.
 */
internal fun Modifier.spoilerBoxes(s: AnnotatedString, ctx: MdContext, layout: () -> TextLayoutResult?): Modifier {
    val spans = s.getStringAnnotations(SPOILER_BOX, 0, s.length)
    if (spans.isEmpty()) return this
    // A spoiler split into runs (a bold word, a link) is one box.
    val merged = mutableListOf<AnnotatedString.Range<String>>()
    for (r in spans) {
        val last = merged.lastOrNull()
        if (last != null && last.item == r.item && last.end == r.start) merged[merged.lastIndex] = last.copy(end = r.end)
        else merged.add(r)
    }
    return drawBehind {
        val l = layout() ?: return@drawBehind
        val maxLen = l.layoutInput.text.length
        if (maxLen <= 0 || l.lineCount <= 0) return@drawBehind
        val radius = CornerRadius(5.dp.toPx())
        val inset = 1.dp.toPx()
        for (r in merged) {
            val (clampedStart, clampedEnd) = RedditMarkdownParser.clampSpoilerRange(r.start, r.end, maxLen) ?: continue
            val color = if (r.item == SPOILER_HIDDEN) ctx.spoiler else ctx.revealedBg
            val first = l.getLineForOffset(clampedStart)
            val last = l.getLineForOffset((clampedEnd - 1).coerceAtLeast(clampedStart))
            for (line in first..minOf(last, l.lineCount - 1)) {
                val from = maxOf(clampedStart, l.getLineStart(line))
                val to = minOf(clampedEnd, l.getLineEnd(line, visibleEnd = true), maxLen)
                if (to <= from) continue
                val box = l.getPathForRange(from, to).getBounds()
                if (box.width <= 0f) continue
                drawRoundRect(
                    color,
                    topLeft = Offset(box.left - inset, box.top + inset),
                    size = Size(box.width + 2 * inset, box.height - 2 * inset),
                    cornerRadius = radius,
                )
            }
        }
    }
}

/** A link's address (not a spoiler's tap target). */
private fun AnnotatedString.Range<LinkAnnotation>.hrefTag(): String? =
    (item as? LinkAnnotation.Clickable)?.tag?.takeUnless { it.startsWith("spoiler") }

/** The link under [pos] in [l], if any (not past a line's end). */
private fun linkAt(s: AnnotatedString, l: TextLayoutResult, pos: Offset): String? {
    if (s.isEmpty() || l.lineCount <= 0) return null
    if (pos.y < 0f || pos.y > l.size.height) return null
    val line = l.getLineForVerticalPosition(pos.y).coerceIn(0, l.lineCount - 1)
    if (pos.x < l.getLineLeft(line) || pos.x > l.getLineRight(line)) return null
    val offset = RedditMarkdownParser.clampLinkTapOffset(l.getOffsetForPosition(pos), s.length) ?: return null
    return s.getLinkAnnotations(offset, offset + 1).firstNotNullOfOrNull { it.hrefTag() }
}
