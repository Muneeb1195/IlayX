package com.bennybar.luli_for_reddit.feature.feed

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.model.SearchTab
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
    private val cacheProvider: (suspend () -> TimelinePage?)? = null,
    private val progressiveFetcher: (suspend (forceRefresh: Boolean, onPartial: (TimelinePage) -> Unit) -> TimelinePage)? = null,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {
    constructor(
        app: AppContainer,
        fetcher: suspend (cursor: String?) -> TimelinePage,
    ) : this(app, { cursor, _ -> fetcher(cursor) }, null, null, Unit)

    companion object {
        fun withForceRefresh(
            app: AppContainer,
            cacheProvider: (suspend () -> TimelinePage?)? = null,
            progressiveFetcher: (suspend (forceRefresh: Boolean, onPartial: (TimelinePage) -> Unit) -> TimelinePage)? = null,
            fetcher: suspend (cursor: String?, forceRefresh: Boolean) -> TimelinePage,
        ): FeedController = FeedController(app, fetcher, cacheProvider, progressiveFetcher, Unit)
    }
    private val _state = MutableStateFlow(FeedUiState())
    val state: StateFlow<FeedUiState> = _state

    private var activeJob: Job? = null
    @Volatile private var lastEmptyOrErrorAtMs: Long = 0L

    fun start() {
        val cur = _state.value
        if (cur.loading) return
        if (cur.hasLoaded && cur.tweets.isNotEmpty()) return
        if (cur.hasLoaded && cur.tweets.isEmpty()) {
            val now = System.currentTimeMillis()
            if (cur.error == null && now - lastEmptyOrErrorAtMs < 10_000L) return
            lastEmptyOrErrorAtMs = now
        }
        load(refresh = false)
    }

    fun refresh() = load(refresh = true)

    private fun load(refresh: Boolean) {
        activeJob?.cancel()
        activeJob = app.scope.launch {
            var hydratedFromCache = false
            if (!refresh && _state.value.tweets.isEmpty() && cacheProvider != null) {
                val cached = runCatching { cacheProvider.invoke() }.getOrNull()
                val cachedFiltered = cached?.let { applyFilters(it.tweets) }.orEmpty()
                if (cachedFiltered.isNotEmpty()) {
                    hydratedFromCache = true
                    _state.value = FeedUiState(
                        tweets = cachedFiltered,
                        loading = false,
                        refreshing = false,
                        loadingMore = false,
                        error = null,
                        loadMoreError = null,
                        cursorBottom = cached?.bottomCursor,
                        hasLoaded = false,
                        newPostsCount = 0,
                    )
                }
            }

            _state.value = _state.value.copy(
                loading = !refresh && _state.value.tweets.isEmpty(),
                refreshing = refresh,
                error = null,
            )
            try {
                val previousIds = if (refresh) _state.value.tweets.mapTo(HashSet()) { it.id } else emptySet()
                val page = if (progressiveFetcher != null) {
                    progressiveFetcher.invoke(refresh) { partial ->
                        val partialFiltered = applyFilters(partial.tweets)
                        if (partialFiltered.isNotEmpty()) {
                            _state.value = _state.value.copy(
                                tweets = partialFiltered,
                                loading = false,
                                error = null,
                                cursorBottom = partial.bottomCursor ?: _state.value.cursorBottom,
                            )
                        }
                    }
                } else {
                    forceFetcher(null, refresh)
                }
                val filtered = applyFilters(page.tweets)
                if (filtered.isEmpty() && hydratedFromCache && _state.value.tweets.isNotEmpty()) {
                    _state.value = _state.value.copy(loading = false, refreshing = false, hasLoaded = true)
                    return@launch
                }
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
                    error = if (_state.value.tweets.isEmpty()) e else null,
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
    private val searchControllers = object : LinkedHashMap<String, FeedController>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FeedController>?): Boolean = size > 16
    }

    fun forYou(): FeedController = controllers.getOrPut("for_you") {
        FeedController.withForceRefresh(
            app = app,
            cacheProvider = { app.repository.readCachedHome(following = false) },
        ) { cursor, force ->
            app.repository.homeTimeline(forYou = true, cursor = cursor, forceRefresh = force)
        }
    }

    fun following(): FeedController = controllers.getOrPut("following") {
        FeedController.withForceRefresh(
            app = app,
            cacheProvider = { app.repository.readCachedHome(following = true) },
        ) { cursor, force ->
            app.repository.homeTimeline(forYou = false, cursor = cursor, forceRefresh = force)
        }
    }

    fun ilayMix(): FeedController = controllers.getOrPut("ilay_mix") {
        FeedController.withForceRefresh(
            app = app,
            cacheProvider = { app.forYou.loadCachedIlayMix() },
            progressiveFetcher = { force, onPartial ->
                app.forYou.loadIlayMixProgressive(forceRefresh = force, onPartial = onPartial)
            },
        ) { cursor, force ->
            if (cursor.isNullOrBlank()) app.forYou.loadIlayMixProgressive(forceRefresh = force)
            else app.forYou.loadIlayMixPage(cursor)
        }
    }

    fun bookmarks(): FeedController = controllers.getOrPut("bookmarks") {
        FeedController.withForceRefresh(
            app = app,
            cacheProvider = { app.repository.readCachedBookmarks() },
        ) { cursor, force ->
            app.repository.bookmarks(cursor = cursor, forceRefresh = force)
        }
    }

    fun listFeed(listId: String): FeedController = controllerForce("list:$listId") { cursor, force ->
        app.repository.listTimeline(listId, cursor = cursor, forceRefresh = force)
    }

    fun communityFeed(communityId: String): FeedController = controllerForce("community:$communityId") { cursor, force ->
        app.repository.communityTimeline(communityId, cursor = cursor, forceRefresh = force)
    }

    /** Bounded LRU search feed cache so opening a search result and pressing Back restores loaded tweets & cursor. */
    fun searchFeed(query: String, tab: SearchTab): FeedController {
        val clean = query.trim()
        val key = "search:${tab.name}:${clean.lowercase()}"
        return synchronized(searchControllers) {
            searchControllers.getOrPut(key) {
                FeedController(app) { cursor ->
                    app.repository.searchTweets(clean, tab, cursor).getOrThrow()
                }
            }
        }
    }

    fun existingTweets(key: String): List<Tweet> = controllers[key]?.state?.value?.tweets.orEmpty()

    fun controller(key: String, fetcher: suspend (String?) -> TimelinePage): FeedController =
        controllers.getOrPut(key) { FeedController(app, fetcher) }

    fun controllerForce(
        key: String,
        cacheProvider: (suspend () -> TimelinePage?)? = null,
        fetcher: suspend (String?, Boolean) -> TimelinePage,
    ): FeedController = controllers.getOrPut(key) {
        FeedController.withForceRefresh(app, cacheProvider = cacheProvider, fetcher = fetcher)
    }

    override fun onUserChanged(username: String) {
        controllers.values.forEach { it.clear() }
        controllers.clear()
        synchronized(searchControllers) {
            searchControllers.values.forEach { it.clear() }
            searchControllers.clear()
        }
    }
}
