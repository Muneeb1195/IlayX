package com.bennybar.luli_for_reddit.feature.feed

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class FeedUiState(
    val tweets: List<Tweet> = emptyList(),
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: Throwable? = null,
    val cursorBottom: String? = null,
    val hasLoaded: Boolean = false,
) {
    val canLoadMore: Boolean get() = !loading && !loadingMore && !cursorBottom.isNullOrBlank()
}

/**
 * Paginated X timeline controller backing Home (For You / Following), Bookmarks, Lists,
 * Communities, and Profile timelines.
 */
class FeedController(
    private val app: AppContainer,
    private val fetcher: suspend (cursor: String?) -> TimelinePage,
) {
    private val _state = MutableStateFlow(FeedUiState())
    val state: StateFlow<FeedUiState> = _state

    private var activeJob: Job? = null

    fun start() {
        if (_state.value.hasLoaded || _state.value.loading) return
        load(refresh = false)
    }

    fun refresh() = load(refresh = true)

    private fun load(refresh: Boolean) {
        activeJob?.cancel()
        activeJob = app.scope.launch {
            _state.value = _state.value.copy(
                loading = !refresh && _state.value.tweets.isEmpty(),
                refreshing = refresh,
                error = null,
            )
            try {
                val page = fetcher(null)
                val filtered = applyFilters(page.tweets)
                _state.value = FeedUiState(
                    tweets = filtered,
                    loading = false,
                    refreshing = false,
                    loadingMore = false,
                    error = null,
                    cursorBottom = page.bottomCursor,
                    hasLoaded = true,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(
                    loading = false,
                    refreshing = false,
                    error = e,
                    hasLoaded = true,
                )
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val cursor = current.cursorBottom
        if (current.loading || current.loadingMore || cursor.isNullOrBlank()) return
        app.scope.launch {
            _state.value = _state.value.copy(loadingMore = true)
            try {
                val page = fetcher(cursor)
                val existingIds = _state.value.tweets.mapTo(HashSet()) { it.id }
                val added = applyFilters(page.tweets).filter { it.id !in existingIds }
                _state.value = _state.value.copy(
                    tweets = _state.value.tweets + added,
                    loadingMore = false,
                    cursorBottom = if (added.isEmpty()) null else page.bottomCursor,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                _state.value = _state.value.copy(loadingMore = false)
            }
        }
    }

    fun prependTweet(tweet: Tweet) {
        val cur = _state.value.tweets
        if (cur.any { it.id == tweet.id }) return
        _state.value = _state.value.copy(tweets = listOf(tweet) + cur)
    }

    fun clear() {
        activeJob?.cancel()
        _state.value = FeedUiState()
    }

    private fun applyFilters(tweets: List<Tweet>): List<Tweet> {
        val filters = app.contentFilters.state.value
        val settings = app.settings.value
        return tweets.filter { t ->
            if (!settings.hidePromoted && t.isPromoted) return@filter true
            if (settings.hidePromoted && t.isPromoted) return@filter false
            !filters.hides(t)
        }
    }
}

/** Owns persistent timeline controllers so switching tabs preserves scroll & loaded posts. */
class FeedModule(private val app: AppContainer) : UserScoped {
    val openTab = MutableStateFlow(0)

    private val controllers = HashMap<String, FeedController>()

    fun forYou(): FeedController = controller("for_you") { cursor -> app.repository.homeTimeline(forYou = true, cursor = cursor) }
    fun following(): FeedController = controller("following") { cursor -> app.repository.homeTimeline(forYou = false, cursor = cursor) }
    fun bookmarks(): FeedController = controller("bookmarks") { cursor -> app.repository.bookmarks(cursor = cursor) }

    fun listFeed(listId: String): FeedController =
        controller("list:$listId") { cursor -> app.repository.listTimeline(listId, cursor = cursor) }

    fun communityFeed(communityId: String): FeedController =
        controller("community:$communityId") { cursor -> app.repository.communityTimeline(communityId, cursor = cursor) }

    fun controller(key: String, fetcher: suspend (String?) -> TimelinePage): FeedController =
        controllers.getOrPut(key) { FeedController(app, fetcher) }

    override fun onUserChanged(username: String) {
        controllers.values.forEach { it.clear() }
        controllers.clear()
    }
}
