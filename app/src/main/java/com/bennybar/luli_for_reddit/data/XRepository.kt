package com.bennybar.luli_for_reddit.data

import android.content.ContentResolver
import android.net.Uri
import com.bennybar.luli_for_reddit.auth.SessionManager
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.net.BoundedTtlCache
import com.bennybar.luli_for_reddit.core.net.RequestCoalescer
import com.bennybar.luli_for_reddit.core.net.ResponseCache
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

/**
 * High-level X data repository bridging [XClient], [XGraphqlParser], [XPollParser],
 * in-memory [BoundedTtlCache] + [RequestCoalescer], and disk [ResponseCache].
 *
 * Uses 100% first-party X endpoints (with first-party X-to-X fallbacks such as
 * `SearchTimeline` -> `adaptive.json`, `TweetDetail` -> `TweetResultByRestId`,
 * `ListsManagementPageTimeline` -> `lists/list.json`) and ZERO third-party proxies.
 */
class XRepository(
    val client: XClient,
    private val session: SessionManager,
    private val diskCache: ResponseCache,
) {
    private val timelineCache = BoundedTtlCache<String, TimelinePage>(maxEntries = 32, ttlMs = 3 * 60 * 1000L)
    private val threadCache = BoundedTtlCache<String, ThreadConversation>(maxEntries = 32, ttlMs = 2 * 60 * 1000L)
    private val userCache = BoundedTtlCache<String, XUser>(maxEntries = 64, ttlMs = 10 * 60 * 1000L)
    private val trendsCache = BoundedTtlCache<String, List<TrendItem>>(maxEntries = 4, ttlMs = 5 * 60 * 1000L)
    private val tweetCoalescer = RequestCoalescer<String, ThreadConversation>()
    private val profileCoalescer = RequestCoalescer<String, XUser>()

    private fun requireAccount(): XAccountSession =
        session.account ?: error("Sign in to X to continue.")

    fun clearCaches() {
        timelineCache.clear()
        threadCache.clear()
        userCache.clear()
        trendsCache.clear()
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
        return client.fetchHomeForYou(acct, cursor, forceNetwork = forceRefresh).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
        }.onSuccess { page ->
            if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) {
                timelineCache.put(key, page)
                diskCache.write(key, AppJson.encodeToString(page))
            }
        }
    }

    suspend fun loadHomeFollowing(cursor: String? = null, forceRefresh: Boolean = false): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "home_following_${acct.userId}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            timelineCache.get(key)?.let { return Result.success(it) }
        }
        return client.fetchHomeFollowing(acct, cursor, forceNetwork = forceRefresh).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
        }.onSuccess { page ->
            if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) {
                timelineCache.put(key, page)
                diskCache.write(key, AppJson.encodeToString(page))
            }
        }
    }

    suspend fun readCachedHome(following: Boolean): TimelinePage? {
        val acct = session.account ?: return null
        val key = (if (following) "home_following_" else "home_foryou_") + acct.userId + "_"
        timelineCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = 24 * 60 * 60 * 1000L) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(TimelinePage.serializer(), elem) }.getOrNull()
    }

    // =========================================================================
    // Tweet Detail & Threads
    // =========================================================================

    suspend fun loadThread(
        tweetId: String,
        cursor: String? = null,
        rankingMode: String = "Relevance",
        forceRefresh: Boolean = false,
    ): Result<ThreadConversation> {
        val acct = session.account
        if (acct == null) {
            // Signed-out deep link: direct first-party X Guest Token single-tweet read
            return client.fetchTweetWithGuestToken(tweetId).mapCatching { raw ->
                val tweet = withContext(Dispatchers.Default) { XGraphqlParser.parseSingleTweetResult(raw) }
                    ?: error("Post could not be loaded.")
                ThreadConversation(focalTweet = tweet)
            }
        }
        val cacheKey = "thread_${acct.userId}_${tweetId}_${rankingMode}_${cursor.orEmpty()}"
        if (!forceRefresh && cursor.isNullOrBlank()) {
            threadCache.get(cacheKey)?.let { return Result.success(it) }
        }
        return tweetCoalescer.run(cacheKey) {
            val detail = client.fetchTweetDetail(acct, tweetId, cursor, rankingMode, forceNetwork = forceRefresh)
                .mapCatching { raw ->
                    withContext(Dispatchers.Default) { XGraphqlParser.parseThreadConversation(raw, tweetId) }
                }
            if (detail.isSuccess && (detail.getOrNull()?.focalTweet != null || !cursor.isNullOrBlank())) {
                detail.getOrNull()?.let { if (cursor.isNullOrBlank()) threadCache.put(cacheKey, it) }
                detail
            } else {
                // First-party fallback: TweetResultByRestId so the focal post still loads
                client.fetchTweetByRestId(acct, tweetId).mapCatching { raw ->
                    val single = withContext(Dispatchers.Default) { XGraphqlParser.parseSingleTweetResult(raw) }
                        ?: throw (detail.exceptionOrNull() ?: IllegalStateException("Post not found"))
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

    suspend fun loadUserProfile(handle: String, forceRefresh: Boolean = false): Result<XUser> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val clean = handle.trim().removePrefix("@")
        val key = "user_${acct.userId}_${clean.lowercase()}"
        if (!forceRefresh) userCache.get(key)?.let { return Result.success(it) }
        return profileCoalescer.run(key) {
            client.fetchUserByScreenName(acct, clean).mapCatching { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseUserProfile(raw) }
                    ?: error("Could not find @$clean on X.")
            }.onSuccess { userCache.put(key, it) }
        }
    }

    suspend fun loadUserTimeline(
        userId: String,
        tab: String, // "posts", "replies", "media", "likes", "highlights"
        cursor: String? = null,
        handle: String? = null,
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
        val wasVerifiedBefore = client.registry.isOperationVerified(op)
        // Layer 1 + Layer 2: Fast direct GraphQL with automatic OkHttp manifest + txId resync on 404.
        val primary = client.fetchUserTimeline(
            account = acct,
            userId = userId,
            operationName = op,
            cursor = cursor,
            handle = handle,
            useFastClient = isFirstPage,
            allowBrowserHeal = false,
        ).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
        }

        val parsedCount = primary.getOrNull()?.tweets?.size ?: 0
        val isVerifiedNow = wasVerifiedBefore || client.registry.isOperationVerified(op)
        // Layer 3 safety net (page 1 only): single-pass live capture returns real posts AND caches live schema.
        if (shouldEscalateToLiveCapture(
                isFirstPage = isFirstPage,
                isOperationVerified = isVerifiedNow,
                primarySucceeded = primary.isSuccess,
                parsedCount = parsedCount,
            ) && !handle.isNullOrBlank() && op in PROFILE_LIVE_CAPTURE_OPS
        ) {
            val tabUrl = com.bennybar.luli_for_reddit.core.net.XClient.profileTabUrl(handle, op)
            val captured = client.fetchOperationViaBrowserFallback(acct, op, tabUrl).mapCatching { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
            }
            val capturedTweets = captured.getOrNull()?.tweets
            if (captured.isSuccess && (!capturedTweets.isNullOrEmpty() || primary.isFailure)) {
                return captured
            }
        }
        return primary
    }

    suspend fun loadBookmarks(cursor: String? = null, forceRefresh: Boolean = false): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = bookmarksCacheKey(acct.userId, cursor)
        if (!forceRefresh && cursor.isNullOrBlank()) timelineCache.get(key)?.let { return Result.success(it) }
        val res = client.fetchBookmarks(acct, cursor).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
        }
        return res.onSuccess { page ->
            if (cursor.isNullOrBlank()) {
                if (page.tweets.isNotEmpty()) timelineCache.put(key, page)
                diskCache.write(key, AppJson.encodeToString(page))
            }
        }.recoverCatching { err ->
            if (cursor.isNullOrBlank()) {
                readCachedBookmarks()?.let { return@recoverCatching it }
            }
            throw err
        }
    }

    suspend fun readCachedBookmarks(): TimelinePage? {
        val acct = session.account ?: return null
        val key = bookmarksCacheKey(acct.userId, cursor = null)
        timelineCache.get(key)?.let { return it }
        val elem = diskCache.read(key, maxAgeMillis = BOOKMARKS_DISK_TTL_MS) ?: return null
        return runCatching { AppJson.decodeFromJsonElement(TimelinePage.serializer(), elem) }.getOrNull()
    }

    // =========================================================================
    // Search, Typeahead & Trends
    // =========================================================================

    suspend fun loadExploreTrends(forceRefresh: Boolean = false): Result<List<TrendItem>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val key = "trends_${acct.userId}"
        if (!forceRefresh) trendsCache.get(key)?.let { return Result.success(it) }
        return client.fetchExploreTrends(acct).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseExploreTrends(raw) }
        }.onSuccess { if (it.isNotEmpty()) trendsCache.put(key, it) }
    }

    suspend fun searchTweets(query: String, tab: SearchTab, cursor: String? = null): Result<TimelinePage> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }

        // If paginating from a legacy REST cursor, stay on REST directly.
        if (cursor != null && cursor.startsWith(REST_SEARCH_CURSOR_PREFIX)) {
            val rawCursor = cursor.removePrefix(REST_SEARCH_CURSOR_PREFIX)
            return fetchAdaptiveSearchTweets(acct, query, tab, rawCursor)
        }

        val isFirstPage = cursor.isNullOrBlank()
        val wasVerifiedBefore = client.registry.isOperationVerified("SearchTimeline")
        // Layer 1 + Layer 2: Fast manifest-backed GraphQL with automatic OkHttp 404 manifest + txId resync.
        val primary = client.searchTimeline(acct, query, tab.product, cursor, allowBrowserHeal = false).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
        }

        val parsedCount = primary.getOrNull()?.tweets?.size ?: 0
        val isVerifiedNow = wasVerifiedBefore || client.registry.isOperationVerified("SearchTimeline")
        // Layer 3 safety net (page 1 only): single-pass live capture returns real tweets AND caches live SearchTimeline schema.
        if (shouldEscalateToLiveCapture(
                isFirstPage = isFirstPage,
                isOperationVerified = isVerifiedNow,
                primarySucceeded = primary.isSuccess,
                parsedCount = parsedCount,
            )
        ) {
            val searchUrl = com.bennybar.luli_for_reddit.core.net.XClient.searchPageUrl(query, tab.product)
            val captured = client.fetchOperationViaBrowserFallback(acct, "SearchTimeline", searchUrl).mapCatching { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
            }
            val capturedTweets = captured.getOrNull()?.tweets
            if (captured.isSuccess && (!capturedTweets.isNullOrEmpty() || primary.isFailure)) {
                return captured
            }
        }
        return primary
    }

    private suspend fun fetchAdaptiveSearchTweets(
        acct: XAccountSession,
        query: String,
        tab: SearchTab,
        cursor: String?,
    ): Result<TimelinePage> = client.searchAdaptiveFallback(acct, query, tab.product, cursor).mapCatching { raw ->
        val page = withContext(Dispatchers.Default) { XGraphqlParser.parseAdaptiveSearch(raw).first }
        page.copy(bottomCursor = page.bottomCursor?.takeIf { it.isNotBlank() }?.let { "$REST_SEARCH_CURSOR_PREFIX$it" })
    }

    suspend fun searchUsers(query: String, cursor: String? = null): Result<List<XUser>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val isFirstPage = cursor.isNullOrBlank()
        val wasVerifiedBefore = client.registry.isOperationVerified("SearchTimeline")
        val primary = client.searchTimeline(acct, query, "People", cursor, allowBrowserHeal = false).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseUsersTimeline(raw) }
        }
        val primaryUsers = primary.getOrNull().orEmpty()
        if (primary.isSuccess && primaryUsers.isNotEmpty()) return primary

        val isVerifiedNow = wasVerifiedBefore || client.registry.isOperationVerified("SearchTimeline")
        if (shouldEscalateToLiveCapture(
                isFirstPage = isFirstPage,
                isOperationVerified = isVerifiedNow,
                primarySucceeded = primary.isSuccess,
                parsedCount = primaryUsers.size,
            )
        ) {
            val searchUrl = com.bennybar.luli_for_reddit.core.net.XClient.searchPageUrl(query, "People")
            val captured = client.fetchOperationViaBrowserFallback(acct, "SearchTimeline", searchUrl).mapCatching { raw ->
                withContext(Dispatchers.Default) { XGraphqlParser.parseUsersTimeline(raw) }
            }
            if (captured.isSuccess && captured.getOrNull().orEmpty().isNotEmpty()) return captured
        }

        val typeahead = client.fetchTypeahead(acct, query).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTypeahead(raw).users }
        }
        return if (typeahead.isSuccess && typeahead.getOrNull().orEmpty().isNotEmpty()) typeahead
        else if (primary.isSuccess) primary
        else typeahead
    }

    suspend fun fetchSearchSuggestions(query: String): Result<UniversalSearchSuggestions> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        if (query.isBlank()) return Result.success(UniversalSearchSuggestions())
        return client.fetchTypeahead(acct, query).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTypeahead(raw) }
        }
    }

    // =========================================================================
    // X Lists & X Communities
    // =========================================================================

    suspend fun loadMyLists(): Result<List<XList>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        val gql = client.fetchListsManagement(acct).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseLists(raw) }
        }
        if (gql.isSuccess && gql.getOrNull().orEmpty().isNotEmpty()) return gql
        return client.fetchOwnedListsRest(acct).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseLists(raw) }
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
        return client.fetchListTweets(acct, listId, cursor).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
        }.onSuccess { page ->
            if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) timelineCache.put(key, page)
        }
    }

    suspend fun createList(name: String, description: String, isPrivate: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.createList(acct, name, description, isPrivate).map {}
    }

    suspend fun deleteList(listId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.deleteList(acct, listId).map {}
    }

    suspend fun setListMember(listId: String, userId: String, add: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setListMember(acct, listId, userId, add).map {}
    }

    suspend fun loadCommunities(): Result<List<XCommunity>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchCommunitiesExplore(acct).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseCommunities(raw) }
        }
    }

    suspend fun loadCommunityDetail(communityId: String): Result<XCommunity?> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchCommunityDetail(acct, communityId).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseCommunityDetail(raw) }
        }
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
        return client.fetchCommunityTweets(acct, communityId, rankingMode, cursor).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseTimelinePage(raw) }
        }.onSuccess { page ->
            if (cursor.isNullOrBlank() && page.tweets.isNotEmpty()) timelineCache.put(key, page)
        }
    }

    suspend fun setCommunityMembership(communityId: String, join: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setCommunityMembership(acct, communityId, join).map {}
    }

    // =========================================================================
    // Notifications & Direct Messages
    // =========================================================================

    suspend fun loadNotifications(tab: String = "all", cursor: String? = null): Result<Pair<List<XNotification>, String?>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchNotifications(acct, tab, cursor).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseNotifications(raw) }
        }
    }

    suspend fun loadDmInbox(): Result<List<DmConversation>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchDmInbox(acct).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseDmInbox(raw, acct.userId) }
        }
    }

    suspend fun loadDmConversation(conversationId: String, maxId: String? = null): Result<List<DmMessage>> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.fetchDmConversation(acct, conversationId, maxId).mapCatching { raw ->
            withContext(Dispatchers.Default) { XGraphqlParser.parseDmConversationMessages(raw) }
        }
    }

    suspend fun sendDmMessage(conversationId: String, text: String, mediaId: String? = null): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.sendDmMessage(acct, conversationId, text, mediaId).map {}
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
            .mapCatching { raw -> withContext(Dispatchers.Default) { XGraphqlParser.parseCreatedTweet(raw) } }
    }

    suspend fun deleteTweet(tweetId: String): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.deleteTweet(acct, tweetId)
    }

    suspend fun setFollow(targetUserId: String, follow: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setFollow(acct, targetUserId, follow)
    }

    suspend fun setMuteUser(targetUserId: String, handle: String, mute: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setMuteUser(acct, targetUserId, handle, mute)
    }

    suspend fun setBlockUser(targetUserId: String, handle: String, block: Boolean): Result<Unit> {
        val acct = runCatching { requireAccount() }.getOrElse { return Result.failure(it) }
        return client.setBlockUser(acct, targetUserId, handle, block)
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
        return client.translateTweetNative(acct, tweetId, destinationLanguage).mapCatching { raw ->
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

    suspend fun userTimeline(userId: String, tab: String = "posts", cursor: String? = null, handle: String? = null): TimelinePage =
        loadUserTimeline(userId, tab, cursor, handle).getOrThrow()

    suspend fun userTweets(userId: String, cursor: String? = null, handle: String? = null): TimelinePage =
        loadUserTimeline(userId, "posts", cursor, handle).getOrThrow()

    suspend fun userReplies(userId: String, cursor: String? = null, handle: String? = null): TimelinePage =
        loadUserTimeline(userId, "replies", cursor, handle).getOrThrow()

    suspend fun userMedia(userId: String, cursor: String? = null, handle: String? = null): TimelinePage =
        loadUserTimeline(userId, "media", cursor, handle).getOrThrow()

    suspend fun userLikes(userId: String, cursor: String? = null, handle: String? = null): TimelinePage =
        loadUserTimeline(userId, "likes", cursor, handle).getOrThrow()

    suspend fun userHighlights(userId: String, cursor: String? = null, handle: String? = null): TimelinePage =
        loadUserTimeline(userId, "highlights", cursor, handle).getOrThrow()

    suspend fun muteUser(userId: String, mute: Boolean) {
        setMuteUser(userId, "", mute).getOrThrow()
    }

    suspend fun blockUser(userId: String, block: Boolean) {
        setBlockUser(userId, "", block).getOrThrow()
    }

    suspend fun bookmarks(cursor: String? = null, forceRefresh: Boolean = false): TimelinePage =
        loadBookmarks(cursor, forceRefresh).getOrThrow()

    suspend fun exploreTrends(forceRefresh: Boolean = false): List<TrendItem> =
        loadExploreTrends(forceRefresh).getOrThrow()

    suspend fun searchPeople(query: String, cursor: String? = null): List<XUser> =
        searchUsers(query, cursor).getOrThrow()

    suspend fun searchTypeahead(query: String): UniversalSearchSuggestions =
        fetchSearchSuggestions(query).getOrThrow()

    suspend fun myLists(): List<XList> = loadMyLists().getOrThrow()

    suspend fun listTimeline(listId: String, cursor: String? = null, forceRefresh: Boolean = false): TimelinePage =
        loadListTimeline(listId, cursor, forceRefresh).getOrThrow()

    suspend fun myCommunities(): List<XCommunity> = loadCommunities().getOrThrow()

    suspend fun communityTimeline(
        communityId: String,
        rankingMode: String = "Recency",
        cursor: String? = null,
        forceRefresh: Boolean = false,
    ): TimelinePage = loadCommunityTimeline(communityId, rankingMode, cursor, forceRefresh).getOrThrow()

    suspend fun notifications(tab: String = "all", cursor: String? = null): List<XNotification> =
        loadNotifications(tab, cursor).getOrThrow().first

    suspend fun dmInbox(): List<DmConversation> = loadDmInbox().getOrThrow()

    suspend fun dmConversation(conversationId: String, maxId: String? = null): List<DmMessage> =
        loadDmConversation(conversationId, maxId).getOrThrow()

    suspend fun sendDm(conversationId: String, text: String, mediaId: String? = null) {
        sendDmMessage(conversationId, text, mediaId).getOrThrow()
    }

    companion object {
        internal const val REST_SEARCH_CURSOR_PREFIX = "rest:"
        internal const val BOOKMARKS_DISK_TTL_MS = 7L * 24 * 60 * 60 * 1000L

        internal val PROFILE_LIVE_CAPTURE_OPS = setOf(
            "UserTweets",
            "UserTweetsAndReplies",
            "UserHighlightsTweets",
            "UserMedia",
            "Likes",
        )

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
        ): Boolean {
            if (!isFirstPage) return false
            if (!primarySucceeded) return true
            return parsedCount == 0 && !isOperationVerified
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
