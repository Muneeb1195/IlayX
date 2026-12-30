package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.Translate
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.media.GalleryCarousel
import com.bennybar.luli_for_reddit.feature.media.GalleryM3Carousel
import com.bennybar.luli_for_reddit.feature.media.InlineVideo
import com.bennybar.luli_for_reddit.feature.media.NsfwBlur
import com.bennybar.luli_for_reddit.feature.media.ReliableThumbnail
import com.bennybar.luli_for_reddit.feature.media.Unmetered
import com.bennybar.luli_for_reddit.feature.media.blursSensitive
import com.bennybar.luli_for_reddit.feature.media.canShareAsMedia
import com.bennybar.luli_for_reddit.feature.media.downloadTweetMedia
import com.bennybar.luli_for_reddit.feature.media.mediaSource
import com.bennybar.luli_for_reddit.feature.media.playableVideoUrl
import com.bennybar.luli_for_reddit.feature.media.playsInline
import com.bennybar.luli_for_reddit.feature.media.shareAsMedia
import com.bennybar.luli_for_reddit.feature.media.toGalleryImage
import com.bennybar.luli_for_reddit.model.CommunityNote
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.settings.ReadDim
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.SwipeAction
import com.bennybar.luli_for_reddit.settings.autoplayAllowed
import com.bennybar.luli_for_reddit.settings.autoplayMode
import com.bennybar.luli_for_reddit.settings.readDim
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.rememberPressShape
import com.bennybar.luli_for_reddit.ui.pickUserColor
import com.bennybar.luli_for_reddit.ui.userColor
import com.bennybar.luli_for_reddit.ui.userPill
import com.bennybar.luli_for_reddit.ui.userPillText
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import com.bennybar.luli_for_reddit.ui.theme.ScaledText
import com.bennybar.luli_for_reddit.ui.theme.TextKind
import com.bennybar.luli_for_reddit.ui.theme.corner
import kotlinx.coroutines.launch

/** Read-post dimming local: when true, text softens while images/videos stay bright. */
private val LocalReadTextDim = staticCompositionLocalOf { false }

private fun Modifier.readTextAlpha(): Modifier = this.alpha(0.62f)

private const val LONG_TWEET_COLLAPSE_CHARS = 240
private const val LONG_TWEET_COLLAPSE_LINES = 5

private fun truncateLongTweet(text: String): String {
    val lines = text.split('\n')
    val lineClamped = if (lines.size > LONG_TWEET_COLLAPSE_LINES) {
        lines.take(LONG_TWEET_COLLAPSE_LINES).joinToString("\n")
    } else {
        text
    }
    return if (lineClamped.length > LONG_TWEET_COLLAPSE_CHARS) {
        lineClamped.take(LONG_TWEET_COLLAPSE_CHARS).trimEnd() + "…"
    } else {
        lineClamped.trimEnd() + "…"
    }
}

