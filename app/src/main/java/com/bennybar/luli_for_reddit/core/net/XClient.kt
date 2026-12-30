package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.storage.SecureStore
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 100% direct first-party X GraphQL, REST v1.1/v2, CAPI Poll, and Guest Token HTTP client.
 *
 * Key reliability features:
 * - Zero third-party proxy fallbacks (all traffic talks directly to `x.com`, `api.x.com`, `caps.x.com`).
 * - Merges every response `Set-Cookie` header back into the account's full cookie bundle in
 *   [SecureStore], guarded by an atomic account-switch [generation] counter.
 * - Transparent single retry on rotated CSRF token (HTTP 403 / Code 353).
 * - Sub-millisecond Code 336 missing-feature-flag patching + retry.
 * - Bounded 404 self-healing (txId refresh -> webpack scan -> [XHiddenBrowser] live sniffing).
 * - Per-(account, operation) rate-limit short-circuiting via [XRateLimitTracker].
 */
class XClient(
    private val httpClient: OkHttpClient,
    private val secureStore: SecureStore,
    val registry: XEndpointRegistry,
    val txIdProvider: XClientTransactionIdProvider,
    val rateLimitTracker: XRateLimitTracker,
    val mediaUploader: XMediaUploader,
    val browserIdentity: XBrowserIdentity = XBrowserIdentity.fromDefaultUserAgent(""),
    val pacer: XRequestPacer = XRequestPacer(),
    private val onRateLimitUpdate: ((RateLimit) -> Unit)? = null,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val generation = AtomicInteger(0)

    @Volatile private var currentAccount: XAccountSession? = null
    @Volatile private var guestToken: String? = null
    @Volatile private var guestTokenFetchedMs: Long = 0L

    private val fastClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    /** Called by SessionManager whenever the active account changes or signs out. */
    fun setActiveAccount(account: XAccountSession?) {
        generation.incrementAndGet()
        currentAccount = account
    }

    /** Updates refreshed cookies for the already-active account without invalidating in-flight requests. */
    fun refreshActiveCookies(account: XAccountSession) {
        val cur = currentAccount
        if (cur == null || cur.handle.equals(account.handle, ignoreCase = true)) {
            currentAccount = account
        }
    }

    fun invalidateSession() {
        generation.incrementAndGet()
        guestToken = null
        guestTokenFetchedMs = 0L
    }

    fun activeAccount(): XAccountSession? = currentAccount

    fun currentGeneration(): Int = generation.get()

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
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val getRes = executeGraphqlGet("HomeTimeline", vars, account, forceNetwork = forceNetwork)
        val err = getRes.exceptionOrNull()
        if (err is XApiException.NotFoundOrInvalidTxId || (err is XApiException && err.httpCode == 405)) {
            // Skip duplicate self-heal cycle on immediate POST fallback.
            return executeGraphqlPost("HomeTimeline", vars, account, allowSelfHeal = false)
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
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val getRes = executeGraphqlGet("HomeLatestTimeline", vars, account, forceNetwork = forceNetwork)
        val err = getRes.exceptionOrNull()
        if (err is XApiException.NotFoundOrInvalidTxId || (err is XApiException && err.httpCode == 405)) {
            return executeGraphqlPost("HomeLatestTimeline", vars, account, allowSelfHeal = false)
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
            .put("with_rux_injections", false)
            .put("rankingMode", rankingMode)
            .put("includePromotedContent", false)
            .put("withCommunity", true)
            .put("withQuickPromoteEligibilityTweetFields", true)
            .put("withBirdwatchNotes", true)
            .put("withVoice", true)
            .put("withV2Timeline", true)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return executeGraphqlGet(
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
        return executeGraphqlGet("TweetResultByRestId", vars, account, useFastClient = true)
    }

    /** First-party X Guest Token single-tweet fetch for signed-out deep links (zero third-party proxies). */
    suspend fun fetchTweetWithGuestToken(tweetId: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val token = ensureGuestToken() ?: error("Unable to obtain X guest token")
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
            fastClient.await(req).use { resp ->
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
        return executeGraphqlGet("Viewer", vars, account, useFastClient = true)
    }

    suspend fun fetchUserByScreenName(account: XAccountSession, handle: String): Result<String> {
        val vars = JSONObject()
            .put("screen_name", handle.trim().removePrefix("@"))
            .put("withSafetyModeUserFields", true)
        return executeGraphqlGet(
            operationName = "UserByScreenName",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/${handle.trim().removePrefix("@")}",
        )
    }

    suspend fun fetchUserByRestId(account: XAccountSession, userId: String): Result<String> {
        val vars = JSONObject()
            .put("userId", userId)
            .put("withSafetyModeUserFields", true)
        return executeGraphqlGet("UserByRestId", vars, account)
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
    ): Result<String> {
        val vars = JSONObject()
            .put("userId", userId)
            .put("count", count)
            .put("includePromotedContent", false)
            .put("withVoice", true)
            .put("withV2Timeline", true)
        when (operationName) {
            "UserTweets" -> {
                vars.put("withQuickPromoteEligibilityTweetFields", true)
            }
            "UserTweetsAndReplies" -> {
                // X's live web Replies query passes includePromotedContent=true alongside withCommunity & withVoice.
                // Promoted items are filtered cleanly during timeline parsing.
                vars.put("includePromotedContent", true)
                vars.put("withCommunity", true)
                vars.put("withVoice", true)
            }
            "UserMedia" -> {
                vars.put("withClientEventToken", false)
                vars.put("withBirdwatchNotes", false)
            }
            "Likes" -> {
                vars.put("withClientEventToken", false)
                vars.put("withBirdwatchNotes", true)
            }
            "UserHighlightsTweets" -> {
                // Highlights uses core userId/count/withVoice/withV2Timeline flags
            }
        }
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        val referer = handle?.takeIf { it.isNotBlank() }?.let { profileTabUrl(it, operationName) }
        return executeGraphqlGet(
            operationName = operationName,
            variables = vars,
            account = account,
            refererOverride = referer,
            useFastClient = useFastClient,
            allowBrowserHeal = allowBrowserHeal,
            priority = priority,
        )
    }

    suspend fun fetchBookmarks(
        account: XAccountSession,
        cursor: String? = null,
        count: Int = 20,
    ): Result<String> {
        val vars = JSONObject()
            .put("count", count)
            .put("includePromotedContent", false)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return executeGraphqlGet(
            operationName = "Bookmarks",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/bookmarks",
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
        allowBrowserHeal: Boolean = false,
    ): Result<String> {
        val vars = JSONObject()
            .put("rawQuery", query)
            .put("count", count)
            .put("querySource", "typed_query")
            .put("product", product)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return executeGraphqlGet(
            operationName = "SearchTimeline",
            variables = vars,
            account = account,
            refererOverride = searchPageUrl(query, product),
            useFastClient = true,
            allowBrowserHeal = allowBrowserHeal,
        )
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
        return executeRestGet("/i/api/2/search/adaptive.json", params, account, useFastClient = true)
    }

    suspend fun fetchTypeahead(account: XAccountSession, query: String): Result<String> {
        val params = mapOf(
            "include_ext_is_blue_verified" to "1",
            "q" to query,
            "src" to "search_box",
            "result_type" to "events,users,topics,lists",
        )
        return executeRestGet("/i/api/1.1/search/typeahead.json", params, account, useFastClient = true)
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
        return executeRestGet("/i/api/2/guide.json", params, account)
    }

    // =========================================================================
    // X Lists & X Communities
    // =========================================================================

    suspend fun fetchListsManagement(account: XAccountSession, cursor: String? = null): Result<String> {
        val vars = JSONObject().put("count", 100)
        if (!cursor.isNullOrBlank()) vars.put("cursor", cursor)
        return executeGraphqlGet(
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
        return executeRestGet("/i/api/1.1/lists/list.json", params, account)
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
        return executeGraphqlGet(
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
        return executeGraphqlPost(
            operationName = "CreateList",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/lists/create",
        )
    }

    suspend fun deleteList(account: XAccountSession, listId: String): Result<String> {
        val vars = JSONObject().put("listId", listId)
        return executeGraphqlPost(
            operationName = "DeleteList",
            variables = vars,
            account = account,
            refererOverride = "${XConstants.BASE_URL}/i/lists/$listId",
        )
    }

    suspend fun setListMember(account: XAccountSession, listId: String, userId: String, add: Boolean): Result<String> {
        val op = if (add) "ListAddMember" else "ListRemoveMember"
        val vars = JSONObject().put("listId", listId).put("userId", userId)
        return executeGraphqlPost(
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
        return executeGraphqlCandidates(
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
        return executeGraphqlCandidates(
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
            .put("withDmMuting", false)
            .put("withSafetyModeUserFields", true)
        return executeGraphqlCandidates(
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
        return executeGraphqlCandidates(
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
        return executeGraphqlPost(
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
        return executeRestGet(path, params, account)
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
        return executeRestGet("/i/api/1.1/dm/inbox_initial_state.json", params, account)
    }

    suspend fun fetchDmConversation(
        account: XAccountSession,
        conversationId: String,
        maxId: String? = null,
    ): Result<String> {
        val params = linkedMapOf(
            "context" to "FETCH_DM_CONVERSATION",
            "include_profile_interstitial_type" to "1",
            "supports_reactions" to "true",
            "cards_platform" to "Web-12",
            "include_cards" to "1",
            "tweet_mode" to "extended",
        )
        if (!maxId.isNullOrBlank()) params["max_id"] = maxId
        return executeRestGet("/i/api/1.1/dm/conversation/$conversationId.json", params, account)
    }

    suspend fun sendDmMessage(
        account: XAccountSession,
        conversationId: String,
        text: String,
        mediaId: String? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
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
            val txId = txIdProvider.generate("POST", path, account.cookieHeader)
            val req = buildBaseRequest("${XConstants.BASE_URL}$path", account, txId, "${XConstants.BASE_URL}/messages/$conversationId")
                .post(bodyJson.toString().toRequestBody(jsonMediaType))
                .build()
            executeRawWithCookieSync(req, account, "SendDm").getOrThrow()
        }
    }

    suspend fun markDmRead(
        account: XAccountSession,
        conversationId: String,
        lastReadEventId: String,
    ): Result<Unit> = postRestForm(
        account = account,
        path = "/i/api/1.1/dm/conversation/$conversationId/mark_read.json",
        params = mapOf(
            "conversationId" to conversationId,
            "last_read_event_id" to lastReadEventId,
        ),
    )

    // =========================================================================
    // Tweet, User & Poll Mutations + X Native Translation
    // =========================================================================

    suspend fun setLike(account: XAccountSession, tweetId: String, like: Boolean): Result<Unit> {
        val op = if (like) "FavoriteTweet" else "UnfavoriteTweet"
        val vars = JSONObject().put("tweet_id", tweetId)
        return executeGraphqlPost(op, vars, account).map {}
    }

    suspend fun setRepost(account: XAccountSession, tweetId: String, repost: Boolean): Result<Unit> {
        val op = if (repost) "CreateRetweet" else "DeleteRetweet"
        val key = if (repost) "tweet_id" else "source_tweet_id"
        val vars = JSONObject().put(key, tweetId).put("dark_request", false)
        return executeGraphqlPost(op, vars, account).map {}
    }

    suspend fun setBookmark(account: XAccountSession, tweetId: String, bookmark: Boolean): Result<Unit> {
        val op = if (bookmark) "CreateBookmark" else "DeleteBookmark"
        val vars = JSONObject().put("tweet_id", tweetId)
        return executeGraphqlPost(op, vars, account).map {}
    }

    suspend fun createTweet(
        account: XAccountSession,
        text: String,
        replyToTweetId: String? = null,
        quoteTweetUrl: String? = null,
        mediaIds: List<String> = emptyList(),
        communityId: String? = null,
        conversationControl: String? = null, // "Community" | "ByInvitation" | "Verified" | null (Everyone)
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
        return executeGraphqlPost("CreateTweet", vars, account)
    }

    suspend fun deleteTweet(account: XAccountSession, tweetId: String): Result<Unit> {
        val vars = JSONObject().put("tweet_id", tweetId).put("dark_request", false)
        return executeGraphqlPost("DeleteTweet", vars, account).map {}
    }

    suspend fun setFollow(account: XAccountSession, targetUserId: String, follow: Boolean): Result<Unit> =
        postRestForm(
            account = account,
            path = if (follow) "/i/api/1.1/friendships/create.json" else "/i/api/1.1/friendships/destroy.json",
            params = mapOf("user_id" to targetUserId),
        )

    suspend fun setMuteUser(
        account: XAccountSession,
        targetUserId: String,
        handle: String = "",
        mute: Boolean,
    ): Result<Unit> = postRestForm(
        account = account,
        path = if (mute) "/i/api/1.1/mutes/users/create.json" else "/i/api/1.1/mutes/users/destroy.json",
        params = moderationTargetParams(targetUserId, handle),
    )

    suspend fun setBlockUser(
        account: XAccountSession,
        targetUserId: String,
        handle: String = "",
        block: Boolean,
    ): Result<Unit> = postRestForm(
        account = account,
        path = if (block) "/i/api/1.1/blocks/create.json" else "/i/api/1.1/blocks/destroy.json",
        params = moderationTargetParams(targetUserId, handle),
    )

    suspend fun votePoll(
        account: XAccountSession,
        tweetId: String,
        cardUri: String,
        choiceIndex: Int,
        choiceCount: Int = 4,
        cardNameOverride: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val txId = txIdProvider.generate("POST", "/v2/capi/passthrough/1", account.cookieHeader)
            val cardName = cardNameOverride.ifBlank { "poll${choiceCount.coerceIn(2, 4)}choice_text_only" }
            val body = FormBody.Builder()
                .add("twitter:string:card_uri", cardUri)
                .add("twitter:long:original_tweet_id", tweetId)
                .add("twitter:string:response_card_name", cardName)
                .add("twitter:string:cards_platform", "Web-12")
                .add("twitter:string:selected_choice", choiceIndex.toString())
                .build()
            val req = buildBaseRequest(XConstants.CAPI_POLL_URL, account, txId).post(body).build()
            executeRawWithCookieSync(req, account, "VotePoll").getOrThrow()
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
        return executeRestGet(path, params, account, useFastClient = true)
    }

    /** Direct authenticated `verify_credentials.json` + HTML `__INITIAL_STATE__` helpers for login verification. */
    suspend fun fetchVerifyCredentials(cookieHeader: String, ct0: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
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
            fastClient.await(req).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("verify_credentials failed (HTTP ${resp.code})")
                body
            }
        }
    }

    suspend fun fetchHomeHtml(cookieHeader: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${XConstants.BASE_URL}/home")
                .header("Cookie", cookieHeader)
                .header("User-Agent", XConstants.WEB_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .get()
                .build()
            fastClient.await(req).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("x.com/home HTML failed (HTTP ${resp.code})")
                body
            }
        }
    }

    // =========================================================================
    // Core Transport + Self-Healing Engine
    // =========================================================================

    private suspend fun executeGraphqlGet(
        operationName: String,
        variables: JSONObject,
        account: XAccountSession,
        refererOverride: String? = null,
        useFastClient: Boolean = false,
        forceNetwork: Boolean = false,
        allowBrowserHeal: Boolean = true,
        allowManifestRefreshOn404: Boolean = true,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
    ): Result<String> = executeGraphql(
        isPost = false,
        operationName = operationName,
        variables = variables,
        account = account,
        refererOverride = refererOverride,
        validateData = true,
        useFastClient = useFastClient,
        forceNetwork = forceNetwork,
        allowBrowserHeal = allowBrowserHeal,
        allowManifestRefreshOn404 = allowManifestRefreshOn404,
        priority = priority,
    )

    private suspend fun executeGraphqlPost(
        operationName: String,
        variables: JSONObject,
        account: XAccountSession,
        refererOverride: String? = null,
        useFastClient: Boolean = false,
        allowSelfHeal: Boolean = true,
    ): Result<String> = executeGraphql(
        isPost = true,
        operationName = operationName,
        variables = variables,
        account = account,
        txIdRefreshed = !allowSelfHeal,
        browserHealed = !allowSelfHeal,
        refererOverride = refererOverride,
        validateData = false,
        useFastClient = useFastClient,
        forceNetwork = false,
        allowBrowserHeal = allowSelfHeal,
        allowManifestRefreshOn404 = allowSelfHeal,
        priority = XRequestPriority.INTERACTIVE,
    )

    private suspend fun executeGraphql(
        isPost: Boolean,
        operationName: String,
        variables: JSONObject,
        account: XAccountSession,
        txIdRefreshed: Boolean = false,
        featurePatchesApplied: Int = 0,
        csrfRetried: Boolean = false,
        browserHealed: Boolean = false,
        transientRetries: Int = 0,
        refererOverride: String? = null,
        validateData: Boolean = false,
        useFastClient: Boolean = false,
        forceNetwork: Boolean = false,
        allowBrowserHeal: Boolean = true,
        allowManifestRefreshOn404: Boolean = true,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
    ): Result<String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        rateLimitTracker.getBlockedUntilEpochMs(activeAcct.userId, operationName)?.let { resetAt ->
            return@withContext Result.failure(XApiException.RateLimited(operationName, resetAt))
        }

        val resolved = registry.resolve(operationName)
        if (resolved.queryId.isBlank()) {
            return@withContext Result.failure(XApiException.NotFoundOrInvalidTxId(operationName, 404))
        }
        val path = "/i/api/graphql/${resolved.queryId}/${resolved.operationName}"
        val usePost = when (resolved.httpMethod?.uppercase()) {
            "POST" -> true
            "GET" -> false
            else -> isPost
        }
        val method = if (usePost) "POST" else "GET"
        val txId = txIdProvider.generate(method, path, activeAcct.cookieHeader)

        val effectiveVariables = mergeSniffedVariableFlags(variables, resolved.variableFlagsJson)
        val fieldToggles = resolved.fieldTogglesJson?.takeIf { it.isNotBlank() }
            ?: XConstants.fieldTogglesFor(operationName)
        val req = if (usePost) {
            val featuresObj = runCatching { JSONObject(resolved.featuresJson) }.getOrElse { JSONObject() }
            val payload = JSONObject()
                .put("variables", effectiveVariables)
                .put("features", featuresObj)
                .put("queryId", resolved.queryId)
            if (!fieldToggles.isNullOrBlank()) {
                runCatching { JSONObject(fieldToggles) }.getOrNull()?.let { payload.put("fieldToggles", it) }
            }
            buildBaseRequest("${XConstants.BASE_URL}$path", activeAcct, txId, refererOverride)
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
        } else {
            val urlBuilder = "${XConstants.BASE_URL}$path".toHttpUrl().newBuilder()
                .addQueryParameter("variables", effectiveVariables.toString())
                .addQueryParameter("features", resolved.featuresJson)
            if (!fieldToggles.isNullOrBlank()) {
                urlBuilder.addQueryParameter("fieldToggles", fieldToggles)
            }
            val reqBuilder = buildBaseRequest(urlBuilder.build().toString(), activeAcct, txId, refererOverride).get()
            if (forceNetwork) reqBuilder.cacheControl(CacheControl.FORCE_NETWORK)
            reqBuilder.build()
        }

        val startGen = generation.get()
        val client = if (useFastClient) fastClient else httpClient
        val tripleResult = pacer.withPermit(activeAcct.userId, priority) {
            runCatching {
                client.await(req).use { resp ->
                    Triple(resp.code, resp.body.string(), resp.headers)
                }
            }
        } ?: return@withContext Result.failure(IllegalStateException("Prefetch skipped to preserve X rate-limit headroom"))
        val triple = tripleResult.getOrElse { return@withContext Result.failure(it) }

        val (code, body, headers) = triple
        rateLimitTracker.recordResponseHeaders(activeAcct.userId, operationName, headers)
        pacer.recordHeaders(activeAcct.userId, headers)
        emitRateLimit(headers)
        val updatedAcct = syncResponseCookies(activeAcct, startGen, headers)

        val classified = XErrorClassifier.classifyResponse(
            operationName = operationName,
            httpCode = code,
            body = body,
            headers = headers,
            requireUsableData = validateData,
        )
        if (classified == null) {
            registry.markOperationVerified(operationName)
            return@withContext Result.success(body)
        }

        when (classified) {
            is XApiException.RateLimited -> {
                rateLimitTracker.markExhausted(updatedAcct.userId, operationName, classified.resetAtEpochMs)
                pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = false)
                Result.failure(classified)
            }

            is XApiException.CsrfMismatch -> {
                if (!csrfRetried && updatedAcct.ct0 != activeAcct.ct0) {
                    executeGraphql(
                        isPost, operationName, variables, updatedAcct,
                        txIdRefreshed = txIdRefreshed, featurePatchesApplied = featurePatchesApplied,
                        csrfRetried = true, browserHealed = browserHealed,
                        transientRetries = transientRetries, refererOverride = refererOverride,
                        validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                        allowBrowserHeal = allowBrowserHeal,
                        allowManifestRefreshOn404 = allowManifestRefreshOn404,
                        priority = priority,
                    )
                } else {
                    Result.failure(classified)
                }
            }

            is XApiException.MissingFeatureFlags -> {
                if (featurePatchesApplied < MAX_FEATURE_PATCH_WAVES && registry.patchMissingFeatures(operationName, classified.missingFlags)) {
                    executeGraphql(
                        isPost, operationName, variables, updatedAcct,
                        txIdRefreshed = txIdRefreshed, featurePatchesApplied = featurePatchesApplied + 1,
                        csrfRetried = csrfRetried, browserHealed = browserHealed,
                        transientRetries = transientRetries, refererOverride = refererOverride,
                        validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                        allowBrowserHeal = allowBrowserHeal,
                        allowManifestRefreshOn404 = allowManifestRefreshOn404,
                        priority = priority,
                    )
                } else {
                    registry.scheduleBackgroundRefresh(updatedAcct.cookieHeader)
                    Result.failure(classified)
                }
            }

            is XApiException.TransientServerError -> {
                if (transientRetries < 1) {
                    delay(450L)
                    executeGraphql(
                        isPost, operationName, variables, updatedAcct,
                        txIdRefreshed = txIdRefreshed, featurePatchesApplied = featurePatchesApplied,
                        csrfRetried = csrfRetried, browserHealed = browserHealed,
                        transientRetries = transientRetries + 1, refererOverride = refererOverride,
                        validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                        allowBrowserHeal = allowBrowserHeal,
                    )
                } else {
                    Result.failure(classified)
                }
            }

            is XApiException.NotFoundOrInvalidTxId -> {
                if (allowManifestRefreshOn404 && !browserHealed) {
                    val beforeQueryId = resolved.queryId
                    // Layer 2: Automatic fast manifest + genuine txId resync on 404 deploy rotation.
                    val txRefreshedNow = if (!txIdRefreshed) {
                        txIdProvider.forceRefresh(
                            timeoutMs = 2_000L,
                            cookieHeader = updatedAcct.cookieHeader,
                            allowBrowserFallback = false,
                        )
                    } else {
                        false
                    }
                    registry.refreshFromLiveBundles(
                        cookieHeader = updatedAcct.cookieHeader,
                        force = true,
                        allowBrowserFallback = allowBrowserHeal,
                        targetOperation = operationName,
                    )
                    val updatedByManifest = registry.resolve(operationName).queryId != beforeQueryId
                    val browserCaptured = if (allowBrowserHeal && !updatedByManifest) {
                        registry.healOperationViaBrowser(
                            operationName = operationName,
                            cookieHeader = updatedAcct.cookieHeader,
                            contextHint = refererOverride,
                            forceRefresh = true,
                        )
                    } else {
                        false
                    }
                    if (updatedByManifest || browserCaptured || txRefreshedNow) {
                        executeGraphql(
                            isPost, operationName, variables, updatedAcct,
                            txIdRefreshed = true, featurePatchesApplied = featurePatchesApplied,
                            csrfRetried = csrfRetried, browserHealed = true,
                            transientRetries = transientRetries, refererOverride = refererOverride,
                            validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                            allowBrowserHeal = allowBrowserHeal,
                            allowManifestRefreshOn404 = allowManifestRefreshOn404,
                            priority = priority,
                        )
                    } else {
                        Result.failure(classified)
                    }
                } else {
                    Result.failure(classified)
                }
            }

            is XApiException.GraphqlError -> {
                if (allowBrowserHeal && !browserHealed) {
                    val healed = registry.healOperationViaBrowser(
                        operationName = operationName,
                        cookieHeader = updatedAcct.cookieHeader,
                        contextHint = refererOverride,
                        forceRefresh = true,
                    )
                    if (healed) {
                        executeGraphql(
                            isPost, operationName, variables, updatedAcct,
                            txIdRefreshed = true, featurePatchesApplied = featurePatchesApplied,
                            csrfRetried = csrfRetried, browserHealed = true,
                            transientRetries = transientRetries, refererOverride = refererOverride,
                            validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                            allowBrowserHeal = allowBrowserHeal,
                            allowManifestRefreshOn404 = allowManifestRefreshOn404,
                            priority = priority,
                        )
                    } else {
                        Result.failure(classified)
                    }
                } else {
                    if (!allowBrowserHeal) registry.scheduleTargetedRefresh(operationName, updatedAcct.cookieHeader)
                    Result.failure(classified)
                }
            }

            is XApiException.AuthOrChallengeError -> {
                if (classified.isChallengeLocked) {
                    pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = true)
                }
                Result.failure(classified)
            }
        }
    }

    /**
     * Tries ranked live GraphQL candidate operations (persisted winner FIRST) with fast 404
     * fail-through so stale candidates never stall for 2-12 seconds; persists the winning op
     * under [slotKey] immediately on success.
     */
    private suspend fun executeGraphqlCandidates(
        candidates: List<String>,
        variables: JSONObject,
        account: XAccountSession,
        refererOverride: String? = null,
        useFastClient: Boolean = true,
        patternFallback: Regex? = null,
        slotKey: String? = null,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
    ): Result<Pair<String, String>> {
        val resolvedOps = registry.resolveCandidateOperations(
            candidates = candidates,
            patternFallback = patternFallback,
            preferredSlot = slotKey,
        ).ifEmpty { candidates }
        var lastFailure: Throwable? = null
        for (op in resolvedOps.take(3)) {
            val res = executeGraphqlGet(
                operationName = op,
                variables = variables,
                account = account,
                refererOverride = refererOverride,
                useFastClient = useFastClient,
                allowBrowserHeal = false,
                allowManifestRefreshOn404 = false,
                priority = priority,
            )
            if (res.isSuccess) {
                registry.recordPreferredOperation(slotKey, op)
                return Result.success(op to res.getOrThrow())
            }
            lastFailure = res.exceptionOrNull()
            // Never hammer additional candidates if rate-limited or auth-challenged
            if (lastFailure is XApiException.RateLimited || lastFailure is XApiException.AuthOrChallengeError) {
                break
            }
        }
        return Result.failure(lastFailure ?: XApiException.NotFoundOrInvalidTxId(candidates.firstOrNull() ?: "GraphQL", 404))
    }

    /**
     * Last-resort first-party fallback: loads [pageUrl] inside the authenticated headless WebView,
     * captures the live GraphQL JSON response that `x.com` receives for [operationName], and also
     * persists any newly sniffed endpoint hashes/features/fieldToggles/method.
     */
    suspend fun fetchOperationViaBrowserFallback(
        account: XAccountSession,
        operationName: String,
        pageUrl: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        val raw = registry.captureGraphqlResponseViaBrowser(
            operationName = operationName,
            pageUrl = pageUrl,
            cookieHeader = activeAcct.cookieHeader,
        )
        if (!raw.isNullOrBlank()) Result.success(raw)
        else Result.failure(XApiException.NotFoundOrInvalidTxId(operationName, 404))
    }

    /**
     * Single-pass multi-operation live capture: loads [pageUrl] once inside the authenticated
     * headless WebView and returns EVERY GraphQL response matching [matchPredicate] via instant
     * JS-bridge push, exiting immediately when [isComplete] is satisfied.
     */
    suspend fun fetchMatchingOperationsViaBrowserFallback(
        account: XAccountSession,
        pageUrl: String,
        matchPredicate: (String) -> Boolean,
        settleAfterFirstMs: Long = 950L,
        timeoutMs: Long = 10_500L,
        isComplete: (Map<String, String>) -> Boolean = { false },
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        registry.captureMatchingGraphqlResponsesViaBrowser(
            pageUrl = pageUrl,
            cookieHeader = activeAcct.cookieHeader,
            matchPredicate = matchPredicate,
            settleAfterFirstMs = settleAfterFirstMs,
            timeoutMs = timeoutMs,
            isComplete = isComplete,
        )
    }

    private suspend fun executeRestGet(
        path: String,
        params: Map<String, String>,
        account: XAccountSession,
        useFastClient: Boolean = false,
        csrfRetried: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        rateLimitTracker.getBlockedUntilEpochMs(activeAcct.userId, path)?.let { resetAt ->
            return@withContext Result.failure(XApiException.RateLimited(path, resetAt))
        }
        val urlBuilder = "${XConstants.BASE_URL}$path".toHttpUrl().newBuilder()
        params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
        val txId = txIdProvider.generate("GET", path, activeAcct.cookieHeader)
        val req = buildBaseRequest(urlBuilder.build().toString(), activeAcct, txId).get().build()

        val startGen = generation.get()
        val client = if (useFastClient) fastClient else httpClient
        val tripleResult = pacer.withPermit(activeAcct.userId, XRequestPriority.INTERACTIVE) {
            runCatching {
                client.await(req).use { resp ->
                    Triple(resp.code, resp.body.string(), resp.headers)
                }
            }
        } ?: return@withContext Result.failure(IllegalStateException("Request deferred by pacer"))
        val triple = tripleResult.getOrElse { return@withContext Result.failure(it) }

        val (code, body, headers) = triple
        rateLimitTracker.recordResponseHeaders(activeAcct.userId, path, headers)
        pacer.recordHeaders(activeAcct.userId, headers)
        emitRateLimit(headers)
        val updatedAcct = syncResponseCookies(activeAcct, startGen, headers)

        val classified = XErrorClassifier.classifyResponse(path, code, body, headers, requireUsableData = false)
            ?: return@withContext Result.success(body)

        if (classified is XApiException.CsrfMismatch && !csrfRetried && updatedAcct.ct0 != activeAcct.ct0) {
            return@withContext executeRestGet(path, params, updatedAcct, useFastClient, csrfRetried = true)
        }
        if (classified is XApiException.RateLimited) {
            rateLimitTracker.markExhausted(updatedAcct.userId, path, classified.resetAtEpochMs)
            pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = false)
        } else if (classified is XApiException.AuthOrChallengeError && classified.isChallengeLocked) {
            pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = true)
        }
        Result.failure(classified)
    }

    private suspend fun postRestForm(
        account: XAccountSession,
        path: String,
        params: Map<String, String>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        val txId = txIdProvider.generate("POST", path, activeAcct.cookieHeader)
        val bodyBuilder = FormBody.Builder()
        params.forEach { (k, v) -> bodyBuilder.add(k, v) }
        val req = buildBaseRequest("${XConstants.BASE_URL}$path", activeAcct, txId)
            .post(bodyBuilder.build())
            .build()
        executeRawWithCookieSync(req, activeAcct, path).map {}
    }

    private suspend fun executeRawWithCookieSync(
        req: Request,
        account: XAccountSession,
        opName: String,
    ): Result<String> {
        val startGen = generation.get()
        return runCatching {
            httpClient.await(req).use { resp ->
                val body = resp.body.string()
                rateLimitTracker.recordResponseHeaders(account.userId, opName, resp.headers)
                syncResponseCookies(account, startGen, resp.headers)
                val classified = XErrorClassifier.classifyResponse(opName, resp.code, body, resp.headers)
                if (classified != null) throw classified
                body
            }
        }
    }

    /**
     * Merges response `Set-Cookie` headers into the account's full cookie jar and persists
     * to [SecureStore] ONLY if the active account generation has not changed mid-flight.
     */
    private suspend fun syncResponseCookies(
        account: XAccountSession,
        requestGen: Int,
        headers: Headers,
    ): XAccountSession {
        val setCookies = headers.values("Set-Cookie")
        if (setCookies.isEmpty()) return account
        val merged = WebSessionCookies.mergeSetCookies(account.cookieHeader, setCookies)
        if (merged == account.cookieHeader) return account

        val newAuth = WebSessionCookies.cookieValue(merged, "auth_token").orEmpty().ifBlank { account.authToken }
        val newCt0 = WebSessionCookies.cookieValue(merged, "ct0").orEmpty().ifBlank { account.ct0 }
        val updated = account.copy(cookieHeader = merged, authToken = newAuth, ct0 = newCt0)

        if (generation.get() == requestGen && currentAccount?.handle.equals(account.handle, ignoreCase = true)) {
            currentAccount = updated
            runCatching { secureStore.updateAccountCookie(account.handle, merged) }
        }
        return updated
    }

    private fun emitRateLimit(headers: Headers) {
        val cb = onRateLimitUpdate ?: return
        val remaining = headers["x-rate-limit-remaining"]?.toIntOrNull() ?: return
        val limit = headers["x-rate-limit-limit"]?.toIntOrNull() ?: remaining
        val resetMs = XErrorClassifier.parseResetHeaderMs(headers) ?: (System.currentTimeMillis() + 60_000L)
        val resetSec = ((resetMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
        cb(RateLimit(remaining = remaining, used = (limit - remaining).coerceAtLeast(0), resetSeconds = resetSec))
    }

    private fun latestAccountSnapshot(account: XAccountSession): XAccountSession {
        val live = currentAccount
        return if (live != null && live.handle.equals(account.handle, ignoreCase = true)) live else account
    }

    private suspend fun ensureGuestToken(): String? {
        val cached = guestToken
        if (!cached.isNullOrBlank() && System.currentTimeMillis() - guestTokenFetchedMs < GUEST_TOKEN_TTL_MS) {
            return cached
        }
        val req = Request.Builder()
            .url(XConstants.GUEST_ACTIVATE_URL)
            .header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
            .header("User-Agent", XConstants.WEB_USER_AGENT)
            .post("".toRequestBody(null))
            .build()
        return runCatching {
            fastClient.await(req).use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val token = JSONObject(resp.body.string()).optString("guest_token")
                if (token.isNotBlank()) {
                    guestToken = token
                    guestTokenFetchedMs = System.currentTimeMillis()
                    token
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun moderationTargetParams(targetUserId: String, handle: String): Map<String, String> {
        val cleanId = targetUserId.trim()
        val cleanHandle = handle.trim().removePrefix("@")
        return when {
            cleanId.isNotBlank() && cleanId.all(Char::isDigit) -> mapOf("user_id" to cleanId)
            cleanHandle.isNotBlank() -> mapOf("screen_name" to cleanHandle)
            else -> mapOf("user_id" to cleanId)
        }
    }

    private fun buildBaseRequest(
        url: String,
        account: XAccountSession,
        txId: String,
        refererOverride: String? = null,
    ): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
            .header("Cookie", account.cookieHeader)
            .header("x-csrf-token", account.ct0)
            .header("x-twitter-auth-type", "OAuth2Session")
            .header("x-twitter-active-user", "yes")
            .header("x-twitter-client-language", browserIdentity.clientLanguage)
            .header("x-client-transaction-id", txId)
            .header("User-Agent", browserIdentity.userAgent)
            .header("Accept-Language", browserIdentity.acceptLanguage)
            .header("sec-ch-ua", browserIdentity.secChUa)
            .header("sec-ch-ua-mobile", browserIdentity.secChUaMobile)
            .header("sec-ch-ua-platform", browserIdentity.secChUaPlatform)
            .header("sec-fetch-dest", "empty")
            .header("sec-fetch-mode", "cors")
            .header("sec-fetch-site", "same-origin")
            .header("Referer", refererOverride ?: "${XConstants.BASE_URL}/home")
            .header("Origin", XConstants.BASE_URL)
            .header("Accept", "*/*")
        registry.currentXpForwardedFor()?.let { xpff ->
            builder.header("x-xp-forwarded-for", xpff)
        }
        return builder
    }

    companion object {
        private const val GUEST_TOKEN_TTL_MS = 30 * 60 * 1000L
        private const val MAX_FEATURE_PATCH_WAVES = 3

        internal fun profileTabUrl(handle: String, operationName: String): String {
            val clean = handle.trim().removePrefix("@")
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
    }
}
