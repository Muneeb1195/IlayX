package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.SearchTab
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

@Immutable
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
    private val scope: CoroutineScope,
    private val filterTweets: (List<Tweet>) -> List<Tweet>,
    private val forceFetcher: suspend (cursor: String?, forceRefresh: Boolean) -> TimelinePage,
    private val cacheProvider: (suspend () -> TimelinePage?)? = null,
    private val progressiveFetcher: (suspend (forceRefresh: Boolean, onPartial: (TimelinePage) -> Unit) -> TimelinePage)? = null,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {
    constructor(
        app: AppContainer,
        fetcher: suspend (cursor: String?) -> TimelinePage,
    ) : this(
        scope = app.scope,
        filterTweets = { tweets -> filterFeedTweets(tweets, hidePromoted = app.settings.value.hidePromoted) { app.contentFilters.state.value.hides(it) } },
        forceFetcher = { cursor, _ -> fetcher(cursor) },
        cacheProvider = null,
        progressiveFetcher = null,
        marker = Unit,
    )

    companion object {
        fun withForceRefresh(
            app: AppContainer,
            cacheProvider: (suspend () -> TimelinePage?)? = null,
            progressiveFetcher: (suspend (forceRefresh: Boolean, onPartial: (TimelinePage) -> Unit) -> TimelinePage)? = null,
            fetcher: suspend (cursor: String?, forceRefresh: Boolean) -> TimelinePage,
        ): FeedController = FeedController(
            scope = app.scope,
            filterTweets = { tweets -> filterFeedTweets(tweets, hidePromoted = app.settings.value.hidePromoted) { app.contentFilters.state.value.hides(it) } },
            forceFetcher = fetcher,
            cacheProvider = cacheProvider,
            progressiveFetcher = progressiveFetcher,
            marker = Unit,
        )

        /** Pure factory for deterministic JVM unit tests without requiring an Android [AppContainer]. */
        internal fun forTesting(
            scope: CoroutineScope,
            filterTweets: (List<Tweet>) -> List<Tweet> = { it },
            cacheProvider: (suspend () -> TimelinePage?)? = null,
            progressiveFetcher: (suspend (forceRefresh: Boolean, onPartial: (TimelinePage) -> Unit) -> TimelinePage)? = null,
            fetcher: suspend (cursor: String?, forceRefresh: Boolean) -> TimelinePage,
        ): FeedController = FeedController(
            scope = scope,
            filterTweets = filterTweets,
            forceFetcher = fetcher,
            cacheProvider = cacheProvider,
            progressiveFetcher = progressiveFetcher,
            marker = Unit,
        )

        /** Applies content filters first (muted/blocked accounts & keywords) and then promoted-post preference. */
        internal fun filterFeedTweets(
            tweets: List<Tweet>,
            hidePromoted: Boolean,
            isHiddenByContentFilters: (Tweet) -> Boolean,
        ): List<Tweet> = tweets.filter { t ->
            if (isHiddenByContentFilters(t)) return@filter false
            if (hidePromoted && t.isPromoted) return@filter false
            true
        }
    }

    private val _state = MutableStateFlow(FeedUiState())
    val state: StateFlow<FeedUiState> = _state

    private val jobLock = Any()
    private var activeJob: Job? = null
    private var loadMoreJob: Job? = null
    private val loadGeneration = AtomicLong(0L)
    @Volatile private var lastEmptyOrErrorAtMs: Long = 0L
    @Volatile private var initialLoadInFlight: Boolean = false

    fun start() {
        val cur = _state.value
        if (cur.loading || initialLoadInFlight) return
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
        val myGen = loadGeneration.incrementAndGet()
        synchronized(jobLock) {
            activeJob?.cancel()
            loadMoreJob?.cancel()
            loadMoreJob = null
            initialLoadInFlight = true
            activeJob = scope.launch {
                try {
                    var hydratedFromCache = false
                    if (!refresh && _state.value.tweets.isEmpty() && cacheProvider != null) {
                        val cached = runCatchingCancellable { cacheProvider.invoke() }.getOrNull()
                        if (loadGeneration.get() != myGen) return@launch
                        val cachedFiltered = cached?.let { filterTweets(it.tweets) }.orEmpty()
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

                    if (loadGeneration.get() != myGen) return@launch
                    _state.update { cur ->
                        cur.copy(
                            loading = !refresh && cur.tweets.isEmpty(),
                            refreshing = refresh,
                            loadingMore = false,
                            error = null,
                        )
                    }
                    val previousIds = if (refresh) _state.value.tweets.mapTo(HashSet()) { it.id } else emptySet()
                    val page = if (progressiveFetcher != null) {
                        progressiveFetcher.invoke(refresh) { partial ->
                            if (loadGeneration.get() != myGen) return@invoke
                            val partialFiltered = filterTweets(partial.tweets)
                            if (partialFiltered.isNotEmpty()) {
                                _state.update { cur ->
                                    cur.copy(
                                        tweets = partialFiltered,
                                        loading = false,
                                        error = null,
                                        cursorBottom = partial.bottomCursor ?: cur.cursorBottom,
                                    )
                                }
                            }
                        }
                    } else {
                        forceFetcher(null, refresh)
                    }
                    if (loadGeneration.get() != myGen) return@launch
                    val filtered = filterTweets(page.tweets)
                    if (filtered.isEmpty() && hydratedFromCache && _state.value.tweets.isNotEmpty()) {
                        _state.update { it.copy(loading = false, refreshing = false, hasLoaded = true) }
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
                    if (loadGeneration.get() == myGen) {
                        _state.update { cur ->
                            cur.copy(
                                loading = false,
                                refreshing = false,
                                error = if (cur.tweets.isEmpty()) e else null,
                                hasLoaded = true,
                            )
                        }
                    }
                } finally {
                    if (loadGeneration.get() == myGen) {
                        initialLoadInFlight = false
                    }
                }
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val cursor = current.cursorBottom
        if (current.loading || current.loadingMore || initialLoadInFlight || cursor.isNullOrBlank()) return
        val myGen = loadGeneration.get()
        synchronized(jobLock) {
            if (_state.value.loading || _state.value.loadingMore || initialLoadInFlight) return
            loadMoreJob?.cancel()
            _state.update { it.copy(loadingMore = true, loadMoreError = null) }
            loadMoreJob = scope.launch {
                try {
                    val page = forceFetcher(cursor, false)
                    if (loadGeneration.get() != myGen) return@launch
                    _state.update { cur ->
                        val existingIds = cur.tweets.mapTo(HashSet()) { it.id }
                        val added = filterTweets(page.tweets).filter { it.id !in existingIds }
                        val nextCursor = page.bottomCursor?.takeIf { it.isNotBlank() && it != cursor }
                        cur.copy(
                            tweets = cur.tweets + added,
                            loadingMore = false,
                            loadMoreError = null,
                            cursorBottom = if (added.isEmpty()) null else nextCursor,
                        )
                    }
                } catch (e: CancellationException) {
                    if (loadGeneration.get() == myGen) {
                        _state.update { it.copy(loadingMore = false) }
                    }
                    throw e
                } catch (e: Throwable) {
                    if (loadGeneration.get() == myGen) {
                        _state.update { it.copy(loadingMore = false, loadMoreError = e) }
                    }
                }
            }
        }
    }

    fun dismissNewPosts() {
        _state.update { cur -> if (cur.newPostsCount != 0) cur.copy(newPostsCount = 0) else cur }
    }

    fun removeTweet(tweetId: String): Pair<Tweet, Int>? {
        var result: Pair<Tweet, Int>? = null
        _state.update { cur ->
            val idx = cur.tweets.indexOfFirst { it.id == tweetId }
            if (idx < 0) return@update cur
            result = cur.tweets[idx] to idx
            cur.copy(tweets = cur.tweets.toMutableList().apply { removeAt(idx) })
        }
        return result
    }

    fun restoreTweet(tweet: Tweet, index: Int) {
        _state.update { cur ->
            if (cur.tweets.any { it.id == tweet.id }) return@update cur
            val mutable = cur.tweets.toMutableList()
            mutable.add(index.coerceIn(0, mutable.size), tweet)
            cur.copy(tweets = mutable)
        }
    }

    fun prependTweet(tweet: Tweet) {
        _state.update { cur ->
            if (cur.tweets.any { it.id == tweet.id }) cur
            else cur.copy(tweets = listOf(tweet) + cur.tweets)
        }
    }

    fun clear() {
        loadGeneration.incrementAndGet()
        synchronized(jobLock) {
            activeJob?.cancel()
            activeJob = null
            loadMoreJob?.cancel()
            loadMoreJob = null
        }
        _state.value = FeedUiState()
    }
}

/** Owns persistent timeline controllers so switching tabs preserves scroll & loaded posts. */
class FeedModule(private val app: AppContainer) : UserScoped {
    val openTab = MutableStateFlow(0)

    private val lock = Any()
    private val coreControllers = HashMap<String, FeedController>()
    private val dynamicControllers = object : LinkedHashMap<String, FeedController>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FeedController>?): Boolean {
            if (size > MAX_DYNAMIC_CONTROLLERS) {
                eldest?.value?.clear()
                return true
            }
            return false
        }
    }
    private val searchControllers = object : LinkedHashMap<String, FeedController>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FeedController>?): Boolean {
            if (size > MAX_SEARCH_CONTROLLERS) {
                eldest?.value?.clear()
                return true
            }
            return false
        }
    }

    private fun coreController(key: String, create: () -> FeedController): FeedController = synchronized(lock) {
        coreControllers.getOrPut(key, create)
    }

    fun forYou(): FeedController = coreController("for_you") {
        FeedController.withForceRefresh(
            app = app,
            cacheProvider = { app.repository.readCachedHome(following = false) },
        ) { cursor, force ->
            app.repository.homeTimeline(forYou = true, cursor = cursor, forceRefresh = force)
        }
    }

    fun following(): FeedController = coreController("following") {
        FeedController.withForceRefresh(
            app = app,
            cacheProvider = { app.repository.readCachedHome(following = true) },
        ) { cursor, force ->
            app.repository.homeTimeline(forYou = false, cursor = cursor, forceRefresh = force)
        }
    }

    fun ilayMix(): FeedController = coreController("ilay_mix") {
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

    fun bookmarks(): FeedController = coreController("bookmarks") {
        FeedController.withForceRefresh(
            app = app,
            cacheProvider = { app.repository.readCachedBookmarks() },
        ) { cursor, force ->
            app.repository.bookmarks(cursor = cursor, forceRefresh = force)
        }
    }

    fun bookmarkFolder(folderId: String): FeedController = controllerForce("bookmark_folder:$folderId") { cursor, force ->
        app.repository.bookmarkFolderTimeline(folderId, cursor = cursor, forceRefresh = force)
    }

    fun listFeed(listId: String): FeedController = controllerForce("list:$listId") { cursor, force ->
        app.repository.listTimeline(listId, cursor = cursor, forceRefresh = force)
    }

    fun communityFeed(communityId: String): FeedController = controllerForce("community:$communityId") { cursor, force ->
        app.repository.communityTimeline(communityId, cursor = cursor, forceRefresh = force)
    }

    private val pinnedSearchKeys = LinkedHashSet<String>()

    /** Marks a search feed key as actively hosted on the back stack so memory trims don't wipe it mid-tweet. */
    fun pinSearchFeed(query: String, tab: SearchTab) {
        val key = searchFeedKey(query, tab)
        synchronized(lock) { pinnedSearchKeys.add(key) }
    }

    fun unpinSearchFeed(query: String, tab: SearchTab) {
        val key = searchFeedKey(query, tab)
        synchronized(lock) { pinnedSearchKeys.remove(key) }
    }

    /** Bounded LRU search feed cache so opening a search result and pressing Back restores loaded tweets & cursor. */
    fun searchFeed(query: String, tab: SearchTab): FeedController {
        val clean = query.trim()
        val key = searchFeedKey(clean, tab)
        return synchronized(lock) {
            searchControllers.getOrPut(key) {
                FeedController.withForceRefresh(
                    app = app,
                    cacheProvider = {
                        app.screenState.getSearch(clean)?.tabPages?.get(tab.name)
                    },
                ) { cursor, _ ->
                    val page = app.repository.searchTweets(clean, tab, cursor).getOrThrow()
                    if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) {
                        app.screenState.updateSearch(clean) { prev ->
                            prev.copy(tabPages = prev.tabPages + (tab.name to page))
                        }
                    }
                    page
                }
            }
        }
    }

    fun existingController(key: String): FeedController? = synchronized(lock) {
        coreControllers[key] ?: dynamicControllers[key] ?: searchControllers[key]
    }

    fun existingTweets(key: String): List<Tweet> = existingController(key)?.state?.value?.tweets.orEmpty()

    fun controller(key: String, fetcher: suspend (String?) -> TimelinePage): FeedController = synchronized(lock) {
        coreControllers[key] ?: dynamicControllers.getOrPut(key) { FeedController(app, fetcher) }
    }

    fun controllerForce(
        key: String,
        cacheProvider: (suspend () -> TimelinePage?)? = null,
        fetcher: suspend (String?, Boolean) -> TimelinePage,
    ): FeedController = synchronized(lock) {
        coreControllers[key] ?: dynamicControllers.getOrPut(key) {
            FeedController.withForceRefresh(app, cacheProvider = cacheProvider, fetcher = fetcher)
        }
    }

    /** Drops non-core cached controllers under OS memory pressure without disrupting core Home tabs or active Search. */
    fun trimNonCoreCaches() {
        val evicted = synchronized(lock) {
            val dynamicEvicted = dynamicControllers.values.toList()
            dynamicControllers.clear()
            val searchEvicted = mutableListOf<FeedController>()
            val it = searchControllers.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                if (entry.key !in pinnedSearchKeys) {
                    searchEvicted.add(entry.value)
                    it.remove()
                }
            }
            dynamicEvicted + searchEvicted
        }
        evicted.forEach { it.clear() }
    }

    private fun searchFeedKey(query: String, tab: SearchTab): String =
        "search:${tab.name}:${query.trim().lowercase()}"

    override fun onUserChanged(username: String) {
        val all = synchronized(lock) {
            val list = coreControllers.values.toList() +
                dynamicControllers.values.toList() +
                searchControllers.values.toList()
            coreControllers.clear()
            dynamicControllers.clear()
            searchControllers.clear()
            pinnedSearchKeys.clear()
            list
        }
        all.forEach { it.clear() }
    }

    companion object {
        internal const val MAX_DYNAMIC_CONTROLLERS = 24
        internal const val MAX_SEARCH_CONTROLLERS = 16
    }
}
