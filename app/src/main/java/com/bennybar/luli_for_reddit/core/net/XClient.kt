package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.storage.SecureStore
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 100% direct first-party X GraphQL, REST v1.1/v2, CAPI Poll, and Guest Token HTTP client.
 *
 * Delegates low-level transport, self-healing, cookie syncing, and rate-limit enforcement
 * to [XClientTransport] while exposing cohesive domain endpoint operations.
 */
class XClient(
    httpClient: OkHttpClient,
    secureStore: SecureStore,
    val registry: XEndpointRegistry,
    val txIdProvider: XClientTransactionIdProvider,
    val rateLimitTracker: XRateLimitTracker,
    val mediaUploader: XMediaUploader,
    val browserIdentity: XBrowserIdentity = XBrowserIdentity.fromDefaultUserAgent(""),
    val pacer: XRequestPacer = XRequestPacer(),
    onRateLimitUpdate: ((RateLimit) -> Unit)? = null,
) {
    private val transport = XClientTransport(
        httpClient = httpClient,
        secureStore = secureStore,
        registry = registry,
        txIdProvider = txIdProvider,
        rateLimitTracker = rateLimitTracker,
        browserIdentity = browserIdentity,
        pacer = pacer,
        onRateLimitUpdate = onRateLimitUpdate,
    )

    /** Registers a callback invoked when response `Set-Cookie` headers rotate cookies/ct0. */
    fun setOnAccountCookiesUpdated(cb: ((XAccountSession) -> Unit)?) {
        transport.onAccountCookiesUpdated = cb
    }

    /** Called by SessionManager whenever the active account changes or signs out. */
    fun setActiveAccount(account: XAccountSession?) = transport.setActiveAccount(account)

    /** Updates refreshed cookies for the already-active account without invalidating in-flight requests. */
    fun refreshActiveCookies(account: XAccountSession) = transport.refreshActiveCookies(account)

    fun invalidateSession() = transport.invalidateSession()

    fun activeAccount(): XAccountSession? = transport.activeAccount()

    fun currentGeneration(): Int = transport.currentGeneration()

    // =========================================================================
    // Timelines & Feeds
    // =========================================================================

    suspend fun fetchHomeForYou(
        account: XAccountSession,
        cursor: String? = null,
        count: Int = 20,
        forceNetwork: Boolean = false,
    ): Result<String> {
        val vars = JSONObject()
            .put("count", count)
            .put("includePromotedContent", false)
            .put("latestControlAvailable", true)
            .put("requestContext", if (cursor.isNullOrBlank()) "launch" else "ptr")
            .put("withCommunity", true)
            .put("seenTweetIds", JSONArray())
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val getRes = transport.executeGraphqlGet("HomeTimeline", vars, account, forceNetwork = forceNetwork)
        val err = getRes.exceptionOrNull()
        if (err is XApiException.NotFoundOrInvalidTxId || (err is XApiException && err.httpCode == 405)) {
            val postRes = transport.executeGraphqlPost("HomeTimeline", vars, account, allowSelfHeal = false, forceHttpMethod = true)
            if (postRes.isSuccess) registry.recordMethod("HomeTimeline", "POST")
            return postRes
        }
        return getRes
    }

    suspend fun fetchHomeFollowing(
        account: XAccountSession,
        cursor: String? = null,
        count: Int = 20,
        forceNetwork: Boolean = false,
    ): Result<String> {
        val vars = JSONObject()
            .put("count", count)
            .put("includePromotedContent", false)
            .put("latestControlAvailable", true)
            .put("requestContext", if (cursor.isNullOrBlank()) "launch" else "ptr")
            .put("seenTweetIds", JSONArray())
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val getRes = transport.executeGraphqlGet("HomeLatestTimeline", vars, account, forceNetwork = forceNetwork)
        val err = getRes.exceptionOrNull()
        if (err is XApiException.NotFoundOrInvalidTxId || (err is XApiException && err.httpCode == 405)) {
            val postRes = transport.executeGraphqlPost("HomeLatestTimeline", vars, account, allowSelfHeal = false, forceHttpMethod = true)
            if (postRes.isSuccess) registry.recordMethod("HomeLatestTimeline", "POST")
            return postRes
        }
        return getRes
    }

    // =========================================================================
    // Tweet Detail & Thread
    // =========================================================================

    suspend fun fetchTweetDetail(
        account: XAccountSession,
        tweetId: String,
        cursor: String? = null,
        rankingMode: String = "Relevance",
        forceNetwork: Boolean = false,
    ): Result<String> {
        val vars = JSONObject()
            .put("focalTweetId", tweetId)
            .put("referrer", "profile")
            .put("with_rux_injections", false)
            .put("rankingMode", rankingMode)
            .put("includePromotedContent", false)
            .put("withCommunity", true)
            .put("withQuickPromoteEligibilityTweetFields", true)
            .put("withBirdwatchNotes", true)
            .put("withVoice", true)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlGet(
            operationName = "TweetDetail",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/status/$tweetId",
            forceNetwork = forceNetwork,
        )
    }

    suspend fun fetchTweetByRestId(
        account: XAccountSession,
        tweetId: String,
    ): Result<String> {
        val vars = JSONObject()
            .put("tweetId", tweetId)
            .put("withCommunity", true)
            .put("includePromotedContent", false)
            .put("withVoice", true)
        return transport.executeGraphqlGet("TweetResultByRestId", vars, account, useFastClient = true)
    }

    /** First-party X Guest Token single-tweet fetch for signed-out deep links (zero third-party proxies). */
    suspend fun fetchTweetWithGuestToken(tweetId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val token = transport.ensureGuestToken() ?: error("Unable to obtain X guest token")
            val resolved = registry.resolve("TweetResultByRestId")
            val path = "/graphql/${resolved.queryId}/${resolved.operationName}"
            val vars = JSONObject()
                .put("tweetId", tweetId)
                .put("withCommunity", false)
                .put("includePromotedContent", false)
                .put("withVoice", false)
            val urlBuilder = "https://api.x.com$path".toHttpUrl().newBuilder()
                .addQueryParameter("variables", vars.toString())
                .addQueryParameter("features", resolved.featuresJson)
            XConstants.fieldTogglesFor("TweetResultByRestId")?.let {
                urlBuilder.addQueryParameter("fieldToggles", it)
            }
            val txId = txIdProvider.generate("GET", path)
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
                .header("x-guest-token", token)
                .header("x-client-transaction-id", txId)
                .header("User-Agent", XConstants.WEB_USER_AGENT)
                .header("Accept", "*/*")
                .get()
                .build()
            transport.fastClient.await(req).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("Guest tweet fetch failed (HTTP ${resp.code})")
                body
            }
        }
    }

    // =========================================================================
    // Users & Profiles
    // =========================================================================

    suspend fun fetchViewer(account: XAccountSession): Result<String> {
        val vars = JSONObject().put("withCommunitiesMemberships", true)
        return transport.executeGraphqlGet("Viewer", vars, account, useFastClient = true)
    }

    suspend fun fetchUserByScreenName(account: XAccountSession, handle: String): Result<String> {
        val clean = handle.trim().removePrefix("@")
        val encoded = java.net.URLEncoder.encode(clean, "UTF-8")
        val vars = JSONObject()
            .put("screen_name", clean)
            .put("withGrokTranslatedBio", false)
        return transport.executeGraphqlGet(
            operationName = "UserByScreenName",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/$encoded",
        )
    }

    suspend fun fetchUserByRestId(account: XAccountSession, userId: String): Result<String> {
        val vars = JSONObject()
            .put("userId", userId)
        return transport.executeGraphqlGet("UserByRestId", vars, account)
    }

    suspend fun fetchUserTimeline(
        account: XAccountSession,
        userId: String,
        operationName: String,
        cursor: String? = null,
        count: Int = 20,
        handle: String? = null,
        useFastClient: Boolean = false,
        allowBrowserHeal: Boolean = true,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
        forceNetwork: Boolean = false,
    ): Result<String> {
        val vars = JSONObject()
            .put("userId", userId)
            .put("count", count)
            .put("includePromotedContent", false)
            .put("withVoice", true)
        when (operationName) {
            "UserTweets" -> {
                vars.put("withQuickPromoteEligibilityTweetFields", true)
            }
            "UserTweetsAndReplies" -> {
                vars.put("withCommunity", true)
            }
            "UserMedia" -> {
                vars.put("withClientEventToken", false)
                vars.put("withBirdwatchNotes", false)
            }
            "Likes" -> {
                vars.put("withClientEventToken", false)
                vars.put("withBirdwatchNotes", false)
            }
            "UserHighlightsTweets" -> Unit
        }
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val referer = handle?.takeIf { it.isNotBlank() }?.let { profileTabUrl(it, operationName) }
        return transport.executeGraphqlGet(
            operationName = operationName,
            variables = vars,
            account = account,
            refererOverride = referer,
            useFastClient = useFastClient,
            forceNetwork = forceNetwork,
            allowBrowserHeal = allowBrowserHeal,
            priority = priority,
        )
    }

    suspend fun fetchBookmarks(
        account: XAccountSession,
        cursor: String? = null,
        count: Int = 20,
        forceNetwork: Boolean = false,
        allowBrowserHeal: Boolean = true,
    ): Result<String> {
        val vars = JSONObject()
            .put("count", count)
            .put("includePromotedContent", false)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlGet(
            operationName = "Bookmarks",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks",
            forceNetwork = forceNetwork,
            allowBrowserHeal = allowBrowserHeal,
        )
    }

    suspend fun fetchUserFollowList(
        account: XAccountSession,
        userId: String,
        followers: Boolean,
        cursor: String? = null,
        count: Int = 40,
        handle: String? = null,
    ): Result<String> {
        val op = if (followers) "Followers" else "Following"
        val vars = JSONObject()
            .put("userId", userId)
            .put("count", count)
            .put("includePromotedContent", false)
            .put("withGrokTranslatedBio", false)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val suffix = if (followers) "/followers" else "/following"
        val referer = handle?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() }?.let {
            val encoded = java.net.URLEncoder.encode(it, "UTF-8")
            "${XConstants.BASE_URL}/$encoded$suffix"
        }
        return transport.executeGraphqlGet(
            operationName = op,
            variables = vars,
            account = account,
            refererOverride = referer,
            useFastClient = true,
        )
    }

    suspend fun fetchBookmarkFolders(
        account: XAccountSession,
        cursor: String? = null,
    ): Result<String> {
        val vars = JSONObject()
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlGet(
            operationName = "BookmarkFoldersSlice",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks",
            useFastClient = true,
        )
    }

    suspend fun fetchBookmarkFolderTimeline(
        account: XAccountSession,
        folderId: String,
        cursor: String? = null,
        count: Int = 20,
        forceNetwork: Boolean = false,
    ): Result<String> {
        val vars = JSONObject()
            .put("bookmark_collection_id", folderId)
            .put("count", count)
            .put("includePromotedContent", false)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlGet(
            operationName = "BookmarkFolderTimeline",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks/$folderId",
            forceNetwork = forceNetwork,
        )
    }

    suspend fun createBookmarkFolder(account: XAccountSession, name: String): Result<String> {
        val vars = JSONObject().put("name", name.trim())
        return transport.executeGraphqlPost(
            operationName = "createBookmarkFolder",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks",
        )
    }

    suspend fun addTweetToBookmarkFolder(
        account: XAccountSession,
        folderId: String,
        tweetId: String,
    ): Result<String> {
        val vars = JSONObject()
            .put("bookmark_collection_id", folderId)
            .put("tweet_id", tweetId)
        return transport.executeGraphqlPost(
            operationName = "bookmarkTweetToFolder",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks",
        )
    }

    suspend fun removeTweetFromBookmarkFolder(
        account: XAccountSession,
        folderId: String,
        tweetId: String,
    ): Result<String> {
        val vars = JSONObject()
            .put("bookmark_collection_id", folderId)
            .put("tweet_id", tweetId)
        return transport.executeGraphqlPost(
            operationName = "RemoveTweetFromBookmarkFolder",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks/$folderId",
        )
    }

    suspend fun editBookmarkFolder(
        account: XAccountSession,
        folderId: String,
        name: String,
    ): Result<String> {
        val vars = JSONObject()
            .put("bookmark_collection_id", folderId)
            .put("name", name.trim())
        return transport.executeGraphqlPost(
            operationName = "EditBookmarkFolder",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks/$folderId",
        )
    }

    suspend fun deleteBookmarkFolder(account: XAccountSession, folderId: String): Result<String> {
        val vars = JSONObject().put("bookmark_collection_id", folderId)
        return transport.executeGraphqlPost(
            operationName = "DeleteBookmarkFolder",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks/$folderId",
        )
    }

    // =========================================================================
    // Search, Typeahead & Trends
    // =========================================================================

    suspend fun searchTimeline(
        account: XAccountSession,
        query: String,
        product: String = "Top",
        cursor: String? = null,
        count: Int = 20,
        allowBrowserHeal: Boolean = true,
    ): Result<String> {
        val vars = JSONObject()
            .put("rawQuery", query)
            .put("count", count)
            .put("querySource", "typed_query")
            .put("product", product)
            .put("withGrokTranslatedBio", false)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val referer = searchPageUrl(query, product)
        val getRes = transport.executeGraphqlGet(
            operationName = "SearchTimeline",
            variables = vars,
            account = account,
            refererOverride = referer,
            useFastClient = true,
            allowBrowserHeal = allowBrowserHeal,
        )
        val err = getRes.exceptionOrNull()
        if (err is XApiException.NotFoundOrInvalidTxId || (err is XApiException && err.httpCode == 405)) {
            val postRes = transport.executeGraphqlPost(
                operationName = "SearchTimeline",
                variables = vars,
                account = account,
                refererOverride = referer,
                useFastClient = true,
                allowSelfHeal = false,
                forceHttpMethod = true,
            )
            if (postRes.isSuccess) registry.recordMethod("SearchTimeline", "POST")
            return postRes
        }
        return getRes
    }

    suspend fun searchAdaptiveFallback(
        account: XAccountSession,
        query: String,
        product: String = "Top",
        cursor: String? = null,
    ): Result<String> {
        val effectiveQuery = if (product.equals("Media", ignoreCase = true) && !query.contains("filter:", ignoreCase = true)) {
            "$query filter:media"
        } else {
            query
        }
        val params = linkedMapOf(
            "include_profile_interstitial_type" to "1",
            "include_blocking" to "1",
            "include_blocked_by" to "1",
            "include_followed_by" to "1",
            "include_mute_edge" to "1",
            "include_can_dm" to "1",
            "q" to effectiveQuery,
            "count" to "20",
            "query_source" to "typed_query",
            "pc" to "1",
            "spelling_corrections" to "1",
            "tweet_mode" to "extended",
            "ext" to "mediaStats,highlightedLabel,voiceInfo,superFollowMetadata",
        )
        if (product.equals("Latest", ignoreCase = true)) params["tweet_search_mode"] = "live"
        if (product.equals("People", ignoreCase = true)) params["result_filter"] = "user"
        if (!cursor.isNullOrBlank()) params["cursor"] = cursor
        return transport.executeRestGet("/i/api/2/search/adaptive.json", params, account, useFastClient = true)
    }

    suspend fun fetchTypeahead(account: XAccountSession, query: String): Result<String> {
        val params = mapOf(
            "include_ext_is_blue_verified" to "1",
            "q" to query,
            "src" to "search_box",
            "result_type" to "events,users,topics,lists",
        )
        return transport.executeRestGet("/i/api/1.1/search/typeahead.json", params, account, useFastClient = true)
    }

    suspend fun fetchExploreTrends(account: XAccountSession): Result<String> {
        val params = mapOf(
            "include_profile_interstitial_type" to "1",
            "include_blocking" to "1",
            "include_mute_edge" to "1",
            "count" to "30",
            "candidate_source" to "trends",
            "include_page_configuration" to "false",
            "entity_tokens" to "false",
        )
        return transport.executeRestGet("/i/api/2/guide.json", params, account)
    }

    // =========================================================================
    // X Lists & X Communities
    // =========================================================================

    suspend fun fetchListsManagement(account: XAccountSession, cursor: String? = null): Result<String> {
        val vars = JSONObject().put("count", 100)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlGet(
            operationName = "ListsManagementPageTimeline",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/lists",
        )
    }

    suspend fun fetchOwnedListsRest(account: XAccountSession): Result<String> {
        val params = mapOf(
            "user_id" to account.userId,
            "reverse" to "true",
        )
        return transport.executeRestGet("/i/api/1.1/lists/list.json", params, account)
    }

    suspend fun fetchListTweets(
        account: XAccountSession,
        listId: String,
        cursor: String? = null,
        count: Int = 20,
    ): Result<String> {
        val vars = JSONObject()
            .put("listId", listId)
            .put("count", count)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlGet(
            operationName = "ListLatestTweetsTimeline",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/lists/$listId",
        )
    }

    suspend fun createList(
        account: XAccountSession,
        name: String,
        description: String,
        isPrivate: Boolean,
    ): Result<String> {
        val vars = JSONObject()
            .put("name", name)
            .put("description", description)
            .put("isPrivate", isPrivate)
        return transport.executeGraphqlPost(
            operationName = "CreateList",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/lists/create",
        )
    }

    suspend fun deleteList(account: XAccountSession, listId: String): Result<String> {
        val vars = JSONObject().put("listId", listId)
        return transport.executeGraphqlPost(
            operationName = "DeleteList",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/lists/$listId",
        )
    }

    suspend fun setListMember(account: XAccountSession, listId: String, userId: String, add: Boolean): Result<String> {
        val op = if (add) "ListAddMember" else "ListRemoveMember"
        val vars = JSONObject().put("listId", listId).put("userId", userId)
        return transport.executeGraphqlPost(
            operationName = op,
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/lists/$listId/members",
        )
    }

    suspend fun fetchCommunitiesJoined(
        account: XAccountSession,
        cursor: String? = null,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
    ): Result<Pair<String, String>> {
        val vars = JSONObject().put("count", 25)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlCandidates(
            candidates = XConstants.COMMUNITIES_JOINED_CANDIDATES,
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/communities",
            useFastClient = true,
            patternFallback = Regex("""Communit.*(Membership|User|Tab)""", RegexOption.IGNORE_CASE),
            slotKey = XEndpointRegistry.SLOT_COMMUNITIES_JOINED,
            priority = priority,
        )
    }

    suspend fun fetchCommunitiesExplore(
        account: XAccountSession,
        cursor: String? = null,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
    ): Result<Pair<String, String>> {
        val vars = JSONObject().put("count", 20)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlCandidates(
            candidates = XConstants.COMMUNITIES_EXPLORE_CANDIDATES,
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/communities/explore",
            useFastClient = true,
            patternFallback = Regex("""Communit.*(Explore|Ranked|MainPage|Timeline)""", RegexOption.IGNORE_CASE),
            slotKey = XEndpointRegistry.SLOT_COMMUNITIES_EXPLORE,
            priority = priority,
        )
    }

    suspend fun fetchCommunityDetail(account: XAccountSession, communityId: String): Result<String> {
        val vars = JSONObject()
            .put("communityId", communityId)
        return transport.executeGraphqlCandidates(
            candidates = XConstants.COMMUNITY_DETAIL_CANDIDATES,
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/communities/$communityId",
            useFastClient = true,
            patternFallback = Regex("""Communit.*(FetchOne|Query|Detail)""", RegexOption.IGNORE_CASE),
            slotKey = XEndpointRegistry.SLOT_COMMUNITY_DETAIL,
        ).map { it.second }
    }

    suspend fun fetchCommunityTweets(
        account: XAccountSession,
        communityId: String,
        rankingMode: String = "Recency",
        cursor: String? = null,
        count: Int = 20,
    ): Result<String> {
        val vars = JSONObject()
            .put("communityId", communityId)
            .put("count", count)
            .put("displayLocation", "Community")
            .put("rankingMode", rankingMode)
            .put("withCommunity", true)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return transport.executeGraphqlCandidates(
            candidates = XConstants.COMMUNITY_TWEETS_CANDIDATES,
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/communities/$communityId",
            useFastClient = true,
            patternFallback = Regex("""Community(Tweets|Ranked)Timeline""", RegexOption.IGNORE_CASE),
            slotKey = XEndpointRegistry.SLOT_COMMUNITY_TWEETS,
        ).map { it.second }
    }

    suspend fun setCommunityMembership(account: XAccountSession, communityId: String, join: Boolean): Result<String> {
        val op = if (join) "JoinCommunity" else "LeaveCommunity"
        val vars = JSONObject().put("communityId", communityId)
        return transport.executeGraphqlPost(
            operationName = op,
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/communities/$communityId",
        )
    }

    // =========================================================================
    // Notifications & Direct Messages
    // =========================================================================

    suspend fun fetchNotifications(
        account: XAccountSession,
        tab: String = "all",
        cursor: String? = null,
        count: Int = 30,
    ): Result<String> {
        val path = when (tab.lowercase()) {
            "mentions" -> "/i/api/2/notifications/mentions.json"
            "verified" -> "/i/api/2/notifications/verified.json"
            else -> "/i/api/2/notifications/all.json"
        }
        val params = linkedMapOf(
            "include_profile_interstitial_type" to "1",
            "include_blocking" to "1",
            "include_mute_edge" to "1",
            "include_can_dm" to "1",
            "count" to count.toString(),
            "tweet_mode" to "extended",
            "ext" to "mediaStats,highlightedLabel,voiceInfo",
        )
        if (!cursor.isNullOrBlank()) params["cursor"] = cursor
        return transport.executeRestGet(path, params, account)
    }

    suspend fun fetchDmInbox(account: XAccountSession): Result<String> {
        val params = mapOf(
            "nsfw_filtering_enabled" to "false",
            "filter_low_quality" to "true",
            "include_quality" to "all",
            "include_profile_interstitial_type" to "1",
            "include_blocking" to "1",
            "include_mute_edge" to "1",
            "dm_secret_conversations_enabled" to "false",
            "include_groups" to "true",
            "include_inbox_timelines" to "true",
            "include_ext_media_color" to "true",
            "supports_reactions" to "true",
            "cards_platform" to "Web-12",
            "include_cards" to "1",
            "ext" to "mediaColor,altText,businessAffiliationsLabel",
        )
        return transport.executeRestGet("/i/api/1.1/dm/inbox_initial_state.json", params, account)
    }

    suspend fun fetchDmConversation(
        account: XAccountSession,
        conversationId: String,
        maxId: String? = null,
    ): Result<String> {
        val params = linkedMapOf(
            "context" to "FETCH_DM_CONVERSATION",
            "include_profile_interstitial_type" to "1",
            "include_ext_media_color" to "true",
            "supports_reactions" to "true",
            "cards_platform" to "Web-12",
            "include_cards" to "1",
            "dm_users" to "true",
            "tweet_mode" to "extended",
            "ext" to "mediaColor,altText,voiceInfo",
        )
        if (!maxId.isNullOrBlank()) params["max_id"] = maxId
        return transport.executeRestGet("/i/api/1.1/dm/conversation/$conversationId.json", params, account)
    }

    suspend fun sendDmMessage(
        account: XAccountSession,
        conversationId: String,
        text: String,
        mediaId: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val path = "/i/api/1.1/dm/new2.json"
            val bodyJson = JSONObject()
                .put("conversation_id", conversationId)
                .put("request_id", UUID.randomUUID().toString())
                .put("text", text)
                .put("cards_platform", "Web-12")
                .put("include_cards", 1)
                .put("dm_users", false)
            if (!mediaId.isNullOrBlank()) {
                bodyJson.put("media_id", mediaId)
            }
            transport.executeRawWithCookieSync(account, "SendDm") { acct ->
                val txId = txIdProvider.generate("POST", path, acct.cookieHeader)
                transport.buildBaseRequest("${XConstants.BASE_URL}$path", acct, txId, "${XConstants.BASE_URL}/messages/$conversationId")
                    .post(bodyJson.toString().toRequestBody(transport.jsonMediaType))
                    .build()
            }.getOrThrow()
        }
    }

    suspend fun markDmRead(
        account: XAccountSession,
        conversationId: String,
        lastReadEventId: String,
    ): Result<Unit> = transport.postRestForm(
        account = account,
        path = "/i/api/1.1/dm/conversation/$conversationId/mark_read.json",
        params = mapOf(
            "conversation_id" to conversationId,
            "last_read_event_id" to lastReadEventId,
        ),
    )

    // =========================================================================
    // Tweet, User & Poll Mutations + X Native Translation
    // =========================================================================

    suspend fun setLike(account: XAccountSession, tweetId: String, like: Boolean): Result<Unit> {
        val op = if (like) "FavoriteTweet" else "UnfavoriteTweet"
        val vars = JSONObject().put("tweet_id", tweetId)
        return transport.executeGraphqlPost(op, vars, account).map {}
    }

    suspend fun setRepost(account: XAccountSession, tweetId: String, repost: Boolean): Result<Unit> {
        val op = if (repost) "CreateRetweet" else "DeleteRetweet"
        val key = if (repost) "tweet_id" else "source_tweet_id"
        val vars = JSONObject().put(key, tweetId).put("dark_request", false)
        return transport.executeGraphqlPost(op, vars, account).map {}
    }

    suspend fun setBookmark(account: XAccountSession, tweetId: String, bookmark: Boolean): Result<Unit> {
        val op = if (bookmark) "CreateBookmark" else "DeleteBookmark"
        val vars = JSONObject().put("tweet_id", tweetId)
        return transport.executeGraphqlPost(op, vars, account).map {}
    }

    suspend fun createTweet(
        account: XAccountSession,
        text: String,
        replyToTweetId: String? = null,
        quoteTweetUrl: String? = null,
        mediaIds: List<String> = emptyList(),
        communityId: String? = null,
        conversationControl: String? = null,
    ): Result<String> {
        val mediaEntities = JSONArray().apply {
            mediaIds.forEach { mid ->
                put(JSONObject().put("media_id", mid).put("tagged_users", JSONArray()))
            }
        }
        val vars = JSONObject()
            .put("tweet_text", text)
            .put("dark_request", false)
            .put("media", JSONObject().put("media_entities", mediaEntities).put("possibly_sensitive", false))
            .put("semantic_annotation_ids", JSONArray())

        if (!replyToTweetId.isNullOrBlank()) {
            vars.put(
                "reply",
                JSONObject()
                    .put("in_reply_to_tweet_id", replyToTweetId)
                    .put("exclude_reply_user_ids", JSONArray()),
            )
        }
        if (!quoteTweetUrl.isNullOrBlank()) {
            vars.put("attachment_url", quoteTweetUrl)
        }
        if (!communityId.isNullOrBlank()) {
            vars.put("broadcast", false)
            vars.put("community_id", communityId)
        }
        if (!conversationControl.isNullOrBlank()) {
            vars.put("conversation_control", JSONObject().put("mode", conversationControl))
        }
        return transport.executeGraphqlPost("CreateTweet", vars, account)
    }

    suspend fun deleteTweet(account: XAccountSession, tweetId: String): Result<Unit> {
        val vars = JSONObject().put("tweet_id", tweetId).put("dark_request", false)
        return transport.executeGraphqlPost("DeleteTweet", vars, account).map {}
    }

    suspend fun setFollow(
        account: XAccountSession,
        targetUserId: String,
        follow: Boolean,
        handle: String = "",
    ): Result<Unit> =
        transport.postRestForm(
            account = account,
            path = if (follow) "/i/api/1.1/friendships/create.json" else "/i/api/1.1/friendships/destroy.json",
            params = transport.moderationTargetParams(targetUserId, handle),
        )

    suspend fun setMuteUser(
        account: XAccountSession,
        targetUserId: String,
        handle: String = "",
        mute: Boolean,
    ): Result<Unit> = transport.postRestForm(
        account = account,
        path = if (mute) "/i/api/1.1/mutes/users/create.json" else "/i/api/1.1/mutes/users/destroy.json",
        params = transport.moderationTargetParams(targetUserId, handle),
    )

    suspend fun setBlockUser(
        account: XAccountSession,
        targetUserId: String,
        handle: String = "",
        block: Boolean,
    ): Result<Unit> = transport.postRestForm(
        account = account,
        path = if (block) "/i/api/1.1/blocks/create.json" else "/i/api/1.1/blocks/destroy.json",
        params = transport.moderationTargetParams(targetUserId, handle),
    )

    suspend fun votePoll(
        account: XAccountSession,
        tweetId: String,
        cardUri: String,
        choiceIndex: Int,
        choiceCount: Int = 4,
        cardNameOverride: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val cardName = cardNameOverride.ifBlank { "poll${choiceCount.coerceIn(2, 4)}choice_text_only" }
            val body = FormBody.Builder()
                .add("twitter:string:card_uri", cardUri)
                .add("twitter:long:original_tweet_id", tweetId)
                .add("twitter:string:response_card_name", cardName)
                .add("twitter:string:cards_platform", "Web-12")
                .add("twitter:string:selected_choice", choiceIndex.toString())
                .build()
            transport.executeRawWithCookieSync(account, "VotePoll") { acct ->
                val txId = txIdProvider.generate("POST", "/v2/capi/passthrough/1", acct.cookieHeader)
                transport.buildBaseRequest(XConstants.CAPI_POLL_URL, acct, txId).post(body).build()
            }.getOrThrow()
        }
    }

    /** X first-party native tweet translation endpoint (`strato/column/None/tweetId=...,destinationLanguage=...`). */
    suspend fun translateTweetNative(
        account: XAccountSession,
        tweetId: String,
        destinationLanguage: String,
    ): Result<String> {
        val path = "/i/api/1.1/strato/column/None/tweetId=$tweetId,destinationLanguage=None,translationSource=Some(Google),feature=None,ranking=None/translation/service/translateTweet"
        val params = mapOf("destination_language" to destinationLanguage)
        return transport.executeRestGet(path, params, account, useFastClient = true)
    }

    /** Direct authenticated `verify_credentials.json` + HTML `__INITIAL_STATE__` helpers for login verification. */
    suspend fun fetchVerifyCredentials(cookieHeader: String, ct0: String): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val path = "/i/api/1.1/account/verify_credentials.json"
            val txId = txIdProvider.generate("GET", path, cookieHeader)
            val req = Request.Builder()
                .url("${XConstants.BASE_URL}$path?include_email=false&skip_status=true")
                .header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
                .header("Cookie", cookieHeader)
                .header("x-csrf-token", ct0)
                .header("x-twitter-auth-type", "OAuth2Session")
                .header("x-twitter-active-user", "yes")
                .header("x-client-transaction-id", txId)
                .header("User-Agent", XConstants.WEB_USER_AGENT)
                .header("Referer", "${XConstants.BASE_URL}/home")
                .get()
                .build()
            transport.fastClient.await(req).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("verify_credentials failed (HTTP ${resp.code})")
                body
            }
        }
    }

    suspend fun fetchHomeHtml(cookieHeader: String): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val req = Request.Builder()
                .url("${XConstants.BASE_URL}/home")
                .header("Cookie", cookieHeader)
                .header("User-Agent", XConstants.WEB_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .get()
                .build()
            transport.fastClient.await(req).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("x.com/home HTML failed (HTTP ${resp.code})")
                body
            }
        }
    }

    suspend fun fetchOperationViaBrowserFallback(
        account: XAccountSession,
        operationName: String,
        pageUrl: String,
    ): Result<String> = transport.fetchOperationViaBrowserFallback(account, operationName, pageUrl)

    suspend fun fetchMatchingOperationsViaBrowserFallback(
        account: XAccountSession,
        pageUrl: String,
        matchPredicate: (String) -> Boolean,
        settleAfterFirstMs: Long = 950L,
        timeoutMs: Long = 10_500L,
        isComplete: (Map<String, String>) -> Boolean = { false },
    ): Map<String, String> = transport.fetchMatchingOperationsViaBrowserFallback(
        account = account,
        pageUrl = pageUrl,
        matchPredicate = matchPredicate,
        settleAfterFirstMs = settleAfterFirstMs,
        timeoutMs = timeoutMs,
        isComplete = isComplete,
    )

    companion object {
        internal fun profileTabUrl(handle: String, operationName: String): String {
            val clean = java.net.URLEncoder.encode(handle.trim().removePrefix("@"), "UTF-8")
            val suffix = when (operationName) {
                "UserTweetsAndReplies" -> "/with_replies"
                "UserMedia" -> "/media"
                "UserHighlightsTweets" -> "/highlights"
                "Likes" -> "/likes"
                else -> ""
            }
            return "${XConstants.BASE_URL}/$clean$suffix"
        }

        internal fun searchPageUrl(query: String, product: String): String {
            val encoded = java.net.URLEncoder.encode(query.trim(), "UTF-8")
            val filter = when (product.lowercase()) {
                "latest" -> "&f=live"
                "people" -> "&f=user"
                "media" -> "&f=media"
                else -> ""
            }
            return "${XConstants.BASE_URL}/search?q=$encoded&src=typed_query$filter"
        }

        /** Merges live-sniffed boolean schema flags onto request variables without clobbering userId/cursor/ads. */
        internal fun mergeSniffedVariableFlags(base: JSONObject, sniffedFlagsJson: String?): JSONObject {
            if (sniffedFlagsJson.isNullOrBlank()) return base
            val sniffed = runCatching { JSONObject(sniffedFlagsJson) }.getOrNull() ?: return base
            val copy = runCatching { JSONObject(base.toString()) }.getOrElse { return base }
            val keys = sniffed.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = sniffed.opt(k)
                if (v is Boolean && k != "includePromotedContent") {
                    copy.put(k, v)
                }
            }
            return copy
        }

        /**
         * Builds the JSON body for a GraphQL POST mutation/query.
         * Omits `"features"` when [featuresJson] parses to an empty JSON object (`{}`) so X
         * mutations that do not accept a `features` parameter (like `CreateBookmark` / `DeleteBookmark`)
         * are not rejected with HTTP 400 or GraphQL schema errors.
         */
        internal fun buildGraphqlPostPayload(
            variables: JSONObject,
            featuresJson: String,
            queryId: String,
            fieldTogglesJson: String? = null,
        ): JSONObject {
            val payload = JSONObject()
                .put("variables", variables)
                .put("queryId", queryId)
            val trimmedFeatures = featuresJson.trim()
            if (trimmedFeatures.isNotEmpty() && trimmedFeatures != "{}") {
                val featuresObj = runCatching { JSONObject(trimmedFeatures) }.getOrNull()
                if (featuresObj != null && featuresObj.length() > 0) {
                    payload.put("features", featuresObj)
                }
            }
            if (!fieldTogglesJson.isNullOrBlank()) {
                val togglesObj = runCatching { JSONObject(fieldTogglesJson.trim()) }.getOrNull()
                if (togglesObj != null && togglesObj.length() > 0) {
                    payload.put("fieldToggles", togglesObj)
                }
            }
            return payload
        }
    }
}
