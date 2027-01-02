package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.model.ArticleLinkRange

private val ENTITY_REGEX = Regex(
    """((?:https?://|(?<![A-Za-z0-9_])www\.)[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+)|((?<![A-Za-z0-9_.])@[A-Za-z0-9_]{1,20}\b)|((?<![A-Za-z0-9_\p{L}])#[A-Za-z0-9_\p{L}]{1,64})|((?<![A-Za-z0-9_.])\$[A-Za-z]{1,6}\b)""",
)

private const val TAG_URL = "url"
private const val TAG_MENTION = "mention"
private const val TAG_HASHTAG = "hashtag"
private const val TAG_CASHTAG = "cashtag"

private const val RICH_TEXT_CACHE_LIMIT = 128

private data class RichTextCacheKey(
    val text: String,
    val linkColorValue: ULong,
    val underlineLinks: Boolean,
    val explicitLinks: List<ArticleLinkRange>,
)

private val richTextCacheLock = Any()
private val richTextCache = object : LinkedHashMap<RichTextCacheKey, AnnotatedString>(RICH_TEXT_CACHE_LIMIT, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<RichTextCacheKey, AnnotatedString>?): Boolean =
        size > RICH_TEXT_CACHE_LIMIT
}

/**
 * Renders X post, bio, reply, DM, or article body text with tappable `@handles`, `#hashtags`,
 * `$cashtags`, and cleaned/highlighted URLs.
 *
 * - URLs display as a clean `domain.com/short-path…` while keeping the full cleaned URL underneath.
 * - Tapping a URL invokes [onUrlClick]; long-pressing a URL invokes [onUrlLongClick] (defaulting to
 *   the app's unified link action sheet) with haptic feedback.
 * - Touches outside interactive entities pass straight through so parent cards keep Material ripples,
 *   swipe gestures, and card long-press menus.
 */
@Composable
fun TweetRichText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = MaterialTheme.colorScheme.onSurface,
    linkColor: Color = MaterialTheme.colorScheme.primary,
    underlineLinks: Boolean = false,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    explicitLinks: List<ArticleLinkRange> = emptyList(),
    onMentionClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    onUrlClick: (String) -> Unit,
    onUrlLongClick: ((String) -> Unit)? = null,
    onBodyClick: (() -> Unit)? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val annotated = remember(text, linkColor, underlineLinks, explicitLinks) {
        buildTweetAnnotatedString(
            text = text,
            linkColor = linkColor,
            underlineLinks = underlineLinks,
            explicitLinks = explicitLinks,
        )
    }
    val hasEntities = remember(annotated) {
        annotated.getStringAnnotations(0, annotated.length).any {
            it.tag == TAG_URL || it.tag == TAG_MENTION || it.tag == TAG_HASHTAG || it.tag == TAG_CASHTAG
        }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }

    if (!hasEntities) {
        Text(
            text = annotated,
            modifier = modifier,
            style = style.copy(color = color),
            maxLines = maxLines,
            overflow = overflow,
            onTextLayout = {
                layout = it
                onTextLayout?.invoke(it)
            },
        )
        return
    }

    val latestText by rememberUpdatedState(annotated)
    val latestMention by rememberUpdatedState(onMentionClick)
    val latestHashtag by rememberUpdatedState(onHashtagClick)
    val latestUrl by rememberUpdatedState(onUrlClick)
    val latestUrlLong by rememberUpdatedState(
        onUrlLongClick ?: { url: String -> app.navigatorOrNull?.showLinkActionsSheet(url) },
    )
    val haptic = LocalHapticFeedback.current

    Text(
        text = annotated,
        modifier = modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val hit = layout?.let { entityAt(latestText, it, down.position) } ?: return@awaitEachGesture
                down.consume()
                var tapped = false
                val held = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial)
                            .changes
                            .firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            tapped = true
                            break
                        }
                        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                            break
                        }
                    }
                } == null

                when {
                    tapped -> when (hit.tag) {
                        TAG_URL -> latestUrl(hit.item)
                        TAG_MENTION -> latestMention(hit.item.removePrefix("@"))
                        TAG_HASHTAG, TAG_CASHTAG -> latestHashtag(hit.item)
                    }
                    held && hit.tag == TAG_URL -> {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        latestUrlLong(hit.item)
                        do {
                            val ev = awaitPointerEvent(PointerEventPass.Initial)
                            ev.changes.forEach { it.consume() }
                        } while (ev.changes.any { it.pressed })
                    }
                }
            }
        },
        style = style.copy(color = color),
        maxLines = maxLines,
        overflow = overflow,
        onTextLayout = {
            layout = it
            onTextLayout?.invoke(it)
        },
    )
}

