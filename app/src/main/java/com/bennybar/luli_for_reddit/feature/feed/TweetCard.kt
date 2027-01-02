package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.Translate
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.media.GalleryCarousel
import com.bennybar.luli_for_reddit.feature.media.GalleryM3Carousel
import com.bennybar.luli_for_reddit.feature.media.NsfwBlur
import com.bennybar.luli_for_reddit.feature.media.blursSensitive
import com.bennybar.luli_for_reddit.feature.media.toGalleryImage
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.settings.ReadDim
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.SwipeAction
import com.bennybar.luli_for_reddit.settings.readDim
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import com.bennybar.luli_for_reddit.ui.theme.ScaledText
import com.bennybar.luli_for_reddit.ui.theme.TextKind
import com.bennybar.luli_for_reddit.ui.theme.corner
import com.bennybar.luli_for_reddit.ui.userColor
import com.bennybar.luli_for_reddit.ui.userPill
import com.bennybar.luli_for_reddit.ui.userPillText
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Read-post dimming local: when true, text softens while images/videos stay bright. */
internal val LocalReadTextDim = staticCompositionLocalOf { false }

internal fun Modifier.readTextAlpha(): Modifier = this.alpha(0.62f)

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
        val tweetOverride by remember(tweet.id) {
            app.tweetOverrides.state.map { it[tweet.id] }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = app.tweetOverrides.state.value[tweet.id])
        remember(tweet, tweetOverride) { app.tweetOverrides.applySingle(tweet, tweetOverride) }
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
        val isInHistory by remember(effective.id) {
            app.history.ids.map { effective.id in it }.distinctUntilChanged()
        }.collectAsStateWithLifecycle(initialValue = effective.id in app.history.ids.value)
        isInHistory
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
                Translate.translateTweet(app.context, effective.id, effective.text)
                    .onSuccess { translatedText = it.first }
                    .onFailure { nav.showActionError("translate post", it) }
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

    val showLinkPreview = effective.linkPreview != null && effective.article == null
    val rawBody = remember(translatedText, effective.text, effective.linkPreview?.url, showLinkPreview) {
        val base = translatedText ?: effective.text
        LinkUtils.stripTrailingDuplicateUrl(base, effective.linkPreview?.url, shouldStrip = showLinkPreview)
    }
    val isCollapsible = remember(isFocal, rawBody) {
        !isFocal && (rawBody.length > LONG_TWEET_COLLAPSE_CHARS || rawBody.count { it == '\n' } >= LONG_TWEET_COLLAPSE_LINES)
    }
    val isLongText = isCollapsible && !textExpanded
    val shownBody = remember(rawBody, isLongText) { if (isLongText) truncateLongTweet(rawBody) else rawBody }

    val onMoreAction: () -> Unit = { showTweetActionsSheet(effective, triggerTranslate, onTuneForYou) }
    val onReplyAction: () -> Unit = { nav.openComposer(replyToTweetId = effective.id, replyToHandle = effective.author.handle) }
    val onRepostAction: () -> Unit = { showRepostOrQuoteSheet(effective) }
    val onLikeAction: () -> Unit = { app.actions.toggleLike(effective, nav) }
    val onBookmarkAction: () -> Unit = { app.actions.toggleBookmark(effective, nav) }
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
                        shownText = rawBody,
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
                        shownText = rawBody,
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
                        shownText = rawBody,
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
                        rawBody = rawBody,
                        shownText = shownBody,
                        isCollapsible = isCollapsible,
                        textExpanded = textExpanded,
                        onToggleExpand = { textExpanded = !textExpanded },
                        translating = translating,
                        translatedText = translatedText,
                        onClearTranslation = { translatedText = null },
                        dimText = dimText,
                        forYouReason = forYouReason,
                        onTuneForYou = onTuneForYou,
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
            onTrigger = { app.actions.toggleLike(effective, nav) },
        )
        SwipeAction.REPOST -> SwipeSpec(
            icon = Icons.Rounded.Repeat,
            color = actions.repost,
            onTrigger = { showRepostOrQuoteSheet(effective) },
        )
        SwipeAction.BOOKMARK -> SwipeSpec(
            icon = if (effective.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            color = actions.bookmark,
            onTrigger = { app.actions.toggleBookmark(effective, nav) },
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
internal fun TweetStandardBody(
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
                .then(if (onTuneForYou != null) Modifier.minimumInteractiveComponentSize() else Modifier)
                .clip(CircleShape)
                .clickable(enabled = onTuneForYou != null, role = Role.Button, onClickLabel = "Tune For You") {
                    onTuneForYou?.invoke()
                }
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
            dataSaver = settings.dataSaver,
            onClick = { nav.openUser(effective.author) },
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).clickable { nav.openUser(effective.author) }) {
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
                buildString {
                    append("@${effective.author.handle}")
                    if (!isFocal && settings.showViewCounts && effective.metrics.views > 0) {
                        append(" · ${formatCount(effective.metrics.views)} views")
                    }
                },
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
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .padding(top = 4.dp)
                .clickable(role = Role.Button, onClickLabel = "Open @$replyHandle profile") {
                    nav.openUser(replyHandle)
                },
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
                    onUrlLongClick = { nav.showLinkActionsSheet(it) },
                    onBodyClick = if (isFocal) null else onOpenThread,
                )
                if (isCollapsible || (settings.postTextLines > 0 && !isFocal && rawBody.length > 100)) {
                    Text(
                        if (textExpanded) "Show less" else "Show more",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .padding(top = 4.dp)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = if (textExpanded) "Show less post text" else "Show full post text",
                            ) { onToggleExpand() },
                    )
                }
            }
        }
    }

    if (translating) {
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Loading(Modifier.size(18.dp))
            Text("Translating…", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
    } else if (translatedText != null) {
        Text(
            "Translated · Show original",
            style = MaterialTheme.typography.labelSmall,
            color = cs.primary,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .padding(top = 6.dp)
                .clickable(role = Role.Button, onClickLabel = "Show original text") { onClearTranslation() },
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
                app.actions.votePoll(effective.id, poll, choiceIdx, nav)
            },
        )
    }

    effective.article?.let { article ->
        Spacer(Modifier.height(10.dp))
        TweetArticleCard(article, dataSaver = settings.dataSaver) { nav.openArticle(effective.id, article) }
    }

    if (effective.article == null) {
        effective.linkPreview?.let { preview ->
            Spacer(Modifier.height(10.dp))
            TweetLinkPreviewCard(
                preview = preview,
                compact = effective.media.isNotEmpty() || effective.quotedTweet != null,
                dataSaver = settings.dataSaver,
                onClick = { nav.openLink(it) },
                onLongClick = { nav.showLinkActionsSheet(it) },
            )
        }
    }

    effective.quotedTweet?.let { quoted ->
        Spacer(Modifier.height(10.dp))
        QuotedTweetCard(quoted, dataSaver = settings.dataSaver) {
            if (quoted.id.isNotBlank()) nav.openQuotedTweet(quoted)
        }
    }

    effective.communityNote?.let { note ->
        Spacer(Modifier.height(10.dp))
        CommunityNoteCard(note) { nav.openLink(it) }
    }
}

