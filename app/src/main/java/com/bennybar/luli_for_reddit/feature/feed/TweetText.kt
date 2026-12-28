package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.text.ClickableText
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle

private val ENTITY_REGEX = Regex(
    """((?:https?://|www\.)[^\s<>()]+)|(@[A-Za-z0-9_]{1,20})|(#[A-Za-z0-9_\p{L}]{1,64})|(\$[A-Za-z]{1,6}\b)""",
)

private const val TAG_URL = "url"
private const val TAG_MENTION = "mention"
private const val TAG_HASHTAG = "hashtag"
private const val TAG_CASHTAG = "cashtag"

/**
 * Renders X post body text with tappable `@handles`, `#hashtags`, `$cashtags`, and URLs.
 * Unhandled taps outside entities propagate to [onBodyClick] so tapping the text opens the thread.
 */
@Suppress("DEPRECATION")
@Composable
fun TweetRichText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = MaterialTheme.colorScheme.onSurface,
    linkColor: Color = MaterialTheme.colorScheme.primary,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    onMentionClick: (String) -> Unit,
    onHashtagClick: (String) -> Unit,
    onUrlClick: (String) -> Unit,
    onBodyClick: (() -> Unit)? = null,
) {
    val annotated = remember(text, color, linkColor) {
        buildTweetAnnotatedString(text, linkColor)
    }
    ClickableText(
        text = annotated,
        modifier = modifier,
        style = style.copy(color = color),
        maxLines = maxLines,
        overflow = overflow,
        onClick = { offset ->
            val hit = annotated.getStringAnnotations(offset, offset).firstOrNull()
            when (hit?.tag) {
                TAG_URL -> onUrlClick(hit.item)
                TAG_MENTION -> onMentionClick(hit.item.removePrefix("@"))
                TAG_HASHTAG, TAG_CASHTAG -> onHashtagClick(hit.item)
                else -> onBodyClick?.invoke()
            }
        },
    )
}

internal fun buildTweetAnnotatedString(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in ENTITY_REGEX.findAll(text)) {
        val range = match.range
        if (range.first > cursor) append(text.substring(cursor, range.first))
        val raw = match.value
        val (tag, cleanValue) = when {
            match.groups[1] != null -> TAG_URL to raw.trimEnd('.', ',', ')', ']', ';', '!', '?')
            match.groups[2] != null -> TAG_MENTION to raw
            match.groups[3] != null -> TAG_HASHTAG to raw
            else -> TAG_CASHTAG to raw
        }
        val trailing = raw.removePrefix(cleanValue)
        val href = if (tag == TAG_URL && cleanValue.startsWith("www.", ignoreCase = true)) {
            "https://$cleanValue"
        } else {
            cleanValue
        }
        pushStringAnnotation(tag = tag, annotation = href)
        withStyle(
            SpanStyle(
                color = linkColor,
                fontWeight = if (tag == TAG_MENTION) FontWeight.Medium else FontWeight.Normal,
            ),
        ) {
            append(if (tag == TAG_URL) displayUrl(cleanValue) else cleanValue)
        }
        pop()
        if (trailing.isNotEmpty()) append(trailing)
        cursor = range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

private fun displayUrl(url: String): String {
    val stripped = url.removePrefix("https://").removePrefix("http://").removePrefix("www.")
    return if (stripped.length > 34) stripped.take(31) + "…" else stripped
}
