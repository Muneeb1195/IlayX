package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.feature.foryou.showTuneSheet
import com.bennybar.luli_for_reddit.feature.media.LocalListScrolling
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.isChallengeError
import com.bennybar.luli_for_reddit.ui.isSessionExpiredError
import kotlinx.coroutines.launch

/**
 * Reusable Bloom paginated X tweet feed with pull-to-refresh, skeleton placeholders,
 * infinite scroll with retryable pagination errors, fling-aware media pausing,
 * and optional "New posts" pill.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TweetListView(
    controller: FeedController,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    emptyMessage: String = "No posts yet.",
    header: (@Composable () -> Unit)? = null,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val history by app.history.state.collectAsStateWithLifecycle()
    val forYouMeta by app.forYou.meta.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val readIds = remember(history) { history.mapTo(HashSet()) { it.id } }
    val visibleTweets = remember(state.tweets, overrides, settings.hideReadPosts, readIds) {
        state.tweets.filter { t ->
            overrides[t.id]?.deleted != true &&
                (!settings.hideReadPosts || t.id !in readIds)
        }
    }

    // Record on-device impressions as tweets enter the viewport so fatigue & media-type CTR learn live.
    LaunchedEffect(listState, visibleTweets, settings.trackHistory) {
        if (!settings.trackHistory || visibleTweets.isEmpty()) return@LaunchedEffect
        val headerOffset = if (header != null) 1 else 0
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.index } }.collect { indices ->
            for (rawIdx in indices) {
                val tweetIdx = rawIdx - headerOffset
                if (tweetIdx in visibleTweets.indices) {
                    app.forYou.learner.impression(visibleTweets[tweetIdx])
                }
            }
        }
    }

    // Mark tweets as read when scrolled past (original Ilay markReadOnScroll).
    LaunchedEffect(listState, settings.markReadOnScroll, visibleTweets) {
        if (!settings.markReadOnScroll || !settings.trackHistory) return@LaunchedEffect
        var prevFirst = listState.firstVisibleItemIndex
        snapshotFlow { listState.firstVisibleItemIndex }.collect { cur ->
            if (cur > prevFirst) {
                val offset = if (header != null) 1 else 0
                for (idx in (prevFirst - offset).coerceAtLeast(0) until (cur - offset).coerceAtMost(visibleTweets.size)) {
                    visibleTweets.getOrNull(idx)?.let { app.history.markViewed(it) }
                }
            }
            prevFirst = cur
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
    val pullState = rememberPullToRefreshState()

    LaunchedEffect(pullState) {
        snapshotFlow { pullState.distanceFraction > 0f }.collect { pulling ->
            com.bennybar.luli_for_reddit.ui.PullToRefreshActivity.pulling = pulling
        }
    }
    DisposableEffect(Unit) {
        onDispose { com.bennybar.luli_for_reddit.ui.PullToRefreshActivity.pulling = false }
    }

    CompositionLocalProvider(LocalListScrolling provides scrolling) {
        Box(modifier.fillMaxSize()) {
            PullToRefreshBox(
                isRefreshing = state.refreshing,
                onRefresh = { controller.refresh() },
                state = pullState,
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    state.loading && state.tweets.isEmpty() -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = contentPadding,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (header != null) item(key = "_header") { header() }
                            items(5) { PostSkeleton() }
                        }
                    }

                    state.error != null && state.tweets.isEmpty() -> {
                        val err = state.error
                        if (header != null) {
                            LazyColumn(
                                state = listState,
                                contentPadding = listPadding,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                item(key = "_header") { header() }
                                item(key = "_error") {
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
                            state = listState,
                            contentPadding = listPadding,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (header != null) item(key = "_header") { header() }
                            item(key = "_empty") {
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 48.dp, horizontal = 24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        emptyMessage,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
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
                                item(key = "_header") {
                                    Box(Modifier.padding(bottom = itemSpacing)) { header() }
                                }
                            }
                            itemsIndexed(
                                items = visibleTweets,
                                key = { _, t -> t.id },
                            ) { index, tweet ->
                                if (index >= visibleTweets.size - 4 && state.canLoadMore && state.loadMoreError == null) {
                                    LaunchedEffect(state.cursorBottom) { controller.loadMore() }
                                }
                                val prev = visibleTweets.getOrNull(index - 1)
                                val next = visibleTweets.getOrNull(index + 1)
                                val connectAbove = tweet.threadConnectsAbove && prev?.threadConnectsBelow == true
                                val connectBelow = tweet.threadConnectsBelow && next?.threadConnectsAbove == true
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
                                        onTuneForYou = { showTuneSheet(tweet) },
                                    )
                                }
                            }
                            if (state.loadingMore) {
                                item(key = "_loading_more") {
                                    Box(
                                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                                    }
                                }
                            } else if (state.loadMoreError != null && !state.cursorBottom.isNullOrBlank()) {
                                item(key = "_load_more_error") {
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
                visible = settings.newPostsPill && state.newPostsCount > 0 && listState.firstVisibleItemIndex > 0,
                enter = slideInVertically { -it } + fadeIn(),
                exit = slideOutVertically { -it } + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp),
            ) {
                Surface(
                    onClick = {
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
                        Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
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