internal fun buildTweetAnnotatedString(
    text: String,
    linkColor: Color,
    underlineLinks: Boolean = false,
    explicitLinks: List<ArticleLinkRange> = emptyList(),
): AnnotatedString {
    val cacheKey = if (text.length <= 2_000) {
        RichTextCacheKey(
            text = text,
            linkColorValue = linkColor.value,
            underlineLinks = underlineLinks,
            explicitLinks = explicitLinks,
        )
    } else null
    if (cacheKey != null) {
        synchronized(richTextCacheLock) { richTextCache[cacheKey] }?.let { return it }
    }
    val built = buildAnnotatedString {
        val linkSpanStyle = SpanStyle(
            color = linkColor,
            fontWeight = FontWeight.Medium,
            textDecoration = if (underlineLinks) TextDecoration.Underline else TextDecoration.None,
        )
        val validExplicit = explicitLinks
            .filter { it.url.isNotBlank() && it.start >= 0 && it.end > it.start && it.start < text.length }
            .sortedBy { it.start }

        if (validExplicit.isEmpty()) {
            appendAutoEntities(text, linkColor, linkSpanStyle)
            return@buildAnnotatedString
        }

        var cursor = 0
        for (link in validExplicit) {
            if (link.end <= cursor) continue
            val start = link.start.coerceIn(cursor, text.length)
            val end = link.end.coerceIn(start, text.length)
            if (start > cursor) {
                appendAutoEntities(text.substring(cursor, start), linkColor, linkSpanStyle)
            }
            if (end > start) {
                val anchor = text.substring(start, end)
                val cleaned = LinkUtils.cleanUrl(link.url).ifBlank { link.url }
                pushStringAnnotation(tag = TAG_URL, annotation = cleaned)
                withStyle(linkSpanStyle) {
                    val label = if (anchor.startsWith("http://", true) || anchor.startsWith("https://", true) || anchor.startsWith("www.", true)) {
                        LinkUtils.formatDisplayUrl(cleaned)
                    } else {
                        anchor
                    }
                    append(label)
                }
                pop()
            }
            cursor = end
        }
        if (cursor < text.length) {
            appendAutoEntities(text.substring(cursor), linkColor, linkSpanStyle)
        }
    }
    if (cacheKey != null) {
        synchronized(richTextCacheLock) { richTextCache[cacheKey] = built }
    }
    return built
}

private fun AnnotatedString.Builder.appendAutoEntities(
    segment: String,
    linkColor: Color,
    linkSpanStyle: SpanStyle,
) {
    var cursor = 0
    for (match in ENTITY_REGEX.findAll(segment)) {
        val range = match.range
        if (range.first > cursor) append(segment.substring(cursor, range.first))
        val raw = match.value
        val isUrl = match.groups[1] != null
        val (tag, cleanToken, trailing) = when {
            isUrl -> {
                val (trimmed, trail) = LinkUtils.trimUrlTrailingPunctuation(raw)
                Triple(TAG_URL, trimmed, trail)
            }
            match.groups[2] != null -> Triple(TAG_MENTION, raw, "")
            match.groups[3] != null -> Triple(TAG_HASHTAG, raw, "")
            else -> Triple(TAG_CASHTAG, raw, "")
        }

        if (cleanToken.isNotEmpty()) {
            val href = if (tag == TAG_URL) {
                LinkUtils.cleanUrl(cleanToken).ifBlank { LinkUtils.normalizeUrl(cleanToken) }
            } else {
                cleanToken
            }
            pushStringAnnotation(tag = tag, annotation = href)
            val span = when (tag) {
                TAG_URL -> linkSpanStyle
                TAG_MENTION -> SpanStyle(color = linkColor, fontWeight = FontWeight.Medium)
                else -> SpanStyle(color = linkColor, fontWeight = FontWeight.Normal)
            }
            withStyle(span) {
                append(if (tag == TAG_URL) LinkUtils.formatDisplayUrl(href) else cleanToken)
            }
            pop()
        }
        if (trailing.isNotEmpty()) append(trailing)
        cursor = range.last + 1
    }
    if (cursor < segment.length) append(segment.substring(cursor))
}

private fun entityAt(
    text: AnnotatedString,
    layout: TextLayoutResult,
    pos: Offset,
): AnnotatedString.Range<String>? {
    if (pos.y < 0f || pos.y > layout.size.height) return null
    val line = layout.getLineForVerticalPosition(pos.y)
    if (pos.x < layout.getLineLeft(line) || pos.x > layout.getLineRight(line)) return null
    val offset = layout.getOffsetForPosition(pos)
    val start = (offset - 1).coerceAtLeast(0)
    val end = (offset + 1).coerceAtMost(text.length)
    return text.getStringAnnotations(offset, end).firstOrNull(::isInteractiveTag)
        ?: text.getStringAnnotations(start, offset).firstOrNull(::isInteractiveTag)
}

private fun isInteractiveTag(range: AnnotatedString.Range<String>): Boolean =
    range.tag == TAG_URL || range.tag == TAG_MENTION || range.tag == TAG_HASHTAG || range.tag == TAG_CASHTAG
