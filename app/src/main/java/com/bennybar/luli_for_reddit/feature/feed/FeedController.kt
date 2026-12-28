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
    val loadMoreError: Throwable? = null,
    val cursorBottom: String? = null,
    val hasLoaded: Boolean = false,
    val newPostsCount: Int = 0,
) {
    val canLoadMore: Boolean get() = !loading && !loadingMore && !cursorBottom.isNullOrBlank()
}

/**
 * Paginated X timeline controller backing Home (For You / Following), Bookmarks, Lists,
 * Communities, and Profile timelines.
 */
class FeedController private constructor(
    private val app: AppContainer,
    private val forceFetcher: suspend (cursor: String?, forceRefresh: Boolean) -> TimelinePage,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {
    constructor(
        app: AppContainer,
        fetcher: suspend (cursor: String?) -> TimelinePage,
    ) : this(app, { cursor, _ -> fetcher(cursor) }, Unit)

    companion object {
        fun withForceRefresh(
            app: AppContainer,
            fetcher: suspend (cursor: String?, forceRefresh: Boolean) -> TimelinePage,
        ): FeedController = FeedController(app, fetcher, Unit)
    }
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
                val previousIds = if (refresh) _state.value.tweets.mapTo(HashSet()) { it.id } else emptySet()
                val page = forceFetcher(null, refresh)
                val filtered = applyFilters(page.tweets)
                val arrivedCount = if (refresh && previousIds.isNotEmpty()) {
                    filtered.count { it.id !in previousIds }
                } else {
                    0
                }
                _state.value = FeedUiState(
                    tweets = filtered,
                    loading = false,
                    refreshing = false,
                    loadingMore = false,
                    error = null,
                    loadMoreError = null,
                    cursorBottom = page.bottomCursor,
                    hasLoaded = true,
                    newPostsCount = arrivedCount,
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
            _state.value = _state.value.copy(loadingMore = true, loadMoreError = null)
            try {
                val page = forceFetcher(cursor, false)
                val existingIds = _state.value.tweets.mapTo(HashSet()) { it.id }
                val added = applyFilters(page.tweets).filter { it.id !in existingIds }
                _state.value = _state.value.copy(
                    tweets = _state.value.tweets + added,
                    loadingMore = false,
                    loadMoreError = null,
                    cursorBottom = if (added.isEmpty()) null else page.bottomCursor,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                _state.value = _state.value.copy(loadingMore = false, loadMoreError = e)
            }
        }
    }

    fun dismissNewPosts() {
        if (_state.value.newPostsCount != 0) {
            _state.value = _state.value.copy(newPostsCount = 0)
        }
    }

    fun removeTweet(tweetId: String): Pair<Tweet, Int>? {
        val current = _state.value.tweets
        val idx = current.indexOfFirst { it.id == tweetId }
        if (idx < 0) return null
        val removed = current[idx]
        _state.value = _state.value.copy(tweets = current.toMutableList().apply { removeAt(idx) })
        return removed to idx
    }

    fun restoreTweet(tweet: Tweet, index: Int) {
        val current = _state.value.tweets
        if (current.any { it.id == tweet.id }) return
        val mutable = current.toMutableList()
        mutable.add(index.coerceIn(0, mutable.size), tweet)
        _state.value = _state.value.copy(tweets = mutable)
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

    fun forYou(): FeedController = controllerForce("for_you") { cursor, force ->
        app.repository.homeTimeline(forYou = true, cursor = cursor, forceRefresh = force)
    }
    fun following(): FeedController = controllerForce("following") { cursor, force ->
        app.repository.homeTimeline(forYou = false, cursor = cursor, forceRefresh = force)
    }
    fun ilayMix(): FeedController = controllerForce("ilay_mix") { _, force ->
        app.forYou.loadIlayMix(forceRefresh = force)
    }
    fun bookmarks(): FeedController = controllerForce("bookmarks") { cursor, force ->
        app.repository.bookmarks(cursor = cursor, forceRefresh = force)
    }

    fun listFeed(listId: String): FeedController =
        controller("list:$listId") { cursor -> app.repository.listTimeline(listId, cursor = cursor) }

    fun communityFeed(communityId: String): FeedController =
        controller("community:$communityId") { cursor -> app.repository.communityTimeline(communityId, cursor = cursor) }

    fun controller(key: String, fetcher: suspend (String?) -> TimelinePage): FeedController =
        controllers.getOrPut(key) { FeedController(app, fetcher) }

    fun controllerForce(key: String, fetcher: suspend (String?, Boolean) -> TimelinePage): FeedController =
        controllers.getOrPut(key) { FeedController.withForceRefresh(app, fetcher) }

    override fun onUserChanged(username: String) {
        controllers.values.forEach { it.clear() }
        controllers.clear()
    }
}
