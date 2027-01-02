package com.bennybar.luli_for_reddit.data

import android.content.ContentResolver
import android.net.Uri
import com.bennybar.luli_for_reddit.auth.SessionManager
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.net.BoundedTtlCache
import com.bennybar.luli_for_reddit.core.net.RequestCoalescer
import com.bennybar.luli_for_reddit.core.net.ResponseCache
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.net.mapCatchingCancellable
import com.bennybar.luli_for_reddit.core.net.recoverCatchingCancellable
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import com.bennybar.luli_for_reddit.model.BookmarkFolder
import com.bennybar.luli_for_reddit.model.CommunitiesHubData
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.DmMessage
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.SearchTab
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.TrendItem
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.UniversalSearchSuggestions
import com.bennybar.luli_for_reddit.model.XCommunity
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.model.XUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.core.net.XRequestPriority
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.serialization.builtins.ListSerializer

/**
 * High-level X data repository bridging [XClient], [XGraphqlParser], [XPollParser],
 * two-tier L1 RAM ([BoundedTtlCache]) + L2 disk ([ResponseCache]) Stale-While-Revalidate caching,
 * universal [RequestCoalescer] single-flight deduplication, and headroom-aware prefetching.
 *
 * Uses 100% first-party X endpoints (with first-party X-to-X fallbacks such as
 * `SearchTimeline` -> `adaptive.json`, `TweetDetail` -> `TweetResultByRestId`,
 * `ListsManagementPageTimeline` -> `lists/list.json`) and ZERO third-party proxies.
 */
