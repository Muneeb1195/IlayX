package com.bennybar.luli_for_reddit.data

import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.model.ArticleBlock
import com.bennybar.luli_for_reddit.model.CommunitiesHubData
import com.bennybar.luli_for_reddit.model.CommunityNote
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.DmMessage
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.NotificationType
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.ReplyBranch
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.TrendItem
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.UniversalSearchSuggestions
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.model.XCommunity
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.model.XUser
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Defensive, schema-resilient parser for all X GraphQL & REST v1.1/v2 payloads:
 * - Timelines (Home For You/Following, User Tweets/Replies/Media/Likes/Highlights, Bookmarks,
 *   Search, Lists, Communities) with promoted-ad filtering and module extraction.
 * - Threaded `TweetDetail` conversations (ancestors, focal tweet, reply branches, inline cursors).
 * - Long-form `note_tweet`, X Articles (Draft.js blocks + cover/inline media), Community Notes
 *   (`birdwatch_pivot`), Quote Tweets (including tombstones), Polls, and rich Link Cards.
 * - Both 2025/2026 (`core`, `avatar`, `verification`) and `legacy` user schemas + verified badge types.
 * - Trends (`guide.json`), Adaptive Search, Typeahead, Notifications v2, DMs, Lists, Communities,
 *   and native Strato translations.
 */
object XGraphqlParser {
    private val twitterDateFormat = ThreadLocal.withInitial {
        SimpleDateFormat("EEE MMM dd HH:mm:ss ZZZZZ yyyy", Locale.ENGLISH).apply { isLenient = true }
    }
    private val joinedMonthFormat = ThreadLocal.withInitial {
        SimpleDateFormat("MMMM yyyy", Locale.ENGLISH)
    }

    // =========================================================================
    // Timelines
    // =========================================================================

    fun parseTimelinePage(rawJson: String): TimelinePage {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return TimelinePage(emptyList())
        val instructionSets = findAllInstructionsArrays(root)
        if (instructionSets.isEmpty()) return TimelinePage(emptyList())
        val tweets = mutableListOf<Tweet>()
        val seenIds = HashSet<String>()
        var bottomCursor: String? = null
        var topCursor: String? = null

        for (instructions in instructionSets) {
            for (i in 0 until instructions.length()) {
                val inst = instructions.optJSONObject(i) ?: continue
                val type = inst.optString("type")
                val entries = when (type) {
                    "TimelinePinEntry", "TimelineReplaceEntry" -> {
                        val single = inst.optJSONObject("entry")
                        if (single != null) JSONArray().put(single) else null
                    }
                    else -> inst.optJSONArray("entries") ?: inst.optJSONArray("moduleItems")
                } ?: continue

                val isPinnedInst = type == "TimelinePinEntry"
                val isAddToModule = type == "TimelineAddToModule"
                val moduleId = inst.optString("moduleEntryId")
                val addToModuleConvo = isAddToModule && moduleId.contains("conversation", ignoreCase = true)
                val addToModuleTweets = if (addToModuleConvo) mutableListOf<Tweet>() else null

                for (j in 0 until entries.length()) {
                    val entry = entries.optJSONObject(j) ?: continue
                    val entryId = entry.optString("entryId")
                    val content = entry.optJSONObject("content") ?: entry.optJSONObject("item") ?: continue
                    val entryType = content.optString("entryType").ifBlank { content.optString("__typename") }

                    // Cursors
                    if (entryType.contains("Cursor", ignoreCase = true) || entryId.startsWith("cursor-")) {
                        val cType = content.optString("cursorType")
                        val cVal = content.optString("value")
                        if (cVal.isNotBlank()) {
                            if (cType.equals("Bottom", ignoreCase = true) || entryId.startsWith("cursor-bottom")) {
                                bottomCursor = cVal
                            } else if (cType.equals("Top", ignoreCase = true) || entryId.startsWith("cursor-top")) {
                                topCursor = cVal
                            }
                        }
                        continue
                    }

                    // Single tweet entry (also covers TimelineAddToModule items)
                    val itemContent = content.optJSONObject("itemContent")
                        ?: content.optJSONObject("content")?.optJSONObject("itemContent")
                    if (itemContent != null) {
                        val itemType = itemContent.optString("itemType").ifBlank { itemContent.optString("__typename") }
                        if (itemType.contains("Cursor", ignoreCase = true)) {
                            val cType = itemContent.optString("cursorType")
                            val cVal = itemContent.optString("value")
                            if (cVal.isNotBlank()) {
                                if (cType.equals("Bottom", ignoreCase = true)) bottomCursor = cVal
                                else if (cType.equals("Top", ignoreCase = true)) topCursor = cVal
                            }
                            continue
                        }
                        val tweetRes = itemContent.optJSONObject("tweet_results")?.optJSONObject("result")
                        if (tweetRes != null) {
                            val promoted = isPromotedTimelineNode(entryId, itemContent, content, tweetRes)
                            if (!promoted) {
                                parseTweetResult(tweetRes, isPromoted = false)?.let { t ->
                                    if (seenIds.add(t.id)) {
                                        val finalTweet = if (isPinnedInst) t.copy(isPinned = true) else t
                                        if (addToModuleTweets != null) addToModuleTweets.add(finalTweet)
                                        else tweets.add(finalTweet)
                                    }
                                }
                            }
                        }
                        continue
                    }

                    // Module entries (profile-conversation threads, UserMedia profile-grid modules, home modules)
                    val items = content.optJSONArray("items")
                    if (items != null) {
                        val displayType = content.optString("displayType")
                        val isConversationModule = entryId.contains("conversation", ignoreCase = true) ||
                            displayType.contains("Conversation", ignoreCase = true)
                        val moduleTweets = mutableListOf<Tweet>()
                        for (k in 0 until items.length()) {
                            val modEntry = items.optJSONObject(k) ?: continue
                            val modEntryId = modEntry.optString("entryId")
                            val modItem = modEntry.optJSONObject("item")?.optJSONObject("itemContent")
                                ?: modEntry.optJSONObject("content")?.optJSONObject("itemContent")
                                ?: modEntry.optJSONObject("item")?.optJSONObject("content")
                                ?: continue
                            val modType = modItem.optString("itemType").ifBlank { modItem.optString("__typename") }
                            if (modType.contains("Cursor", ignoreCase = true)) {
                                val cType = modItem.optString("cursorType")
                                val cVal = modItem.optString("value")
                                if (cVal.isNotBlank() && cType.equals("Bottom", ignoreCase = true)) {
                                    bottomCursor = cVal
                                }
                                continue
                            }
                            val tweetRes = modItem.optJSONObject("tweet_results")?.optJSONObject("result") ?: continue
                            if (!isPromotedTimelineNode(modEntryId, modItem, modEntry, tweetRes)) {
                                parseTweetResult(tweetRes, isPromoted = false)?.let { t ->
                                    if (seenIds.add(t.id)) moduleTweets.add(t)
                                }
                            }
                        }
                        if (isConversationModule && moduleTweets.size >= 2) {
                            moduleTweets.forEachIndexed { idx, t ->
                                tweets.add(
                                    t.copy(
                                        threadConnectsAbove = idx > 0,
                                        threadConnectsBelow = idx < moduleTweets.lastIndex,
                                    ),
                                )
                            }
                        } else {
                            tweets.addAll(moduleTweets)
                        }
                    }
                }

                if (addToModuleTweets != null && addToModuleTweets.isNotEmpty()) {
                    if (addToModuleTweets.size >= 2) {
                        addToModuleTweets.forEachIndexed { idx, t ->
                            tweets.add(
                                t.copy(
                                    threadConnectsAbove = idx > 0,
                                    threadConnectsBelow = idx < addToModuleTweets.lastIndex,
                                ),
                            )
                        }
                    } else {
                        tweets.addAll(addToModuleTweets)
                    }
                }
            }
        }
        return TimelinePage(tweets = tweets, bottomCursor = bottomCursor, topCursor = topCursor)
    }

