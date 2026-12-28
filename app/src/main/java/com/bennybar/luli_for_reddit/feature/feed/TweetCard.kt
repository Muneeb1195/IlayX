package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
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
import com.bennybar.luli_for_reddit.feature.media.InlineVideo
import com.bennybar.luli_for_reddit.feature.media.NsfwBlur
import com.bennybar.luli_for_reddit.feature.media.Unmetered
import com.bennybar.luli_for_reddit.feature.media.blursSensitive
import com.bennybar.luli_for_reddit.feature.media.canShareAsMedia
import com.bennybar.luli_for_reddit.feature.media.downloadTweetMedia
import com.bennybar.luli_for_reddit.feature.media.mediaSource
import com.bennybar.luli_for_reddit.feature.media.playableVideoUrl
import com.bennybar.luli_for_reddit.feature.media.playsInline
import com.bennybar.luli_for_reddit.feature.media.shareAsMedia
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
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.autoplayAllowed
import com.bennybar.luli_for_reddit.settings.autoplayMode
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import com.bennybar.luli_for_reddit.ui.theme.ScaledText
import com.bennybar.luli_for_reddit.ui.theme.TextKind
import com.bennybar.luli_for_reddit.ui.theme.corner
import kotlinx.coroutines.launch

/**
 * Primary Bloom Material 3 Expressive Tweet Card used across Home, Explore, Profiles, Lists,
 * Communities, Bookmarks, Search, and Thread views.
 */