class XRepository(
    val client: XClient,
    private val session: SessionManager,
    private val diskCache: ResponseCache,
) : UserScoped {
    private val timelineCache = BoundedTtlCache<String, TimelinePage>(maxEntries = 48, ttlMs = 3 * 60 * 1000L)
    private val searchCache = BoundedTtlCache<String, TimelinePage>(maxEntries = 20, ttlMs = 90 * 1000L)
    private val threadCache = BoundedTtlCache<String, ThreadConversation>(maxEntries = 36, ttlMs = 3 * 60 * 1000L)
    private val userCache = BoundedTtlCache<String, XUser>(maxEntries = 96, ttlMs = 10 * 60 * 1000L)
    private val trendsCache = BoundedTtlCache<String, List<TrendItem>>(maxEntries = 4, ttlMs = 5 * 60 * 1000L)
    private val listsCache = BoundedTtlCache<String, List<XList>>(maxEntries = 4, ttlMs = 5 * 60 * 1000L)
    private val communitiesHubCache = BoundedTtlCache<String, CommunitiesHubData>(maxEntries = 4, ttlMs = 3 * 60 * 1000L)
    private val tweetSnapshotCache = BoundedTtlCache<String, Tweet>(maxEntries = 256, ttlMs = 15 * 60 * 1000L)
    private val userPreviewCache = BoundedTtlCache<String, XUser>(maxEntries = 256, ttlMs = 15 * 60 * 1000L)
    private val dmConversationCache = BoundedTtlCache<String, List<DmMessage>>(maxEntries = 24, ttlMs = 60 * 1000L)

    private val timelineCoalescer = RequestCoalescer<String, TimelinePage>()
    private val tweetCoalescer = RequestCoalescer<String, ThreadConversation>()
    private val profileCoalescer = RequestCoalescer<String, XUser>()
    private val communitiesHubCoalescer = RequestCoalescer<String, CommunitiesHubData>()
    private val trendsCoalescer = RequestCoalescer<String, List<TrendItem>>()
    private val listsCoalescer = RequestCoalescer<String, List<XList>>()

    private fun requireAccount(): XAccountSession =
        session.account ?: error("Sign in to X to continue.")

    fun rememberUserSnapshot(user: XUser?) {
        if (user == null) return
        val k = user.handle.trim().removePrefix("@").lowercase()
        if (k.isBlank()) return
        val existing = userPreviewCache.get(k)
        // Prefer richer user records (e.g. ones with bio/banner/followers) over sparse stubs.
        if (existing == null || userRichnessScore(user) >= userRichnessScore(existing)) {
            userPreviewCache.put(k, user)
        }
    }

    fun rememberUserSnapshots(users: List<XUser>) {
        for (u in users) rememberUserSnapshot(u)
    }

    /** Returns the freshest cached user snapshot from full profile cache or timeline/search preview cache. */
    fun cachedUserSnapshot(handle: String): XUser? {
        val clean = handle.trim().removePrefix("@").lowercase()
        if (clean.isBlank()) return null
        val acct = session.account
        if (acct != null) {
            userCache.get("user_${acct.userId}_$clean")?.let { return it }
        }
        return userPreviewCache.get(clean)
    }

    fun rememberTweetSnapshot(tweet: Tweet) {
        tweetSnapshotCache.put(tweet.id, tweet)
        rememberUserSnapshot(tweet.author)
        tweet.quotedTweet?.let { quoted ->
            rememberUserSnapshot(quoted.author)
            quoted.toTweet()?.let { qt ->
                val existing = tweetSnapshotCache.get(qt.id)
                if (existing == null) {
                    tweetSnapshotCache.put(qt.id, qt)
                }
            }
        }
    }

    fun rememberTweetSnapshots(tweets: List<Tweet>) {
        for (t in tweets) rememberTweetSnapshot(t)
    }

    fun cachedTweetSnapshot(tweetId: String): Tweet? = tweetSnapshotCache.get(tweetId)

    fun clearCaches() {
        timelineCache.clear()
        searchCache.clear()
        threadCache.clear()
        userCache.clear()
        trendsCache.clear()
        listsCache.clear()
        communitiesHubCache.clear()
        tweetSnapshotCache.clear()
        userPreviewCache.clear()
        dmConversationCache.clear()
    }

    override fun onUserChanged(username: String) {
        clearCaches()
    }

    suspend fun clearAllDiskCaches() {
        clearCaches()
        diskCache.clear()
    }

    // =========================================================================
    // Home Timelines
    // =========================================================================

    suspend fun loadHomeForYou(cursor: String? = null, forceRefresh: Boolean = false): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "home_foryou_${acct.userId}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            timelineCache.get(key)?.let { return Result.success(it) }
        }
        return timelineCoalescer.run(key) {
            client.fetchHomeForYou(acct, cursor, forceNetwork = forceRefresh).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
            }.onSuccess { page ->
                rememberTweetSnapshots(page.tweets)
                if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) {
                    timelineCache.put(key, page)
                    diskCache.write(key, AppJson.encodeToString(page))
                }
            }
        }
    }

    suspend fun loadHomeFollowing(cursor: String? = null, forceRefresh: Boolean = false): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "home_following_${acct.userId}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            timelineCache.get(key)?.let { return Result.success(it) }
        }
        return timelineCoalescer.run(key) {
            client.fetchHomeFollowing(acct, cursor, forceNetwork = forceRefresh).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
            }.onSuccess { page ->
                rememberTweetSnapshots(page.tweets)
                if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) {
                    timelineCache.put(key, page)
                    diskCache.write(key, AppJson.encodeToString(page))
                }
            }
        }
    }

    suspend fun readCachedHome(following: Boolean): TimelinePage? {
        val acct = session.account ?: return null
        val key = (if (following) "home_following_" else "home_foryou_") + acct.userId + "_"
        timelineCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = 24 * 60 * 60 * 1000L) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(TimelinePage.serializer(), elem) }
            .getOrNull()
            ?.also { rememberTweetSnapshots(it.tweets) }
    }

    // =========================================================================
    // Tweet Detail & Threads
    // =========================================================================

    suspend fun readCachedThread(tweetId: String, rankingMode: String = "Relevance"): ThreadConversation? {
        val acct = session.account ?: return null
        val cacheKey = "thread_${acct.userId}_${tweetId}_${rankingMode}_"
        threadCache.get(cacheKey)?.let { return it }
        val elem = diskCache.read(cacheKey, maxAgeMillis = THREAD_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(ThreadConversation.serializer(), elem) }.getOrNull()
    }

    suspend fun loadThread(
        tweetId: String,
        cursor: String? = null,
        rankingMode: String = "Relevance",
        forceRefresh: Boolean = false,
    ): Result<ThreadConversation> {
        val acct = session.account
        if (acct == null) {
            // Signed-out deep link: direct first-party X Guest Token single-tweet read
            return client.fetchTweetWithGuestToken(tweetId).mapCatchingCancellable { raw ->
                val tweet = withContext(Dispatchers.Default) { XGraphqlParser.parseSingleTweetResult(raw) }
                    ?: error("Post could not be loaded.")
                rememberTweetSnapshot(tweet)
                ThreadConversation(focalTweet = tweet)
            }
        }
        val cacheKey = "thread_${acct.userId}_${tweetId}_${rankingMode}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            threadCache.get(cacheKey)?.let { return Result.success(it) }
        }
        return tweetCoalescer.run(cacheKey) {
            val detail = client.fetchTweetDetail(acct, tweetId, cursor, rankingMode, forceNetwork = forceRefresh)
                .mapCatchingCancellable { raw ->
                    withContext(Dispatchers.Default) { XGraphqlParser.parseThreadConversation(raw, tweetId) }
                }
            if (detail.isSuccess && (detail.getOrNull()?.focalTweet != null || !cursor.isNullOrBlank())) {
                detail.getOrNull()?.let { conv ->
                    conv.focalTweet?.let { rememberTweetSnapshot(it) }
                    rememberTweetSnapshots(conv.ancestors)
                    conv.replyBranches.forEach { rememberTweetSnapshots(it.tweets) }
                    if (cursor.isNullOrBlank()) {
                        threadCache.put(cacheKey, conv)
                        diskCache.write(cacheKey, AppJson.encodeToString(conv))
                    }
                }
                detail
            } else {
                // First-party fallback: TweetResultByRestId so the focal post still loads
                client.fetchTweetByRestId(acct, tweetId).mapCatchingCancellable { raw ->
                    val single = withContext(Dispatchers.Default) { XGraphqlParser.parseSingleTweetResult(raw) }
                        ?: throw (detail.exceptionOrNull() ?: IllegalStateException("Post not found"))
                    rememberTweetSnapshot(single)
                    ThreadConversation(focalTweet = single)
                }
            }
        }
    }

    suspend fun loadTweetQuotes(tweetId: String, cursor: String? = null): Result<TimelinePage> =
        searchTweets("quoted_tweet_id:$tweetId", SearchTab.TOP, cursor)

    // =========================================================================
    // User Profiles & User Timelines
    // =========================================================================

    suspend fun readCachedUserProfile(handle: String): XUser? {
        val acct = session.account ?: return null
        val clean = handle.trim().removePrefix("@").lowercase()
        if (clean.isBlank()) return null
        val key = "user_${acct.userId}_$clean"
        userCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = PROFILE_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(XUser.serializer(), elem) }.getOrNull()
    }

    suspend fun loadUserProfile(handle: String, forceRefresh: Boolean = false): Result<XUser> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val clean = handle.trim().removePrefix("@")
        val key = "user_${acct.userId}_${clean.lowercase()}"
        if (!forceRefresh) userCache.get(key)?.let { return Result.success(it) }
        return profileCoalescer.run(key) {
            client.fetchUserByScreenName(acct, clean).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseUserProfile(raw) }
                    ?: error("Could not find @$clean on X.")
            }.onSuccess { user ->
                userCache.put(key, user)
                diskCache.write(key, AppJson.encodeToString(user))
            }
        }
    }

    suspend fun readCachedUserTimeline(userId: String, tab: String): TimelinePage? {
        val acct = session.account ?: return null
        val key = "profile_${acct.userId}_${userId}_${tab.lowercase()}"
        timelineCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = PROFILE_TIMELINE_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(TimelinePage.serializer(), elem) }
            .getOrNull()
            ?.also { rememberTweetSnapshots(it.tweets) }
    }

    /**
     * Headroom-aware background warm-up for a profile's Replies tab.
     * Skips silently when Data Saver is active, replies are already cached, or rate-limit headroom is low.
     * Shares the exact [timelineCoalescer] key with foreground loads so tapping Replies joins the same request.
     */
    suspend fun prefetchProfileReplies(userId: String, handle: String, dataSaver: Boolean) {
        if (dataSaver || userId.isBlank() || handle.isBlank()) return
        val acct = session.account ?: return
        if (!client.pacer.canPrefetch(acct.userId)) return
        val cacheKey = "profile_${acct.userId}_${userId}_replies"
        if (timelineCache.get(cacheKey) != null) return
        runCatchingCancellable {
            loadUserTimeline(
                userId = userId,
                tab = "replies",
                cursor = null,
                handle = handle,
                priority = XRequestPriority.PREFETCH,
            )
        }
    }

    suspend fun loadUserTimeline(
        userId: String,
        tab: String, // "posts", "replies", "media", "likes", "highlights"
        cursor: String? = null,
        handle: String? = null,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
        forceRefresh: Boolean = false,
    ): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val lowerTab = tab.lowercase()
        // X made Likes private to the account owner; never send doomed Likes requests for other users.
        if (lowerTab == "likes" && userId != acct.userId) {
            return Result.success(TimelinePage(emptyList()))
        }

        val fallbackQuery = handle?.let { buildProfileFallbackQuery(it, lowerTab) }
        // If paginating from a REST fallback page, stay on REST directly (zero GraphQL cursor mismatch).
        if (cursor != null && cursor.startsWith(REST_SEARCH_CURSOR_PREFIX) && !fallbackQuery.isNullOrBlank()) {
            val rawCursor = cursor.removePrefix(REST_SEARCH_CURSOR_PREFIX)
            return fetchAdaptiveSearchTweets(acct, fallbackQuery, SearchTab.LATEST, rawCursor)
        }

        val op = when (lowerTab) {
            "replies" -> "UserTweetsAndReplies"
            "media" -> "UserMedia"
            "likes" -> "Likes"
            "highlights" -> "UserHighlightsTweets"
            else -> "UserTweets"
        }

        val isFirstPage = cursor.isNullOrBlank()
        val isRepliesTab = lowerTab == "replies"
        val isDiskCachedTab = lowerTab == "posts" || isRepliesTab
        val profileTabCacheKey = "profile_${acct.userId}_${userId}_${lowerTab}"
        if (!forceRefresh && isFirstPage && isDiskCachedTab) {
            timelineCache.get(profileTabCacheKey)?.let { return Result.success(it) }
        }

        val coalesceKey = if (priority == XRequestPriority.PREFETCH) {
            "prefetch_${profileTabCacheKey}_${cursor.orEmpty()}"
        } else {
            "${profileTabCacheKey}_${cursor.orEmpty()}"
        }
        return timelineCoalescer.run(coalesceKey) {
            val wasVerifiedBefore = client.registry.isOperationVerified(op)
            // Layer 1 + Layer 2: Fast direct GraphQL with exact Webpack featureSwitches + fieldToggles.
            val primary = client.fetchUserTimeline(
                account = acct,
                userId = userId,
                operationName = op,
                cursor = cursor,
                handle = handle,
                useFastClient = isFirstPage,
                allowBrowserHeal = false,
                priority = priority,
                forceNetwork = forceRefresh,
            ).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
            }

            val parsedCount = primary.getOrNull()?.tweets?.size ?: 0
            if (isFirstPage && primary.isSuccess && parsedCount > 0) {
                val page = primary.getOrThrow()
                rememberTweetSnapshots(page.tweets)
                if (isDiskCachedTab) {
                    timelineCache.put(profileTabCacheKey, page)
                    diskCache.write(profileTabCacheKey, AppJson.encodeToString(page))
                }
                return@run primary
            }

            // Never spin up headless WebView during background PREFETCH calls (keeps CPU/RAM & quota low).
            if (priority == XRequestPriority.PREFETCH) {
                return@run primary
            }

            val isVerifiedNow = wasVerifiedBefore || client.registry.isOperationVerified(op)
            // Layer 3 safety net (page 1 only): instant JS-bridge capture returns real posts AND learns live schema.
            if (shouldEscalateToLiveCapture(
                    isFirstPage = isFirstPage,
                    isOperationVerified = isVerifiedNow,
                    primarySucceeded = primary.isSuccess,
                    parsedCount = parsedCount,
                    alwaysEscalateOnEmptyFirstPage = isRepliesTab,
                ) && !handle.isNullOrBlank() && op in PROFILE_LIVE_CAPTURE_OPS
            ) {
                val tabUrl = com.bennybar.luli_for_reddit.core.net.XClient.profileTabUrl(handle, op)
                val capturedPage: Result<TimelinePage> = if (isRepliesTab) {
                    val matchedPayloads = client.fetchMatchingOperationsViaBrowserFallback(
                        account = acct,
                        pageUrl = tabUrl,
                        matchPredicate = { candidate ->
                            candidate.equals("UserTweetsAndReplies", ignoreCase = true) ||
                                candidate.contains("Replies", ignoreCase = true) ||
                                candidate.contains("UserTweets", ignoreCase = true)
                        },
                        settleAfterFirstMs = 700L,
                        isComplete = { map ->
                            map.keys.any { it.equals("UserTweetsAndReplies", ignoreCase = true) }
                        },
                    )
                    val preferredRaw = matchedPayloads["UserTweetsAndReplies"]
                        ?: matchedPayloads.entries.firstOrNull { it.key.contains("Replies", ignoreCase = true) }?.value
                        ?: matchedPayloads.values.firstOrNull()
                    if (!preferredRaw.isNullOrBlank()) {
                        runCatchingCancellable { withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(preferredRaw) } }
                    } else {
                        Result.failure(IllegalStateException("No replies GraphQL payload captured"))
                    }
                } else {
                    client.fetchOperationViaBrowserFallback(acct, op, tabUrl).mapCatchingCancellable { raw ->
                        withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
                    }
                }
                val capturedTweets = capturedPage.getOrNull()?.tweets
                if (capturedPage.isSuccess && (!capturedTweets.isNullOrEmpty() || primary.isFailure)) {
                    val page = capturedPage.getOrThrow()
                    rememberTweetSnapshots(page.tweets)
                    if (isFirstPage && isDiskCachedTab && page.tweets.isNotEmpty()) {
                        timelineCache.put(profileTabCacheKey, page)
                        diskCache.write(profileTabCacheKey, AppJson.encodeToString(page))
                    }
                    return@run capturedPage
                }
            }

            // Layer 4 fallback for Replies / Media on page 1: replies-scoped search (`from:<handle> filter:replies`).
            if (isFirstPage && !fallbackQuery.isNullOrBlank() && (isRepliesTab || (lowerTab == "media" && primary.isFailure))) {
                val searchFallback = searchTweets(fallbackQuery, SearchTab.LATEST)
                if (searchFallback.isSuccess && searchFallback.getOrNull()?.tweets?.isNotEmpty() == true) {
                    client.registry.recordFallbackUsed("${op}:search")
                    val page = searchFallback.getOrThrow()
                    rememberTweetSnapshots(page.tweets)
                    if (isRepliesTab) {
                        timelineCache.put(profileTabCacheKey, page)
                        diskCache.write(profileTabCacheKey, AppJson.encodeToString(page))
                    }
                    return@run searchFallback
                }
                val restFallback = fetchAdaptiveSearchTweets(acct, fallbackQuery, SearchTab.LATEST, cursor = null)
                if (restFallback.isSuccess && restFallback.getOrNull()?.tweets?.isNotEmpty() == true) {
                    client.registry.recordFallbackUsed("${op}:adaptive")
                    val page = restFallback.getOrThrow()
                    rememberTweetSnapshots(page.tweets)
                    if (isRepliesTab) {
                        timelineCache.put(profileTabCacheKey, page)
                        diskCache.write(profileTabCacheKey, AppJson.encodeToString(page))
                    }
                    return@run restFallback
                }
            }

            if (isFirstPage && isRepliesTab && primary.isSuccess) {
                timelineCache.put(profileTabCacheKey, primary.getOrThrow())
            }
            primary
        }
    }

    suspend fun loadBookmarks(cursor: String? = null, forceRefresh: Boolean = false): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val isFirstPage = cursor.isNullOrBlank()
        val key = bookmarksCacheKey(acct.userId, cursor)
        if (!forceRefresh && isFirstPage) timelineCache.get(key)?.let { return Result.success(it) }
        return timelineCoalescer.run(key) {
            val wasVerifiedBefore = client.registry.isOperationVerified("Bookmarks")
            val primary = client.fetchBookmarks(
                account = acct,
                cursor = cursor,
                forceNetwork = forceRefresh,
                allowBrowserHeal = true,
            ).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) {
                    sanitizeNextCursor(XGraphqlParser.parseTimelinePage(raw), cursor)
                }
            }
            val parsedCount = primary.getOrNull()?.tweets?.size ?: 0
            val isVerifiedNow = wasVerifiedBefore || client.registry.isOperationVerified("Bookmarks")

            // Layer 3 safety net (page 1 only): captures live Bookmarks response AND learns live queryId/features
            // so page 2+ and future loads run directly over fast OkHttp GraphQL.
            val res = if (shouldEscalateToLiveCapture(
                    isFirstPage = isFirstPage,
                    isOperationVerified = isVerifiedNow,
                    primarySucceeded = primary.isSuccess,
                    parsedCount = parsedCount,
                )
            ) {
                val bookmarksUrl = "${com.bennybar.luli_for_reddit.core.XConstants.BASE_URL}/i/bookmarks"
                val captured = client.fetchOperationViaBrowserFallback(acct, "Bookmarks", bookmarksUrl)
                    .mapCatchingCancellable { raw ->
                        withContext(Dispatchers.Default) {
                            sanitizeNextCursor(XGraphqlParser.parseTimelinePage(raw), cursor)
                        }
                    }
                val capturedTweets = captured.getOrNull()?.tweets
                if (captured.isSuccess && (!capturedTweets.isNullOrEmpty() || primary.isFailure)) captured else primary
            } else {
                primary
            }

            res.onSuccess { page ->
                rememberTweetSnapshots(page.tweets)
                if (isFirstPage) {
                    if (page.tweets.isNotEmpty()) timelineCache.put(key, page)
                    diskCache.write(key, AppJson.encodeToString(page))
                }
            }.recoverCatchingCancellable { err ->
                if (isFirstPage) {
                    readCachedBookmarks()?.let { return@recoverCatchingCancellable it }
                }
                throw err
            }
        }
    }

    suspend fun readCachedBookmarks(): TimelinePage? {
        val acct = session.account ?: return null
        val key = bookmarksCacheKey(acct.userId, cursor = null)
        timelineCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = BOOKMARKS_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(TimelinePage.serializer(), elem) }.getOrNull()
    }

    suspend fun loadFollowList(
        userId: String,
        followers: Boolean,
        cursor: String? = null,
        handle: String? = null,
    ): Result<Pair<List<XUser>, String?>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchUserFollowList(
            account = acct,
            userId = userId,
            followers = followers,
            cursor = cursor,
            handle = handle,
        ).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseUsersTimelinePage(raw) }
        }.onSuccess { (users, _) ->
            rememberUserSnapshots(users)
        }
    }

    suspend fun loadBookmarkFolders(cursor: String? = null): Result<Pair<List<BookmarkFolder>, String?>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchBookmarkFolders(acct, cursor).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseBookmarkFolders(raw) }
        }
    }

    suspend fun loadBookmarkFolderTimeline(
        folderId: String,
        cursor: String? = null,
        forceRefresh: Boolean = false,
    ): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "bookmark_folder_${acct.userId}_${folderId}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            timelineCache.get(key)?.let { return Result.success(it) }
        }
        return timelineCoalescer.run(key) {
            client.fetchBookmarkFolderTimeline(
                account = acct,
                folderId = folderId,
                cursor = cursor,
                forceNetwork = forceRefresh,
            ).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) {
                    sanitizeNextCursor(XGraphqlParser.parseTimelinePage(raw), cursor)
                }
            }.onSuccess { page ->
                rememberTweetSnapshots(page.tweets)
                if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) {
                    timelineCache.put(key, page)
                }
            }
        }
    }

    suspend fun createBookmarkFolder(name: String): Result<BookmarkFolder?> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.createBookmarkFolder(acct, name).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseCreatedBookmarkFolder(raw) }
        }
    }

    suspend fun addTweetToBookmarkFolder(folderId: String, tweetId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.addTweetToBookmarkFolder(acct, folderId, tweetId).onSuccess {
            timelineCache.remove("bookmark_folder_${acct.userId}_${folderId}_")
        }.map {}
    }

    suspend fun removeTweetFromBookmarkFolder(folderId: String, tweetId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.removeTweetFromBookmarkFolder(acct, folderId, tweetId).onSuccess {
            timelineCache.remove("bookmark_folder_${acct.userId}_${folderId}_")
        }.map {}
    }

    suspend fun editBookmarkFolder(folderId: String, name: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.editBookmarkFolder(acct, folderId, name).map {}
    }

    suspend fun deleteBookmarkFolder(folderId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.deleteBookmarkFolder(acct, folderId).onSuccess {
            timelineCache.remove("bookmark_folder_${acct.userId}_${folderId}_")
        }.map {}
    }

    // =========================================================================
    // Search, Typeahead & Trends
    // =========================================================================

    suspend fun readCachedTrends(): List<TrendItem>? {
        val acct = session.account ?: return null
        val key = "trends_${acct.userId}"
        trendsCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = TRENDS_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(ListSerializer(TrendItem.serializer()), elem) }.getOrNull()
    }

    suspend fun loadExploreTrends(forceRefresh: Boolean = false): Result<List<TrendItem>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "trends_${acct.userId}"
        if (!forceRefresh) trendsCache.get(key)?.let { return Result.success(it) }
        return trendsCoalescer.run(key) {
            client.fetchExploreTrends(acct).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseExploreTrends(raw) }
            }.onSuccess { list ->
                if (list.isNotEmpty()) {
                    trendsCache.put(key, list)
                    diskCache.write(key, AppJson.encodeToString(ListSerializer(TrendItem.serializer()), list))
                }
            }
        }
    }

    suspend fun searchTweets(query: String, tab: SearchTab, cursor: String? = null): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }

        // If paginating from a legacy REST cursor, stay on REST directly (never mix GraphQL and REST cursors).
        if (cursor != null && cursor.startsWith(REST_SEARCH_CURSOR_PREFIX)) {
            val rawCursor = cursor.removePrefix(REST_SEARCH_CURSOR_PREFIX)
            return fetchAdaptiveSearchTweets(acct, query, tab, rawCursor).onSuccess { page ->
                rememberTweetSnapshots(page.tweets)
            }
        }

        val isFirstPage = cursor.isNullOrBlank()
        val searchKey = "search_${acct.userId}_${tab.product}_${query.trim().lowercase()}_${cursor.orEmpty()}"
        if (isFirstPage) {
            searchCache.get(searchKey)?.let { return Result.success(it) }
        }
        return timelineCoalescer.run(searchKey) {
            val wasVerifiedBefore = client.registry.isOperationVerified("SearchTimeline")
            // Layer 1 + Layer 2: Fast manifest-backed GraphQL. Allow one-time live browser heal if 404 persists
            // so BOTH page 1 and page 2+ pagination run over fast direct OkHttp GraphQL instead of failing past ~25 items.
            val primary = client.searchTimeline(acct, query, tab.product, cursor, allowBrowserHeal = true).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) {
                    sanitizeNextCursor(XGraphqlParser.parseTimelinePage(raw), cursor)
                }
            }

            val parsedCount = primary.getOrNull()?.tweets?.size ?: 0
            val isVerifiedNow = wasVerifiedBefore || client.registry.isOperationVerified("SearchTimeline")
            // Layer 3 safety net (page 1 only): single-pass live capture returns real tweets AND learns live SearchTimeline schema.
            val afterCapture = if (shouldEscalateToLiveCapture(
                    isFirstPage = isFirstPage,
                    isOperationVerified = isVerifiedNow,
                    primarySucceeded = primary.isSuccess,
                    parsedCount = parsedCount,
                )
            ) {
                val searchUrl = com.bennybar.luli_for_reddit.core.net.XClient.searchPageUrl(query, tab.product)
                val captured = client.fetchOperationViaBrowserFallback(acct, "SearchTimeline", searchUrl).mapCatchingCancellable { raw ->
                    withContext(Dispatchers.Default) {
                        sanitizeNextCursor(XGraphqlParser.parseTimelinePage(raw), cursor)
                    }
                }
                val capturedTweets = captured.getOrNull()?.tweets
                if (captured.isSuccess && (!capturedTweets.isNullOrEmpty() || primary.isFailure)) captured else primary
            } else {
                primary
            }

            // Layer 4 fast REST fallback (page 1 only) if GraphQL + capture failed completely.
            val finalRes = if (isFirstPage && afterCapture.isFailure) {
                val adaptive = fetchAdaptiveSearchTweets(acct, query, tab, cursor = null)
                if (adaptive.isSuccess) {
                    client.registry.recordFallbackUsed("SearchTimeline:adaptive")
                    adaptive
                } else {
                    afterCapture
                }
            } else {
                afterCapture
            }

            finalRes.onSuccess { page ->
                rememberTweetSnapshots(page.tweets)
                if (isFirstPage && page.tweets.isNotEmpty()) searchCache.put(searchKey, page)
            }
        }
    }

    private suspend fun fetchAdaptiveSearchTweets(
        acct: XAccountSession,
        query: String,
        tab: SearchTab,
        cursor: String?,
    ): Result<TimelinePage> = client.searchAdaptiveFallback(acct, query, tab.product, cursor).mapCatchingCancellable { raw ->
        val parsed = withContext(Dispatchers.Default) { XGraphqlParser.parseAdaptiveSearch(raw).first }
        val nextRaw = parsed.bottomCursor?.takeIf { it.isNotBlank() && it != cursor }
        parsed.copy(bottomCursor = nextRaw?.let { "$REST_SEARCH_CURSOR_PREFIX$it" })
    }

    suspend fun searchUsers(query: String, cursor: String? = null): Result<List<XUser>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val isFirstPage = cursor.isNullOrBlank()
        val wasVerifiedBefore = client.registry.isOperationVerified("SearchTimeline")
        val primary = client.searchTimeline(acct, query, "People", cursor, allowBrowserHeal = true).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseUsersTimeline(raw) }
        }
        val primaryUsers = primary.getOrNull().orEmpty()
        if (primary.isSuccess && primaryUsers.isNotEmpty()) {
            rememberUserSnapshots(primaryUsers)
            return primary
        }

        val isVerifiedNow = wasVerifiedBefore || client.registry.isOperationVerified("SearchTimeline")
        if (shouldEscalateToLiveCapture(
                isFirstPage = isFirstPage,
                isOperationVerified = isVerifiedNow,
                primarySucceeded = primary.isSuccess,
                parsedCount = primaryUsers.size,
            )
        ) {
            val searchUrl = com.bennybar.luli_for_reddit.core.net.XClient.searchPageUrl(query, "People")
            val captured = client.fetchOperationViaBrowserFallback(acct, "SearchTimeline", searchUrl).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseUsersTimeline(raw) }
            }
            if (captured.isSuccess && captured.getOrNull().orEmpty().isNotEmpty()) {
                rememberUserSnapshots(captured.getOrThrow())
                return captured
            }
        }

        val typeahead = client.fetchTypeahead(acct, query).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTypeahead(raw).users }
        }
        typeahead.getOrNull()?.let { rememberUserSnapshots(it) }
        return if (typeahead.isSuccess && typeahead.getOrNull().orEmpty().isNotEmpty()) typeahead
        else if (primary.isSuccess) primary
        else typeahead
    }

    suspend fun fetchSearchSuggestions(query: String): Result<UniversalSearchSuggestions> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        if (query.isBlank()) return Result.success(UniversalSearchSuggestions())
        return client.fetchTypeahead(acct, query).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTypeahead(raw) }
        }.onSuccess { suggestions ->
            rememberUserSnapshots(suggestions.users)
        }
    }

    // =========================================================================
    // X Lists & X Communities
    // =========================================================================

    suspend fun readCachedLists(): List<XList>? {
        val acct = session.account ?: return null
        val key = "lists_${acct.userId}"
        listsCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = PROFILE_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(ListSerializer(XList.serializer()), elem) }.getOrNull()
    }

    suspend fun loadMyLists(forceRefresh: Boolean = false): Result<List<XList>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "lists_${acct.userId}"
        if (!forceRefresh) listsCache.get(key)?.let { return Result.success(it) }
        return listsCoalescer.run(key) {
            val gql = client.fetchListsManagement(acct).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseLists(raw) }
            }
            val res = if (gql.isSuccess && gql.getOrNull().orEmpty().isNotEmpty()) {
                gql
            } else {
                client.fetchOwnedListsRest(acct).mapCatchingCancellable { raw ->
                    withContext(Dispatchers.Default) { XGraphqlParser.parseLists(raw) }
                }.onSuccess { list ->
                    if (list.isNotEmpty()) client.registry.recordFallbackUsed("ListsManagementPageTimeline:rest")
                }
            }
            res.onSuccess { list ->
                if (list.isNotEmpty()) {
                    listsCache.put(key, list)
                    diskCache.write(key, AppJson.encodeToString(ListSerializer(XList.serializer()), list))
                }
            }
        }
    }

    suspend fun loadListTimeline(
        listId: String,
        cursor: String? = null,
        forceRefresh: Boolean = false,
    ): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "list_${acct.userId}_${listId}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            timelineCache.get(key)?.let { return Result.success(it) }
        }
        return timelineCoalescer.run(key) {
            client.fetchListTweets(acct, listId, cursor).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
            }.onSuccess { page ->
                rememberTweetSnapshots(page.tweets)
                if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) timelineCache.put(key, page)
            }
        }
    }

    suspend fun createList(name: String, description: String, isPrivate: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.createList(acct, name, description, isPrivate).onSuccess {
            listsCache.clear()
            diskCache.remove("lists_${acct.userId}")
        }.map {}
    }

    suspend fun deleteList(listId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.deleteList(acct, listId).onSuccess {
            listsCache.clear()
            diskCache.remove("lists_${acct.userId}")
        }.map {}
    }

    suspend fun setListMember(listId: String, userId: String, add: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setListMember(acct, listId, userId, add).onSuccess {
            listsCache.clear()
            diskCache.remove("lists_${acct.userId}")
        }.map {}
    }

    suspend fun readCachedCommunitiesHub(): CommunitiesHubData? {
        val acct = session.account ?: return null
        val key = "communities_hub_${acct.userId}"
        communitiesHubCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = COMMUNITIES_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(CommunitiesHubData.serializer(), elem) }
            .getOrNull()
            ?.also { rememberTweetSnapshots(it.feedTweets) }
    }

    /**
     * Loads the unified Communities Hub (Joined communities + Discover communities + Discover feed tweets):
     * - Single-flight coalesced so overlapping opens share 1 request.
     * - Layer 1: Fast parallel winner-first direct GraphQL for joined memberships & explore feed.
     * - Layer 2: Instant JS-bridge multi-op capture of `/i/communities` that exits as soon as both
     *   joined & explore payloads arrive and persists winning operation slots for future direct hits.
     */
    suspend fun loadCommunitiesHub(forceRefresh: Boolean = false): Result<CommunitiesHubData> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "communities_hub_${acct.userId}"
        if (!forceRefresh) {
            communitiesHubCache.get(key)?.let { return Result.success(it) }
        }
        return communitiesHubCoalescer.run(key) {
            val payloads = LinkedHashMap<String, String>()
            var firstError: Throwable? = null
            coroutineScope {
                val joinedDeferred = async { client.fetchCommunitiesJoined(acct) }
                val exploreDeferred = async { client.fetchCommunitiesExplore(acct) }
                val joinedRes = joinedDeferred.await()
                val exploreRes = exploreDeferred.await()
                joinedRes.onSuccess { (op, body) -> payloads[op] = body }
                    .onFailure { if (firstError == null) firstError = it }
                exploreRes.onSuccess { (op, body) -> payloads[op] = body }
                    .onFailure { if (firstError == null) firstError = it }
            }

            var hub = withContext(Dispatchers.Default) { XGraphqlParser.parseCommunitiesHub(payloads) }

            // Escalate once to instant JS-bridge multi-operation live capture when direct GraphQL came back empty
            // or missed both joined and discovered lists due to rotated X operation names.
            if (hub.isEmpty || (hub.joined.isEmpty() && hub.discovered.isEmpty())) {
                val captured = client.fetchMatchingOperationsViaBrowserFallback(
                    account = acct,
                    pageUrl = "${com.bennybar.luli_for_reddit.core.XConstants.BASE_URL}/i/communities",
                    matchPredicate = { op ->
                        op.contains("Communit", ignoreCase = true) ||
                            op.contains("Membership", ignoreCase = true)
                    },
                    settleAfterFirstMs = 850L,
                    timeoutMs = 10_000L,
                    isComplete = { map ->
                        val hasJoined = map.keys.any {
                            it.contains("Membership", ignoreCase = true) ||
                                it.contains("UserCommunities", ignoreCase = true) ||
                                it.contains("TabBar", ignoreCase = true)
                        }
                        val hasExplore = map.keys.any {
                            it.contains("Explore", ignoreCase = true) ||
                                it.contains("Ranked", ignoreCase = true) ||
                                it.contains("MainPage", ignoreCase = true) ||
                                it.contains("Timeline", ignoreCase = true)
                        }
                        hasJoined && hasExplore
                    },
                )
                if (captured.isNotEmpty()) {
                    // Remember winning live operation names so subsequent loads stay on fast direct GraphQL!
                    captured.keys.firstOrNull {
                        it.contains("Membership", ignoreCase = true) ||
                            it.contains("UserCommunities", ignoreCase = true) ||
                            it.contains("TabBar", ignoreCase = true)
                    }?.let { client.registry.recordPreferredOperation(XEndpointRegistry.SLOT_COMMUNITIES_JOINED, it) }
                    captured.keys.firstOrNull {
                        it.contains("Explore", ignoreCase = true) ||
                            it.contains("Ranked", ignoreCase = true) ||
                            it.contains("MainPage", ignoreCase = true) ||
                            it.contains("Timeline", ignoreCase = true)
                    }?.let { client.registry.recordPreferredOperation(XEndpointRegistry.SLOT_COMMUNITIES_EXPLORE, it) }

                    payloads.putAll(captured)
                    hub = withContext(Dispatchers.Default) { XGraphqlParser.parseCommunitiesHub(payloads) }
                }
            }

            if (!hub.isEmpty) {
                rememberTweetSnapshots(hub.feedTweets)
                communitiesHubCache.put(key, hub)
                diskCache.write(key, AppJson.encodeToString(hub))
                return@run Result.success(hub)
            }
            if (payloads.isNotEmpty()) {
                Result.success(hub)
            } else {
                // Graceful fallback to disk snapshot if offline or temporarily rate-limited
                readCachedCommunitiesHub()?.let { return@run Result.success(it) }
                Result.failure(firstError ?: IllegalStateException("Could not load X Communities right now."))
            }
        }
    }

    suspend fun loadCommunities(forceRefresh: Boolean = false): Result<List<XCommunity>> =
        loadCommunitiesHub(forceRefresh = forceRefresh).map { it.allCommunities }

    suspend fun loadCommunityDetail(communityId: String): Result<XCommunity?> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val direct = client.fetchCommunityDetail(acct, communityId).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseCommunityDetail(raw) }
        }
        if (direct.isSuccess && direct.getOrNull() != null) return direct

        val captured = client.fetchMatchingOperationsViaBrowserFallback(
            account = acct,
            pageUrl = "${com.bennybar.luli_for_reddit.core.XConstants.BASE_URL}/i/communities/$communityId",
            matchPredicate = { it.contains("Communit", ignoreCase = true) },
            settleAfterFirstMs = 750L,
            isComplete = { map -> map.keys.any { it.contains("FetchOne", ignoreCase = true) || it.contains("Query", ignoreCase = true) } },
        )
        if (captured.isNotEmpty()) {
            val detail = withContext(Dispatchers.Default) {
                captured.values.firstNotNullOfOrNull { XGraphqlParser.parseCommunityDetail(it) }
            }
            if (detail != null) return Result.success(detail)
        }
        return direct
    }

    suspend fun loadCommunityTimeline(
        communityId: String,
        rankingMode: String = "Recency",
        cursor: String? = null,
        forceRefresh: Boolean = false,
    ): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "comm_${acct.userId}_${communityId}_${rankingMode}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            timelineCache.get(key)?.let { return Result.success(it) }
        }
        return timelineCoalescer.run(key) {
            val direct = client.fetchCommunityTweets(acct, communityId, rankingMode, cursor).mapCatchingCancellable { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
            }
            if (direct.isSuccess && (direct.getOrNull()?.tweets?.isNotEmpty() == true || !cursor.isNullOrBlank())) {
                direct.getOrNull()?.let { page ->
                    rememberTweetSnapshots(page.tweets)
                    if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) timelineCache.put(key, page)
                }
                return@run direct
            }
            if (cursor.isNullOrBlank()) {
                val captured = client.fetchMatchingOperationsViaBrowserFallback(
                    account = acct,
                    pageUrl = "${com.bennybar.luli_for_reddit.core.XConstants.BASE_URL}/i/communities/$communityId",
                    matchPredicate = { it.contains("Communit", ignoreCase = true) && it.contains("Timeline", ignoreCase = true) },
                    settleAfterFirstMs = 750L,
                    isComplete = { it.isNotEmpty() },
                )
                if (captured.isNotEmpty()) {
                    captured.keys.firstOrNull()?.let {
                        client.registry.recordPreferredOperation(XEndpointRegistry.SLOT_COMMUNITY_TWEETS, it)
                    }
                    val parsed = withContext(Dispatchers.Default) {
                        captured.values.map { XGraphqlParser.parseTimelinePage(it) }.firstOrNull { it.tweets.isNotEmpty() }
                    }
                    if (parsed != null) {
                        rememberTweetSnapshots(parsed.tweets)
                        timelineCache.put(key, parsed)
                        return@run Result.success(parsed)
                    }
                }
            }
            direct
        }
    }

    suspend fun setCommunityMembership(communityId: String, join: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setCommunityMembership(acct, communityId, join).onSuccess {
            communitiesHubCache.clear()
            diskCache.remove("communities_hub_${acct.userId}")
        }.map {}
    }

    // =========================================================================
    // Notifications & Direct Messages
    // =========================================================================

    suspend fun loadNotifications(tab: String = "all", cursor: String? = null): Result<Pair<List<XNotification>, String?>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchNotifications(acct, tab, cursor).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseNotifications(raw) }
        }.onSuccess { (items, _) ->
            items.forEach { n ->
                rememberUserSnapshots(n.actors)
                n.targetTweet?.let { rememberTweetSnapshot(it) }
            }
        }
    }

    suspend fun loadDmInbox(): Result<List<DmConversation>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchDmInbox(acct).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseDmInbox(raw, acct.userId) }
        }.onSuccess { convs ->
            convs.forEach { rememberUserSnapshots(it.participants) }
        }
    }

    fun readCachedDmConversation(conversationId: String): List<DmMessage>? {
        val acct = session.account ?: return null
        return dmConversationCache.get("dm_${acct.userId}_$conversationId")
    }

    suspend fun loadDmConversation(
        conversationId: String,
        maxId: String? = null,
        forceRefresh: Boolean = false,
    ): Result<List<DmMessage>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val cacheKey = "dm_${acct.userId}_$conversationId"
        if (!forceRefresh && maxId.isNullOrBlank()) {
            dmConversationCache.get(cacheKey)?.let { return Result.success(it) }
        }
        return client.fetchDmConversation(acct, conversationId, maxId).mapCatchingCancellable { raw ->
            withContext(Dispatchers.Default) {
                val (msgs, users) = XGraphqlSocialParser.parseDmConversationWithUsers(raw)
                rememberUserSnapshots(users)
                msgs
            }
        }.onSuccess { msgs ->
            if (maxId.isNullOrBlank()) {
                dmConversationCache.put(cacheKey, msgs)
            }
        }
    }

    suspend fun sendDmMessage(conversationId: String, text: String, mediaId: String? = null): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.sendDmMessage(acct, conversationId, text, mediaId).onSuccess {
            dmConversationCache.remove("dm_${acct.userId}_$conversationId")
        }.map {}
    }

    suspend fun markDmRead(conversationId: String, lastEventId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.markDmRead(acct, conversationId, lastEventId)
    }

    // =========================================================================
    // Mutations, Uploads, Polls & Native X Translation
    // =========================================================================

    suspend fun setLike(tweetId: String, like: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setLike(acct, tweetId, like)
    }

    suspend fun setRepost(tweetId: String, repost: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setRepost(acct, tweetId, repost)
    }

    suspend fun setBookmark(tweetId: String, bookmark: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setBookmark(acct, tweetId, bookmark).onSuccess {
            val key = bookmarksCacheKey(acct.userId, cursor = null)
            timelineCache.remove(key)
            if (!bookmark) {
                val cached = diskCache.read(key, maxAgeMillis = BOOKMARKS_DISK_TTL_MS)
                    ?.let { runCatching { AppJson.decodeFromJsonElement(TimelinePage.serializer(), it) }.getOrNull() }
                if (cached != null) {
                    val patched = cached.copy(tweets = cached.tweets.filterNot { it.id == tweetId })
                    diskCache.write(key, AppJson.encodeToString(patched))
                } else {
                    diskCache.remove(key)
                }
            } else {
                diskCache.remove(key)
            }
        }
    }

    suspend fun createTweet(
        text: String,
        replyToTweetId: String? = null,
        quoteTweetUrl: String? = null,
        mediaIds: List<String> = emptyList(),
        communityId: String? = null,
        conversationControl: String? = null,
    ): Result<Tweet?> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.createTweet(acct, text, replyToTweetId, quoteTweetUrl, mediaIds, communityId, conversationControl)
            .mapCatchingCancellable { raw -> withContext(Dispatchers.Default) { XGraphqlParser.parseCreatedTweet(raw) } }
    }

    suspend fun deleteTweet(tweetId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.deleteTweet(acct, tweetId).onSuccess {
            timelineCache.clear()
            threadCache.clear()
            tweetSnapshotCache.remove(tweetId)
            val bmKey = bookmarksCacheKey(acct.userId, cursor = null)
            val cached = diskCache.read(bmKey, maxAgeMillis = BOOKMARKS_DISK_TTL_MS)
                ?.let { runCatching { AppJson.decodeFromJsonElement(TimelinePage.serializer(), it) }.getOrNull() }
            if (cached != null && cached.tweets.any { it.id == tweetId }) {
                diskCache.write(bmKey, AppJson.encodeToString(cached.copy(tweets = cached.tweets.filterNot { it.id == tweetId })))
            }
        }
    }

    private suspend fun invalidateUserProfileCaches(userId: String, handle: String) {
        val clean = handle.trim().removePrefix("@").lowercase()
        if (clean.isNotBlank()) {
            userCache.remove("user_${userId}_$clean")
            userPreviewCache.remove("user_${userId}_$clean")
            diskCache.remove("user_${userId}_$clean")
        }
    }

    suspend fun setFollow(targetUserId: String, follow: Boolean, handle: String = ""): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setFollow(acct, targetUserId, follow, handle).onSuccess {
            invalidateUserProfileCaches(acct.userId, handle)
        }
    }

    suspend fun setMuteUser(targetUserId: String, handle: String, mute: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setMuteUser(acct, targetUserId, handle, mute).onSuccess {
            invalidateUserProfileCaches(acct.userId, handle)
        }
    }

    suspend fun setBlockUser(targetUserId: String, handle: String, block: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setBlockUser(acct, targetUserId, handle, block).onSuccess {
            invalidateUserProfileCaches(acct.userId, handle)
        }
    }

    suspend fun votePoll(tweetId: String, poll: Poll, choiceIndex: Int): Result<Poll> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.votePoll(
            account = acct,
            tweetId = tweetId,
            cardUri = poll.cardUri,
            choiceIndex = choiceIndex,
            choiceCount = poll.choices.size,
            cardNameOverride = poll.cardName,
        ).map { body -> XPollParser.mergeVoteResponse(poll, body, choiceIndex) }
    }

    suspend fun uploadMediaUri(
        resolver: ContentResolver,
        uri: Uri,
        forDm: Boolean = false,
        onProgress: ((Float) -> Unit)? = null,
    ): Result<String> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.mediaUploader.uploadUri(resolver, uri, acct, forDm, onProgress)
    }

    suspend fun translateTweetNative(tweetId: String, destinationLanguage: String): Result<Pair<String, String>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.translateTweetNative(acct, tweetId, destinationLanguage).mapCatchingCancellable { raw ->
            XGraphqlParser.parseNativeTranslation(raw) ?: error("Native X translation unavailable")
        }
    }

    // =========================================================================
    // Throwing UI convenience wrappers (for runCatching {} in Compose screens)
    // =========================================================================

    suspend fun homeTimeline(forYou: Boolean, cursor: String? = null, forceRefresh: Boolean = false): TimelinePage =
        if (forYou) loadHomeForYou(cursor, forceRefresh).getOrThrow() else loadHomeFollowing(cursor, forceRefresh).getOrThrow()

    suspend fun tweetDetail(
        tweetId: String,
        cursor: String? = null,
        rankingMode: String = "Relevance",
        forceRefresh: Boolean = false,
    ): ThreadConversation = loadThread(tweetId, cursor, rankingMode, forceRefresh).getOrThrow()

    suspend fun userByScreenName(handle: String, forceRefresh: Boolean = false): XUser =
        loadUserProfile(handle, forceRefresh).getOrThrow()

    suspend fun userByHandle(handle: String, forceRefresh: Boolean = false): XUser =
        loadUserProfile(handle, forceRefresh).getOrThrow()

    suspend fun userTimeline(
        userId: String,
        tab: String = "posts",
        cursor: String? = null,
        handle: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadUserTimeline(userId, tab, cursor, handle, forceRefresh = forceRefresh).getOrThrow()

    suspend fun userTweets(
        userId: String,
        cursor: String? = null,
        handle: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadUserTimeline(userId, "posts", cursor, handle, forceRefresh = forceRefresh).getOrThrow()

    suspend fun userReplies(
        userId: String,
        cursor: String? = null,
        handle: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadUserTimeline(userId, "replies", cursor, handle, forceRefresh = forceRefresh).getOrThrow()

    suspend fun userMedia(
        userId: String,
        cursor: String? = null,
        handle: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadUserTimeline(userId, "media", cursor, handle, forceRefresh = forceRefresh).getOrThrow()

    suspend fun userLikes(
        userId: String,
        cursor: String? = null,
        handle: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadUserTimeline(userId, "likes", cursor, handle, forceRefresh = forceRefresh).getOrThrow()

    suspend fun userHighlights(
        userId: String,
        cursor: String? = null,
        handle: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadUserTimeline(userId, "highlights", cursor, handle, forceRefresh = forceRefresh).getOrThrow()

    suspend fun muteUser(userId: String, mute: Boolean, handle: String = "") {
        setMuteUser(userId, handle, mute).getOrThrow()
    }

    suspend fun blockUser(userId: String, block: Boolean, handle: String = "") {
        setBlockUser(userId, handle, block).getOrThrow()
    }

    suspend fun bookmarks(cursor: String? = null, forceRefresh: Boolean = false): TimelinePage =
        loadBookmarks(cursor, forceRefresh).getOrThrow()

    suspend fun bookmarkFolders(cursor: String? = null): Pair<List<BookmarkFolder>, String?> =
        loadBookmarkFolders(cursor).getOrThrow()

    suspend fun bookmarkFolderTimeline(
        folderId: String,
        cursor: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadBookmarkFolderTimeline(folderId, cursor, forceRefresh).getOrThrow()

    suspend fun followList(
        userId: String,
        followers: Boolean,
        cursor: String? = null,
        handle: String? = null,
    ): Pair<List<XUser>, String?> = loadFollowList(userId, followers, cursor, handle).getOrThrow()

    suspend fun exploreTrends(forceRefresh: Boolean = false): List<TrendItem> =
        loadExploreTrends(forceRefresh).getOrThrow()

    suspend fun searchPeople(query: String, cursor: String? = null): List<XUser> =
        searchUsers(query, cursor).getOrThrow()

    suspend fun searchTypeahead(query: String): UniversalSearchSuggestions =
        fetchSearchSuggestions(query).getOrThrow()

    suspend fun myLists(forceRefresh: Boolean = false): List<XList> = loadMyLists(forceRefresh).getOrThrow()

    suspend fun listTimeline(listId: String, cursor: String? = null, forceRefresh: Boolean = false): TimelinePage =
        loadListTimeline(listId, cursor, forceRefresh).getOrThrow()

    suspend fun myCommunities(forceRefresh: Boolean = false): List<XCommunity> =
        loadCommunities(forceRefresh = forceRefresh).getOrThrow()

    suspend fun communitiesHub(forceRefresh: Boolean = false): CommunitiesHubData =
        loadCommunitiesHub(forceRefresh = forceRefresh).getOrThrow()

    suspend fun communityTimeline(
        communityId: String,
        rankingMode: String = "Recency",
        cursor: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadCommunityTimeline(communityId, rankingMode, cursor, forceRefresh).getOrThrow()

    suspend fun notifications(tab: String = "all", cursor: String? = null): List<XNotification> =
        loadNotifications(tab, cursor).getOrThrow().first

    suspend fun dmInbox(): List<DmConversation> = loadDmInbox().getOrThrow()

    suspend fun dmConversation(conversationId: String, maxId: String? = null, forceRefresh: Boolean = false): List<DmMessage> =
        loadDmConversation(conversationId, maxId, forceRefresh = forceRefresh).getOrThrow()

    suspend fun sendDm(conversationId: String, text: String, mediaId: String? = null) {
        sendDmMessage(conversationId, text, mediaId).getOrThrow()
    }

    companion object {
        internal const val REST_SEARCH_CURSOR_PREFIX = "rest:"
        internal const val BOOKMARKS_DISK_TTL_MS = 7L * 24 * 60 * 60 * 1000L
        internal const val COMMUNITIES_DISK_TTL_MS = 24L * 60 * 60 * 1000L
        internal const val TRENDS_DISK_TTL_MS = 6L * 60 * 60 * 1000L
        internal const val PROFILE_DISK_TTL_MS = 24L * 60 * 60 * 1000L
        internal const val PROFILE_TIMELINE_DISK_TTL_MS = 12L * 60 * 60 * 1000L
        internal const val THREAD_DISK_TTL_MS = 6L * 60 * 60 * 1000L

        internal val PROFILE_LIVE_CAPTURE_OPS = setOf(
            "UserTweets",
            "UserTweetsAndReplies",
            "UserHighlightsTweets",
            "UserMedia",
            "Likes",
        )

        /** Nulls out blank, repeated, or empty-tail cursors so pagination terminates cleanly at the end of a feed. */
        internal fun sanitizeNextCursor(page: TimelinePage, requestedCursor: String?): TimelinePage {
            val next = page.bottomCursor?.trim().orEmpty()
            val repeatedOrEmptyTail = !requestedCursor.isNullOrBlank() &&
                (next == requestedCursor.trim() || page.tweets.isEmpty())
            return if (next.isBlank() || repeatedOrEmptyTail) {
                page.copy(bottomCursor = null)
            } else {
                page
            }
        }

        /** Scores how complete a cached [XUser] object is so sparse stubs never overwrite full profiles. */
        internal fun userRichnessScore(user: XUser): Int {
            var score = 0
            if (user.id.isNotBlank()) score += 2
            if (user.displayName.isNotBlank()) score += 1
            if (user.avatarUrl.isNotBlank()) score += 1
            if (user.bannerUrl.isNotBlank()) score += 2
            if (user.bio.isNotBlank()) score += 2
            if (user.bioLinks.isNotEmpty()) score += 1
            if (user.followersCount > 0L || user.followingCount > 0L || user.tweetsCount > 0L) score += 2
            if (user.joinedLabel.isNotBlank()) score += 1
            return score
        }

        /**
         * Decides whether a timeline/search request should escalate to the Layer-3 single-pass
         * live capture safety net:
         * - Never on pagination (`!isFirstPage`).
         * - Always if Layer 1+2 direct GraphQL failed on page 1.
         * - On page 1 empty responses ONLY when the operation is not yet verified (prevents stale
         *   unverified endpoints from hiding results while verified empty tabs return immediately).
         */
        internal fun shouldEscalateToLiveCapture(
            isFirstPage: Boolean,
            isOperationVerified: Boolean,
            primarySucceeded: Boolean,
            parsedCount: Int,
            alwaysEscalateOnEmptyFirstPage: Boolean = false,
        ): Boolean {
            if (!isFirstPage) return false
            if (!primarySucceeded) return true
            if (parsedCount > 0) return false
            return alwaysEscalateOnEmptyFirstPage || !isOperationVerified
        }

        internal fun bookmarksCacheKey(userId: String, cursor: String?): String =
            "bookmarks_${userId}_${cursor.orEmpty()}"

        internal fun buildProfileFallbackQuery(handle: String, tab: String): String? {
            val clean = handle.trim().removePrefix("@")
            if (clean.isBlank()) return null
            return when (tab.lowercase()) {
                "replies" -> "from:$clean filter:replies"
                "media" -> "from:$clean filter:media"
                else -> null
            }
        }
    }
}