    /** Parses `TweetDetail` into ancestors, focal tweet, reply branches, and bottom cursor. */
    fun parseThreadConversation(rawJson: String, focalTweetId: String): ThreadConversation {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return ThreadConversation()
        val instructions = findInstructionsArray(root) ?: return ThreadConversation()

        val ancestors = mutableListOf<Tweet>()
        var focal: Tweet? = null
        val replyBranches = mutableListOf<ReplyBranch>()
        var bottomCursor: String? = null
        var passedFocal = false

        for (i in 0 until instructions.length()) {
            val inst = instructions.optJSONObject(i) ?: continue
            val entries = inst.optJSONArray("entries") ?: inst.optJSONArray("moduleItems") ?: continue
            for (j in 0 until entries.length()) {
                val entry = entries.optJSONObject(j) ?: continue
                val entryId = entry.optString("entryId")
                val content = entry.optJSONObject("content") ?: continue
                val entryType = content.optString("entryType").ifBlank { content.optString("__typename") }

                if (entryType.contains("Cursor", ignoreCase = true) || entryId.startsWith("cursor-")) {
                    val cType = content.optString("cursorType")
                    val cVal = content.optString("value")
                    if (cVal.isNotBlank() && (cType.equals("Bottom", ignoreCase = true) || cType.equals("ShowMoreThreads", ignoreCase = true) || entryId.startsWith("cursor-bottom"))) {
                        bottomCursor = cVal
                    }
                    continue
                }

                // Single tweet item
                val itemContent = content.optJSONObject("itemContent")
                if (itemContent != null) {
                    val itemType = itemContent.optString("itemType")
                    if (itemType == "TimelineTimelineCursor") {
                        val cVal = itemContent.optString("value")
                        if (cVal.isNotBlank()) bottomCursor = cVal
                        continue
                    }
                    val tweetRes = itemContent.optJSONObject("tweet_results")?.optJSONObject("result") ?: continue
                    if (isPromotedTimelineNode(entryId, itemContent, content, tweetRes)) continue
                    val tweet = parseTweetResult(tweetRes, isPromoted = false) ?: continue
                    if (tweet.id == focalTweetId) {
                        focal = tweet
                        passedFocal = true
                    } else if (!passedFocal) {
                        ancestors.add(tweet)
                    } else {
                        replyBranches.add(ReplyBranch(tweets = listOf(tweet)))
                    }
                    continue
                }

                // Conversation module (reply branch with optional inline "Show more replies" cursor)
                val items = content.optJSONArray("items")
                if (items != null) {
                    val branchTweets = mutableListOf<Tweet>()
                    var branchCursor: String? = null
                    var branchCursorLabel = "Show more replies"
                    for (k in 0 until items.length()) {
                        val modEntry = items.optJSONObject(k) ?: continue
                        val modItem = modEntry.optJSONObject("item")?.optJSONObject("itemContent") ?: continue
                        val modType = modItem.optString("itemType").ifBlank { modItem.optString("__typename") }
                        if (modType.contains("Cursor", ignoreCase = true)) {
                            val cVal = modItem.optString("value")
                            if (cVal.isNotBlank()) {
                                branchCursor = cVal
                                modItem.optJSONObject("displayTreatment")?.optString("actionText")?.takeIf { it.isNotBlank() }?.let {
                                    branchCursorLabel = it
                                }
                            }
                            continue
                        }
                        val tweetRes = modItem.optJSONObject("tweet_results")?.optJSONObject("result") ?: continue
                        if (isPromotedTimelineNode(modEntry.optString("entryId"), modItem, modEntry, tweetRes)) continue
                        parseTweetResult(tweetRes, isPromoted = false)?.let { t ->
                            if (t.id == focalTweetId) {
                                focal = t
                                passedFocal = true
                            } else {
                                branchTweets.add(t)
                            }
                        }
                    }
                    if (branchTweets.isNotEmpty() || !branchCursor.isNullOrBlank()) {
                        replyBranches.add(
                            ReplyBranch(
                                tweets = branchTweets,
                                showMoreCursor = branchCursor,
                                showMoreLabel = branchCursorLabel,
                            ),
                        )
                    }
                }
            }
        }
        return ThreadConversation(
            ancestors = ancestors,
            focalTweet = focal,
            replyBranches = replyBranches,
            bottomCursor = bottomCursor,
        )
    }

