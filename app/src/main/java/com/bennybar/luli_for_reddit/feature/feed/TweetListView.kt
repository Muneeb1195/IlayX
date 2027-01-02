package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Size
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.feature.foryou.showTuneSheet
import com.bennybar.luli_for_reddit.feature.media.LocalListScrolling
import com.bennybar.luli_for_reddit.feature.media.autoplayNow
import com.bennybar.luli_for_reddit.feature.media.playableVideoUrl
import com.bennybar.luli_for_reddit.feature.media.prewarmVideoPrefix
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.settings.ReadDim
import com.bennybar.luli_for_reddit.settings.readDim
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.RefreshBox
import com.bennybar.luli_for_reddit.ui.isChallengeError
import com.bennybar.luli_for_reddit.ui.isSessionExpiredError
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Stable Compose LazyColumn contentType key so similar tweet layouts recycle compositions
 * cleanly at 120fps without tearing down media/poll/quote subtrees unnecessarily.
 */
internal fun tweetContentType(tweet: Tweet): String = when {
    tweet.article != null -> "tweet_article"
    tweet.media.any { it.type == MediaType.VIDEO || it.type == MediaType.GIF } -> "tweet_video"
    tweet.media.size > 1 -> "tweet_gallery"
    tweet.media.size == 1 -> "tweet_photo"
    tweet.poll != null -> "tweet_poll"
    tweet.quotedTweet != null -> "tweet_quote"
    tweet.linkPreview != null -> "tweet_link"
    else -> "tweet_text"
}

/** Pure pagination trigger predicate evaluated once per scroll-index change rather than per item composition. */
internal fun shouldTriggerLoadMore(
    lastVisibleTweetIndex: Int,
    totalTweets: Int,
    canLoadMore: Boolean,
    hasLoadMoreError: Boolean,
    prefetchThreshold: Int = 4,
): Boolean = canLoadMore &&
    !hasLoadMoreError &&
    totalTweets > 0 &&
    lastVisibleTweetIndex >= (totalTweets - prefetchThreshold).coerceAtLeast(0)

/**
 * Pure lookahead prefetch URL selector for upcoming off-screen tweets.
 * Respects Data Saver by skipping heavy media attachments while still keeping avatars warm.
 */
internal fun computePrefetchUrls(
    tweets: List<Tweet>,
    lastVisibleIndex: Int,
    lookahead: Int = 4,
    dataSaver: Boolean = false,
): List<String> {
    if (tweets.isEmpty() || lastVisibleIndex < 0 || lookahead <= 0) return emptyList()
    val start = (lastVisibleIndex + 1).coerceAtLeast(0)
    val endExclusive = (start + lookahead).coerceAtMost(tweets.size)
    if (start >= endExclusive) return emptyList()

    val urls = LinkedHashSet<String>()
    for (i in start until endExclusive) {
        val tweet = tweets[i]
        if (tweet.author.avatarUrl.isNotBlank()) {
            urls += AdaptiveImageQualitySelector.avatarUrl(tweet.author.avatarUrl, highRes = false, dataSaver = dataSaver)
        }
        if (!dataSaver) {
            val isMultiMedia = tweet.media.size > 1
            tweet.media.take(if (isMultiMedia) 4 else 1).forEach { m ->
                val raw = if (m.type == MediaType.PHOTO && !isMultiMedia) {
                    m.url.ifBlank { m.previewUrl }
                } else {
                    m.previewUrl.ifBlank { m.url }
                }
                if (raw.isNotBlank()) {
                    val usage = if (isMultiMedia) {
                        AdaptiveImageQualitySelector.Usage.THUMBNAIL
                    } else {
                        AdaptiveImageQualitySelector.Usage.FEED_CARD
                    }
                    urls += AdaptiveImageQualitySelector.selectImageUrl(raw, usage, dataSaver = false)
                }
            }
            tweet.quotedTweet?.media?.firstOrNull()?.let { qm ->
                val qRaw = qm.previewUrl.ifBlank { qm.url }
                if (qRaw.isNotBlank()) {
                    urls += AdaptiveImageQualitySelector.selectImageUrl(
                        qRaw,
                        AdaptiveImageQualitySelector.Usage.THUMBNAIL,
                        dataSaver = false,
                    )
                }
            }
            tweet.linkPreview?.imageUrl
                ?.takeIf { it.isNotBlank() }
                ?.let { urls += AdaptiveImageQualitySelector.selectImageUrl(it, AdaptiveImageQualitySelector.Usage.FEED_CARD, dataSaver = false) }
            tweet.article?.coverImageUrl
                ?.takeIf { it.isNotBlank() }
                ?.let { urls += AdaptiveImageQualitySelector.selectImageUrl(it, AdaptiveImageQualitySelector.Usage.FEED_CARD, dataSaver = false) }
        }
    }
    return urls.toList()
}