@Composable
internal fun TweetMediaBlock(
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
internal fun CalmTweetActionRow(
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
                label = "Reply",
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
                label = "Repost or quote",
                count = tweet.metrics.reposts,
                isSelected = tweet.viewerState.reposted,
                bg = if (tweet.viewerState.reposted) actions.repost else buttonColor,
                fg = if (tweet.viewerState.reposted) {
                    if (actions.repost.luminance() > 0.35f) Color(0xFF002912) else Color.White
                } else {
                    cs.onSecondaryContainer
                },
                first = false,
                last = false,
                onClick = {
                    Haptics.medium(view)
                    onRepost()
                },
            )
            CalmPillButton(
                icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                label = if (tweet.viewerState.liked) "Unlike" else "Like",
                count = tweet.metrics.likes,
                isSelected = tweet.viewerState.liked,
                bg = if (tweet.viewerState.liked) actions.like else buttonColor,
                fg = if (tweet.viewerState.liked) {
                    if (actions.like.luminance() > 0.42f) Color(0xFF2B0010) else Color.White
                } else {
                    cs.onSecondaryContainer
                },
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
internal fun CalmPillButton(
    icon: ImageVector,
    label: String,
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
    val spoken = if (count > 0L) "$label, ${formatCount(count)}" else label
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .height(38.dp)
            .clip(shape)
            .background(animatedBg)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = spoken }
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
        if (count > 0L) {
            RollingMetricCount(
                count = count,
                color = animatedFg,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
