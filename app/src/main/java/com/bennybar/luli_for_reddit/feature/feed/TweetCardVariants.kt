package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.media.ReliableThumbnail
import com.bennybar.luli_for_reddit.feature.media.mediaSource
import com.bennybar.luli_for_reddit.feature.media.playableVideoUrl
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.settings.Settings
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import com.bennybar.luli_for_reddit.ui.theme.ScaledText
import com.bennybar.luli_for_reddit.ui.theme.TextKind
import com.bennybar.luli_for_reddit.ui.theme.corner
import com.bennybar.luli_for_reddit.ui.userColor
import com.bennybar.luli_for_reddit.ui.userPill
import com.bennybar.luli_for_reddit.ui.userPillText
import java.util.Locale

@Composable
internal fun CalmCardsTweetCard(
    effective: Tweet,
    rawBody: String,
    shownText: String,
    isCollapsible: Boolean,
    textExpanded: Boolean,
    onToggleExpand: () -> Unit,
    translating: Boolean = false,
    translatedText: String? = null,
    onClearTranslation: () -> Unit = {},
    dimText: Boolean,
    forYouReason: String?,
    onTuneForYou: (() -> Unit)? = null,
    settings: Settings,
    surfaceColor: Color,
    buttonColor: Color,
    glow: Color?,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
    onMore: () -> Unit,
    onOpenMedia: (Int) -> Unit,
) {
    val outer = corner(28.dp)
    val inner = corner(6.dp)
    val hasMedia = effective.media.isNotEmpty()
    Column(
        modifier.fillMaxWidth().padding(horizontal = 2.dp).testTag("tweet_card_${effective.id}"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        BloomCard(
            onClick = onClick,
            onLongClick = onLongClick,
            shape = RoundedCornerShape(topStart = outer, topEnd = outer, bottomStart = inner, bottomEnd = inner),
            color = surfaceColor,
            glow = glow,
        ) {
            Column(Modifier.padding(start = 16.dp, top = 14.dp, end = 12.dp, bottom = 12.dp)) {
                TweetStandardBody(
                    effective = effective,
                    rawBody = rawBody,
                    shownBody = shownText,
                    isFocal = false,
                    isCollapsible = isCollapsible,
                    textExpanded = textExpanded,
                    onToggleExpand = onToggleExpand,
                    translating = translating,
                    translatedText = translatedText,
                    onClearTranslation = onClearTranslation,
                    dimText = dimText,
                    forYouReason = forYouReason,
                    settings = settings,
                    onTuneForYou = onTuneForYou,
                    onMore = onMore,
                    onOpenThread = onClick,
                    onOpenMedia = onOpenMedia,
                    mediaHeightCap = null,
                    mediaRadius = 6.dp,
                    includeMedia = false,
                )
            }
        }
        if (hasMedia) {
            TweetMediaBlock(effective, settings, mediaRadius = 6.dp, mediaHeightCap = null, onOpenMedia = onOpenMedia)
        }
        BloomCard(
            onClick = onClick,
            onLongClick = onLongClick,
            shape = RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = outer),
            color = surfaceColor,
        ) {
            Box(Modifier.padding(start = 10.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)) {
                CalmTweetActionRow(effective, buttonColor, onReply, onRepost, onLike, onBookmark, onShare)
            }
        }
    }
}