    fun parseSingleTweetResult(rawJson: String): Tweet? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val data = root.optJSONObject("data") ?: root
        val res = data.optJSONObject("tweetResult")?.optJSONObject("result")
            ?: data.optJSONObject("tweet_result")?.optJSONObject("result")
            ?: data.optJSONObject("create_tweet")?.optJSONObject("tweet_results")?.optJSONObject("result")
            ?: return null
        return parseTweetResult(res, isPromoted = false)
    }

    fun parseCreatedTweet(rawJson: String): Tweet? = parseSingleTweetResult(rawJson)

    // =========================================================================
    // Core Tweet, Article, Community Note & User Parsing
    // =========================================================================

    fun parseTweetResult(rawResult: JSONObject?, isPromoted: Boolean = false): Tweet? {
        if (rawResult == null) return null
        val typename = rawResult.optString("__typename")
        if (typename == "TweetTombstone" || typename == "TweetUnavailable") return null
        val unwrapped = if (typename == "TweetWithVisibilityResults") {
            rawResult.optJSONObject("tweet") ?: rawResult
        } else {
            rawResult.optJSONObject("tweet") ?: rawResult
        }

        val legacy = unwrapped.optJSONObject("legacy") ?: return null

        // Handle Retweet wrapper cleanly: surface original tweet with repostedBy banner
        val rtResult = legacy.optJSONObject("retweeted_status_result")?.optJSONObject("result")
        if (rtResult != null) {
            val reposterObj = unwrapped.optJSONObject("core")?.optJSONObject("user_results")?.optJSONObject("result")
            val reposter = reposterObj?.let { parseUserObject(it) }
            val inner = parseTweetResult(rtResult, isPromoted) ?: return null
            return inner.copy(
                repostedByName = reposter?.displayName ?: inner.repostedByName,
                repostedByHandle = reposter?.handle ?: inner.repostedByHandle,
            )
        }

        val id = unwrapped.optString("rest_id").ifBlank { legacy.optString("id_str") }
        if (id.isBlank()) return null

        val userObj = unwrapped.optJSONObject("core")?.optJSONObject("user_results")?.optJSONObject("result")
        val author = userObj?.let { parseUserObject(it) }
            ?: XUser(id = legacy.optString("user_id_str"), handle = "xuser", displayName = "X User")

        // Prefer long-form note_tweet full text when present
        val noteTweet = unwrapped.optJSONObject("note_tweet")
            ?.optJSONObject("note_tweet_results")
            ?.optJSONObject("result")
        val rawText = noteTweet?.optString("text")?.takeIf { it.isNotBlank() }
            ?: legacy.optString("full_text").ifBlank { legacy.optString("text") }
        val entitiesObj = noteTweet?.optJSONObject("entity_set") ?: legacy.optJSONObject("entities")
        val mediaEntitiesObj = legacy.optJSONObject("extended_entities") ?: legacy.optJSONObject("entities")
        val mediaList = parseMediaList(mediaEntitiesObj)

        val quotedPermalinkUrl = legacy.optJSONObject("quoted_status_permalink")?.optString("url").orEmpty()
        val hasSensitiveMedia = hasSensitiveMediaInEntities(mediaEntitiesObj) ||
            (mediaEntitiesObj !== entitiesObj && hasSensitiveMediaInEntities(entitiesObj))
        val hasVisibilitySensitivity = hasSensitiveVisibilityMetadata(rawResult) ||
            hasSensitiveVisibilityMetadata(unwrapped)
        val createdAtMs = parseTwitterDate(legacy.optString("created_at"))
        val poll = XPollParser.parseCardJson(unwrapped.optJSONObject("card"), createdAtMs)
        val article = parseArticle(unwrapped, id, author.handle)
        val communityNote = parseCommunityNote(unwrapped) ?: parseCommunityNote(rawResult)

        // Quote tweet (including Tombstones)
        val quotedStatusId = legacy.optString("quoted_status_id_str").takeIf { it.isNotBlank() }
        val quotedObj = unwrapped.optJSONObject("quoted_status_result")?.optJSONObject("result")
            ?: legacy.optJSONObject("quoted_status_result")?.optJSONObject("result")
        val quoted = when {
            quotedObj == null -> null
            quotedObj.optString("__typename") == "TweetTombstone" -> {
                val reason = quotedObj.optJSONObject("tombstone")?.optJSONObject("text")?.optString("text")
                    .orEmpty().ifBlank { "This post is unavailable." }
                QuotedTweet.unavailable(quotedStatusId.orEmpty(), reason)
            }
            else -> parseTweetResult(quotedObj, false)?.let { QuotedTweet.fromTweet(it) }
                ?: quotedStatusId?.let { QuotedTweet.unavailable(it) }
        }

        val (linkPreview, strippedShortUrl) = if (poll == null && article == null) {
            parseLinkPreview(unwrapped.optJSONObject("card"), entitiesObj, quotedPermalinkUrl)
        } else {
            null to ""
        }

        val expandedText = expandUrls(
            text = rawText,
            entities = entitiesObj,
            quotedShortUrl = quotedPermalinkUrl,
            strippedPreviewShortUrl = strippedShortUrl,
            strippedPreviewExpandedUrl = linkPreview?.url.orEmpty(),
        )

        val viewsCount = unwrapped.optJSONObject("views")?.optString("count")?.toLongOrNull() ?: 0L
        val communityRes = unwrapped.optJSONObject("community_results")?.optJSONObject("result")
        val communityId = communityRes?.optString("id_str")?.takeIf { it.isNotBlank() }
            ?: communityRes?.optString("rest_id")?.takeIf { it.isNotBlank() }
        val communityName = communityRes?.optString("name")?.takeIf { it.isNotBlank() }

        return Tweet(
            id = id,
            conversationId = legacy.optString("conversation_id_str").ifBlank { id },
            author = author,
            text = expandedText,
            createdAtEpochMs = createdAtMs,
            media = mediaList,
            poll = poll,
            quotedTweet = quoted,
            quotedTweetId = quoted?.id?.takeIf { it.isNotBlank() } ?: quotedStatusId,
            linkPreview = linkPreview,
            article = article,
            communityNote = communityNote,
            replyToHandle = legacy.optString("in_reply_to_screen_name").takeIf { it.isNotBlank() },
            replyToTweetId = legacy.optString("in_reply_to_status_id_str").takeIf { it.isNotBlank() },
            metrics = TweetMetrics(
                replies = legacy.optLong("reply_count"),
                reposts = legacy.optLong("retweet_count"),
                quotes = legacy.optLong("quote_count"),
                likes = legacy.optLong("favorite_count"),
                bookmarks = legacy.optLong("bookmark_count"),
                views = viewsCount,
            ),
            viewerState = ViewerState(
                isLiked = legacy.optBoolean("favorited"),
                isReposted = legacy.optBoolean("retweeted"),
                isBookmarked = legacy.optBoolean("bookmarked"),
            ),
            isSensitive = legacy.optBoolean("possibly_sensitive") ||
                unwrapped.optBoolean("possibly_sensitive") ||
                hasSensitiveMedia ||
                hasVisibilitySensitivity,
            isPromoted = isPromoted,
            lang = legacy.optString("lang"),
            sourceLabel = stripHtml(unwrapped.optString("source")),
            communityId = communityId,
            communityName = communityName,
        )
    }

    /** Parses X's `birdwatch_pivot` Community Notes payload. */
    private fun parseCommunityNote(node: JSONObject?): CommunityNote? {
        val pivot = node?.optJSONObject("birdwatch_pivot") ?: return null
        val subtitle = pivot.optJSONObject("subtitle")?.optString("text").orEmpty()
            .ifBlank { pivot.optJSONObject("note")?.optJSONObject("summary")?.optString("text").orEmpty() }
            .ifBlank { pivot.optString("shorttitle") }
            .trim()
        if (subtitle.isBlank()) return null
        val title = pivot.optString("title").ifBlank { "Readers added context" }
        val url = pivot.optString("destinationUrl")
        val id = pivot.optJSONObject("note")?.optString("rest_id").orEmpty()
        return CommunityNote(id = id, title = title, summary = subtitle, destinationUrl = url)
    }

    /** Parses X Articles (`article.article_results.result`) including Draft.js rich blocks & cover image. */
    private fun parseArticle(tweetNode: JSONObject, tweetId: String, authorHandle: String): XArticle? {
        val art = tweetNode.optJSONObject("article")
            ?.optJSONObject("article_results")
            ?.optJSONObject("result")
            ?: return null
        val title = art.optString("title").trim()
        val preview = art.optString("preview_text").trim()
        if (title.isBlank() && preview.isBlank()) return null

        val coverUrl = art.optJSONObject("cover_media")
            ?.optJSONObject("media_info")
            ?.optString("original_img_url")
            .orEmpty()

        // Map mediaId -> imageUrl from article media_entities
        val mediaUrlById = HashMap<String, String>()
        val mediaEntities = art.optJSONArray("media_entities")
        if (mediaEntities != null) {
            for (i in 0 until mediaEntities.length()) {
                val me = mediaEntities.optJSONObject(i) ?: continue
                val mid = me.optString("media_id")
                val url = me.optJSONObject("media_info")?.optString("original_img_url").orEmpty()
                if (mid.isNotBlank() && url.isNotBlank()) mediaUrlById[mid] = url
            }
        }

        val blocks = mutableListOf<ArticleBlock>()
        val contentState = art.optJSONObject("content_state")
        val entityMap = contentState?.optJSONArray("entityMap")
        val entityImageByKey = HashMap<String, Pair<String, String>>()
        if (entityMap != null) {
            for (i in 0 until entityMap.length()) {
                val e = entityMap.optJSONObject(i) ?: continue
                val key = e.optString("key")
                val data = e.optJSONObject("value")?.optJSONObject("data") ?: continue
                val mediaItems = data.optJSONArray("mediaItems")
                val firstMid = mediaItems?.optJSONObject(0)?.optString("mediaId").orEmpty()
                val imgUrl = mediaUrlById[firstMid].orEmpty()
                val caption = data.optString("caption")
                if (key.isNotBlank() && imgUrl.isNotBlank()) {
                    entityImageByKey[key] = imgUrl to caption
                }
            }
        }

        val rawBlocks = contentState?.optJSONArray("blocks")
        if (rawBlocks != null) {
            for (i in 0 until rawBlocks.length()) {
                val b = rawBlocks.optJSONObject(i) ?: continue
                val bType = b.optString("type", "unstyled")
                val bText = b.optString("text")
                var imgUrl = ""
                var caption = ""
                if (bType == "atomic") {
                    val ranges = b.optJSONArray("entityRanges")
                    val eKey = ranges?.optJSONObject(0)?.opt("key")?.toString().orEmpty()
                    entityImageByKey[eKey]?.let { (u, c) ->
                        imgUrl = u
                        caption = c
                    }
                }
                if (bText.isNotBlank() || imgUrl.isNotBlank()) {
                    blocks.add(ArticleBlock(type = bType, text = bText, imageUrl = imgUrl, caption = caption))
                }
            }
        }

        val id = art.optString("rest_id").ifBlank { tweetId }
        return XArticle(
            id = id,
            title = title.ifBlank { "X Article" },
            previewText = preview,
            coverImageUrl = coverUrl,
            blocks = blocks,
            tweetId = tweetId,
            authorHandle = authorHandle,
            url = "https://x.com/$authorHandle/status/$tweetId",
        )
    }

    // =========================================================================
    // Users, Viewer & Profiles
    // =========================================================================

    fun parseViewerUser(rawJson: String): XUser? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val userRes = root.optJSONObject("data")
            ?.optJSONObject("viewer")
            ?.optJSONObject("user_results")
            ?.optJSONObject("result")
            ?: return null
        return parseUserObject(userRes)
    }

    fun parseUserProfile(rawJson: String): XUser? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val userRes = root.optJSONObject("data")
            ?.optJSONObject("user")
            ?.optJSONObject("result")
            ?: return null
        return parseUserObject(userRes)
    }

    fun parseUsersTimeline(rawJson: String): List<XUser> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val instructions = findInstructionsArray(root) ?: return emptyList()
        val users = mutableListOf<XUser>()
        val seen = HashSet<String>()
        for (i in 0 until instructions.length()) {
            val entries = instructions.optJSONObject(i)?.optJSONArray("entries") ?: continue
            for (j in 0 until entries.length()) {
                val userRes = entries.optJSONObject(j)
                    ?.optJSONObject("content")
                    ?.optJSONObject("itemContent")
                    ?.optJSONObject("user_results")
                    ?.optJSONObject("result")
                    ?: continue
                parseUserObject(userRes)?.let { u ->
                    if (seen.add(u.handle.lowercase())) users.add(u)
                }
            }
        }
        return users
    }

    fun parseInitialStateViewerUser(html: String, preferredUserId: String? = null): XUser? {
        val marker = "window.__INITIAL_STATE__="
        val startIdx = html.indexOf(marker)
        if (startIdx < 0) return null
        val jsonStart = startIdx + marker.length
        val endIdx = html.indexOf(";</script>", jsonStart).takeIf { it > jsonStart }
            ?: html.indexOf("\n", jsonStart).takeIf { it > jsonStart }
            ?: return null
        val rawState = html.substring(jsonStart, endIdx).trim().removeSuffix(";")
        val stateObj = runCatching { JSONObject(rawState) }.getOrNull() ?: return null
        val sessionUserId = stateObj.optJSONObject("session")?.optString("user_id").orEmpty()
            .ifBlank { preferredUserId.orEmpty() }
        val usersMap = stateObj.optJSONObject("entities")?.optJSONObject("users")?.optJSONObject("entities")
            ?: return null
        val userObj = sessionUserId.takeIf { it.isNotBlank() }?.let { usersMap.optJSONObject(it) }
            ?: run {
                val keys = usersMap.keys()
                var first: JSONObject? = null
                while (keys.hasNext()) {
                    val candidate = usersMap.optJSONObject(keys.next())
                    if (candidate != null && candidate.optString("screen_name").isNotBlank()) {
                        first = candidate
                        break
                    }
                }
                first
            }
            ?: return null
        return parseLegacyUser(userObj)
    }

    fun parseUserObject(rawUser: JSONObject): XUser? {
        val core = rawUser.optJSONObject("core")
        val legacy = rawUser.optJSONObject("legacy")
        val avatarObj = rawUser.optJSONObject("avatar")
        val locationObj = rawUser.optJSONObject("location")
        val verificationObj = rawUser.optJSONObject("verification")
        val relationshipObj = rawUser.optJSONObject("relationship_perspectives")
        val relCounts = rawUser.optJSONObject("relationship_counts")
        val profileBioObj = rawUser.optJSONObject("profile_bio")

        val handle = core?.optString("screen_name").orEmpty()
            .ifBlank { legacy?.optString("screen_name").orEmpty() }
            .ifBlank { rawUser.optString("screen_name") }
        if (handle.isBlank()) return null

        val displayName = core?.optString("name").orEmpty()
            .ifBlank { legacy?.optString("name").orEmpty() }
            .ifBlank { rawUser.optString("name") }
            .ifBlank { handle }

        val id = rawUser.optString("rest_id")
            .ifBlank { legacy?.optString("id_str").orEmpty() }
            .ifBlank { rawUser.optString("id_str") }
            .ifBlank { handle }

        val avatarRaw = avatarObj?.optString("image_url").orEmpty()
            .ifBlank { legacy?.optString("profile_image_url_https").orEmpty() }
            .ifBlank { rawUser.optString("profile_image_url_https") }
        val avatar = avatarRaw.replace("_normal", "_400x400")

        val banner = listOf(
            legacy?.optString("profile_banner_url"),
            rawUser.optJSONObject("profile_banner")?.optString("image_url"),
            rawUser.optJSONObject("banner")?.optString("image_url"),
            rawUser.optString("profile_banner_url"),
        ).firstNotNullOfOrNull { c ->
            c?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        }.orEmpty()

        val rawBio = profileBioObj?.optString("description").orEmpty()
            .ifBlank { legacy?.optString("description").orEmpty() }
            .ifBlank { rawUser.optString("description") }
        val descUrls = profileBioObj?.optJSONObject("entities")?.optJSONObject("description")?.optJSONArray("urls")
            ?: legacy?.optJSONObject("entities")?.optJSONObject("description")?.optJSONArray("urls")
            ?: rawUser.optJSONObject("entities")?.optJSONObject("description")?.optJSONArray("urls")
        val bio = expandBioUrls(rawBio, descUrls)

        val websiteUrl = legacy?.optJSONObject("entities")?.optJSONObject("url")?.optJSONArray("urls")
            ?.optJSONObject(0)?.let { it.optString("expanded_url").ifBlank { it.optString("url") } }.orEmpty()
            .ifBlank { legacy?.optString("url").orEmpty() }

        val createdAt = core?.optString("created_at").orEmpty()
            .ifBlank { legacy?.optString("created_at").orEmpty() }
            .ifBlank { rawUser.optString("created_at") }

        val location = locationObj?.optString("location").orEmpty()
            .ifBlank { legacy?.optString("location").orEmpty() }
            .ifBlank { rawUser.optString("location") }

        val followers = listOfNotNull(
            legacy?.optLong("followers_count", -1L)?.takeIf { it >= 0L },
            legacy?.optLong("normal_followers_count", -1L)?.takeIf { it >= 0L },
            relCounts?.optLong("followers", -1L)?.takeIf { it >= 0L },
            rawUser.optLong("followers_count", -1L).takeIf { it >= 0L },
        ).maxOrNull() ?: 0L

        val following = listOfNotNull(
            legacy?.optLong("friends_count", -1L)?.takeIf { it >= 0L },
            relCounts?.optLong("following", -1L)?.takeIf { it >= 0L },
            rawUser.optLong("friends_count", -1L).takeIf { it >= 0L },
        ).maxOrNull() ?: 0L

        val statuses = listOfNotNull(
            legacy?.optLong("statuses_count", -1L)?.takeIf { it >= 0L },
            rawUser.optLong("statuses_count", -1L).takeIf { it >= 0L },
        ).maxOrNull() ?: 0L

        val verifiedTypeRaw = verificationObj?.optString("verified_type").orEmpty()
            .ifBlank { legacy?.optString("verified_type").orEmpty() }
        val isBlue = rawUser.optBoolean("is_blue_verified") ||
            verificationObj?.optBoolean("verified") == true ||
            legacy?.optBoolean("verified") == true
        val verifiedType = when {
            verifiedTypeRaw.equals("Business", ignoreCase = true) -> VerifiedType.GOLD
            verifiedTypeRaw.equals("Government", ignoreCase = true) -> VerifiedType.GREY
            isBlue -> VerifiedType.BLUE
            else -> VerifiedType.NONE
        }

        val interstitial = rawUser.optString("profile_interstitial_type")
            .ifBlank { legacy?.optString("profile_interstitial_type").orEmpty() }

        return XUser(
            id = id,
            handle = handle,
            displayName = displayName,
            avatarUrl = avatar,
            bannerUrl = banner,
            bio = bio,
            location = location,
            websiteUrl = websiteUrl,
            isVerified = verifiedType != VerifiedType.NONE,
            verifiedType = verifiedType,
            followersCount = followers,
            followingCount = following,
            tweetsCount = statuses,
            joinedLabel = formatJoinedMonth(createdAt),
            joinedAtEpochMs = parseTwitterDate(createdAt),
            isFollowing = relationshipObj?.optBoolean("following") == true || legacy?.optBoolean("following") == true,
            isMuted = relationshipObj?.optBoolean("muting") == true || legacy?.optBoolean("muting") == true,
            isBlocked = relationshipObj?.optBoolean("blocking") == true || legacy?.optBoolean("blocking") == true,
            isSensitive = legacy?.optBoolean("possibly_sensitive") == true ||
                rawUser.optBoolean("possibly_sensitive") ||
                isSensitiveProfileInterstitial(interstitial),
            isProtected = legacy?.optBoolean("protected") == true ||
                rawUser.optJSONObject("privacy")?.optBoolean("protected") == true,
            followsViewer = relationshipObj?.optBoolean("followed_by") == true ||
                legacy?.optBoolean("followed_by") == true,
        )
    }

    fun parseLegacyUser(json: JSONObject): XUser {
        val handle = json.optString("screen_name", "user")
        val createdAt = json.optString("created_at")
        val entities = json.optJSONObject("entities")
        val bio = expandBioUrls(
            json.optString("description"),
            entities?.optJSONObject("description")?.optJSONArray("urls"),
        )
        val websiteUrl = entities?.optJSONObject("url")?.optJSONArray("urls")
            ?.optJSONObject(0)?.let { it.optString("expanded_url").ifBlank { it.optString("url") } }
            .orEmpty().ifBlank { json.optString("url") }
        val verified = json.optBoolean("verified") || json.optBoolean("ext_is_blue_verified") || json.optBoolean("is_blue_verified")
        val vType = when {
            json.optString("verified_type").equals("Business", ignoreCase = true) -> VerifiedType.GOLD
            json.optString("verified_type").equals("Government", ignoreCase = true) -> VerifiedType.GREY
            verified -> VerifiedType.BLUE
            else -> VerifiedType.NONE
        }
        return XUser(
            id = json.optString("id_str", handle),
            handle = handle,
            displayName = json.optString("name", handle).ifBlank { handle },
            avatarUrl = json.optString("profile_image_url_https").replace("_normal", "_400x400"),
            bannerUrl = json.optString("profile_banner_url"),
            bio = bio,
            location = json.optString("location"),
            websiteUrl = websiteUrl,
            isVerified = vType != VerifiedType.NONE,
            verifiedType = vType,
            followersCount = maxOf(json.optLong("followers_count"), json.optLong("normal_followers_count")),
            followingCount = json.optLong("friends_count"),
            tweetsCount = json.optLong("statuses_count"),
            joinedLabel = formatJoinedMonth(createdAt),
            joinedAtEpochMs = parseTwitterDate(createdAt),
            isFollowing = json.optBoolean("following"),
            isSensitive = json.optBoolean("possibly_sensitive") ||
                isSensitiveProfileInterstitial(json.optString("profile_interstitial_type")),
            isProtected = json.optBoolean("protected"),
            followsViewer = json.optBoolean("followed_by"),
        )
    }

    // =========================================================================
    // Trends, Adaptive Search & Typeahead
    // =========================================================================

    fun parseExploreTrends(rawJson: String): List<TrendItem> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val trends = mutableListOf<TrendItem>()
        val seen = HashSet<String>()
        val instructions = root.optJSONObject("timeline")?.optJSONArray("instructions") ?: return emptyList()

        for (i in 0 until instructions.length()) {
            val entries = instructions.optJSONObject(i)?.optJSONObject("addEntries")?.optJSONArray("entries") ?: continue
            for (j in 0 until entries.length()) {
                val content = entries.optJSONObject(j)?.optJSONObject("content") ?: continue
                // Direct trend item
                content.optJSONObject("item")?.optJSONObject("content")?.optJSONObject("trend")?.let { t ->
                    extractTrendItem(t, trends.size + 1)?.let { item ->
                        if (seen.add(item.name.lowercase())) trends.add(item)
                    }
                }
                // Timeline module of trends
                val items = content.optJSONObject("timelineModule")?.optJSONArray("items") ?: continue
                for (k in 0 until items.length()) {
                    val t = items.optJSONObject(k)?.optJSONObject("item")?.optJSONObject("content")?.optJSONObject("trend") ?: continue
                    extractTrendItem(t, trends.size + 1)?.let { item ->
                        if (seen.add(item.name.lowercase())) trends.add(item)
                    }
                }
            }
        }
        return trends
    }

    private fun extractTrendItem(t: JSONObject, rank: Int): TrendItem? {
        val name = t.optString("name").trim()
        if (name.isBlank()) return null
        val meta = t.optJSONObject("trendMetadata")
        val domain = meta?.optString("domainContext").orEmpty()
        val countLabel = meta?.optString("metaDescription").orEmpty()
        val query = t.optJSONObject("url")?.optString("url")
            ?.substringAfter("q=", "")
            ?.substringBefore("&")
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrDefault(name) }
            .orEmpty().ifBlank { name }
        return TrendItem(
            name = name,
            query = query,
            category = domain,
            tweetCountLabel = countLabel,
            rank = rank,
        )
    }

    fun parseTypeahead(rawJson: String): UniversalSearchSuggestions {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return UniversalSearchSuggestions()
        val topics = mutableListOf<String>()
        val topicArr = root.optJSONArray("topics")
        if (topicArr != null) {
            for (i in 0 until topicArr.length()) {
                val topic = topicArr.optJSONObject(i)?.optString("topic")?.trim().orEmpty()
                if (topic.isNotBlank()) topics.add(topic)
            }
        }
        val users = mutableListOf<XUser>()
        val userArr = root.optJSONArray("users")
        if (userArr != null) {
            for (i in 0 until userArr.length()) {
                val u = userArr.optJSONObject(i) ?: continue
                users.add(parseLegacyUser(u))
            }
        }
        return UniversalSearchSuggestions(topics = topics.distinct(), users = users)
    }

    fun parseAdaptiveSearch(rawJson: String): Pair<TimelinePage, List<XUser>> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return TimelinePage(emptyList()) to emptyList()
        val global = root.optJSONObject("globalObjects") ?: return TimelinePage(emptyList()) to emptyList()
        val tweetsMap = global.optJSONObject("tweets")
        val usersMap = global.optJSONObject("users")

        val parsedUsers = mutableListOf<XUser>()
        if (usersMap != null) {
            val keys = usersMap.keys()
            while (keys.hasNext()) {
                usersMap.optJSONObject(keys.next())?.let { parsedUsers.add(parseLegacyUser(it)) }
            }
        }

        val parsedTweets = mutableListOf<Tweet>()
        if (tweetsMap != null) {
            val keys = tweetsMap.keys()
            while (keys.hasNext()) {
                val tJson = tweetsMap.optJSONObject(keys.next()) ?: continue
                val uJson = usersMap?.optJSONObject(tJson.optString("user_id_str"))
                val qId = tJson.optString("quoted_status_id_str")
                val quoted = if (qId.isNotBlank()) {
                    tweetsMap.optJSONObject(qId)?.let { qtJson ->
                        val qUser = usersMap?.optJSONObject(qtJson.optString("user_id_str"))
                        QuotedTweet.fromTweet(parseLegacyTweet(qtJson, qUser, null))
                    }
                } else {
                    null
                }
                parsedTweets.add(parseLegacyTweet(tJson, uJson, quoted))
            }
        }
        val sorted = parsedTweets.sortedByDescending { it.createdAtEpochMs }
        return TimelinePage(tweets = sorted) to parsedUsers
    }

    // =========================================================================
    // Lists & Communities
    // =========================================================================

    fun parseLists(rawJson: String): List<XList> {
        val trimmed = rawJson.trim()
        // REST v1.1 lists/list.json returns a JSONArray
        if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return emptyList()
            val out = mutableListOf<XList>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id_str")
                val name = o.optString("name")
                if (id.isBlank() || name.isBlank()) continue
                val owner = o.optJSONObject("user")
                out.add(
                    XList(
                        id = id,
                        name = name,
                        description = o.optString("description"),
                        memberCount = o.optLong("member_count"),
                        subscriberCount = o.optLong("subscriber_count"),
                        isPrivate = o.optString("mode").equals("private", ignoreCase = true),
                        ownerHandle = owner?.optString("screen_name").orEmpty(),
                        ownerName = owner?.optString("name").orEmpty(),
                    ),
                )
            }
            return out
        }

        // GraphQL ListsManagementPageTimeline
        val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return emptyList()
        val lists = mutableListOf<XList>()
        val seen = HashSet<String>()
        collectListObjects(root, lists, seen)
        return lists
    }

    private fun collectListObjects(node: Any?, out: MutableList<XList>, seen: MutableSet<String>) {
        when (node) {
            is JSONObject -> {
                val listObj = node.optJSONObject("list")
                if (listObj != null && listObj.optString("id_str").isNotBlank() && listObj.optString("name").isNotBlank()) {
                    val id = listObj.optString("id_str")
                    if (seen.add(id)) {
                        val owner = listObj.optJSONObject("user_results")?.optJSONObject("result")?.let { parseUserObject(it) }
                        val banner = listObj.optJSONObject("custom_banner_media")?.optJSONObject("media_info")?.optString("original_img_url").orEmpty()
                            .ifBlank { listObj.optJSONObject("default_banner_media")?.optJSONObject("media_info")?.optString("original_img_url").orEmpty() }
                        out.add(
                            XList(
                                id = id,
                                name = listObj.optString("name"),
                                description = listObj.optString("description"),
                                bannerUrl = banner,
                                memberCount = listObj.optLong("member_count"),
                                subscriberCount = listObj.optLong("subscriber_count"),
                                isPrivate = listObj.optString("mode").equals("Private", ignoreCase = true),
                                isPinned = listObj.optBoolean("is_pinned"),
                                ownerHandle = owner?.handle.orEmpty(),
                                ownerName = owner?.displayName.orEmpty(),
                            ),
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectListObjects(node.opt(keys.next()), out, seen)
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectListObjects(node.opt(i), out, seen)
            }
        }
    }

    fun parseCommunities(rawJson: String, forceJoined: Boolean = false): List<XCommunity> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val out = LinkedHashMap<String, XCommunity>()
        collectCommunityObjects(root, out, forceJoined = forceJoined)
        return out.values.toList()
    }

    fun parseCommunityDetail(rawJson: String): XCommunity? = parseCommunities(rawJson).firstOrNull()

    /**
     * Merges one or more X Communities GraphQL payloads (e.g., `CommunitiesMembershipsSlice`,
     * `UserCommunities`, `CommunitiesExploreTimeline`, `CommunitiesRankedTimeline`,
     * `CommunitiesMainPageTimeline`) into a unified [CommunitiesHubData] containing
     * Joined communities, Discover communities, and Discover feed tweets.
     */
    fun parseCommunitiesHub(payloads: Map<String, String>): CommunitiesHubData {
        if (payloads.isEmpty()) return CommunitiesHubData()
        val mergedCommunities = LinkedHashMap<String, XCommunity>()
        val mergedTweets = mutableListOf<Tweet>()
        val seenTweetIds = HashSet<String>()
        var bottomCursor: String? = null

        for ((opName, rawJson) in payloads) {
            if (rawJson.isBlank()) continue
            val isMembershipOp = opName.contains("Membership", ignoreCase = true) ||
                opName.equals("UserCommunities", ignoreCase = true) ||
                opName.contains("TabBar", ignoreCase = true)

            val parsedCommunities = parseCommunities(rawJson, forceJoined = isMembershipOp)
            for (c in parsedCommunities) {
                val prev = mergedCommunities[c.id]
                mergedCommunities[c.id] = if (prev == null) {
                    c
                } else {
                    prev.copy(
                        name = prev.name.ifBlank { c.name },
                        description = if (prev.description.length >= c.description.length) prev.description else c.description,
                        bannerUrl = prev.bannerUrl.ifBlank { c.bannerUrl },
                        memberCount = maxOf(prev.memberCount, c.memberCount),
                        isJoined = prev.isJoined || c.isJoined,
                        role = prev.role.ifBlank { c.role },
                        rules = if (prev.rules.isNotEmpty()) prev.rules else c.rules,
                    )
                }
            }

            val page = parseTimelinePage(rawJson)
            for (tweet in page.tweets) {
                if (seenTweetIds.add(tweet.id)) {
                    mergedTweets.add(tweet)
                }
            }
            if (bottomCursor.isNullOrBlank() && !page.bottomCursor.isNullOrBlank()) {
                bottomCursor = page.bottomCursor
            }
        }

        val all = mergedCommunities.values.toList()
        val joined = all.filter { it.isJoined }
        val discovered = all.filterNot { it.isJoined }
        return CommunitiesHubData(
            joined = joined,
            discovered = discovered,
            feedTweets = mergedTweets,
            bottomCursor = bottomCursor,
        )
    }

    private fun collectCommunityObjects(
        node: Any?,
        out: LinkedHashMap<String, XCommunity>,
        forceJoined: Boolean,
    ) {
        when (node) {
            is JSONObject -> {
                val isCommunity = node.optString("__typename").equals("Community", ignoreCase = true) ||
                    (node.has("member_count") && node.has("name") && (node.has("id_str") || node.has("rest_id")))
                if (isCommunity) {
                    val id = node.optString("id_str").ifBlank { node.optString("rest_id") }
                    val name = node.optString("name").trim()
                    if (id.isNotBlank() && name.isNotBlank()) {
                        val banner = node.optJSONObject("custom_banner_media")?.optJSONObject("media_info")?.optString("original_img_url").orEmpty()
                            .ifBlank { node.optJSONObject("default_banner_media")?.optJSONObject("media_info")?.optString("original_img_url").orEmpty() }
                            .ifBlank { node.optJSONObject("banner_media")?.optJSONObject("media_info")?.optString("original_img_url").orEmpty() }
                        val role = node.optString("role")
                        val canLeave = node.optJSONObject("actions")
                            ?.optJSONObject("leave_action_result")
                            ?.optString("__typename")
                            ?.equals("CommunityLeaveAction", ignoreCase = true) == true
                        val isJoined = forceJoined ||
                            (role.isNotBlank() && !role.equals("NonMember", ignoreCase = true)) ||
                            node.optBoolean("is_member", false) ||
                            canLeave
                        val rules = mutableListOf<String>()
                        val rulesArr = node.optJSONArray("rules")
                        if (rulesArr != null) {
                            for (i in 0 until rulesArr.length()) {
                                val rName = rulesArr.optJSONObject(i)?.optString("name").orEmpty()
                                if (rName.isNotBlank()) rules.add(rName)
                            }
                        }
                        val candidate = XCommunity(
                            id = id,
                            name = name,
                            description = node.optString("description"),
                            bannerUrl = banner,
                            memberCount = node.optLong("member_count"),
                            isJoined = isJoined,
                            role = role,
                            rules = rules,
                        )
                        val prev = out[id]
                        out[id] = if (prev == null) {
                            candidate
                        } else {
                            prev.copy(
                                description = if (prev.description.length >= candidate.description.length) prev.description else candidate.description,
                                bannerUrl = prev.bannerUrl.ifBlank { candidate.bannerUrl },
                                memberCount = maxOf(prev.memberCount, candidate.memberCount),
                                isJoined = prev.isJoined || candidate.isJoined,
                                role = prev.role.ifBlank { candidate.role },
                                rules = if (prev.rules.isNotEmpty()) prev.rules else candidate.rules,
                            )
                        }
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectCommunityObjects(node.opt(keys.next()), out, forceJoined)
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectCommunityObjects(node.opt(i), out, forceJoined)
            }
        }
    }

    // =========================================================================
    // Notifications v2 & Direct Messages
    // =========================================================================

    fun parseNotifications(rawJson: String): Pair<List<XNotification>, String?> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList<XNotification>() to null
        val global = root.optJSONObject("globalObjects") ?: return emptyList<XNotification>() to null
        val notifMap = global.optJSONObject("notifications")
        val usersMap = global.optJSONObject("users")
        val tweetsMap = global.optJSONObject("tweets")

        val out = mutableListOf<XNotification>()
        val seen = HashSet<String>()
        var bottomCursor: String? = null

        val instructions = root.optJSONObject("timeline")?.optJSONArray("instructions")
        if (instructions != null) {
            for (i in 0 until instructions.length()) {
                val inst = instructions.optJSONObject(i) ?: continue
                val entries = inst.optJSONObject("addEntries")?.optJSONArray("entries") ?: continue
                for (j in 0 until entries.length()) {
                    val entry = entries.optJSONObject(j) ?: continue
                    val content = entry.optJSONObject("content") ?: continue
                    val op = content.optJSONObject("operation")?.optJSONObject("cursor")
                    if (op != null && op.optString("cursorType").equals("Bottom", ignoreCase = true)) {
                        bottomCursor = op.optString("value").takeIf { it.isNotBlank() }
                        continue
                    }
                    val itemContent = content.optJSONObject("item")?.optJSONObject("content") ?: continue
                    // Notification item
                    val notifRef = itemContent.optJSONObject("notification")
                    if (notifRef != null) {
                        val id = notifRef.optString("id")
                        val nObj = notifMap?.optJSONObject(id) ?: continue
                        if (!seen.add(id)) continue
                        val message = nObj.optJSONObject("message")?.optString("text").orEmpty()
                        val iconId = nObj.optJSONObject("icon")?.optString("id").orEmpty().lowercase()
                        val type = when {
                            iconId.contains("heart") || message.contains("liked", ignoreCase = true) -> NotificationType.LIKE
                            iconId.contains("retweet") || message.contains("reposted", ignoreCase = true) || message.contains("retweeted", ignoreCase = true) -> NotificationType.REPOST
                            iconId.contains("person") || message.contains("followed", ignoreCase = true) -> NotificationType.FOLLOW
                            message.contains("quoted", ignoreCase = true) -> NotificationType.QUOTE
                            message.contains("replied", ignoreCase = true) -> NotificationType.REPLY
                            else -> NotificationType.SYSTEM
                        }
                        val agg = nObj.optJSONObject("template")?.optJSONObject("aggregateUserActionsV1")
                        val actors = mutableListOf<XUser>()
                        val fromUsers = agg?.optJSONArray("fromUsers")
                        if (fromUsers != null) {
                            for (uIdx in 0 until fromUsers.length()) {
                                val uid = fromUsers.optJSONObject(uIdx)?.optJSONObject("user")?.optString("id").orEmpty()
                                usersMap?.optJSONObject(uid)?.let { actors.add(parseLegacyUser(it)) }
                            }
                        }
                        val targetTweetId = agg?.optJSONArray("targetObjects")?.optJSONObject(0)
                            ?.optJSONObject("tweet")?.optString("id")?.takeIf { it.isNotBlank() }
                        val targetTweet = targetTweetId?.let { tid ->
                            tweetsMap?.optJSONObject(tid)?.let { tJson ->
                                val uJson = usersMap?.optJSONObject(tJson.optString("user_id_str"))
                                parseLegacyTweet(tJson, uJson, null)
                            }
                        }
                        out.add(
                            XNotification(
                                id = id,
                                type = type,
                                message = message,
                                timestampMs = nObj.optString("timestampMs").toLongOrNull() ?: 0L,
                                actors = actors,
                                targetTweet = targetTweet,
                                targetTweetId = targetTweetId,
                            ),
                        )
                    } else {
                        // Direct tweet item (mentions / replies tab)
                        val tweetId = itemContent.optJSONObject("tweet")?.optString("id").orEmpty()
                        if (tweetId.isNotBlank() && seen.add("tweet_$tweetId")) {
                            val tJson = tweetsMap?.optJSONObject(tweetId) ?: continue
                            val uJson = usersMap?.optJSONObject(tJson.optString("user_id_str"))
                            val tweet = parseLegacyTweet(tJson, uJson, null)
                            val isReply = !tweet.replyToTweetId.isNullOrBlank()
                            out.add(
                                XNotification(
                                    id = "tweet_$tweetId",
                                    type = if (isReply) NotificationType.REPLY else NotificationType.MENTION,
                                    message = if (isReply) "@${tweet.author.handle} replied to you" else "@${tweet.author.handle} mentioned you",
                                    timestampMs = tweet.createdAtEpochMs,
                                    actors = listOf(tweet.author),
                                    targetTweet = tweet,
                                    targetTweetId = tweet.id,
                                ),
                            )
                        }
                    }
                }
            }
        }
        return out to bottomCursor
    }

    fun parseDmInbox(rawJson: String, currentUserId: String): List<DmConversation> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val state = root.optJSONObject("inbox_initial_state") ?: root
        val usersMap = state.optJSONObject("users")
        val convMap = state.optJSONObject("conversations") ?: return emptyList()
        val entries = state.optJSONArray("entries")

        val parsedUsers = HashMap<String, XUser>()
        if (usersMap != null) {
            val keys = usersMap.keys()
            while (keys.hasNext()) {
                val uid = keys.next()
                usersMap.optJSONObject(uid)?.let { parsedUsers[uid] = parseLegacyUser(it) }
            }
        }

        val msgsByConv = HashMap<String, MutableList<DmMessage>>()
        if (entries != null) {
            for (i in 0 until entries.length()) {
                val msg = parseDmEntry(entries.optJSONObject(i)) ?: continue
                msgsByConv.getOrPut(msg.conversationId) { mutableListOf() }.add(msg)
            }
        }

        val conversations = mutableListOf<DmConversation>()
        val keys = convMap.keys()
        while (keys.hasNext()) {
            val convId = keys.next()
            val c = convMap.optJSONObject(convId) ?: continue
            val isGroup = c.optString("type").equals("GROUP_DM", ignoreCase = true)
            val partIds = mutableListOf<String>()
            val pArr = c.optJSONArray("participants")
            if (pArr != null) {
                for (i in 0 until pArr.length()) {
                    val uid = pArr.optJSONObject(i)?.optString("user_id").orEmpty()
                    if (uid.isNotBlank()) partIds.add(uid)
                }
            }
            val others = partIds.filter { it != currentUserId }.mapNotNull { parsedUsers[it] }
            val title = c.optString("name").ifBlank {
                if (others.isNotEmpty()) others.joinToString(", ") { it.displayName } else "Direct Message"
            }
            val subtitle = if (isGroup) "${partIds.size} people" else others.firstOrNull()?.let { "@${it.handle}" }.orEmpty()
            val avatar = c.optString("avatar_image_https").ifBlank { others.firstOrNull()?.avatarUrl.orEmpty() }
            val msgs = msgsByConv[convId]?.sortedBy { it.timestampMs }.orEmpty()
            val lastMsg = msgs.lastOrNull()
            val lastRead = c.optString("last_read_event_id")
            val lastEvent = c.optString("sort_event_id").ifBlank { lastMsg?.id.orEmpty() }
            val isUnread = lastEvent.isNotBlank() && lastRead.isNotBlank() && lastEvent != lastRead &&
                (lastEvent.toLongOrNull() ?: 0L) > (lastRead.toLongOrNull() ?: 0L)

            conversations.add(
                DmConversation(
                    id = convId,
                    title = title,
                    subtitle = subtitle,
                    avatarUrl = avatar,
                    participantIds = partIds,
                    participants = others,
                    isGroup = isGroup,
                    lastMessageText = lastMsg?.text.orEmpty().ifBlank { if (lastMsg?.imageUrl?.isNotBlank() == true) "Sent an image" else "" },
                    lastActivityMs = c.optString("sort_timestamp").toLongOrNull() ?: lastMsg?.timestampMs ?: 0L,
                    lastReadEventId = lastRead,
                    lastEventId = lastEvent,
                    isUnread = isUnread,
                    messages = msgs,
                ),
            )
        }
        return conversations.sortedByDescending { it.lastActivityMs }
    }

    fun parseDmConversationMessages(rawJson: String): List<DmMessage> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val timeline = root.optJSONObject("conversation_timeline") ?: root
        val entries = timeline.optJSONArray("entries") ?: return emptyList()
        val out = mutableListOf<DmMessage>()
        for (i in 0 until entries.length()) {
            parseDmEntry(entries.optJSONObject(i))?.let { out.add(it) }
        }
        return out.sortedBy { it.timestampMs }
    }

    private fun parseDmEntry(entry: JSONObject?): DmMessage? {
        val msg = entry?.optJSONObject("message") ?: return null
        val data = msg.optJSONObject("message_data") ?: return null
        val id = msg.optString("id").ifBlank { data.optString("id") }
        val convId = msg.optString("conversation_id")
        if (id.isBlank() || convId.isBlank()) return null
        val photo = data.optJSONObject("attachment")?.optJSONObject("photo")?.optString("media_url_https").orEmpty()
        return DmMessage(
            id = id,
            conversationId = convId,
            senderId = data.optString("sender_id"),
            text = data.optString("text"),
            timestampMs = data.optString("time").toLongOrNull() ?: msg.optString("time").toLongOrNull() ?: 0L,
            imageUrl = photo,
        )
    }

    fun parseNativeTranslation(rawJson: String): Pair<String, String>? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val text = root.optString("translation").trim()
        if (text.isBlank()) return null
        val sourceLang = root.optString("localizedSourceLanguage")
            .ifBlank { root.optString("sourceLanguage") }
        return text to sourceLang
    }

    // =========================================================================
    // Internal Helpers
    // =========================================================================

    private fun parseLegacyTweet(json: JSONObject, userJson: JSONObject?, quotedTweet: QuotedTweet?): Tweet {
        val id = json.optString("id_str")
        val author = userJson?.let { parseLegacyUser(it) }
            ?: XUser(id = json.optString("user_id_str"), handle = "xuser", displayName = "X User")
        val rawText = json.optString("full_text").ifBlank { json.optString("text") }
        val entitiesObj = json.optJSONObject("entities")
        val quotedPermalinkUrl = json.optJSONObject("quoted_status_permalink")?.optString("url").orEmpty()
        val (linkPreview, strippedShort) = parseLinkPreview(json.optJSONObject("card"), entitiesObj, quotedPermalinkUrl)
        val expanded = expandUrls(rawText, entitiesObj, quotedPermalinkUrl, strippedShort, linkPreview?.url.orEmpty())
        val mediaEntitiesObj = json.optJSONObject("extended_entities") ?: entitiesObj
        val media = parseMediaList(mediaEntitiesObj)
        val quotedStatusId = json.optString("quoted_status_id_str").takeIf { it.isNotBlank() }
        return Tweet(
            id = id,
            conversationId = json.optString("conversation_id_str").ifBlank { id },
            author = author,
            text = expanded,
            createdAtEpochMs = parseTwitterDate(json.optString("created_at")),
            media = media,
            quotedTweet = quotedTweet,
            quotedTweetId = quotedTweet?.id?.takeIf { it.isNotBlank() } ?: quotedStatusId,
            linkPreview = linkPreview,
            replyToHandle = json.optString("in_reply_to_screen_name").takeIf { it.isNotBlank() },
            replyToTweetId = json.optString("in_reply_to_status_id_str").takeIf { it.isNotBlank() },
            metrics = TweetMetrics(
                replies = json.optLong("reply_count"),
                reposts = json.optLong("retweet_count"),
                quotes = json.optLong("quote_count"),
                likes = json.optLong("favorite_count"),
            ),
            viewerState = ViewerState(
                isLiked = json.optBoolean("favorited"),
                isReposted = json.optBoolean("retweeted"),
            ),
            isSensitive = json.optBoolean("possibly_sensitive") || hasSensitiveMediaInEntities(mediaEntitiesObj),
            lang = json.optString("lang"),
        )
    }

    private fun parseMediaList(entities: JSONObject?): List<MediaAttachment> {
        val arr = entities?.optJSONArray("media") ?: return emptyList()
        val list = mutableListOf<MediaAttachment>()
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            val mediaType = when (m.optString("type")) {
                "video" -> MediaType.VIDEO
                "animated_gif" -> MediaType.GIF
                else -> MediaType.PHOTO
            }
            val thumb = AdaptiveImageQualitySelector.normalizeMediaUrl(
                m.optString("media_url_https").ifBlank { m.optString("media_url") },
            )
            val videoInfo = m.optJSONObject("video_info")
            val (bestMp4, dataSaverMp4) = AdaptiveImageQualitySelector.pickVideoVariants(
                videoInfo?.optJSONArray("variants"),
            )
            val (width, height) = extractMediaDimensions(m)
            list.add(
                MediaAttachment(
                    id = m.optString("id_str").ifBlank { "$i" },
                    type = mediaType,
                    url = thumb,
                    thumbnailUrl = thumb,
                    videoUrl = bestMp4,
                    dataSaverVideoUrl = dataSaverMp4,
                    width = width,
                    height = height,
                    altText = m.optString("ext_alt_text"),
                    durationMs = videoInfo?.optLong("duration_millis", 0L) ?: 0L,
                ),
            )
        }
        return list
    }

    private fun extractMediaDimensions(mediaObj: JSONObject): Pair<Int, Int> {
        val orig = mediaObj.optJSONObject("original_info")
        val origW = orig?.optInt("width", 0) ?: 0
        val origH = orig?.optInt("height", 0) ?: 0
        if (origW > 0 && origH > 0) return origW to origH
        val sizes = mediaObj.optJSONObject("sizes")
        for (key in arrayOf("large", "medium", "small")) {
            val s = sizes?.optJSONObject(key) ?: continue
            val w = s.optInt("w", 0)
            val h = s.optInt("h", 0)
            if (w > 0 && h > 0) return w to h
        }
        val aspect = mediaObj.optJSONObject("video_info")?.optJSONArray("aspect_ratio")
        if (aspect != null && aspect.length() >= 2) {
            val aw = aspect.optInt(0, 0)
            val ah = aspect.optInt(1, 0)
            if (aw > 0 && ah > 0) return (aw * 100) to (ah * 100)
        }
        return 1200 to 675
    }

    internal fun isPromotedTimelineNode(
        entryId: String,
        itemContent: JSONObject?,
        wrapperObj: JSONObject? = null,
        tweetResult: JSONObject? = null,
    ): Boolean {
        if (entryId.contains("promoted", ignoreCase = true)) return true
        if (itemContent != null) {
            if (itemContent.optJSONObject("promotedMetadata") != null ||
                itemContent.optJSONObject("promoted_metadata") != null ||
                itemContent.optJSONObject("adMetadataContainer") != null
            ) return true
            if (itemContent.optString("itemType").contains("Promoted", ignoreCase = true) ||
                itemContent.optString("tweetDisplayType").equals("Promoted", ignoreCase = true)
            ) return true
        }
        if (wrapperObj != null) {
            if (wrapperObj.optJSONObject("promotedMetadata") != null ||
                wrapperObj.optJSONObject("adMetadataContainer") != null
            ) return true
            val ce = wrapperObj.optJSONObject("clientEventInfo")
            if (ce != null && ce.optString("component").contains("promoted", ignoreCase = true)) return true
        }
        if (tweetResult != null) {
            val u = tweetResult.optJSONObject("tweet") ?: tweetResult
            if (u.optJSONObject("promotedMetadata") != null || tweetResult.optJSONObject("promotedMetadata") != null) return true
        }
        return false
    }

    private fun parseLinkPreview(
        cardObj: JSONObject?,
        entities: JSONObject?,
        quotedShortUrl: String,
    ): Pair<LinkPreview?, String> {
        var externalUrl = ""
        var externalShort = ""
        var externalDisplay = ""
        val urls = entities?.optJSONArray("urls")
        if (urls != null) {
            for (i in 0 until urls.length()) {
                val u = urls.optJSONObject(i) ?: continue
                val shortU = u.optString("url")
                if (shortU.isNotBlank() && shortU == quotedShortUrl) continue
                val exp = u.optString("expanded_url").ifBlank { shortU }
                if (exp.isBlank()) continue
                val host = extractHost(exp)
                val isXInternal = host == "x.com" || host.endsWith(".x.com") ||
                    host == "twitter.com" || host.endsWith(".twitter.com") || host == "t.co"
                if (!isXInternal) {
                    externalUrl = exp
                    externalShort = shortU
                    externalDisplay = u.optString("display_url").ifBlank { host }
                    break
                }
            }
        }

        val legacyCard = cardObj?.optJSONObject("legacy")
        val cardName = legacyCard?.optString("name").orEmpty()
        if (legacyCard != null && !cardName.startsWith("poll")) {
            val bv = legacyCard.optJSONArray("binding_values")
            if (bv != null) {
                val strings = mutableMapOf<String, String>()
                val images = mutableMapOf<String, String>()
                for (i in 0 until bv.length()) {
                    val e = bv.optJSONObject(i) ?: continue
                    val k = e.optString("key")
                    val v = e.optJSONObject("value") ?: continue
                    v.optString("string_value").takeIf { it.isNotBlank() }?.let { strings[k] = it }
                    v.optJSONObject("image_value")?.optString("url")?.takeIf { it.isNotBlank() }?.let { images[k] = it }
                }
                val cardUrl = externalUrl.ifBlank { strings["card_url"].orEmpty() }
                val title = strings["title"].orEmpty()
                val desc = strings["description"].orEmpty()
                val domain = strings["domain"].orEmpty().ifBlank { extractHost(cardUrl) }
                val imgUrl = images["summary_photo_image_large"]
                    ?: images["summary_photo_image_original"]
                    ?: images["photo_image_full_size_large"]
                    ?: images["thumbnail_image_large"]
                    ?: images["thumbnail_image"]
                    ?: images.values.firstOrNull()
                    ?: ""
                if (cardUrl.isNotBlank() && (title.isNotBlank() || desc.isNotBlank() || imgUrl.isNotBlank())) {
                    return LinkPreview(cardUrl, externalDisplay.ifBlank { domain }, domain, title, desc, imgUrl) to externalShort
                }
            }
        }
        if (externalUrl.isNotBlank()) {
            val domain = extractHost(externalUrl)
            return LinkPreview(externalUrl, externalDisplay.ifBlank { domain }, domain) to externalShort
        }
        return null to ""
    }

    private fun expandUrls(
        text: String,
        entities: JSONObject?,
        quotedShortUrl: String,
        strippedPreviewShortUrl: String = "",
        strippedPreviewExpandedUrl: String = "",
    ): String {
        var cleaned = text
        if (quotedShortUrl.isNotBlank()) cleaned = cleaned.replace(quotedShortUrl, "")
        val urls = entities?.optJSONArray("urls")
        if (urls != null) {
            for (i in 0 until urls.length()) {
                val u = urls.optJSONObject(i) ?: continue
                val shortUrl = u.optString("url")
                val expandedUrl = u.optString("expanded_url")
                val displayUrl = u.optString("display_url").ifBlank { expandedUrl }
                val isPreviewed = (strippedPreviewShortUrl.isNotBlank() && shortUrl == strippedPreviewShortUrl) ||
                    (strippedPreviewExpandedUrl.isNotBlank() && expandedUrl == strippedPreviewExpandedUrl)
                if (isPreviewed && shortUrl.isNotBlank()) {
                    cleaned = cleaned.replace(shortUrl, "")
                } else if (shortUrl.isNotBlank() && displayUrl.isNotBlank()) {
                    cleaned = cleaned.replace(shortUrl, displayUrl)
                }
            }
        }
        if (strippedPreviewExpandedUrl.isNotBlank()) cleaned = cleaned.replace(strippedPreviewExpandedUrl, "")
        val media = entities?.optJSONArray("media")
        if (media != null) {
            for (i in 0 until media.length()) {
                val mUrl = media.optJSONObject(i)?.optString("url").orEmpty()
                if (mUrl.isNotBlank()) cleaned = cleaned.replace(mUrl, "")
            }
        }
        return cleaned
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun expandBioUrls(bio: String, descriptionUrls: JSONArray?): String {
        if (bio.isBlank() || descriptionUrls == null) return bio
        var expanded = bio
        for (i in 0 until descriptionUrls.length()) {
            val u = descriptionUrls.optJSONObject(i) ?: continue
            val shortUrl = u.optString("url")
            val expandedUrl = u.optString("expanded_url").ifBlank { u.optString("display_url") }
            if (shortUrl.isNotBlank() && expandedUrl.isNotBlank()) expanded = expanded.replace(shortUrl, expandedUrl)
        }
        return expanded
    }

    private fun hasSensitiveMediaInEntities(entities: JSONObject?): Boolean {
        val arr = entities?.optJSONArray("media") ?: return false
        for (i in 0 until arr.length()) {
            val m = arr.optJSONObject(i) ?: continue
            if (m.optBoolean("possibly_sensitive")) return true
            if (hasAnyTrueFlag(m.optJSONObject("sensitive_media_warning"))) return true
            if (hasAnyTrueFlag(m.optJSONObject("ext_sensitive_media_warning"))) return true
        }
        return false
    }

    private fun hasAnyTrueFlag(obj: JSONObject?): Boolean {
        if (obj == null) return false
        val keys = obj.keys()
        while (keys.hasNext()) if (obj.optBoolean(keys.next())) return true
        return false
    }

    private fun hasSensitiveVisibilityMetadata(node: JSONObject?): Boolean {
        if (node == null) return false
        return node.optJSONObject("mediaVisibilityResults")?.optJSONObject("blurredImageInterstitial") != null ||
            node.optJSONObject("tweetInterstitial") != null
    }

    private fun isSensitiveProfileInterstitial(rawType: String): Boolean {
        if (rawType.isBlank()) return false
        val l = rawType.lowercase(Locale.US)
        return l.contains("sensitive") || l.contains("adult") || l.contains("nsfw")
    }

    private fun findInstructionsArray(node: JSONObject): JSONArray? {
        val all = findAllInstructionsArrays(node)
        return all.firstOrNull { it.length() > 0 } ?: all.firstOrNull()
    }

    private fun findAllInstructionsArrays(node: Any?, out: MutableList<JSONArray> = mutableListOf()): List<JSONArray> {
        when (node) {
            is JSONObject -> {
                node.optJSONArray("instructions")?.let { if (it.length() > 0) out.add(it) }
                val keys = node.keys()
                while (keys.hasNext()) {
                    findAllInstructionsArrays(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    findAllInstructionsArrays(node.opt(i), out)
                }
            }
        }
        return out
    }

    private fun extractHost(url: String): String =
        if (url.isBlank()) "" else runCatching { URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")

    private fun stripHtml(input: String): String = input.replace(Regex("<[^>]*>"), "").trim()

    fun parseTwitterDate(raw: String): Long {
        if (raw.isBlank()) return 0L
        return runCatching { twitterDateFormat.get()?.parse(raw)?.time ?: 0L }.getOrDefault(0L)
    }

    private fun formatJoinedMonth(raw: String): String {
        val ms = parseTwitterDate(raw)
        if (ms <= 0L) return ""
        return runCatching { "Joined ${joinedMonthFormat.get()?.format(java.util.Date(ms))}" }.getOrDefault("")
    }
}
