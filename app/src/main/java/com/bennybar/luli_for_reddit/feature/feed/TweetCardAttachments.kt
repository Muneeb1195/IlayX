package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.feature.media.InlineVideo
import com.bennybar.luli_for_reddit.feature.media.ReliableThumbnail
import com.bennybar.luli_for_reddit.feature.media.Unmetered
import com.bennybar.luli_for_reddit.feature.media.mediaSource
import com.bennybar.luli_for_reddit.feature.media.playableVideoUrl
import com.bennybar.luli_for_reddit.feature.media.playsInline
import com.bennybar.luli_for_reddit.model.CommunityNote
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.autoplayAllowed
import com.bennybar.luli_for_reddit.settings.autoplayMode
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import com.bennybar.luli_for_reddit.ui.theme.corner
import java.util.Locale

/** Clamps a media attachment's aspect ratio safely, falling back on NaN, Infinity, or non-positive values. */
internal fun safeMediaAspect(
    raw: Float,
    min: Float = 0.65f,
    max: Float = 2.0f,
    fallback: Float = 16f / 9f,
): Float = raw.takeIf { it.isFinite() && it > 0f }?.coerceIn(min, max) ?: fallback

@Composable
internal fun TweetMediaSection(
    tweet: Tweet,
    settings: Settings,
    heightCap: Dp? = null,
    radiusOverride: Dp = 16.dp,
    onOpenMedia: (Int) -> Unit,
) {
    val media = tweet.media
    val radius = RoundedCornerShape(corner(radiusOverride))
    if (media.size == 1) {
        val m = media.first()
        val key = "${tweet.id}:${m.id}"
        if (playsInline(m)) {
            val videoUrl = m.playableVideoUrl(settings.dataSaver)!!
            val posterUrl = m.previewUrl.ifBlank { m.url }.ifBlank { null }
            val aspect = safeMediaAspect(m.aspectRatio, 0.65f, 1.95f)
            val heightDp = heightCap ?: (260f / aspect).coerceIn(180f, 340f).dp
            if (autoplayAllowed(autoplayMode(settings.autoplayMedia, settings.autoplayWifiOnly), Unmetered.now)) {
                InlineVideo(
                    url = videoUrl,
                    height = heightDp,
                    onTap = { onOpenMedia(0) },
                    modifier = Modifier.fillMaxWidth().mediaSource(key, radius, aspect).clip(radius),
                    poster = posterUrl,
                    silent = m.type == MediaType.GIF,
                )
            } else {
                VideoStillBox(
                    poster = posterUrl,
                    videoFallbackUrl = videoUrl,
                    dataSaver = settings.dataSaver,
                    isGif = m.type == MediaType.GIF,
                    durationMs = m.durationMs,
                    aspect = aspect,
                    shape = radius,
                    sourceKey = key,
                    onClick = { onOpenMedia(0) },
                )
            }
        } else {
            val aspect = safeMediaAspect(m.aspectRatio, 0.65f, 2.0f)
            val sizeMod = if (heightCap != null) Modifier.fillMaxWidth().height(heightCap) else Modifier.fillMaxWidth().aspectRatio(aspect)
            Box(
                sizeMod
                    .mediaSource(key, radius, aspect)
                    .clip(radius)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onOpenMedia(0) },
            ) {
                ReliableThumbnail(
                    primaryUrl = m.url.ifBlank { m.previewUrl },
                    fallbackUrl = m.previewUrl,
                    contentDescription = m.altText.ifBlank { "Post photo" },
                    usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
                    dataSaver = settings.dataSaver,
                    contentScale = ContentScale.Crop,
                    decodeWidthPx = feedDecodeWidth(),
                    standInKey = m.previewUrl.takeIf { it.isNotBlank() && it != m.url },
                    modifier = Modifier.fillMaxSize(),
                )
                if (!m.altText.isNullOrBlank()) {
                    AltBadge(Modifier.align(Alignment.BottomStart).padding(8.dp))
                }
            }
        }
    } else {
        // 2, 3, or 4 media grid
        val saver = settings.dataSaver
        Column(
            Modifier
                .fillMaxWidth()
                .height(heightCap ?: 220.dp)
                .mediaSource(tweet.id, radius)
                .clip(radius),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            when (media.size) {
                2 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    GridMediaTile(media[0], saver, Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(0) }
                    GridMediaTile(media[1], saver, Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(1) }
                }
                3 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    GridMediaTile(media[0], saver, Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(0) }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        GridMediaTile(media[1], saver, Modifier.weight(1f).fillMaxWidth()) { onOpenMedia(1) }
                        GridMediaTile(media[2], saver, Modifier.weight(1f).fillMaxWidth()) { onOpenMedia(2) }
                    }
                }
                else -> {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        GridMediaTile(media[0], saver, Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(0) }
                        GridMediaTile(media[1], saver, Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(1) }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        GridMediaTile(media[2], saver, Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(2) }
                        GridMediaTile(media[3], saver, Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(3) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GridMediaTile(m: MediaAttachment, dataSaver: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val isVideo = m.type == MediaType.VIDEO || m.type == MediaType.GIF
    Box(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick),
    ) {
        ReliableThumbnail(
            primaryUrl = m.previewUrl.ifBlank { m.url },
            fallbackUrl = m.url,
            videoFallbackUrl = m.playableVideoUrl(dataSaver),
            contentDescription = m.altText.ifBlank { "Post attachment" },
            usage = AdaptiveImageQualitySelector.Usage.THUMBNAIL,
            dataSaver = dataSaver,
            contentScale = ContentScale.Crop,
            decodeWidthPx = (feedDecodeWidth() / 2).coerceAtLeast(360),
            isVideo = isVideo,
            modifier = Modifier.fillMaxSize(),
        )
        if (isVideo) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayArrow, "Play video", tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun VideoStillBox(
    poster: String?,
    videoFallbackUrl: String? = null,
    dataSaver: Boolean = false,
    isGif: Boolean,
    durationMs: Long?,
    aspect: Float,
    shape: RoundedCornerShape,
    sourceKey: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .mediaSource(sourceKey, shape, aspect)
            .clip(shape)
            .background(Color.Black)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ReliableThumbnail(
            primaryUrl = poster,
            videoFallbackUrl = videoFallbackUrl,
            contentDescription = if (isGif) "Animated GIF" else "Video",
            usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
            dataSaver = dataSaver,
            contentScale = ContentScale.Crop,
            decodeWidthPx = feedDecodeWidth(),
            isVideo = true,
            baseColor = Color.Black,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.62f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(32.dp))
        }
        val tag = when {
            isGif -> "GIF"
            durationMs != null && durationMs > 0 -> {
                val sec = durationMs / 1000
                String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)
            }
            else -> null
        }
        if (tag != null) {
            Text(
                tag,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(10.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun AltBadge(modifier: Modifier = Modifier) {
    Text(
        "ALT",
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun TweetPollCard(
    tweetId: String,
    poll: Poll,
    onVote: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val showResults = poll.isClosed || poll.selectedChoiceIndex != null
    val total = poll.totalVotes.coerceAtLeast(1)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().testTag("poll_$tweetId"),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            poll.choices.forEach { choice ->
                val pct = if (poll.totalVotes > 0) (choice.votes.toFloat() / total) else 0f
                val selected = poll.selectedChoiceIndex == choice.index
                if (showResults) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    choice.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                )
                                if (selected) {
                                    Icon(Icons.Rounded.CheckCircle, "Your vote", Modifier.size(16.dp), tint = cs.primary)
                                }
                            }
                            Text(
                                "${(pct * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { pct.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape),
                            color = if (selected) cs.primary else cs.secondary,
                            trackColor = cs.surfaceContainerHighest,
                        )
                    }
                } else {
                    Surface(
                        onClick = { onVote(choice.index) },
                        shape = RoundedCornerShape(12.dp),
                        color = cs.surface,
                        border = BorderStroke(1.dp, cs.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("poll_choice_${tweetId}_${choice.index}"),
                    ) {
                        Box(
                            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(choice.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            Text(
                buildString {
                    append("${formatCount(poll.totalVotes)} votes")
                    if (poll.isClosed) append(" · Final results")
                    else if (!poll.endsAtLabel.isNullOrBlank()) append(" · ${poll.endsAtLabel}")
                },
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun TweetArticleCard(article: XArticle, dataSaver: Boolean? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val saveData = dataSaver ?: app.settings.state.collectAsStateWithLifecycle().value.dataSaver
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("article_card"),
    ) {
        Column {
            if (!article.coverImageUrl.isNullOrBlank()) {
                ReliableThumbnail(
                    primaryUrl = article.coverImageUrl,
                    contentDescription = article.title,
                    usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
                    dataSaver = saveData,
                    contentScale = ContentScale.Crop,
                    decodeWidthPx = feedDecodeWidth(),
                    modifier = Modifier.fillMaxWidth().height(150.dp),
                )
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.Article, null, Modifier.size(16.dp), tint = cs.primary)
                    Text("X Article", style = MaterialTheme.typography.labelSmall, color = cs.primary, fontWeight = FontWeight.SemiBold)
                }
                Text(article.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!article.previewText.isNullOrBlank()) {
                    Text(article.previewText, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TweetLinkPreviewCard(
    preview: LinkPreview,
    compact: Boolean = false,
    dataSaver: Boolean? = null,
    onClick: (String) -> Unit,
    onLongClick: ((String) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val saveData = dataSaver ?: app.settings.state.collectAsStateWithLifecycle().value.dataSaver
    var resolved by remember(preview.url) { mutableStateOf(preview) }

    LaunchedEffect(preview.url, saveData) {
        if (resolved.title.isBlank() || resolved.imageUrl.isBlank()) {
            resolved = app.linkPreviewResolver.resolve(preview, dataSaver = saveData)
        }
    }

    val targetUrl = resolved.url.ifBlank { preview.url }
    val hostLabel = resolved.domain.ifBlank { LinkUtils.extractHost(targetUrl) }
    val displayTitle = resolved.title.ifBlank { LinkUtils.formatDisplayUrl(targetUrl, maxLength = 48) }

    Surface(
        shape = RoundedCornerShape(if (compact) 14.dp else 16.dp),
        color = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(if (compact) 14.dp else 16.dp))
            .combinedClickable(
                onClick = { onClick(targetUrl) },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    (onLongClick ?: { url -> app.navigatorOrNull?.showLinkActionsSheet(url) })(targetUrl)
                },
            )
            .testTag("link_preview_card"),
    ) {
        if (compact) {
            Row(
                Modifier.fillMaxWidth().padding(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (resolved.imageUrl.isNotBlank()) {
                    val px = with(LocalDensity.current) { 56.dp.roundToPx().coerceAtLeast(64) }
                    ReliableThumbnail(
                        primaryUrl = resolved.imageUrl,
                        contentDescription = displayTitle,
                        usage = AdaptiveImageQualitySelector.Usage.THUMBNAIL,
                        dataSaver = saveData,
                        contentScale = ContentScale.Crop,
                        decodeWidthPx = px,
                        decodeHeightPx = px,
                        modifier = Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.Link, null, Modifier.size(13.dp), tint = cs.primary)
                        Text(
                            hostLabel.ifBlank { "External link" },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        displayTitle,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (resolved.description.isNotBlank() && resolved.title.isNotBlank()) {
                        Text(
                            resolved.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            Column {
                if (resolved.imageUrl.isNotBlank()) {
                    ReliableThumbnail(
                        primaryUrl = resolved.imageUrl,
                        contentDescription = displayTitle,
                        usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
                        dataSaver = saveData,
                        contentScale = ContentScale.Crop,
                        decodeWidthPx = feedDecodeWidth(),
                        modifier = Modifier.fillMaxWidth().height(145.dp),
                    )
                }
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Rounded.Link, null, Modifier.size(14.dp), tint = cs.primary)
                        Text(
                            hostLabel.ifBlank { "External link" },
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        displayTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (resolved.description.isNotBlank()) {
                        Text(
                            resolved.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun QuotedTweetCard(quoted: QuotedTweet, dataSaver: Boolean? = null, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val saveData = dataSaver ?: app.settings.state.collectAsStateWithLifecycle().value.dataSaver
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = cs.surface,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth().testTag("quoted_tweet_${quoted.id}"),
    ) {
        Column(Modifier.padding(12.dp)) {
            val qAuthor = quoted.author
            if (qAuthor != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    XAvatar(qAuthor, size = 20.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        qAuthor.displayName.ifBlank { qAuthor.handle },
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    VerifiedBadge(qAuthor.verifiedType, qAuthor.isProtected)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "@${qAuthor.handle}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    quoted.unavailableReason.ifBlank { "Quoted post unavailable" },
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
            }
            if (quoted.text.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                val nav = LocalNavigator.current
                TweetRichText(
                    text = quoted.text,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                    onMentionClick = { nav.openUser(it) },
                    onHashtagClick = { nav.openSearch(it) },
                    onUrlClick = { nav.openLink(it) },
                    onUrlLongClick = { nav.showLinkActionsSheet(it) },
                    onBodyClick = onClick,
                )
            }
            quoted.media.firstOrNull()?.let { m ->
                Spacer(Modifier.height(8.dp))
                val isVideo = m.type == MediaType.VIDEO || m.type == MediaType.GIF
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    ReliableThumbnail(
                        primaryUrl = m.previewUrl.ifBlank { m.url },
                        fallbackUrl = m.url,
                        videoFallbackUrl = m.playableVideoUrl(saveData),
                        contentDescription = m.altText.ifBlank { "Quoted media" },
                        usage = AdaptiveImageQualitySelector.Usage.THUMBNAIL,
                        dataSaver = saveData,
                        contentScale = ContentScale.Crop,
                        decodeWidthPx = feedDecodeWidth(),
                        isVideo = isVideo,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (isVideo) {
                        Box(
                            Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.6f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.PlayArrow, "Play video", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
        }
    }
}

internal fun isLongCommunityNote(summary: String): Boolean =
    summary.length > 220 || summary.count { it == '\n' } >= 4

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun CommunityNoteCard(note: CommunityNote, onOpenUrl: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val nav = LocalNavigator.current
    val actions = LocalActionColors.current
    val haptic = LocalHapticFeedback.current
    var expanded by remember(note.id, note.summary) { mutableStateOf(false) }
    var hasOverflow by remember(note.id, note.summary) { mutableStateOf(false) }
    var readerOpen by remember(note.id, note.summary) { mutableStateOf(false) }
    val canExpand = hasOverflow || isLongCommunityNote(note.summary)
    val externalUrl = note.resolvedDestinationUrl

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = actions.noteBg,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("community_note_card"),
    ) {
        Column(
            Modifier
                .animateContentSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    Icons.Rounded.Groups,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = actions.noteFg,
                )
                Text(
                    note.title.ifBlank { "Readers added context" },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = actions.noteFg,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { readerOpen = true },
                    modifier = Modifier.testTag("community_note_open_reader_icon"),
                ) {
                    Icon(
                        Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = "Read full community note",
                        modifier = Modifier.size(18.dp),
                        tint = cs.primary,
                    )
                }
            }
            TweetRichText(
                text = note.summary,
                style = MaterialTheme.typography.bodySmall,
                color = actions.noteFg,
                linkColor = cs.primary,
                underlineLinks = true,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                explicitLinks = note.links,
                onMentionClick = { nav.openUser(it) },
                onHashtagClick = { nav.openSearch(it) },
                onUrlClick = onOpenUrl,
                onUrlLongClick = { nav.showLinkActionsSheet(it) },
                onTextLayout = { result ->
                    if (!expanded) {
                        hasOverflow = result.hasVisualOverflow
                    }
                },
            )
            if (expanded && note.footerText.isNotBlank()) {
                Text(
                    note.footerText,
                    style = MaterialTheme.typography.labelSmall,
                    color = actions.noteFg.copy(alpha = 0.78f),
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (canExpand) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { expanded = !expanded }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("community_note_toggle_expand"),
                    ) {
                        Icon(
                            if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = cs.primary,
                        )
                        Text(
                            if (expanded) "Show less" else "Show more",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(
                            onClick = { readerOpen = true },
                            onLongClick = {
                                if (externalUrl.isNotBlank()) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    nav.showLinkActionsSheet(externalUrl)
                                }
                            },
                        )
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                        .testTag("community_note_open_reader"),
                ) {
                    Icon(Icons.Rounded.Link, null, Modifier.size(14.dp), tint = cs.primary)
                    Text(
                        if (canExpand) "Read full note" else "Note details",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                    )
                }
            }
        }
    }

    if (readerOpen) {
        CommunityNoteReaderSheet(
            note = note,
            onDismiss = { readerOpen = false },
            onOpenUrl = { url ->
                readerOpen = false
                onOpenUrl(url)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun CommunityNoteReaderSheet(
    note: CommunityNote,
    onDismiss: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val nav = LocalNavigator.current
    val haptic = LocalHapticFeedback.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val externalUrl = note.resolvedDestinationUrl
    val uniqueSourceUrls = remember(note.links) {
        note.links.map { it.url }.filter { it.isNotBlank() }.distinct()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.Groups, null, Modifier.size(20.dp), tint = cs.primary)
                Text(
                    note.title.ifBlank { "Readers added context" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.onSurface,
                )
            }
            TweetRichText(
                text = note.summary,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                linkColor = cs.primary,
                underlineLinks = true,
                explicitLinks = note.links,
                onMentionClick = {
                    onDismiss()
                    nav.openUser(it)
                },
                onHashtagClick = {
                    onDismiss()
                    nav.openSearch(it)
                },
                onUrlClick = onOpenUrl,
                onUrlLongClick = { nav.showLinkActionsSheet(it) },
            )
            if (uniqueSourceUrls.isNotEmpty()) {
                HorizontalDivider(color = cs.outlineVariant)
                Text(
                    "Sources",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurfaceVariant,
                )
                uniqueSourceUrls.forEachIndexed { idx, sourceUrl ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .combinedClickable(
                                onClick = { onOpenUrl(sourceUrl) },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    nav.showLinkActionsSheet(sourceUrl)
                                },
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                            .testTag("community_note_source_$idx"),
                    ) {
                        Icon(Icons.Rounded.Link, null, Modifier.size(16.dp), tint = cs.primary)
                        Text(
                            LinkUtils.formatDisplayUrl(sourceUrl, maxLength = 48).ifBlank { sourceUrl },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (note.footerText.isNotBlank()) {
                Text(
                    note.footerText,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (externalUrl.isNotBlank()) {
                FilledTonalButton(
                    onClick = { onOpenUrl(externalUrl) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("community_note_open_external"),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("View note on X")
                }
            }
        }
    }
}