/**
 * Primary Bloom Material 3 Expressive Tweet Card supporting Calm, Cards, and Compact
 * display styles, read dimming, configurable swipe actions, press-morph corners,
 * micro-animations, inline long-post folding, and For You reason badges.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TweetCard(
    tweet: Tweet,
    modifier: Modifier = Modifier,
    isFocal: Boolean = false,
    showThreadRailBelow: Boolean = false,
    showThreadRailAbove: Boolean = false,
    displayOverride: PostDisplay? = null,
    forYouReason: String? = null,
    onTuneForYou: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    settingsOverride: Settings? = null,
    effectiveTweetOverride: Tweet? = null,
    isSeenOverride: Boolean? = null,
) {
    val nav = LocalNavigator.current
    val settings = settingsOverride ?: app.settings.state.collectAsStateWithLifecycle().value
    val effective = effectiveTweetOverride ?: run {
        val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
        remember(tweet, overrides) { app.tweetOverrides.apply(tweet) }
    }
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val scope = rememberCoroutineScope()

    var translatedText by remember(effective.id) { mutableStateOf<String?>(null) }
    var translating by remember(effective.id) { mutableStateOf(false) }
    var textExpanded by remember(effective.id) { mutableStateOf(false) }

    val display = if (isFocal) PostDisplay.CARD else (displayOverride ?: settings.postDisplay)
    val seen = if (isFocal) {
        false
    } else if (isSeenOverride != null) {
        isSeenOverride
    } else if (settings.trackHistory && settings.readDim != ReadDim.OFF) {
        val history by app.history.state.collectAsStateWithLifecycle()
        remember(history, effective.id) { history.any { it.id == effective.id } }
    } else {
        false
    }
    val dimMode = if (seen) settings.readDim else ReadDim.OFF
    val cardVeil = if (dimMode == ReadDim.CARD) cs.surface.copy(alpha = 0.45f) else Color.Transparent

    val openThread = onClick ?: {
        app.repository.rememberTweetSnapshot(effective)
        app.forYou.learner.open(effective)
        nav.openTweet(effective)
    }
    val triggerTranslate: () -> Unit = {
        if (translatedText != null) {
            translatedText = null
        } else {
            scope.launch {
                translating = true
                translatedText = Translate.translateTweet(app.context, effective.id, effective.text)
                    .getOrNull()?.first
                translating = false
            }
        }
    }

    val cardCorner = corner(
        when {
            isFocal -> 28.dp
            display == PostDisplay.LARGE || display == PostDisplay.CARD || display == PostDisplay.CALM || display == PostDisplay.CALM_CARDS -> 28.dp
            display == PostDisplay.MINI -> 24.dp
            display == PostDisplay.COMPACT_CARDS -> 14.dp
            else -> 0.dp
        },
    )
    val connectedShape = RoundedCornerShape(
        topStart = if (showThreadRailAbove) 6.dp else cardCorner,
        topEnd = if (showThreadRailAbove) 6.dp else cardCorner,
        bottomStart = if (showThreadRailBelow) 6.dp else cardCorner,
        bottomEnd = if (showThreadRailBelow) 6.dp else cardCorner,
    )

    val voteGlowColor = if (!isFocal && settings.voteGlow) {
        when {
            effective.viewerState.liked -> actions.like
            effective.viewerState.reposted -> actions.repost
            else -> null
        }
    } else null

    val veilMod = if (cardVeil.alpha > 0f) {
        Modifier.drawWithContent {
            drawContent()
            drawRect(cardVeil)
        }
    } else Modifier

    val rawBody = translatedText ?: effective.text
    val isCollapsible = !isFocal && (rawBody.length > LONG_TWEET_COLLAPSE_CHARS || rawBody.count { it == '\n' } >= LONG_TWEET_COLLAPSE_LINES)
    val isLongText = isCollapsible && !textExpanded
    val shownBody = if (isLongText) truncateLongTweet(rawBody) else rawBody

    val onMoreAction: () -> Unit = { showTweetActionsSheet(effective, triggerTranslate, onTuneForYou) }
    val onReplyAction: () -> Unit = { nav.openComposer(replyToTweetId = effective.id, replyToHandle = effective.author.handle) }
    val onRepostAction: () -> Unit = { showRepostOrQuoteSheet(effective) }
    val onLikeAction: () -> Unit = { toggleLike(effective, scope, nav) }
    val onBookmarkAction: () -> Unit = { toggleBookmark(effective, scope, nav) }
    val onShareAction: () -> Unit = {
        app.forYou.learner.share(effective)
        nav.share(effective.permalink, subject = "@${effective.author.handle}")
    }
    val onOpenMediaAction: (Int) -> Unit = { idx ->
        app.forYou.learner.viewMedia(effective)
        nav.openTweetMedia(effective, idx)
    }

    val cardContent: @Composable () -> Unit = {
        CompositionLocalProvider(LocalReadTextDim provides (dimMode == ReadDim.TEXT)) {
            val dimText = LocalReadTextDim.current
            val calmSurface = if (cs.surface.luminance() > 0.5f) cs.surfaceContainerHigh else cs.surfaceContainerLow
            val calmBtnBg = if (cs.surface.luminance() > 0.5f) cs.primary.copy(alpha = 0.10f).compositeOver(cs.secondaryContainer) else cs.secondaryContainer
            when {
                !isFocal && display == PostDisplay.COMPACT -> {
                    CompactTweetRow(
                        effective = effective,
                        shownText = shownBody,
                        dimText = dimText,
                        forYouReason = forYouReason,
                        settings = settings,
                        glow = voteGlowColor,
                        modifier = modifier.then(veilMod),
                        onClick = openThread,
                        onLongClick = onTuneForYou ?: onMoreAction,
                        onReply = onReplyAction,
                        onRepost = onRepostAction,
                        onLike = onLikeAction,
                        onBookmark = onBookmarkAction,
                        onShare = onShareAction,
                        onMore = onMoreAction,
                        onOpenMedia = onOpenMediaAction,
                    )
                }
                !isFocal && display == PostDisplay.MINI -> {
                    MiniTweetCard(
                        effective = effective,
                        shownText = shownBody,
                        dimText = dimText,
                        forYouReason = forYouReason,
                        settings = settings,
                        glow = voteGlowColor,
                        modifier = modifier.then(veilMod),
                        onClick = openThread,
                        onLongClick = onTuneForYou ?: onMoreAction,
                        onReply = onReplyAction,
                        onRepost = onRepostAction,
                        onLike = onLikeAction,
                        onBookmark = onBookmarkAction,
                        onShare = onShareAction,
                        onMore = onMoreAction,
                        onOpenMedia = onOpenMediaAction,
                    )
                }
                !isFocal && display == PostDisplay.COMPACT_CARDS -> {
                    CompactCardsTweetCard(
                        effective = effective,
                        shownText = shownBody,
                        dimText = dimText,
                        forYouReason = forYouReason,
                        settings = settings,
                        glow = voteGlowColor,
                        modifier = modifier.then(veilMod),
                        onClick = openThread,
                        onLongClick = onTuneForYou ?: onMoreAction,
                        onReply = onReplyAction,
                        onRepost = onRepostAction,
                        onLike = onLikeAction,
                        onBookmark = onBookmarkAction,
                        onShare = onShareAction,
                        onMore = onMoreAction,
                        onOpenMedia = onOpenMediaAction,
                    )
                }
                !isFocal && display == PostDisplay.CALM_CARDS -> {
                    CalmCardsTweetCard(
                        effective = effective,
                        shownText = shownBody,
                        isCollapsible = isCollapsible,
                        textExpanded = textExpanded,
                        onToggleExpand = { textExpanded = !textExpanded },
                        dimText = dimText,
                        forYouReason = forYouReason,
                        settings = settings,
                        surfaceColor = calmSurface,
                        buttonColor = calmBtnBg,
                        glow = voteGlowColor,
                        modifier = modifier.then(veilMod),
                        onClick = openThread,
                        onLongClick = onTuneForYou ?: onMoreAction,
                        onReply = onReplyAction,
                        onRepost = onRepostAction,
                        onLike = onLikeAction,
                        onBookmark = onBookmarkAction,
                        onShare = onShareAction,
                        onMore = onMoreAction,
                        onOpenMedia = onOpenMediaAction,
                    )
                }
                else -> {
                    val isCalmSingle = !isFocal && display == PostDisplay.CALM
                    val isBannerMedia = !isFocal && display == PostDisplay.CARD
                    val cardBg = when {
                        isFocal -> cs.surfaceContainer
                        isCalmSingle -> calmSurface
                        else -> cs.surfaceContainerLow
                    }
                    BloomCard(
                        modifier = modifier
                            .fillMaxWidth()
                            .then(veilMod)
                            .testTag("tweet_card_${effective.id}"),
                        onClick = openThread,
                        onLongClick = onTuneForYou ?: onMoreAction,
                        shape = connectedShape,
                        color = cardBg,
                        glow = voteGlowColor,
                    ) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = if (isCalmSingle) 12.dp else 14.dp)) {
                            TweetStandardBody(
                                effective = effective,
                                rawBody = rawBody,
                                shownBody = shownBody,
                                isFocal = isFocal,
                                isCollapsible = isCollapsible,
                                textExpanded = textExpanded,
                                onToggleExpand = { textExpanded = !textExpanded },
                                translating = translating,
                                translatedText = translatedText,
                                onClearTranslation = { translatedText = null },
                                dimText = dimText,
                                forYouReason = forYouReason,
                                settings = settings,
                                onTuneForYou = onTuneForYou,
                                onMore = onMoreAction,
                                onOpenThread = openThread,
                                onOpenMedia = onOpenMediaAction,
                                mediaHeightCap = if (isBannerMedia) 180.dp else null,
                                mediaRadius = if (isCalmSingle) 24.dp else 16.dp,
                            )

                            // Focal timestamp + detailed wrapping metrics strip (fixes smushed Views)
                            if (isFocal) {
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    buildString {
                                        append(formatFocalTimestamp(effective.createdAtMs))
                                        if (!effective.sourceLabel.isNullOrBlank()) append(" · ${effective.sourceLabel}")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                                val hasAnyMetric = effective.metrics.reposts > 0 ||
                                    effective.metrics.quotes > 0 ||
                                    effective.metrics.likes > 0 ||
                                    effective.metrics.bookmarks > 0 ||
                                    effective.metrics.views > 0
                                if (hasAnyMetric) {
                                    HorizontalDivider(Modifier.padding(top = 10.dp), color = cs.outlineVariant.copy(alpha = 0.45f))
                                    @OptIn(ExperimentalLayoutApi::class)
                                    FlowRow(
                                        Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (effective.metrics.reposts > 0) FocalMetric("Reposts", effective.metrics.reposts)
                                        if (effective.metrics.quotes > 0) FocalMetric("Quotes", effective.metrics.quotes)
                                        if (effective.metrics.likes > 0) FocalMetric("Likes", effective.metrics.likes)
                                        if (effective.metrics.bookmarks > 0) FocalMetric("Bookmarks", effective.metrics.bookmarks)
                                        if (effective.metrics.views > 0) FocalMetric("Views", effective.metrics.views)
                                    }
                                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                                } else {
                                    HorizontalDivider(Modifier.padding(top = 10.dp), color = cs.outlineVariant.copy(alpha = 0.45f))
                                }
                            } else {
                                Spacer(Modifier.height(if (isCalmSingle) 8.dp else 4.dp))
                            }

                            if (isCalmSingle) {
                                CalmTweetActionRow(
                                    tweet = effective,
                                    buttonColor = calmBtnBg,
                                    onReply = onReplyAction,
                                    onRepost = onRepostAction,
                                    onLike = onLikeAction,
                                    onBookmark = onBookmarkAction,
                                    onShare = onShareAction,
                                )
                            } else {
                                TweetActionBar(
                                    tweet = effective,
                                    showViews = settings.showViewCounts && !isFocal && effective.metrics.views > 0,
                                    onReply = onReplyAction,
                                    onRepost = onRepostAction,
                                    onLike = onLikeAction,
                                    onBookmark = onBookmarkAction,
                                    onShare = onShareAction,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    fun swipeSpecFor(action: SwipeAction): SwipeSpec? = when (action) {
        SwipeAction.NONE -> null
        SwipeAction.LIKE -> SwipeSpec(
            icon = if (effective.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            color = actions.like,
            onTrigger = { toggleLike(effective, scope, nav) },
        )
        SwipeAction.REPOST -> SwipeSpec(
            icon = Icons.Rounded.Repeat,
            color = actions.repost,
            onTrigger = { showRepostOrQuoteSheet(effective) },
        )
        SwipeAction.BOOKMARK -> SwipeSpec(
            icon = if (effective.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            color = actions.bookmark,
            onTrigger = { toggleBookmark(effective, scope, nav) },
        )
        SwipeAction.REPLY -> SwipeSpec(
            icon = Icons.AutoMirrored.Rounded.Reply,
            color = cs.primary,
            onTrigger = { nav.openComposer(replyToTweetId = effective.id, replyToHandle = effective.author.handle) },
        )
        SwipeAction.COLLAPSE -> null
        SwipeAction.TRANSLATE -> SwipeSpec(
            icon = Icons.Rounded.Translate,
            color = cs.secondary,
            onTrigger = triggerTranslate,
        )
    }

    val renderedCard: @Composable () -> Unit = {
        if (isFocal || !settings.swipeActionsEnabled) {
            cardContent()
        } else {
            SwipeActions(
                start = swipeSpecFor(settings.swipePostStart),
                end = swipeSpecFor(settings.swipePostEnd),
                corner = if (display == PostDisplay.COMPACT) 0.dp else cardCorner,
            ) {
                cardContent()
            }
        }
    }

    if (showThreadRailAbove || showThreadRailBelow) {
        Column(Modifier.fillMaxWidth()) {
            if (showThreadRailAbove) {
                Box(
                    Modifier
                        .padding(start = 34.dp)
                        .width(2.dp)
                        .height(6.dp)
                        .background(cs.outlineVariant, RoundedCornerShape(1.dp)),
                )
            }
            renderedCard()
            if (showThreadRailBelow) {
                Box(
                    Modifier
                        .padding(start = 34.dp)
                        .width(2.dp)
                        .height(8.dp)
                        .background(cs.outlineVariant, RoundedCornerShape(1.dp)),
                )
            }
        }
    } else {
        renderedCard()
    }
}

@Composable
private fun TweetStandardBody(
    effective: Tweet,
    rawBody: String,
    shownBody: String,
    isFocal: Boolean,
    isCollapsible: Boolean,
    textExpanded: Boolean,
    onToggleExpand: () -> Unit,
    translating: Boolean,
    translatedText: String?,
    onClearTranslation: () -> Unit,
    dimText: Boolean,
    forYouReason: String?,
    settings: Settings,
    onTuneForYou: (() -> Unit)?,
    onMore: () -> Unit,
    onOpenThread: () -> Unit,
    onOpenMedia: (Int) -> Unit,
    mediaHeightCap: Dp?,
    mediaRadius: Dp,
    includeMedia: Boolean = true,
) {
    val nav = LocalNavigator.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val authorColor = userColor(effective.author.handle)
    val titleWeight = when (settings.postTitleWeight) {
        1 -> FontWeight.Bold
        2 -> FontWeight.Normal
        else -> FontWeight.SemiBold
    }

    if (!forYouReason.isNullOrBlank()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            modifier = Modifier
                .padding(bottom = 6.dp)
                .clip(CircleShape)
                .clickable(enabled = onTuneForYou != null) { onTuneForYou?.invoke() }
                .padding(horizontal = 2.dp, vertical = 1.dp),
        ) {
            Icon(Icons.Outlined.Info, null, Modifier.size(13.dp), tint = cs.primary)
            Text(forYouReason, style = MaterialTheme.typography.labelSmall, color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    if (effective.isPinned) {
        SocialContextRow(Icons.Rounded.PushPin, "Pinned")
    } else if (!effective.repostedBy.isNullOrBlank()) {
        SocialContextRow(Icons.Rounded.Repeat, "${effective.repostedBy} reposted")
    }

    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        XAvatar(
            user = effective.author,
            size = if (isFocal) 46.dp else 40.dp,
            onClick = { nav.openUser(effective.author.handle) },
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).clickable { nav.openUser(effective.author.handle) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    effective.author.displayName.ifBlank { effective.author.handle },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = titleWeight,
                    color = authorColor?.let(::userPillText) ?: cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .userPill(authorColor)
                        .then(if (dimText) Modifier.readTextAlpha() else Modifier),
                )
                VerifiedBadge(effective.author.verifiedType, effective.author.isProtected)
                if (!isFocal) {
                    Text(
                        " · ${relativeTime(effective.createdAtMs / 1000.0)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            Text(
                "@${effective.author.handle}",
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onMore, modifier = Modifier.testTag("tweet_more_${effective.id}")) {
            Icon(Icons.Rounded.MoreHoriz, "More options", tint = cs.onSurfaceVariant)
        }
    }

    val replyHandle = effective.inReplyToHandle
    if (!replyHandle.isNullOrBlank() && !isFocal) {
        Text(
            "Replying to @$replyHandle",
            style = MaterialTheme.typography.labelMedium,
            color = cs.primary,
            modifier = Modifier.padding(top = 4.dp).clickable { nav.openUser(replyHandle) },
        )
    }

    if (rawBody.isNotBlank()) {
        Spacer(Modifier.height(8.dp))
        ScaledText(TextKind.POST_TEXT) {
            Column((if (dimText) Modifier.readTextAlpha() else Modifier).animateContentSize()) {
                val maxLines = if (!isFocal && !textExpanded && settings.postTextLines > 0) settings.postTextLines else Int.MAX_VALUE
                TweetRichText(
                    text = if (settings.postTextLines > 0 && !isFocal && !textExpanded) rawBody else shownBody,
                    style = if (isFocal) MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp)
                    else MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                    maxLines = maxLines,
                    overflow = TextOverflow.Ellipsis,
                    onMentionClick = { nav.openUser(it) },
                    onHashtagClick = { nav.openSearch(it) },
                    onUrlClick = { nav.openLink(it) },
                    onBodyClick = if (isFocal) null else onOpenThread,
                )
                if (isCollapsible || (settings.postTextLines > 0 && !isFocal && rawBody.length > 100)) {
                    Text(
                        if (textExpanded) "Show less" else "Show more",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier.padding(top = 4.dp).clickable { onToggleExpand() },
                    )
                }
            }
        }
    }

    if (translating) {
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Text("Translating…", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    } else if (translatedText != null) {
        Text(
            "Translated · Show original",
            style = MaterialTheme.typography.labelSmall,
            color = cs.primary,
            modifier = Modifier.padding(top = 6.dp).clickable { onClearTranslation() },
        )
    }

    if (includeMedia && effective.media.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        TweetMediaBlock(effective, settings, mediaRadius, mediaHeightCap, onOpenMedia)
    }

    effective.poll?.let { poll ->
        Spacer(Modifier.height(10.dp))
        TweetPollCard(
            tweetId = effective.id,
            poll = poll,
            onVote = { choiceIdx ->
                scope.launch {
                    runCatching { app.repository.votePoll(effective.id, poll, choiceIdx).getOrThrow() }
                        .onSuccess { updated ->
                            app.tweetOverrides.setPoll(effective.id, updated)
                            nav.showSnackbar("Vote recorded")
                        }
                        .onFailure { nav.showActionError("vote in poll", it) }
                }
            },
        )
    }

    effective.article?.let { article ->
        Spacer(Modifier.height(10.dp))
        TweetArticleCard(article) { nav.openArticle(effective.id, article) }
    }

    if (effective.media.isEmpty() && effective.article == null && effective.quotedTweet == null) {
        effective.linkPreview?.let { preview ->
            Spacer(Modifier.height(10.dp))
            TweetLinkPreviewCard(preview) { nav.openLink(preview.url) }
        }
    }

    effective.quotedTweet?.let { quoted ->
        Spacer(Modifier.height(10.dp))
        QuotedTweetCard(quoted) {
            if (quoted.id.isNotBlank()) nav.openTweetId(quoted.id, quoted.author?.handle.orEmpty())
        }
    }

    effective.communityNote?.let { note ->
        Spacer(Modifier.height(10.dp))
        CommunityNoteCard(note) { nav.openLink(it) }
    }
}

@Composable
private fun TweetMediaBlock(
    effective: Tweet,
    settings: Settings,
    mediaRadius: Dp,
    mediaHeightCap: Dp?,
    onOpenMedia: (Int) -> Unit,
) {
    val allPhotosGallery = effective.media.size > 1 && effective.media.all { it.type == MediaType.PHOTO }
    val shape = RoundedCornerShape(corner(mediaRadius))
    if (allPhotosGallery) {
        val galleryImages = remember(effective.media, settings.dataSaver) {
            effective.media.map { it.toGalleryImage(fullScreen = false, dataSaver = settings.dataSaver) }
        }
        val cover = if (blursSensitive(effective, settings)) "Sensitive media" else null
        val h = mediaHeightCap ?: 260.dp
        if (settings.feedGalleryCarousel) {
            GalleryM3Carousel(images = galleryImages, title = "@${effective.author.handle}", height = h, cover = cover, revealKey = effective.id)
        } else {
            GalleryCarousel(images = galleryImages, title = "@${effective.author.handle}", height = h, shape = shape, cover = cover, revealKey = effective.id)
        }
    } else {
        NsfwBlur(blur = blursSensitive(effective, settings), shape = shape, revealKey = effective.id) {
            TweetMediaSection(
                tweet = effective,
                settings = settings,
                heightCap = mediaHeightCap,
                radiusOverride = mediaRadius,
                onOpenMedia = onOpenMedia,
            )
        }
    }
}

@Composable
private fun CalmTweetActionRow(
    tweet: Tweet,
    buttonColor: Color,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val view = rememberView()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            CalmPillButton(
                icon = Icons.Outlined.ChatBubbleOutline,
                count = tweet.metrics.replies,
                isSelected = false,
                bg = buttonColor,
                fg = cs.onSecondaryContainer,
                first = true,
                last = false,
                onClick = {
                    Haptics.selection(view)
                    onReply()
                },
            )
            CalmPillButton(
                icon = Icons.Rounded.Repeat,
                count = tweet.metrics.reposts,
                isSelected = tweet.viewerState.reposted,
                bg = if (tweet.viewerState.reposted) actions.repost else buttonColor,
                fg = if (tweet.viewerState.reposted) Color.White else cs.onSecondaryContainer,
                first = false,
                last = false,
                onClick = {
                    Haptics.medium(view)
                    onRepost()
                },
            )
            CalmPillButton(
                icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                count = tweet.metrics.likes,
                isSelected = tweet.viewerState.liked,
                bg = if (tweet.viewerState.liked) actions.like else buttonColor,
                fg = if (tweet.viewerState.liked) Color.White else cs.onSecondaryContainer,
                first = false,
                last = true,
                onClick = {
                    Haptics.medium(view)
                    onLike()
                },
            )
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = {
            Haptics.selection(view)
            onShare()
        }) {
            Icon(Icons.Rounded.Share, "Share", Modifier.size(19.dp), tint = cs.onSurfaceVariant)
        }
        IconButton(onClick = {
            Haptics.medium(view)
            onBookmark()
        }) {
            Icon(
                if (tweet.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                if (tweet.viewerState.bookmarked) "Remove bookmark" else "Bookmark",
                Modifier.size(19.dp),
                tint = if (tweet.viewerState.bookmarked) actions.bookmark else cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CalmPillButton(
    icon: ImageVector,
    count: Long,
    isSelected: Boolean,
    bg: Color,
    fg: Color,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(
        topStart = if (first) 20.dp else 6.dp,
        bottomStart = if (first) 20.dp else 6.dp,
        topEnd = if (last) 20.dp else 6.dp,
        bottomEnd = if (last) 20.dp else 6.dp,
    )
    val animatedBg by animateColorAsState(
        targetValue = bg,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
        label = "calmPillBg",
    )
    val animatedFg by animateColorAsState(
        targetValue = fg,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
        label = "calmPillFg",
    )
    val pop = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(isSelected) {
        if (!initialized) {
            initialized = true
        } else if (isSelected) {
            pop.snapTo(0.86f)
            pop.animateTo(1.26f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 900f))
            pop.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 520f))
        }
    }
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .height(38.dp)
            .clip(shape)
            .background(animatedBg)
            .clickable(onClick = onClick)
            .padding(horizontal = if (first || last) 13.dp else 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            icon,
            null,
            Modifier.size(18.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value },
            tint = animatedFg,
        )
        if (count > 0) {
            RollingMetricCount(
                count = count,
                color = animatedFg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CalmCardsTweetCard(
    effective: Tweet,
    shownText: String,
    isCollapsible: Boolean,
    textExpanded: Boolean,
    onToggleExpand: () -> Unit,
    dimText: Boolean,
    forYouReason: String?,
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
                    rawBody = effective.text,
                    shownBody = shownText,
                    isFocal = false,
                    isCollapsible = isCollapsible,
                    textExpanded = textExpanded,
                    onToggleExpand = onToggleExpand,
                    translating = false,
                    translatedText = null,
                    onClearTranslation = {},
                    dimText = dimText,
                    forYouReason = forYouReason,
                    settings = settings,
                    onTuneForYou = null,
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
private fun MiniTweetCard(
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                XAvatar(effective.author, size = 24.dp, onClick = { nav.openUser(effective.author.handle) })
                Spacer(Modifier.width(8.dp))
                Text(
                    effective.author.displayName.ifBlank { effective.author.handle },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = authorColor?.let(::userPillText) ?: cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).userPill(authorColor),
                )
                VerifiedBadge(effective.author.verifiedType, effective.author.isProtected)
                Text(
                    " · @${effective.author.handle} · ${relativeTime(effective.createdAtMs / 1000.0)}",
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
                Text(
                    shownText,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (settings.postTextLines > 0) settings.postTextLines else 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).then(if (dimText) Modifier.readTextAlpha() else Modifier),
                )
                if (firstMedia != null && !settings.miniThumbLeft) {
                    Spacer(Modifier.width(12.dp))
                    SideThumb(effective, firstMedia, 88.dp, settings.dataSaver) { onOpenMedia(0) }
                }
            }
            Spacer(Modifier.height(4.dp))
            TweetActionBar(
                tweet = effective,
                showViews = settings.showViewCounts && !settings.miniThumbLeft && effective.metrics.views > 0,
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
private fun CompactCardsTweetCard(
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                XAvatar(effective.author, size = 36.dp, onClick = { nav.openUser(effective.author.handle) })
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).clickable { nav.openUser(effective.author.handle) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            effective.author.displayName.ifBlank { effective.author.handle },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = authorColor?.let(::userPillText) ?: cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).userPill(authorColor),
                        )
                        VerifiedBadge(effective.author.verifiedType, effective.author.isProtected)
                    }
                    Text("@${effective.author.handle}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 1)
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
                Text(
                    shownText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Normal),
                    maxLines = if (settings.postTextLines > 0) settings.postTextLines else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (dimText) Modifier.readTextAlpha() else Modifier,
                )
            }
            if (effective.media.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                TweetMediaBlock(effective, settings, mediaRadius = 10.dp, mediaHeightCap = null, onOpenMedia = onOpenMedia)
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
                CompactStat(Icons.Outlined.ChatBubbleOutline, effective.metrics.replies, cs.onSurfaceVariant, onReply)
                Spacer(Modifier.width(8.dp))
                CompactStat(Icons.Rounded.Repeat, effective.metrics.reposts, if (effective.viewerState.reposted) LocalActionColors.current.repost else cs.onSurfaceVariant, onRepost)
                Spacer(Modifier.width(8.dp))
                CompactStat(
                    if (effective.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    effective.metrics.likes,
                    if (effective.viewerState.liked) LocalActionColors.current.like else cs.onSurfaceVariant,
                    onLike,
                )
            }
        }
    }
}

@Composable
private fun SideThumb(effective: Tweet, m: MediaAttachment, size: Dp, dataSaver: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val thumbShape = RoundedCornerShape(corner(14.dp))
    val thumbPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(64) }
    val isVideo = m.type == MediaType.VIDEO || m.type == MediaType.GIF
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
                if (sec > 0) "%d:%02d".format(sec / 60, sec % 60) else "VIDEO"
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

@Composable
private fun FocalMetric(label: String, count: Long) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            formatCount(count.toInt()),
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

private val FOCAL_TIMESTAMP_FORMATTER: java.time.format.DateTimeFormatter =
    java.time.format.DateTimeFormatter.ofPattern("h:mm a · MMM d, yyyy", java.util.Locale.getDefault())

private fun formatFocalTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    return runCatching {
        java.time.Instant.ofEpochMilli(epochMs)
            .atZone(java.time.ZoneId.systemDefault())
            .format(FOCAL_TIMESTAMP_FORMATTER)
    }.getOrDefault(relativeTime(epochMs / 1000.0))
}

@Composable
private fun CompactTweetRow(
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
                    fontWeight = FontWeight.SemiBold,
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
            val firstMedia = effective.media.firstOrNull()
            val linkOnly = firstMedia == null && effective.linkPreview != null
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    shownText,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    maxLines = if (settings.postTextLines > 0) settings.postTextLines else 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).then(if (dimText) Modifier.readTextAlpha() else Modifier),
                )
                if (firstMedia != null) {
                    SideThumb(effective, firstMedia, 64.dp, settings.dataSaver) { onOpenMedia(0) }
                } else if (linkOnly) {
                    effective.linkPreview?.imageUrl?.takeIf { it.isNotBlank() }?.let { img ->
                        val px = with(LocalDensity.current) { 64.dp.roundToPx().coerceAtLeast(64) }
                        ReliableThumbnail(
                            primaryUrl = img,
                            contentDescription = null,
                            usage = AdaptiveImageQualitySelector.Usage.THUMBNAIL,
                            dataSaver = settings.dataSaver,
                            contentScale = ContentScale.Crop,
                            decodeWidthPx = px,
                            decodeHeightPx = px,
                            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(corner(8.dp))),
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                CompactStat(Icons.Outlined.ChatBubbleOutline, effective.metrics.replies, cs.onSurfaceVariant, onReply)
                CompactStat(Icons.Rounded.Repeat, effective.metrics.reposts, if (effective.viewerState.reposted) actions.repost else cs.onSurfaceVariant, onRepost)
                CompactStat(
                    if (effective.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                    effective.metrics.likes,
                    if (effective.viewerState.liked) actions.like else cs.onSurfaceVariant,
                    onLike,
                )
                Spacer(Modifier.weight(1f))
                CompactStat(
                    if (effective.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                    0,
                    if (effective.viewerState.bookmarked) actions.bookmark else cs.onSurfaceVariant,
                    onBookmark,
                )
                CompactStat(Icons.Rounded.Share, 0, cs.onSurfaceVariant, onShare)
                CompactStat(Icons.Rounded.MoreHoriz, 0, cs.onSurfaceVariant, onMore)
            }
        }
    }
}

@Composable
private fun CompactStat(icon: ImageVector, count: Long, tint: Color, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = tint)
        if (count > 0) {
            Text(formatCount(count.toInt()), style = MaterialTheme.typography.labelSmall, color = tint)
        }
    }
}

@Composable
private fun SocialContextRow(icon: ImageVector, label: String) {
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
    val saveData = dataSaver ?: app.settings.value.dataSaver
    val url = user.avatarUrl.takeIf { it.isNotBlank() }?.let {
        AdaptiveImageQualitySelector.avatarUrl(it, highRes = size >= 56.dp, dataSaver = saveData)
    }
    val avatarPx = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(48) }
    val avatarReq = rememberCoverRequest(url, avatarPx, avatarPx)
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(cs.surfaceContainerHighest)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (avatarReq != null) {
            AsyncImage(
                model = avatarReq,
                contentDescription = "${user.displayName} avatar",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                user.displayName.ifBlank { user.handle }.take(1).uppercase(),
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

@Composable
private fun TweetMediaSection(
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
            val aspect = m.aspectRatio.coerceIn(0.65f, 1.95f)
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
            val aspect = m.aspectRatio.coerceIn(0.65f, 2.0f)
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
                "%d:%02d".format(sec / 60, sec % 60)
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
                    append("${formatCount(poll.totalVotes.toInt())} votes")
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
private fun TweetArticleCard(article: XArticle, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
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
                    dataSaver = app.settings.value.dataSaver,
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

@Composable
private fun TweetLinkPreviewCard(preview: LinkPreview, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            if (!preview.imageUrl.isNullOrBlank()) {
                ReliableThumbnail(
                    primaryUrl = preview.imageUrl,
                    contentDescription = preview.title,
                    usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
                    dataSaver = app.settings.value.dataSaver,
                    contentScale = ContentScale.Crop,
                    decodeWidthPx = feedDecodeWidth(),
                    modifier = Modifier.fillMaxWidth().height(145.dp),
                )
            }
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Rounded.Link, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                    Text(preview.domain, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                }
                if (!preview.title.isNullOrBlank()) {
                    Text(preview.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (!preview.description.isNullOrBlank()) {
                    Text(preview.description, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun QuotedTweetCard(quoted: QuotedTweet, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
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
                    onBodyClick = onClick,
                )
            }
            quoted.media.firstOrNull()?.let { m ->
                Spacer(Modifier.height(8.dp))
                val saver = app.settings.value.dataSaver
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
                        videoFallbackUrl = m.playableVideoUrl(saver),
                        contentDescription = m.altText.ifBlank { "Quoted media" },
                        usage = AdaptiveImageQualitySelector.Usage.THUMBNAIL,
                        dataSaver = saver,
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

@Composable
private fun CommunityNoteCard(note: CommunityNote, onOpenUrl: (String) -> Unit) {
    val actions = LocalActionColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = actions.noteBg,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                note.title.ifBlank { "Readers added context" },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = actions.noteFg,
            )
            TweetRichText(
                text = note.summary,
                style = MaterialTheme.typography.bodySmall,
                color = actions.noteFg,
                linkColor = actions.noteFg,
                onMentionClick = {},
                onHashtagClick = {},
                onUrlClick = onOpenUrl,
            )
        }
    }
}

@Composable
private fun TweetActionBar(
    tweet: Tweet,
    showViews: Boolean,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val view = rememberView()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionMetricButton(
            icon = Icons.Outlined.ChatBubbleOutline,
            contentDescription = "Reply",
            count = tweet.metrics.replies,
            isSelected = false,
            tint = cs.onSurfaceVariant,
            tag = "tweet_reply_${tweet.id}",
            onClick = {
                Haptics.selection(view)
                onReply()
            },
        )
        ActionMetricButton(
            icon = Icons.Rounded.Repeat,
            contentDescription = "Repost or quote",
            count = tweet.metrics.reposts,
            isSelected = tweet.viewerState.reposted,
            tint = if (tweet.viewerState.reposted) actions.repost else cs.onSurfaceVariant,
            tag = "tweet_repost_${tweet.id}",
            onClick = {
                Haptics.medium(view)
                onRepost()
            },
        )
        ActionMetricButton(
            icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (tweet.viewerState.liked) "Unlike" else "Like",
            count = tweet.metrics.likes,
            isSelected = tweet.viewerState.liked,
            tint = if (tweet.viewerState.liked) actions.like else cs.onSurfaceVariant,
            tag = "tweet_like_${tweet.id}",
            onClick = {
                Haptics.medium(view)
                onLike()
            },
        )
        ActionMetricButton(
            icon = if (tweet.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = if (tweet.viewerState.bookmarked) "Remove bookmark" else "Bookmark",
            count = 0,
            isSelected = tweet.viewerState.bookmarked,
            tint = if (tweet.viewerState.bookmarked) actions.bookmark else cs.onSurfaceVariant,
            tag = "tweet_bookmark_${tweet.id}",
            onClick = {
                Haptics.medium(view)
                onBookmark()
            },
        )
        if (showViews) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Rounded.Visibility, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                Text(
                    formatCount(tweet.metrics.views.toInt()),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        IconButton(
            onClick = {
                Haptics.selection(view)
                onShare()
            },
            modifier = Modifier.testTag("tweet_share_${tweet.id}"),
        ) {
            Icon(Icons.Rounded.Share, "Share post", Modifier.size(18.dp), tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun ActionMetricButton(
    icon: ImageVector,
    contentDescription: String,
    count: Long,
    isSelected: Boolean,
    tint: Color,
    tag: String,
    onClick: () -> Unit,
) {
    val animatedTint by animateColorAsState(
        targetValue = tint,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
        label = "metricTint_$tag",
    )
    val pop = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(isSelected) {
        if (!initialized) {
            initialized = true
        } else if (isSelected) {
            pop.snapTo(0.84f)
            pop.animateTo(1.32f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 900f))
            pop.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 520f))
        }
    }
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            icon,
            contentDescription,
            Modifier.size(19.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value },
            tint = animatedTint,
        )
        if (count > 0) {
            RollingMetricCount(
                count = count,
                color = animatedTint,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun RollingMetricCount(
    count: Long,
    color: Color,
    style: androidx.compose.ui.text.TextStyle,
    fontWeight: FontWeight,
) {
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            val up = targetState > initialState
            (slideInVertically(tween(170)) { if (up) it / 2 else -it / 2 } + fadeIn(tween(150))) togetherWith
                (slideOutVertically(tween(140)) { if (up) -it / 2 else it / 2 } + fadeOut(tween(120)))
        },
        label = "rollingCount",
    ) { value ->
        Text(
            text = formatCount(value.toInt()),
            style = style,
            color = color,
            fontWeight = fontWeight,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun toggleLike(tweet: Tweet, scope: kotlinx.coroutines.CoroutineScope, nav: com.bennybar.luli_for_reddit.nav.AppNavigator) {
    val target = !tweet.viewerState.liked
    app.tweetOverrides.setLiked(tweet, target)
    app.forYou.learner.like(tweet, target)
    scope.launch {
        runCatching { app.repository.setLike(tweet.id, target).getOrThrow() }
            .onFailure {
                app.tweetOverrides.setLiked(tweet, !target)
                app.forYou.learner.like(tweet, !target)
                nav.showActionError(if (target) "like post" else "unlike post", it)
            }
    }
}

private fun toggleBookmark(tweet: Tweet, scope: kotlinx.coroutines.CoroutineScope, nav: com.bennybar.luli_for_reddit.nav.AppNavigator) {
    val target = !tweet.viewerState.bookmarked
    app.tweetOverrides.setBookmarked(tweet, target)
    app.forYou.learner.bookmark(tweet, target)
    scope.launch {
        runCatching { app.repository.setBookmark(tweet.id, target).getOrThrow() }
            .onSuccess { nav.showSnackbar(if (target) "Bookmarked" else "Removed from Bookmarks") }
            .onFailure {
                app.tweetOverrides.setBookmarked(tweet, !target)
                app.forYou.learner.bookmark(tweet, !target)
                nav.showActionError("bookmark post", it)
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun showRepostOrQuoteSheet(tweet: Tweet) {
    val nav = app.navigatorOrNull ?: return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = sheetState) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
                    val already = tweet.viewerState.reposted
                    ListItem(
                        headlineContent = { Text(if (already) "Undo repost" else "Repost") },
                        leadingContent = { Icon(Icons.Rounded.Repeat, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            val target = !already
                            app.tweetOverrides.setReposted(tweet, target)
                            app.forYou.learner.repost(tweet, target)
                            app.scope.launch {
                                runCatching { app.repository.setRepost(tweet.id, target).getOrThrow() }
                                    .onFailure {
                                        app.tweetOverrides.setReposted(tweet, !target)
                                        app.forYou.learner.repost(tweet, !target)
                                        nav.showActionError("repost", it)
                                    }
                            }
                        },
                    )
                    ListItem(
                        headlineContent = { Text("Quote post") },
                        leadingContent = { Icon(Icons.Rounded.FormatQuote, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            nav.openComposer(
                                quoteTweetId = tweet.id,
                                quoteTweetUrl = tweet.permalink,
                                quotePreviewText = "@${tweet.author.handle}: ${tweet.text.take(140)}",
                            )
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun showTweetActionsSheet(
    tweet: Tweet,
    onTranslate: () -> Unit,
    onTuneForYou: (() -> Unit)? = null,
) {
    val nav = app.navigatorOrNull ?: return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = sheetState) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 14.dp)) {
                    MenuGroup {
                        if (onTuneForYou != null) {
                            item("Tune For You", Icons.Rounded.Tune, subtitle = "See why this appeared & adjust interests") {
                                done(null)
                                onTuneForYou()
                            }
                        }
                        item("Translate post", Icons.Rounded.Translate) {
                            done(null)
                            onTranslate()
                        }
                        item("Summarize thread with AI", Icons.Rounded.AutoAwesome) {
                            done(null)
                            com.bennybar.luli_for_reddit.feature.post.showSummarySheet(tweet)
                        }
                        item("Save for offline reading", Icons.Rounded.OfflinePin) {
                            done(null)
                            app.scope.launch {
                                app.offline.saveTweet(tweet)
                                nav.showSnackbar("Saved for offline reading")
                            }
                        }
                        item("Remind me later", Icons.Rounded.Schedule) {
                            done(null)
                            com.bennybar.luli_for_reddit.feature.reminders.showReminderPickerSheet(tweet)
                        }
                        item("Colour @${tweet.author.handle}", Icons.Rounded.Palette) {
                            done(null)
                            app.scope.launch { pickUserColor(tweet.author.handle) }
                        }
                    }
                    MenuGroup {
                        item("Share as image", Icons.Rounded.Share) {
                            done(null)
                            com.bennybar.luli_for_reddit.feature.post.shareTweetAsImage(tweet)
                        }
                        if (tweet.media.isNotEmpty()) {
                            item("Download media", Icons.Rounded.Download) {
                                done(null)
                                app.scope.launch { downloadTweetMedia(tweet) }
                            }
                            if (canShareAsMedia(tweet)) {
                                item("Share as media", Icons.Rounded.Share) {
                                    done(null)
                                    shareAsMedia(tweet)
                                }
                            }
                        }
                        item("Copy link", Icons.Rounded.ContentCopy) {
                            done(null)
                            nav.copyToClipboard(tweet.permalink, "Post link copied")
                        }
                        item("Open on x.com", Icons.Rounded.OpenInBrowser) {
                            done(null)
                            nav.openXWeb(tweet.permalink, "@${tweet.author.handle}")
                        }
                    }
                    MenuGroup {
                        item("Mute @${tweet.author.handle}", Icons.Rounded.VolumeOff) {
                            done(null)
                            app.contentFilters.muteAccount(tweet.author.handle)
                            app.scope.launch { runCatching { app.repository.muteUser(tweet.author.id, true) } }
                            nav.showSnackbar("Muted @${tweet.author.handle}")
                        }
                        item("Block @${tweet.author.handle}", Icons.Rounded.Block, danger = true) {
                            done(null)
                            app.contentFilters.add("blocked", tweet.author.handle)
                            app.scope.launch { runCatching { app.repository.blockUser(tweet.author.id, true) } }
                            nav.showSnackbar("Blocked @${tweet.author.handle}")
                        }
                        if (tweet.author.handle.equals(app.session.handle, ignoreCase = true)) {
                            item("Delete post", Icons.Rounded.Delete, danger = true) {
                                done(null)
                                app.scope.launch {
                                    runCatching { app.repository.deleteTweet(tweet.id).getOrThrow() }
                                        .onSuccess {
                                            app.tweetOverrides.markDeleted(tweet.id)
                                            nav.showSnackbar("Post deleted")
                                        }
                                        .onFailure { nav.showActionError("delete post", it) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
