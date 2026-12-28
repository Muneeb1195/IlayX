package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.isChallengeError
import com.bennybar.luli_for_reddit.ui.isSessionExpiredError

/**
 * Reusable Bloom paginated X tweet feed with pull-to-refresh, skeleton placeholders,
 * infinite scroll, and actionable error recovery (Retry / Open X Web / Sign in).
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
    val nav = LocalNavigator.current

    LaunchedEffect(controller) { controller.start() }

    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = { controller.refresh() },
        modifier = modifier.fillMaxSize(),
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

            state.tweets.isEmpty() && state.hasLoaded -> {
                LazyColumn(
                    state = listState,
                    contentPadding = contentPadding,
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
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (header != null) item(key = "_header") { header() }
                    itemsIndexed(
                        items = state.tweets,
                        key = { _, t -> t.id },
                    ) { index, tweet ->
                        if (index >= state.tweets.size - 4 && state.canLoadMore) {
                            LaunchedEffect(state.cursorBottom) { controller.loadMore() }
                        }
                        TweetCard(tweet = tweet)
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
                    }
                }
            }
        }
    }
}