/**
 * Selects the playable video/GIF stream URL of the next upcoming off-screen tweet to pre-warm
 * into ExoPlayer's disk cache (never returns the poster thumbnail URL).
 */
internal fun nextPrewarmVideoUrl(
    tweets: List<Tweet>,
    lastVisibleIndex: Int,
    dataSaver: Boolean = false,
    lookahead: Int = 2,
): String? {
    if (dataSaver || tweets.isEmpty() || lastVisibleIndex < 0 || lookahead <= 0) return null
    val start = (lastVisibleIndex + 1).coerceAtLeast(0)
    val endInclusive = (lastVisibleIndex + lookahead).coerceAtMost(tweets.lastIndex)
    if (start > endInclusive) return null
    for (idx in start..endInclusive) {
        val media = tweets[idx].media.firstOrNull {
            it.type == MediaType.VIDEO || it.type == MediaType.GIF
        } ?: continue
        val playable = media.playableVideoUrl(dataSaver = false)
        if (!playable.isNullOrBlank()) return playable
    }
    return null
}

/** Pure helper ensuring posts marked read during the current scroll session never vanish mid-scroll. */
internal fun shouldHideReadTweet(
    tweetId: String,
    hideReadPosts: Boolean,
    readIds: Set<String>,
    sessionScrollMarkedIds: Set<String>,
): Boolean = hideReadPosts && tweetId in readIds && tweetId !in sessionScrollMarkedIds