@Composable
fun TweetCard(
    tweet: Tweet,
    modifier: Modifier = Modifier,
    isFocal: Boolean = false,
    showThreadRailBelow: Boolean = false,
    showThreadRailAbove: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val effective = remember(tweet, overrides) { app.tweetOverrides.apply(tweet) }
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val scope = rememberCoroutineScope()

    var translatedText by remember(effective.id) { mutableStateOf<String?>(null) }
    var translating by remember(effective.id) { mutableStateOf(false) }

    val openThread = onClick ?: { nav.openTweet(effective) }
    val cardShape = RoundedCornerShape(corner(if (isFocal) 28.dp else 24.dp))

    val cardContent: @Composable () -> Unit = {
        Surface(
            modifier = modifier
                .fillMaxWidth()
                .testTag("tweet_card_${effective.id}")
                .clip(cardShape)
                .clickable(onClick = openThread),
            shape = cardShape,
            color = if (isFocal) cs.surfaceContainer else cs.surfaceContainerLow,
            tonalElevation = if (isFocal) 2.dp else 0.dp,
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                // Social context header (Reposted by / Pinned / Replying to)
                if (effective.isPinned) {
                    SocialContextRow(Icons.Rounded.PushPin, "Pinned")
                } else if (!effective.repostedBy.isNullOrBlank()) {
                    SocialContextRow(Icons.Rounded.Repeat, "${effective.repostedBy} reposted")
                }

                // Author header row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    XAvatar(
                        user = effective.author,
                        size = if (isFocal) 46.dp else 40.dp,
                        onClick = { nav.openUser(effective.author.handle) },
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(
                        Modifier
                            .weight(1f)
                            .clickable { nav.openUser(effective.author.handle) },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                effective.author.displayName.ifBlank { effective.author.handle },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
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
                    IconButton(
                        onClick = {
                            showTweetActionsSheet(
                                tweet = effective,
                                onTranslate = {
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
                                },
                            )
                        },
                        modifier = Modifier.testTag("tweet_more_${effective.id}"),
                    ) {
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
                            .padding(top = 4.dp)
                            .clickable { nav.openUser(replyHandle) },
                    )
                }

                // Body text
                if (effective.text.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    ScaledText(TextKind.POST_TEXT) {
                        TweetRichText(
                            text = translatedText ?: effective.text,
                            style = if (isFocal) MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp)
                            else MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                            onMentionClick = { nav.openUser(it) },
                            onHashtagClick = { nav.openSearch(it) },
                            onUrlClick = { nav.openLink(it) },
                            onBodyClick = if (isFocal) null else openThread,
                        )
                    }
                }

                // Translation indicator / toggle
                if (translating) {
                    Row(
                        Modifier.padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text("Translating…", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                } else if (translatedText != null) {
                    Text(
                        "Translated · Show original",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .clickable { translatedText = null },
                    )
                }

                // Media attachments (1-4 photos, GIF, or video)
                if (effective.media.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    NsfwBlur(
                        blur = blursSensitive(effective, settings),
                        shape = RoundedCornerShape(corner(16.dp)),
                        revealKey = effective.id,
                    ) {
                        TweetMediaSection(
                            tweet = effective,
                            settings = settings,
                            onOpenMedia = { idx -> nav.openTweetMedia(effective, idx) },
                        )
                    }
                }

                // Poll widget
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

                // X Article card
                effective.article?.let { article ->
                    Spacer(Modifier.height(10.dp))
                    TweetArticleCard(article) { nav.openArticle(effective.id, article) }
                }

                // Link Preview card (if no media/article/quote)
                if (effective.media.isEmpty() && effective.article == null && effective.quotedTweet == null) {
                    effective.linkPreview?.let { preview ->
                        Spacer(Modifier.height(10.dp))
                        TweetLinkPreviewCard(preview) { nav.openLink(preview.url) }
                    }
                }

                // Quoted tweet card
                effective.quotedTweet?.let { quoted ->
                    Spacer(Modifier.height(10.dp))
                    QuotedTweetCard(quoted) {
                        if (quoted.id.isNotBlank()) nav.openTweetId(quoted.id, quoted.author?.handle.orEmpty())
                    }
                }

                // Community Note banner
                effective.communityNote?.let { note ->
                    Spacer(Modifier.height(10.dp))
                    CommunityNoteCard(note) { nav.openLink(it) }
                }

                // Focal timestamp + detailed metrics strip
                if (isFocal) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        buildString {
                            append(relativeTime(effective.createdAtMs / 1000.0))
                            if (!effective.sourceLabel.isNullOrBlank()) append(" · ${effective.sourceLabel}")
                            if (effective.metrics.views > 0) append(" · ${formatCount(effective.metrics.views.toInt())} views")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    HorizontalDivider(Modifier.padding(top = 10.dp), color = cs.outlineVariant.copy(alpha = 0.5f))
                } else {
                    Spacer(Modifier.height(6.dp))
                }

                // Action bar (Reply, Repost/Quote, Like, Bookmark, Views, Share)
                TweetActionBar(
                    tweet = effective,
                    showViews = settings.showViewCounts && !isFocal && effective.metrics.views > 0,
                    onReply = {
                        nav.openComposer(
                            replyToTweetId = effective.id,
                            replyToHandle = effective.author.handle,
                        )
                    },
                    onRepost = { showRepostOrQuoteSheet(effective) },
                    onLike = { toggleLike(effective, scope, nav) },
                    onBookmark = { toggleBookmark(effective, scope, nav) },
                    onShare = { nav.share(effective.permalink, subject = "@${effective.author.handle}") },
                )
            }
        }
    }

    if (isFocal || !settings.swipeActionsEnabled) {
        cardContent()
    } else {
        // Optional Bloom swipe gestures: swipe right = Like, swipe left = Bookmark
        SwipeActions(
            start = SwipeSpec(
                icon = if (effective.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                color = actions.like,
                onTrigger = { toggleLike(effective, scope, nav) },
            ),
            end = SwipeSpec(
                icon = if (effective.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                color = actions.bookmark,
                onTrigger = { toggleBookmark(effective, scope, nav) },
            ),
            corner = corner(24.dp),
        ) {
            cardContent()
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
    onClick: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val url = user.avatarUrl?.let { AdaptiveImageQualitySelector.avatarUrl(it) }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(cs.surfaceContainerHighest)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (!url.isNullOrBlank()) {
            AsyncImage(
                model = url,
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
    onOpenMedia: (Int) -> Unit,
) {
    val media = tweet.media
    val radius = RoundedCornerShape(corner(16.dp))
    if (media.size == 1) {
        val m = media.first()
        val key = "${tweet.id}:${m.id}"
        if (playsInline(m)) {
            val videoUrl = m.playableVideoUrl()!!
            val aspect = m.aspectRatio.coerceIn(0.65f, 1.95f)
            val heightDp = (260f / aspect).coerceIn(180f, 340f).dp
            if (autoplayAllowed(autoplayMode(settings.autoplayMedia, settings.autoplayWifiOnly), Unmetered.now)) {
                InlineVideo(
                    url = videoUrl,
                    height = heightDp,
                    onTap = { onOpenMedia(0) },
                    modifier = Modifier.fillMaxWidth().mediaSource(key, radius, aspect).clip(radius),
                    poster = m.previewUrl ?: m.url,
                    silent = m.type == MediaType.GIF,
                )
            } else {
                VideoStillBox(
                    poster = m.previewUrl ?: m.url,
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
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(aspect)
                    .mediaSource(key, radius, aspect)
                    .clip(radius)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onOpenMedia(0) },
            ) {
                AsyncImage(
                    model = AdaptiveImageQualitySelector.imageUrlFor(m.url, fullScreen = false),
                    contentDescription = m.altText ?: "Post photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (!m.altText.isNullOrBlank()) {
                    AltBadge(Modifier.align(Alignment.BottomStart).padding(8.dp))
                }
            }
        }
    } else {
        // 2, 3, or 4 media grid
        Column(
            Modifier
                .fillMaxWidth()
                .height(220.dp)
                .mediaSource(tweet.id, radius)
                .clip(radius),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            when (media.size) {
                2 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    GridMediaTile(media[0], Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(0) }
                    GridMediaTile(media[1], Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(1) }
                }
                3 -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    GridMediaTile(media[0], Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(0) }
                    Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        GridMediaTile(media[1], Modifier.weight(1f).fillMaxWidth()) { onOpenMedia(1) }
                        GridMediaTile(media[2], Modifier.weight(1f).fillMaxWidth()) { onOpenMedia(2) }
                    }
                }
                else -> {
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        GridMediaTile(media[0], Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(0) }
                        GridMediaTile(media[1], Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(1) }
                    }
                    Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        GridMediaTile(media[2], Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(2) }
                        GridMediaTile(media[3], Modifier.weight(1f).fillMaxHeight()) { onOpenMedia(3) }
                    }
                }
            }
        }
    }
}

@Composable
private fun GridMediaTile(m: MediaAttachment, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable(onClick = onClick),
    ) {
        AsyncImage(
            model = AdaptiveImageQualitySelector.imageUrlFor(m.previewUrl ?: m.url, fullScreen = false),
            contentDescription = m.altText ?: "Post attachment",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (m.type == MediaType.VIDEO || m.type == MediaType.GIF) {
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
        if (!poster.isNullOrBlank()) {
            AsyncImage(
                model = poster,
                contentDescription = if (isGif) "Animated GIF" else "Video",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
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
                AsyncImage(
                    model = article.coverImageUrl,
                    contentDescription = article.title,
                    contentScale = ContentScale.Crop,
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
                AsyncImage(
                    model = preview.imageUrl,
                    contentDescription = preview.title,
                    contentScale = ContentScale.Crop,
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
                Text(quoted.text, style = MaterialTheme.typography.bodySmall, maxLines = 5, overflow = TextOverflow.Ellipsis)
            }
            quoted.media.firstOrNull()?.let { m ->
                Spacer(Modifier.height(8.dp))
                AsyncImage(
                    model = AdaptiveImageQualitySelector.imageUrlFor(m.previewUrl ?: m.url, fullScreen = false),
                    contentDescription = m.altText ?: "Quoted media",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().height(130.dp).clip(RoundedCornerShape(12.dp)),
                )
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
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionMetricButton(
            icon = Icons.Outlined.ChatBubbleOutline,
            contentDescription = "Reply",
            count = tweet.metrics.replies,
            tint = cs.onSurfaceVariant,
            tag = "tweet_reply_${tweet.id}",
            onClick = onReply,
        )
        ActionMetricButton(
            icon = Icons.Rounded.Repeat,
            contentDescription = "Repost or quote",
            count = tweet.metrics.reposts,
            tint = if (tweet.viewerState.reposted) actions.repost else cs.onSurfaceVariant,
            tag = "tweet_repost_${tweet.id}",
            onClick = onRepost,
        )
        ActionMetricButton(
            icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (tweet.viewerState.liked) "Unlike" else "Like",
            count = tweet.metrics.likes,
            tint = if (tweet.viewerState.liked) actions.like else cs.onSurfaceVariant,
            tag = "tweet_like_${tweet.id}",
            onClick = onLike,
        )
        ActionMetricButton(
            icon = if (tweet.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = if (tweet.viewerState.bookmarked) "Remove bookmark" else "Bookmark",
            count = 0,
            tint = if (tweet.viewerState.bookmarked) actions.bookmark else cs.onSurfaceVariant,
            tag = "tweet_bookmark_${tweet.id}",
            onClick = onBookmark,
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
        IconButton(onClick = onShare, modifier = Modifier.testTag("tweet_share_${tweet.id}")) {
            Icon(Icons.Rounded.Share, "Share post", Modifier.size(18.dp), tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun ActionMetricButton(
    icon: ImageVector,
    contentDescription: String,
    count: Long,
    tint: Color,
    tag: String,
    onClick: () -> Unit,
) {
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
        Icon(icon, contentDescription, Modifier.size(19.dp), tint = tint)
        if (count > 0) {
            Text(
                formatCount(count.toInt()),
                style = MaterialTheme.typography.labelSmall,
                color = tint,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

private fun toggleLike(tweet: Tweet, scope: kotlinx.coroutines.CoroutineScope, nav: com.bennybar.luli_for_reddit.nav.AppNavigator) {
    val target = !tweet.viewerState.liked
    app.tweetOverrides.setLiked(tweet, target)
    scope.launch {
        runCatching { app.repository.setLike(tweet.id, target) }
            .onFailure {
                app.tweetOverrides.setLiked(tweet, !target)
                nav.showActionError(if (target) "like post" else "unlike post", it)
            }
    }
}

private fun toggleBookmark(tweet: Tweet, scope: kotlinx.coroutines.CoroutineScope, nav: com.bennybar.luli_for_reddit.nav.AppNavigator) {
    val target = !tweet.viewerState.bookmarked
    app.tweetOverrides.setBookmarked(tweet, target)
    scope.launch {
        runCatching { app.repository.setBookmark(tweet.id, target) }
            .onSuccess { nav.showSnackbar(if (target) "Bookmarked" else "Removed from Bookmarks") }
            .onFailure {
                app.tweetOverrides.setBookmarked(tweet, !target)
                nav.showActionError("bookmark post", it)
            }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun showRepostOrQuoteSheet(tweet: Tweet) {
    val nav = app.navigatorOrNull ?: return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            ModalBottomSheet(onDismissRequest = { done(null) }) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
                    val already = tweet.viewerState.reposted
                    ListItem(
                        headlineContent = { Text(if (already) "Undo repost" else "Repost") },
                        leadingContent = { Icon(Icons.Rounded.Repeat, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            val target = !already
                            app.tweetOverrides.setReposted(tweet, target)
                            app.scope.launch {
                                runCatching { app.repository.setRepost(tweet.id, target) }
                                    .onFailure {
                                        app.tweetOverrides.setReposted(tweet, !target)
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
private fun showTweetActionsSheet(tweet: Tweet, onTranslate: () -> Unit) {
    val nav = app.navigatorOrNull ?: return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            ModalBottomSheet(onDismissRequest = { done(null) }) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp)) {
                    ListItem(
                        headlineContent = { Text("Translate post") },
                        leadingContent = { Icon(Icons.Rounded.Translate, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            onTranslate()
                        },
                    )
                    ListItem(
                        headlineContent = { Text("Summarize thread with AI") },
                        leadingContent = { Icon(Icons.Rounded.AutoAwesome, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            com.bennybar.luli_for_reddit.feature.post.showSummarySheet(tweet)
                        },
                    )
                    ListItem(
                        headlineContent = { Text("Save for offline reading") },
                        leadingContent = { Icon(Icons.Rounded.OfflinePin, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            app.scope.launch {
                                app.offline.saveTweet(tweet)
                                nav.showSnackbar("Saved for offline reading")
                            }
                        },
                    )
                    if (tweet.media.isNotEmpty()) {
                        ListItem(
                            headlineContent = { Text("Download media") },
                            leadingContent = { Icon(Icons.Rounded.Download, null) },
                            modifier = Modifier.clickable {
                                done(null)
                                app.scope.launch { downloadTweetMedia(tweet) }
                            },
                        )
                        if (canShareAsMedia(tweet)) {
                            ListItem(
                                headlineContent = { Text("Share as media") },
                                leadingContent = { Icon(Icons.Rounded.Share, null) },
                                modifier = Modifier.clickable {
                                    done(null)
                                    shareAsMedia(tweet)
                                },
                            )
                        }
                    }
                    ListItem(
                        headlineContent = { Text("Copy link") },
                        leadingContent = { Icon(Icons.Rounded.ContentCopy, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            nav.copyToClipboard(tweet.permalink, "Post link copied")
                        },
                    )
                    ListItem(
                        headlineContent = { Text("Open on x.com") },
                        leadingContent = { Icon(Icons.Rounded.OpenInBrowser, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            nav.openXWeb(tweet.permalink, "@${tweet.author.handle}")
                        },
                    )
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    ListItem(
                        headlineContent = { Text("Mute @${tweet.author.handle}") },
                        leadingContent = { Icon(Icons.Rounded.VolumeOff, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            app.contentFilters.muteAccount(tweet.author.handle)
                            app.scope.launch { runCatching { app.repository.muteUser(tweet.author.id, true) } }
                            nav.showSnackbar("Muted @${tweet.author.handle}")
                        },
                    )
                    ListItem(
                        headlineContent = { Text("Block @${tweet.author.handle}") },
                        leadingContent = { Icon(Icons.Rounded.Block, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            app.contentFilters.muteAccount(tweet.author.handle)
                            app.scope.launch { runCatching { app.repository.blockUser(tweet.author.id, true) } }
                            nav.showSnackbar("Blocked @${tweet.author.handle}")
                        },
                    )
                }
            }
        }
    }
}