@Composable
internal fun MiniTweetCard(
    effective: Tweet,
    shownText: String,
    dimText: Boolean,
    forYouReason: String?,
    settings: Settings,
    glow: Color?,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
    onMore: () -> Unit,
    onOpenMedia: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val nav = LocalNavigator.current
    val firstMedia = effective.media.firstOrNull()
    val thumbLeft = settings.miniThumbLeft && firstMedia != null
    val authorColor = userColor(effective.author.handle)
    BloomCard(
        modifier = modifier.fillMaxWidth().testTag("tweet_card_${effective.id}"),
        onClick = onClick,
        onLongClick = onLongClick,
        shape = RoundedCornerShape(corner(24.dp)),
        color = cs.surfaceContainerLow,
        glow = glow,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { nav.openUser(effective.author) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                XAvatar(effective.author, size = 24.dp, onClick = { nav.openUser(effective.author) })
                Spacer(Modifier.width(8.dp))
                Text(
                    effective.author.displayName.ifBlank { effective.author.handle },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = when (settings.postTitleWeight) {
                        1 -> FontWeight.Bold
                        2 -> FontWeight.Normal
                        else -> FontWeight.SemiBold
                    },
                    color = authorColor?.let(::userPillText) ?: cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).userPill(authorColor),
                )
                VerifiedBadge(effective.author.verifiedType, effective.author.isProtected)
                Text(
                    buildString {
                        append(" · @${effective.author.handle} · ${relativeTime(effective.createdAtMs / 1000.0)}")
                        if (settings.showViewCounts && effective.metrics.views > 0) {
                            append(" · ${formatCount(effective.metrics.views)}")
                        }
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onMore) {
                    Icon(Icons.Rounded.MoreHoriz, "More", Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                }
            }
            if (!forYouReason.isNullOrBlank()) {
                Text(forYouReason, style = MaterialTheme.typography.labelSmall, color = cs.primary, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Top) {
                if (thumbLeft) {
                    SideThumb(effective, firstMedia!!, 72.dp, settings.dataSaver) { onOpenMedia(0) }
                    Spacer(Modifier.width(12.dp))
                }
                ScaledText(TextKind.POST_TEXT) {
                    TweetRichText(
                        text = shownText,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (settings.postTextLines > 0) settings.postTextLines else 3,
                        overflow = TextOverflow.Ellipsis,
                        onMentionClick = { nav.openUser(it) },
                        onHashtagClick = { nav.openSearch(it) },
                        onUrlClick = { nav.openLink(it) },
                        onUrlLongClick = { nav.showLinkActionsSheet(it) },
                        modifier = Modifier.weight(1f).then(if (dimText) Modifier.readTextAlpha() else Modifier),
                    )
                }
                if (firstMedia != null && !settings.miniThumbLeft) {
                    Spacer(Modifier.width(12.dp))
                    SideThumb(effective, firstMedia, 88.dp, settings.dataSaver) { onOpenMedia(0) }
                }
            }
            if (effective.article == null && effective.linkPreview != null) {
                Spacer(Modifier.height(8.dp))
                TweetLinkPreviewCard(
                    preview = effective.linkPreview,
                    compact = true,
                    onClick = { nav.openLink(it) },
                    onLongClick = { nav.showLinkActionsSheet(it) },
                )
            }
            Spacer(Modifier.height(4.dp))
            TweetActionBar(
                tweet = effective,
                onReply = onReply,
                onRepost = onRepost,
                onLike = onLike,
                onBookmark = onBookmark,
                onShare = onShare,
            )
        }
    }
}

@Composable
internal fun CompactCardsTweetCard(
    effective: Tweet,
    shownText: String,
    dimText: Boolean,
    forYouReason: String?,
    settings: Settings,
    glow: Color?,
    modifier: Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
    onMore: () -> Unit,
    onOpenMedia: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val nav = LocalNavigator.current
    val authorColor = userColor(effective.author.handle)
    BloomCard(
        modifier = modifier.fillMaxWidth().padding(horizontal = 3.dp).testTag("tweet_card_${effective.id}"),
        onClick = onClick,
        onLongClick = onLongClick,
        shape = RoundedCornerShape(corner(14.dp)),
        color = cs.surfaceContainerLow,
        glow = glow,
    ) {
        Column(Modifier.padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 10.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                XAvatar(effective.author, size = 36.dp, onClick = { nav.openUser(effective.author) })
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable { nav.openUser(effective.author) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            effective.author.displayName.ifBlank { effective.author.handle },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = when (settings.postTitleWeight) {
                                1 -> FontWeight.Bold
                                2 -> FontWeight.Normal
                                else -> FontWeight.Medium
                            },
                            color = authorColor?.let(::userPillText) ?: cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).userPill(authorColor),
                        )
                        VerifiedBadge(effective.author.verifiedType, effective.author.isProtected)
                    }
                    Text(
                        buildString {
                            append("@${effective.author.handle}")
                            if (settings.showViewCounts && effective.metrics.views > 0) {
                                append(" · ${formatCount(effective.metrics.views)} views")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    relativeTime(effective.createdAtMs / 1000.0),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (!forYouReason.isNullOrBlank()) {
                Text(forYouReason, style = MaterialTheme.typography.labelSmall, color = cs.primary, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
            }
            if (shownText.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                TweetRichText(
                    text = shownText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Normal),
                    maxLines = if (settings.postTextLines > 0) settings.postTextLines else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    onMentionClick = { nav.openUser(it) },
                    onHashtagClick = { nav.openSearch(it) },
                    onUrlClick = { nav.openLink(it) },
                    onUrlLongClick = { nav.showLinkActionsSheet(it) },
                    modifier = if (dimText) Modifier.readTextAlpha() else Modifier,
                )
            }
            if (effective.media.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                TweetMediaBlock(effective, settings, mediaRadius = 10.dp, mediaHeightCap = null, onOpenMedia = onOpenMedia)
            }
            if (effective.article == null && effective.linkPreview != null) {
                Spacer(Modifier.height(8.dp))
                TweetLinkPreviewCard(
                    preview = effective.linkPreview,
                    compact = effective.media.isNotEmpty(),
                    onClick = { nav.openLink(it) },
                    onLongClick = { nav.showLinkActionsSheet(it) },
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconButton(onClick = onMore) {
                    Icon(Icons.Rounded.MoreHoriz, "More", Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                }
                IconButton(onClick = onShare) {
                    Icon(Icons.Rounded.Share, "Share", Modifier.size(17.dp), tint = cs.onSurfaceVariant)
                }
                IconButton(onClick = onBookmark) {
                    Icon(
                        if (effective.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                        "Bookmark",
                        Modifier.size(17.dp),
                        tint = if (effective.viewerState.bookmarked) LocalActionColors.current.bookmark else cs.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.weight(1f))
                CompactStat(Icons.Outlined.ChatBubbleOutline, "Reply", effective.metrics.replies, cs.onSurfaceVariant, onReply)
                Spacer(Modifier.width(4.dp))
                CompactStat(Icons.Rounded.Repeat, "Repost or quote", effective.metrics.reposts, if (effective.viewerState.reposted) LocalActionColors.current.repost else cs.onSurfaceVariant, onRepost)
                Spacer(Modifier.width(4.dp))
                CompactStat(
                    if (effective.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    if (effective.viewerState.liked) "Unlike" else "Like",
                    effective.metrics.likes,
                    if (effective.viewerState.liked) LocalActionColors.current.like else cs.onSurfaceVariant,
                    onLike,
                )
            }
        }
    }
}

@Composable
internal fun SideThumb(effective: Tweet, m: MediaAttachment, size: Dp, dataSaver: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val settings = app.settings.state.collectAsStateWithLifecycle().value
    val thumbShape = RoundedCornerShape(corner(14.dp))
    val thumbPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(64) }
    val isVideo = m.type == MediaType.VIDEO || m.type == MediaType.GIF
    com.bennybar.luli_for_reddit.feature.media.NsfwBlur(
        blur = com.bennybar.luli_for_reddit.feature.media.blursSensitive(effective, settings),
        shape = thumbShape,
        revealKey = effective.id,
        label = "Sensitive",
    ) {
    Box(
        Modifier
            .size(size)
            .mediaSource("${effective.id}:${m.id}", thumbShape, 1f)
            .clip(thumbShape)
            .background(cs.surfaceContainerHighest)
            .clickable(onClick = onClick),
    ) {
        ReliableThumbnail(
            primaryUrl = m.previewUrl.ifBlank { m.url },
            fallbackUrl = m.url,
            videoFallbackUrl = m.playableVideoUrl(dataSaver),
            contentDescription = m.altText.ifBlank { "Media thumbnail" },
            usage = AdaptiveImageQualitySelector.Usage.THUMBNAIL,
            dataSaver = dataSaver,
            contentScale = ContentScale.Crop,
            decodeWidthPx = thumbPx,
            decodeHeightPx = thumbPx,
            isVideo = isVideo,
            modifier = Modifier.fillMaxSize(),
        )
        val badge = when {
            effective.media.size > 1 -> "1/${effective.media.size}"
            m.type == MediaType.GIF -> "GIF"
            m.type == MediaType.VIDEO -> {
                val sec = (m.durationMs ?: 0L) / 1000
                if (sec > 0) String.format(Locale.US, "%d:%02d", sec / 60, sec % 60) else "VIDEO"
            }
            else -> null
        }
        if (badge != null) {
            Text(
                badge,
                color = Color.White,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .background(Color.Black.copy(alpha = 0.68f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
    }
    }
}

@Composable
internal fun FocalMetric(label: String, count: Long) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            formatCount(count),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

internal fun formatFocalTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return runCatching {
        val formatter = java.time.format.DateTimeFormatter.ofPattern("h:mm a · MMM d, yyyy", Locale.getDefault())
        java.time.Instant.ofEpochMilli(epochMs)
            .atZone(java.time.ZoneId.systemDefault())
            .format(formatter)
    }.getOrDefault(relativeTime(epochMs / 1000.0))
}

@Composable
internal fun CompactTweetRow(
    effective: Tweet,
    shownText: String,
    dimText: Boolean,
    forYouReason: String?,
    settings: Settings,
    glow: Color?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
    onMore: () -> Unit,
    onOpenMedia: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val authorColor = userColor(effective.author.handle)
    BloomCard(
        modifier = modifier.fillMaxWidth().testTag("tweet_card_${effective.id}"),
        onClick = onClick,
        onLongClick = onLongClick,
        shape = RoundedCornerShape(0.dp),
        color = cs.surfaceContainerLow,
        glow = glow,
    ) {
        Column(Modifier.padding(start = 16.dp, top = 11.dp, end = 16.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    effective.author.displayName.ifBlank { effective.author.handle },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = when (settings.postTitleWeight) {
                        1 -> FontWeight.Bold
                        2 -> FontWeight.Normal
                        else -> FontWeight.SemiBold
                    },
                    color = authorColor?.let(::userPillText) ?: cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).userPill(authorColor),
                )
                VerifiedBadge(effective.author.verifiedType, effective.author.isProtected)
                Text(
                    "@${effective.author.handle} · ${relativeTime(effective.createdAtMs / 1000.0)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!forYouReason.isNullOrBlank()) {
                Text(
                    forYouReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.primary,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            val nav = LocalNavigator.current
            val firstMedia = effective.media.firstOrNull()
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ScaledText(TextKind.POST_TEXT) {
                    TweetRichText(
                        text = shownText,
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                        maxLines = if (settings.postTextLines > 0) settings.postTextLines else 3,
                        overflow = TextOverflow.Ellipsis,
                        onMentionClick = { nav.openUser(it) },
                        onHashtagClick = { nav.openSearch(it) },
                        onUrlClick = { nav.openLink(it) },
                        onUrlLongClick = { nav.showLinkActionsSheet(it) },
                        modifier = Modifier.weight(1f).then(if (dimText) Modifier.readTextAlpha() else Modifier),
                    )
                }
                if (firstMedia != null) {
                    SideThumb(effective, firstMedia, 64.dp, settings.dataSaver) { onOpenMedia(0) }
                }
            }
            if (effective.article == null && effective.linkPreview != null) {
                Spacer(Modifier.height(6.dp))
                TweetLinkPreviewCard(
                    preview = effective.linkPreview,
                    compact = true,
                    onClick = { nav.openLink(it) },
                    onLongClick = { nav.showLinkActionsSheet(it) },
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                CompactStat(Icons.Outlined.ChatBubbleOutline, "Reply", effective.metrics.replies, cs.onSurfaceVariant, onReply)
                CompactStat(Icons.Rounded.Repeat, "Repost or quote", effective.metrics.reposts, if (effective.viewerState.reposted) actions.repost else cs.onSurfaceVariant, onRepost)
                CompactStat(
                    if (effective.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    if (effective.viewerState.liked) "Unlike" else "Like",
                    effective.metrics.likes,
                    if (effective.viewerState.liked) actions.like else cs.onSurfaceVariant,
                    onLike,
                )
                Spacer(Modifier.weight(1f))
                CompactStat(
                    if (effective.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                    if (effective.viewerState.bookmarked) "Remove bookmark" else "Bookmark",
                    0,
                    if (effective.viewerState.bookmarked) actions.bookmark else cs.onSurfaceVariant,
                    onBookmark,
                )
                CompactStat(Icons.Rounded.Share, "Share post", 0, cs.onSurfaceVariant, onShare)
                CompactStat(Icons.Rounded.MoreHoriz, "More options", 0, cs.onSurfaceVariant, onMore)
            }
        }
    }
}

@Composable
internal fun CompactStat(icon: ImageVector, label: String, count: Long, tint: Color, onClick: () -> Unit) {
    val spoken = if (count > 0L) "$label, ${formatCount(count)}" else label
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = spoken }
            .padding(vertical = 4.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = tint)
        if (count > 0L) {
            Text(formatCount(count), style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

@Composable
internal fun SocialContextRow(icon: ImageVector, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(bottom = 6.dp, start = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun XAvatar(
    user: XUser,
    size: Dp = 40.dp,
    dataSaver: Boolean? = null,
    onClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val saveData = dataSaver ?: app.settings.state.collectAsStateWithLifecycle().value.dataSaver
    val url = user.avatarUrl.takeIf { it.isNotBlank() }?.let {
        AdaptiveImageQualitySelector.avatarUrl(it, highRes = size >= 56.dp, dataSaver = saveData)
    }
    val avatarPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(48) }
    val avatarReq = rememberCoverRequest(url, avatarPx, avatarPx)
    Box(
        modifier = Modifier
            .then(if (onClick != null) Modifier.minimumInteractiveComponentSize() else Modifier)
            .size(size)
            .clip(CircleShape)
            .background(cs.surfaceContainerHighest)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        role = Role.Button,
                        onClickLabel = "Open @${user.handle} profile",
                        onClick = onClick,
                    )
                } else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (avatarReq != null) {
            AsyncImage(
                model = avatarReq,
                contentDescription = "${user.displayName.ifBlank { user.handle }} avatar",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                user.displayName.ifBlank { user.handle }.trim().take(1).uppercase(Locale.US).ifBlank { "X" },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = cs.primary,
            )
        }
    }
}

@Composable
fun VerifiedBadge(type: VerifiedType, isProtected: Boolean = false) {
    val actions = LocalActionColors.current
    if (type != VerifiedType.NONE) {
        val tint = when (type) {
            VerifiedType.BLUE -> actions.verifiedBlue
            VerifiedType.GOLD -> actions.verifiedGold
            VerifiedType.GREY -> actions.verifiedGrey
            VerifiedType.NONE -> Color.Transparent
        }
        Spacer(Modifier.width(4.dp))
        Icon(Icons.Rounded.Verified, "Verified", Modifier.size(15.dp), tint = tint)
    }
    if (isProtected) {
        Spacer(Modifier.width(3.dp))
        Icon(Icons.Rounded.Lock, "Protected account", Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