/**
 * Reusable Bloom paginated X tweet feed with pull-to-refresh, shared-clock skeleton placeholders,
 * lookahead media prefetching, hoisted state (zero per-card global flow subscriptions),
 * infinite scroll with retryable pagination errors, fling-aware media pausing, and "New posts" pill.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TweetListView(
    controller: FeedController,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    emptyMessage: String = "No posts yet.",
    viewingHandle: String? = null,
    header: (@Composable () -> Unit)? = null,
    stickyHeaderContent: (@Composable () -> Unit)? = null,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val contentFilters by app.contentFilters.state.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val historyIds by app.history.ids.collectAsStateWithLifecycle()
    val forYouMeta by app.forYou.meta.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val view = rememberView()
    val scope = rememberCoroutineScope()
    val decodeWidth = feedDecodeWidth()

    val dimRead = settings.trackHistory && settings.readDim != ReadDim.OFF
    val readIds = if (settings.hideReadPosts || dimRead) historyIds else emptySet()
    val sessionScrollMarkedIds = remember(controller, state.tweets.firstOrNull()?.id) { HashSet<String>() }
    // Only depend on readIds for list filtering when hideReadPosts is actually enabled,
    // preventing full-list refilters on every scroll tick when markReadOnScroll runs.
    val filterReadIds = if (settings.hideReadPosts) readIds else emptySet()
    val visibleTweets = remember(state.tweets, overrides, contentFilters, viewingHandle, settings.hideReadPosts, filterReadIds, sessionScrollMarkedIds) {
        state.tweets.mapNotNull { raw ->
            if (overrides[raw.id]?.deleted == true) return@mapNotNull null
            if (contentFilters.hides(raw, viewingHandle = viewingHandle)) return@mapNotNull null
            if (shouldHideReadTweet(raw.id, settings.hideReadPosts, filterReadIds, sessionScrollMarkedIds)) return@mapNotNull null
            app.tweetOverrides.apply(raw)
        }
    }

    val headerOffset = (if (header != null) 1 else 0) + (if (stickyHeaderContent != null) 1 else 0)
    // Lookahead Coil image prefetching for upcoming tweets (4 cards ahead) with bounded decode size.
    val prefetchedUrls = remember(controller) { LinkedHashSet<String>() }
    LaunchedEffect(listState, visibleTweets, settings.dataSaver, decodeWidth, headerOffset) {
        if (visibleTweets.isEmpty()) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { rawLast ->
                val lastTweetIdx = rawLast - headerOffset
                if (lastTweetIdx < 0) return@collect
                val urls = computePrefetchUrls(
                    tweets = visibleTweets,
                    lastVisibleIndex = lastTweetIdx,
                    lookahead = 4,
                    dataSaver = settings.dataSaver,
                )
                for (url in urls) {
                    if (!prefetchedUrls.add(url)) continue
                    if (prefetchedUrls.size > 240) {
                        val first = prefetchedUrls.firstOrNull()
                        if (first != null) prefetchedUrls.remove(first)
                    }
                    loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(url)
                            .size(Size(decodeWidth, Dimension.Undefined))
                            .precision(Precision.INEXACT)
                            .build(),
                    )
                }
                // Gently pre-warm the next upcoming video's opening bytes (384 KB) when autoplay is allowed.
                if (!settings.dataSaver && autoplayNow(settings)) {
                    val nextVideoUrl = nextPrewarmVideoUrl(
                        tweets = visibleTweets,
                        lastVisibleIndex = lastTweetIdx,
                        dataSaver = settings.dataSaver,
                    )
                    if (nextVideoUrl != null) {
                        scope.launch { prewarmVideoPrefix(context, nextVideoUrl) }
                    }
                }
            }
    }

    // Record on-device impressions as tweets settle into the viewport so hot fling frames stay smooth.
    LaunchedEffect(listState, visibleTweets, settings.trackHistory, headerOffset) {
        if (!settings.trackHistory || visibleTweets.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }
            .distinctUntilChanged()
            .collectLatest { indices ->
                delay(140L)
                for (rawIdx in indices) {
                    val tweetIdx = rawIdx - headerOffset
                    if (tweetIdx in visibleTweets.indices) {
                        app.forYou.learner.impression(visibleTweets[tweetIdx])
                    }
                }
            }
    }

    // Mark tweets as read when scrolled past (original Ilay markReadOnScroll), throttled off fling ticks.
    LaunchedEffect(listState, settings.markReadOnScroll, settings.trackHistory, visibleTweets) {
        if (!settings.markReadOnScroll || !settings.trackHistory) return@LaunchedEffect
        var prevFirst = listState.firstVisibleItemIndex
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { cur ->
                if (cur > prevFirst) {
                    val from = prevFirst
                    prevFirst = cur
                    delay(90L)
                    for (idx in (from - headerOffset).coerceAtLeast(0) until (cur - headerOffset).coerceAtMost(visibleTweets.size)) {
                        visibleTweets.getOrNull(idx)?.let {
                            sessionScrollMarkedIds.add(it.id)
                            app.history.markViewed(it)
                        }
                    }
                } else {
                    prevFirst = cur
                }
            }
    }

    val itemSpacing = if (settings.postDisplay == PostDisplay.COMPACT) 6.dp else 10.dp
    val listPadding = when (settings.postDisplay) {
        PostDisplay.COMPACT -> PaddingValues(
            top = contentPadding.calculateTopPadding(),
            bottom = contentPadding.calculateBottomPadding(),
        )
        else -> contentPadding
    }

    LaunchedEffect(controller) { controller.start() }

    val scrolling = remember(listState) { { listState.isScrollInProgress } }
    val isScrolledDown by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 } }

    // Single scroll-position pagination observer (avoids spawning redundant LaunchedEffects inside itemsIndexed).
    LaunchedEffect(listState, visibleTweets.size, state.canLoadMore, state.cursorBottom, state.loadMoreError, headerOffset) {
        if (!state.canLoadMore || state.loadMoreError != null || visibleTweets.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { rawLast ->
                val lastTweetIdx = rawLast - headerOffset
                if (shouldTriggerLoadMore(
                        lastVisibleTweetIndex = lastTweetIdx,
                        totalTweets = visibleTweets.size,
                        canLoadMore = state.canLoadMore,
                        hasLoadMoreError = state.loadMoreError != null,
                    )
                ) {
                    controller.loadMore()
                }
            }
    }

    DisposableEffect(Unit) {
        onDispose { com.bennybar.luli_for_reddit.ui.PullToRefreshActivity.pulling = false }
    }

    CompositionLocalProvider(LocalListScrolling provides scrolling) {
        Box(modifier.fillMaxSize()) {
            RefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = { controller.refresh() },
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    (state.loading || !state.hasLoaded) && state.tweets.isEmpty() -> {
                        val shimmerProgress = rememberShimmerProgress()
                        LazyColumn(
                            contentPadding = contentPadding,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (header != null) item(key = "_header", contentType = "header") { header() }
                            if (stickyHeaderContent != null) {
                                stickyHeader(key = "_sticky_header", contentType = "sticky_header") {
                                    Surface(color = MaterialTheme.colorScheme.surface) { stickyHeaderContent() }
                                }
                            }
                            items(5, contentType = { "skeleton" }) { idx ->
                                PostSkeleton(
                                    progress = { shimmerProgress.value },
                                    showMedia = idx % 2 == 0,
                                )
                            }
                        }
                    }

                    state.error != null && state.tweets.isEmpty() -> {
                        val err = state.error
                        if (header != null) {
                            LazyColumn(
                                contentPadding = listPadding,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                item(key = "_header", contentType = "header") { header() }
                                if (stickyHeaderContent != null) {
                                    stickyHeader(key = "_sticky_header", contentType = "sticky_header") {
                                        Surface(color = MaterialTheme.colorScheme.surface) { stickyHeaderContent() }
                                    }
                                }
                                item(key = "_error", contentType = "error") {
                                    ErrorView(
                                        message = err,
                                        onRetry = { controller.refresh() },
                                        secondaryLabel = when {
                                            isChallengeError(err) -> "Open X Web"
                                            isSessionExpiredError(err) -> "Sign in again"
                                            else -> null
                                        },
                                        onSecondary = when {
                                            isChallengeError(err) -> ({ nav.openXWeb(XConstants.HOME_URL, "Verify on X") })
                                            isSessionExpiredError(err) -> ({ nav.push(Route.WebLogin(clearFirst = true)) })
                                            else -> null
                                        },
                                    )
                                }
                            }
                        } else {
                            ErrorView(
                                message = err,
                                onRetry = { controller.refresh() },
                                secondaryLabel = when {
                                    isChallengeError(err) -> "Open X Web"
                                    isSessionExpiredError(err) -> "Sign in again"
                                    else -> null
                                },
                                onSecondary = when {
                                    isChallengeError(err) -> ({ nav.openXWeb(XConstants.HOME_URL, "Verify on X") })
                                    isSessionExpiredError(err) -> ({ nav.push(Route.WebLogin(clearFirst = true)) })
                                    else -> null
                                },
                            )
                        }
                    }

                    state.tweets.isEmpty() && state.hasLoaded || (visibleTweets.isEmpty() && state.hasLoaded && state.error == null) -> {
                        LazyColumn(
                            contentPadding = listPadding,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (header != null) item(key = "_header", contentType = "header") { header() }
                            if (stickyHeaderContent != null) {
                                stickyHeader(key = "_sticky_header", contentType = "sticky_header") {
                                    Surface(color = MaterialTheme.colorScheme.surface) { stickyHeaderContent() }
                                }
                            }
                            item(key = "_empty", contentType = "empty") {
                                ExpressiveEmptyState(
                                    icon = Icons.Rounded.DynamicFeed,
                                    title = emptyMessage,
                                    subtitle = "Pull down or tap Refresh to check for new posts.",
                                    actionLabel = "Refresh",
                                    onAction = {
                                        Haptics.selection(view)
                                        controller.refresh()
                                    },
                                    actionTestTag = "feed_empty_refresh",
                                )
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = listPadding,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (header != null) {
                                item(key = "_header", contentType = "header") {
                                    Box(Modifier.padding(bottom = if (stickyHeaderContent != null) 0.dp else itemSpacing)) { header() }
                                }
                            }
                            if (stickyHeaderContent != null) {
                                stickyHeader(key = "_sticky_header", contentType = "sticky_header") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surface,
                                        modifier = Modifier.fillMaxWidth().padding(bottom = itemSpacing),
                                    ) {
                                        stickyHeaderContent()
                                    }
                                }
                            }
                            itemsIndexed(
                                items = visibleTweets,
                                key = { _, t -> t.id },
                                contentType = { _, t -> tweetContentType(t) },
                            ) { index, tweet ->
                                val prev = visibleTweets.getOrNull(index - 1)
                                val next = visibleTweets.getOrNull(index + 1)
                                val connectAbove = tweet.threadConnectsAbove && prev?.threadConnectsBelow == true
                                val connectBelow = tweet.threadConnectsBelow && next?.threadConnectsAbove == true
                                val isSeen = dimRead && tweet.id in readIds
                                val onTune = remember(tweet) { { showTuneSheet(tweet) } }
                                Box(
                                    Modifier
                                        .animateItem()
                                        .padding(bottom = if (connectBelow) 0.dp else itemSpacing),
                                ) {
                                    TweetCard(
                                        tweet = tweet,
                                        showThreadRailAbove = connectAbove,
                                        showThreadRailBelow = connectBelow,
                                        forYouReason = forYouMeta[tweet.id]?.reason,
                                        onTuneForYou = onTune,
                                        settingsOverride = settings,
                                        effectiveTweetOverride = tweet,
                                        isSeenOverride = isSeen,
                                    )
                                }
                            }
                            if (state.loadingMore) {
                                item(key = "_loading_more", contentType = "loading_more") {
                                    Box(
                                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Loading(Modifier.size(36.dp))
                                    }
                                }
                            } else if (state.loadMoreError != null && !state.cursorBottom.isNullOrBlank()) {
                                item(key = "_load_more_error", contentType = "load_more_error") {
                                    Column(
                                        Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        Text(
                                            "Couldn't load older posts",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        TextButton(
                                            onClick = { controller.loadMore() },
                                            modifier = Modifier.testTag("feed_load_more_retry"),
                                        ) {
                                            Text("Retry")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Bloom "New posts" pill when refresh brings newer tweets
            AnimatedVisibility(
                visible = settings.newPostsPill && state.newPostsCount > 0 && isScrolledDown,
                enter = slideInVertically(spring(dampingRatio = 0.78f, stiffness = 420f)) { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp),
            ) {
                Surface(
                    onClick = {
                        Haptics.selection(view)
                        controller.dismissNewPosts()
                        scope.launch { listState.animateScrollToItem(0) }
                    },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    shadowElevation = 6.dp,
                    modifier = Modifier.testTag("new_posts_pill"),
                ) {
                    Row(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.ArrowUpward, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (state.newPostsCount == 1) "1 new post" else "${state.newPostsCount} new posts",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
