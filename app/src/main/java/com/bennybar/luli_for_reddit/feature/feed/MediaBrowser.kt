package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.media.ReliableThumbnail
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.settings.BrowseMediaKind
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors

internal fun resolveMediaIndexForKind(tweet: Tweet, kind: BrowseMediaKind): Int {
    if (tweet.media.isEmpty()) return 0
    return when (kind) {
        BrowseMediaKind.ALL -> 0
        BrowseMediaKind.IMAGES -> tweet.media.indexOfFirst { it.type == MediaType.PHOTO }.coerceAtLeast(0)
        BrowseMediaKind.VIDEOS -> tweet.media.indexOfFirst {
            it.type == MediaType.VIDEO || it.type == MediaType.GIF
        }.coerceAtLeast(0)
    }
}

/**
 * Full-screen swipeable Media Browser (ported from Ilay for Reddit's `MediaBrowser.kt`,
 * adapted to X media tweets with All / Images / Videos & GIFs filtering).
 */
@Composable
fun MediaBrowserScreen(feedKey: String = "home") {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val contentFilters by app.contentFilters.state.collectAsStateWithLifecycle()
    val kind = settings.browseMediaKind

    var items by remember(feedKey) { mutableStateOf<List<Tweet>>(emptyList()) }
    var loading by remember(feedKey) { mutableStateOf(true) }
    var error by remember(feedKey) { mutableStateOf<String?>(null) }
    var reloadTick by remember(feedKey) { mutableIntStateOf(0) }

    LaunchedEffect(feedKey, reloadTick) {
        loading = true
        error = null
        val normalizedKey = when (feedKey) {
            "home", "home_mix" -> "ilay_mix"
            else -> feedKey
        }
        val cached = if (reloadTick == 0) {
            app.feed.existingTweets(normalizedKey).filter { it.media.isNotEmpty() }
                .ifEmpty { app.feed.existingTweets("ilay_mix").filter { it.media.isNotEmpty() } }
                .ifEmpty { app.feed.existingTweets("for_you").filter { it.media.isNotEmpty() } }
        } else emptyList()
        if (cached.isNotEmpty()) {
            items = cached
            loading = false
        } else {
            runCatchingCancellable { app.repository.homeTimeline(forYou = true, cursor = null).tweets.filter { it.media.isNotEmpty() } }
                .onSuccess { items = it }
                .onFailure { error = it.message ?: "Couldn't load media" }
            loading = false
        }
    }

    val filtered = remember(items, kind, overrides, contentFilters) {
        items
            .filter { overrides[it.id]?.deleted != true }
            .filterNot { contentFilters.hides(it) }
            .filter { t ->
                when (kind) {
                    BrowseMediaKind.ALL -> t.media.isNotEmpty()
                    BrowseMediaKind.IMAGES -> t.media.any { it.type == MediaType.PHOTO }
                    BrowseMediaKind.VIDEOS -> t.media.any { it.type == MediaType.VIDEO || it.type == MediaType.GIF }
                }
            }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        when {
            loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
            error != null -> Column(
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(error!!, color = Color.White, textAlign = TextAlign.Center)
                Button(
                    onClick = { reloadTick++ },
                    modifier = Modifier.testTag("media_browser_retry"),
                ) {
                    Text("Retry")
                }
            }
            filtered.isEmpty() -> Text("No matching media posts found.", color = Color.White.copy(alpha = 0.78f), modifier = Modifier.align(Alignment.Center))
            else -> {
                val pager = rememberPagerState(pageCount = { filtered.size })
                VerticalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    val raw = filtered[page]
                    val ov = overrides[raw.id]
                    val tweet = remember(raw, ov) { app.tweetOverrides.applySingle(raw, ov) }
                    val mediaIndex = remember(tweet.media, kind) { resolveMediaIndexForKind(tweet, kind) }
                    val media = tweet.media.getOrElse(mediaIndex) { tweet.media.first() }
                    val isVideo = media.type == MediaType.VIDEO || media.type == MediaType.GIF
                    Box(
                        Modifier
                            .fillMaxSize()
                            .clickable { nav.openTweetMedia(tweet, mediaIndex) },
                    ) {
                        ReliableThumbnail(
                            primaryUrl = media.previewUrl.ifBlank { media.url },
                            fallbackUrl = media.url.takeIf { it.isNotBlank() && it != media.previewUrl },
                            videoFallbackUrl = if (isVideo) media.videoUrl.takeIf { it.isNotBlank() } else null,
                            usage = AdaptiveImageQualitySelector.Usage.FULLSCREEN,
                            dataSaver = settings.dataSaver,
                            contentDescription = media.altText.ifBlank { "Media post" },
                            contentScale = ContentScale.Fit,
                            isVideo = isVideo,
                            baseColor = Color(0xFF141416),
                            modifier = Modifier.fillMaxSize(),
                        )
                        if (isVideo) {
                            Box(
                                Modifier
                                    .align(Alignment.Center)
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.58f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(38.dp))
                            }
                        }

                        // Bottom gradient metadata & quick actions
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                                .navigationBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .clickable { nav.openTweet(tweet) },
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        XAvatar(tweet.author, size = 32.dp) { nav.openUser(tweet.author.handle) }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "@${tweet.author.handle}",
                                            color = Color.White,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    if (tweet.text.isNotBlank()) {
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            tweet.text,
                                            color = Color.White.copy(alpha = 0.92f),
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                val actions = LocalActionColors.current
                                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MediaOverlayAction(
                                        icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                                        contentDescription = if (tweet.viewerState.liked) "Unlike post" else "Like post",
                                        label = if (tweet.metrics.likes > 0) formatCount(tweet.metrics.likes.toInt()) else null,
                                        tint = if (tweet.viewerState.liked) actions.like else Color.White,
                                    ) {
                                        app.actions.toggleLike(tweet, nav)
                                    }
                                    MediaOverlayAction(
                                        icon = Icons.Outlined.ChatBubbleOutline,
                                        contentDescription = "Open replies",
                                        label = if (tweet.metrics.replies > 0) formatCount(tweet.metrics.replies.toInt()) else null,
                                    ) { nav.openTweet(tweet) }
                                    MediaOverlayAction(
                                        icon = if (tweet.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                                        contentDescription = if (tweet.viewerState.bookmarked) "Remove bookmark" else "Bookmark post",
                                        tint = if (tweet.viewerState.bookmarked) actions.bookmark else Color.White,
                                    ) {
                                        app.actions.toggleBookmark(tweet, nav)
                                    }
                                    MediaOverlayAction(
                                        icon = Icons.Rounded.Share,
                                        contentDescription = "Share post",
                                    ) {
                                        nav.share(tweet.permalink, "@${tweet.author.handle}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Top overlay bar with back button & horizontally scrollable media kind chips
        Row(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent)))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(
                onClick = { nav.pop() },
                modifier = Modifier.testTag("media_browser_back"),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BrowseMediaKind.entries.forEach { k ->
                    FilterChip(
                        selected = kind == k,
                        onClick = { app.settings.setBrowseMediaKind(k) },
                        label = { Text(k.label, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = Color.White,
                            selectedLabelColor = Color.Black,
                            containerColor = Color.Black.copy(alpha = 0.45f),
                            labelColor = Color.White,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaOverlayAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    label: String? = null,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .size(width = 48.dp, height = if (label.isNullOrBlank()) 48.dp else 60.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(42.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(22.dp))
        }
        if (!label.isNullOrBlank()) {
            Text(label, color = Color.White, style = MaterialTheme.typography.labelSmall)
        }
    }
}
