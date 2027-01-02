package com.bennybar.luli_for_reddit.data

import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.model.ArticleBlock
import com.bennybar.luli_for_reddit.model.ArticleLinkRange
import com.bennybar.luli_for_reddit.model.BookmarkFolder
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
    private val MULTI_SPACE_REGEX = Regex("[ \\t]{2,}")
    private val MULTI_NEWLINE_REGEX = Regex("\\n{3,}")
    private val HTML_TAG_REGEX = Regex("<[^>]*>")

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
        val hasFocalInPayload = containsFocalTweet(instructions, focalTweetId)
        var passedFocal = !hasFocalInPayload

        for (i in 0 until instructions.length()) {
            val inst = instructions.optJSONObject(i) ?: continue
            val entries = inst.optJSONArray("entries") ?: inst.optJSONArray("moduleItems") ?: continue
            for (j in 0 until entries.length()) {
                val entry = entries.optJSONObject(j) ?: continue
                val entryId = entry.optString("entryId")
                val content = entry.optJSONObject("content") ?: entry.optJSONObject("item") ?: continue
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
                        val cType = itemContent.optString("cursorType")
                        val cVal = itemContent.optString("value")
                        if (cVal.isNotBlank() && !cType.equals("Top", ignoreCase = true) && !entryId.startsWith("cursor-top")) {
                            bottomCursor = cVal
                        }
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

        // Quote tweet (including Tombstones and TweetUnavailable)
        val quotedStatusId = legacy.optString("quoted_status_id_str").takeIf { it.isNotBlank() }
        val quotedObj = unwrapped.optJSONObject("quoted_status_result")?.optJSONObject("result")
            ?: legacy.optJSONObject("quoted_status_result")?.optJSONObject("result")
        val quoted = when {
            quotedObj == null -> null
            quotedObj.optString("__typename") == "TweetTombstone" || quotedObj.optString("__typename") == "TweetUnavailable" -> {
                val reason = quotedObj.optJSONObject("tombstone")?.optJSONObject("text")?.optString("text")
                    .orEmpty()
                    .ifBlank { quotedObj.optString("reason") }
                    .ifBlank { "This post is unavailable." }
                QuotedTweet.unavailable(quotedStatusId.orEmpty(), reason)
            }
            else -> parseTweetResult(quotedObj, false)?.let { QuotedTweet.fromTweet(it) }
                ?: quotedStatusId?.let { QuotedTweet.unavailable(it) }
        }

        val (linkPreview, _) = if (poll == null && article == null) {
            parseLinkPreview(unwrapped.optJSONObject("card"), entitiesObj, quotedPermalinkUrl)
        } else {
            null to ""
        }

        // Preserve full cleaned expanded URLs in tweet text; UI hides a duplicate trailing URL
        // only when a link preview card actually renders for that post.
        // Also strip trailing media t.co links from extended_entities when note_tweet.entity_set omits them.
        val expandedText = expandUrls(
            text = rawText,
            entities = entitiesObj,
            quotedShortUrl = quotedPermalinkUrl,
            extraMediaEntities = mediaEntitiesObj.takeIf { it !== entitiesObj },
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

    /** Parses X's `birdwatch_pivot` Community Notes payload including full text, clickable entity links, and footer. */
    internal fun parseCommunityNote(node: JSONObject?): CommunityNote? {
        val pivot = node?.optJSONObject("birdwatch_pivot") ?: return null
        val subtitleObj = pivot.optJSONObject("subtitle")
        val noteObj = pivot.optJSONObject("note")
        val noteSummaryObj = noteObj?.optJSONObject("summary")
        val noteV1SummaryObj = noteObj?.optJSONObject("data_v1")?.optJSONObject("summary")

        // Prefer whichever rich summary object carries the longest non-blank text alongside its matching entities.
        val bestRichObj = listOfNotNull(subtitleObj, noteSummaryObj, noteV1SummaryObj)
            .filter { it.optString("text").isNotBlank() }
            .maxByOrNull { it.optString("text").trim().length }

        val (summary, links) = if (bestRichObj != null) {
            parseRichTextWithEntities(
                rawText = bestRichObj.optString("text"),
                entities = bestRichObj.optJSONArray("entities"),
            )
        } else {
            val fallbackText = decodeBasicHtml(pivot.optString("shorttitle")).trim()
            fallbackText to emptyList()
        }
        if (summary.isBlank()) return null

        val title = decodeBasicHtml(
            pivot.optString("title")
                .ifBlank { pivot.optString("shorttitle") }
                .ifBlank { "Readers added context" },
        ).trim()
        val rawDest = pivot.optString("destinationUrl")
            .ifBlank { pivot.optString("destination_url") }
            .trim()
        val resolvedRawDest = if (rawDest.startsWith("/")) "${XConstants.BASE_URL}$rawDest" else rawDest
        val url = LinkUtils.cleanUrl(resolvedRawDest)
        val id = noteObj?.optString("rest_id").orEmpty()
            .ifBlank { noteObj?.optString("id").orEmpty() }
            .ifBlank { pivot.optString("note_id") }
            .trim()
        val footerText = decodeBasicHtml(pivot.optJSONObject("footer")?.optString("text").orEmpty()).trim()

        return CommunityNote(
            id = id,
            title = title,
            summary = summary,
            destinationUrl = url,
            links = links,
            footerText = footerText,
        )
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
        val entityImageByKey = HashMap<String, Pair<String, String>>()
        val entityLinkByKey = HashMap<String, String>()

        fun indexEntity(key: String, valueObj: JSONObject?) {
            if (key.isBlank() || valueObj == null) return
            val entityType = valueObj.optString("type").uppercase()
            val data = valueObj.optJSONObject("data") ?: return
            if (entityType == "LINK" || data.optString("url").isNotBlank()) {
                val rawLink = data.optString("url").ifBlank { data.optString("href") }
                val cleaned = LinkUtils.cleanUrl(rawLink)
                if (cleaned.isNotBlank()) entityLinkByKey[key] = cleaned
            }
            val mediaItems = data.optJSONArray("mediaItems")
            val firstMid = mediaItems?.optJSONObject(0)?.optString("mediaId").orEmpty()
            val imgUrl = mediaUrlById[firstMid].orEmpty()
            val caption = data.optString("caption")
            if (imgUrl.isNotBlank()) {
                entityImageByKey[key] = imgUrl to caption
            }
        }

        val entityMapArr = contentState?.optJSONArray("entityMap")
        if (entityMapArr != null) {
            for (i in 0 until entityMapArr.length()) {
                val e = entityMapArr.optJSONObject(i) ?: continue
                indexEntity(e.optString("key"), e.optJSONObject("value"))
            }
        } else {
            val entityMapObj = contentState?.optJSONObject("entityMap")
            if (entityMapObj != null) {
                val keys = entityMapObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = entityMapObj.optJSONObject(k)
                    indexEntity(k, v?.optJSONObject("value") ?: v)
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
                val blockLinks = mutableListOf<ArticleLinkRange>()
                val ranges = b.optJSONArray("entityRanges")
                if (bType == "atomic") {
                    val eKey = ranges?.optJSONObject(0)?.opt("key")?.toString().orEmpty()
                    entityImageByKey[eKey]?.let { (u, c) ->
                        imgUrl = u
                        caption = c
                    }
                } else if (ranges != null && bText.isNotEmpty()) {
                    for (r in 0 until ranges.length()) {
                        val rangeObj = ranges.optJSONObject(r) ?: continue
                        val eKey = rangeObj.opt("key")?.toString().orEmpty()
                        val url = entityLinkByKey[eKey] ?: continue
                        val offset = rangeObj.optInt("offset", -1)
                        val length = rangeObj.optInt("length", 0)
                        if (offset >= 0 && length > 0 && offset < bText.length) {
                            val end = (offset + length).coerceAtMost(bText.length)
                            if (end > offset) {
                                blockLinks.add(ArticleLinkRange(start = offset, end = end, url = url))
                            }
                        }
                    }
                }
                if (bText.isNotBlank() || imgUrl.isNotBlank()) {
                    blocks.add(
                        ArticleBlock(
                            type = bType,
                            text = bText,
                            imageUrl = imgUrl,
                            caption = caption,
                            links = blockLinks.sortedBy { it.start },
                        ),
                    )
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

    fun parseUsersTimeline(rawJson: String): List<XUser> = parseUsersTimelinePage(rawJson).first

    /** Parses a user list GraphQL response (`Following`, `Followers`, `SearchTimeline` People) with pagination cursor. */
    fun parseUsersTimelinePage(rawJson: String): Pair<List<XUser>, String?> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList<XUser>() to null
        val instructions = findInstructionsArray(root) ?: return emptyList<XUser>() to null
        val users = mutableListOf<XUser>()
        val seen = HashSet<String>()
        var bottomCursor: String? = null
        for (i in 0 until instructions.length()) {
            val entries = instructions.optJSONObject(i)?.optJSONArray("entries") ?: continue
            for (j in 0 until entries.length()) {
                val entry = entries.optJSONObject(j) ?: continue
                val entryId = entry.optString("entryId")
                val content = entry.optJSONObject("content") ?: continue
                val entryType = content.optString("entryType").ifBlank { content.optString("__typename") }
                if (entryType.contains("Cursor", ignoreCase = true) || entryId.startsWith("cursor-")) {
                    val cType = content.optString("cursorType")
                    val cVal = content.optString("value")
                    if (cVal.isNotBlank() && (cType.equals("Bottom", ignoreCase = true) || entryId.startsWith("cursor-bottom"))) {
                        bottomCursor = cVal
                    }
                    continue
                }
                val itemContent = content.optJSONObject("itemContent")
                if (itemContent != null) {
                    val itemType = itemContent.optString("itemType").ifBlank { itemContent.optString("__typename") }
                    if (itemType.contains("Cursor", ignoreCase = true)) {
                        val cType = itemContent.optString("cursorType")
                        val cVal = itemContent.optString("value")
                        if (cVal.isNotBlank() && cType.equals("Bottom", ignoreCase = true)) {
                            bottomCursor = cVal
                        }
                        continue
                    }
                    val userRes = itemContent.optJSONObject("user_results")?.optJSONObject("result")
                    if (userRes != null) {
                        parseUserObject(userRes)?.let { u ->
                            if (seen.add(u.handle.lowercase())) users.add(u)
                        }
                        continue
                    }
                }
                val items = content.optJSONArray("items") ?: continue
                for (k in 0 until items.length()) {
                    val modUserRes = items.optJSONObject(k)
                        ?.optJSONObject("item")
                        ?.optJSONObject("itemContent")
                        ?.optJSONObject("user_results")
                        ?.optJSONObject("result")
                        ?: continue
                    parseUserObject(modUserRes)?.let { u ->
                        if (seen.add(u.handle.lowercase())) users.add(u)
                    }
                }
            }
        }
        return users to bottomCursor
    }

    /** Parses `BookmarkFoldersSlice` into folders and optional `next_cursor`. */
    fun parseBookmarkFolders(rawJson: String): Pair<List<BookmarkFolder>, String?> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList<BookmarkFolder>() to null
        val viewerResult = root.optJSONObject("data")
            ?.optJSONObject("viewer")
            ?.optJSONObject("user_results")
            ?.optJSONObject("result")
            ?: return emptyList<BookmarkFolder>() to null
        val unwrapped = viewerResult.optJSONObject("user") ?: viewerResult
        val slice = unwrapped.optJSONObject("bookmark_collections_slice") ?: return emptyList<BookmarkFolder>() to null
        val items = slice.optJSONArray("items") ?: return emptyList<BookmarkFolder>() to null
        val folders = ArrayList<BookmarkFolder>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val id = item.optString("id").ifBlank { item.optString("id_str") }
            val name = item.optString("name").trim()
            if (id.isBlank() || name.isBlank()) continue
            val thumb = item.optJSONObject("media")
                ?.optJSONObject("media_info")
                ?.optString("original_img_url")
                .orEmpty()
            folders.add(BookmarkFolder(id = id, name = name, thumbnailUrl = thumb))
        }
        val nextCursor = slice.optJSONObject("slice_info")?.optString("next_cursor")?.takeIf { it.isNotBlank() }
        return folders to nextCursor
    }

    /** Parses `createBookmarkFolder` mutation response. */
    fun parseCreatedBookmarkFolder(rawJson: String): BookmarkFolder? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val created = root.optJSONObject("data")?.optJSONObject("bookmark_collection_create") ?: return null
        val id = created.optString("id").ifBlank { created.optString("id_str") }
        val name = created.optString("name").trim()
        if (id.isBlank() || name.isBlank()) return null
        val thumb = created.optJSONObject("media")
            ?.optJSONObject("media_info")
            ?.optString("original_img_url")
            .orEmpty()
        return BookmarkFolder(id = id, name = name, thumbnailUrl = thumb)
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
        val unwrapped = if (rawUser.optString("__typename") == "UserWithVisibilityResults") {
            rawUser.optJSONObject("user") ?: rawUser
        } else {
            rawUser.optJSONObject("user") ?: rawUser
        }
        val core = unwrapped.optJSONObject("core")
        val legacy = unwrapped.optJSONObject("legacy")
        val avatarObj = unwrapped.optJSONObject("avatar")
        val locationObj = unwrapped.optJSONObject("location")
        val verificationObj = unwrapped.optJSONObject("verification")
        val relationshipObj = unwrapped.optJSONObject("relationship_perspectives")
        val relCounts = unwrapped.optJSONObject("relationship_counts")
        val profileBioObj = unwrapped.optJSONObject("profile_bio")

        val handle = core?.optString("screen_name").orEmpty()
            .ifBlank { legacy?.optString("screen_name").orEmpty() }
            .ifBlank { unwrapped.optString("screen_name") }
        if (handle.isBlank()) return null

        val displayName = core?.optString("name").orEmpty()
            .ifBlank { legacy?.optString("name").orEmpty() }
            .ifBlank { unwrapped.optString("name") }
            .ifBlank { handle }

        val id = unwrapped.optString("rest_id")
            .ifBlank { legacy?.optString("id_str").orEmpty() }
            .ifBlank { unwrapped.optString("id_str") }
            .ifBlank { handle }

        val avatarRaw = avatarObj?.optString("image_url").orEmpty()
            .ifBlank { legacy?.optString("profile_image_url_https").orEmpty() }
            .ifBlank { unwrapped.optString("profile_image_url_https") }
        val avatar = avatarRaw.replace("_normal", "_400x400")

        val banner = listOf(
            legacy?.optString("profile_banner_url"),
            unwrapped.optJSONObject("profile_banner")?.optString("image_url"),
            unwrapped.optJSONObject("banner")?.optString("image_url"),
            unwrapped.optString("profile_banner_url"),
        ).firstNotNullOfOrNull { c ->
            c?.trim()?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        }.orEmpty()

        val rawBio = profileBioObj?.optString("description").orEmpty()
            .ifBlank { legacy?.optString("description").orEmpty() }
            .ifBlank { unwrapped.optString("description") }
        val descUrls = profileBioObj?.optJSONObject("entities")?.optJSONObject("description")?.optJSONArray("urls")
            ?: legacy?.optJSONObject("entities")?.optJSONObject("description")?.optJSONArray("urls")
            ?: unwrapped.optJSONObject("entities")?.optJSONObject("description")?.optJSONArray("urls")
        val (bio, bioLinks) = parseBioWithLinks(rawBio, descUrls)

        val websiteUrls = profileBioObj?.optJSONObject("entities")?.optJSONObject("url")?.optJSONArray("urls")
            ?: legacy?.optJSONObject("entities")?.optJSONObject("url")?.optJSONArray("urls")
            ?: unwrapped.optJSONObject("entities")?.optJSONObject("url")?.optJSONArray("urls")
        val rawWebsiteUrl = websiteUrls?.optJSONObject(0)
            ?.let { it.optString("expanded_url").ifBlank { it.optString("url") } }.orEmpty()
            .ifBlank { profileBioObj?.optString("url").orEmpty() }
            .ifBlank { legacy?.optString("url").orEmpty() }
            .ifBlank { unwrapped.optString("url") }
        val websiteUrl = LinkUtils.cleanUrl(rawWebsiteUrl)

        val createdAt = core?.optString("created_at").orEmpty()
            .ifBlank { legacy?.optString("created_at").orEmpty() }
            .ifBlank { unwrapped.optString("created_at") }

        val location = locationObj?.optString("location").orEmpty()
            .ifBlank { legacy?.optString("location").orEmpty() }
            .ifBlank { unwrapped.optString("location") }

        val followers = listOfNotNull(
            legacy?.optLong("followers_count", -1L)?.takeIf { it >= 0L },
            legacy?.optLong("normal_followers_count", -1L)?.takeIf { it >= 0L },
            relCounts?.optLong("followers", -1L)?.takeIf { it >= 0L },
            unwrapped.optLong("followers_count", -1L).takeIf { it >= 0L },
        ).maxOrNull() ?: 0L

        val following = listOfNotNull(
            legacy?.optLong("friends_count", -1L)?.takeIf { it >= 0L },
            relCounts?.optLong("following", -1L)?.takeIf { it >= 0L },
            unwrapped.optLong("friends_count", -1L).takeIf { it >= 0L },
        ).maxOrNull() ?: 0L

        val statuses = listOfNotNull(
            legacy?.optLong("statuses_count", -1L)?.takeIf { it >= 0L },
            unwrapped.optLong("statuses_count", -1L).takeIf { it >= 0L },
        ).maxOrNull() ?: 0L

        val verifiedTypeRaw = verificationObj?.optString("verified_type").orEmpty()
            .ifBlank { legacy?.optString("verified_type").orEmpty() }
        val isBlue = unwrapped.optBoolean("is_blue_verified") ||
            verificationObj?.optBoolean("verified") == true ||
            legacy?.optBoolean("verified") == true
        val verifiedType = when {
            verifiedTypeRaw.equals("Business", ignoreCase = true) -> VerifiedType.GOLD
            verifiedTypeRaw.equals("Government", ignoreCase = true) -> VerifiedType.GREY
            isBlue -> VerifiedType.BLUE
            else -> VerifiedType.NONE
        }

        val interstitial = unwrapped.optString("profile_interstitial_type")
            .ifBlank { legacy?.optString("profile_interstitial_type").orEmpty() }

        return XUser(
            id = id,
            handle = handle,
            displayName = displayName,
            avatarUrl = avatar,
            bannerUrl = banner,
            bio = bio,
            bioLinks = bioLinks,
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
                unwrapped.optBoolean("possibly_sensitive") ||
                isSensitiveProfileInterstitial(interstitial),
            isProtected = legacy?.optBoolean("protected") == true ||
                unwrapped.optJSONObject("privacy")?.optBoolean("protected") == true,
            followsViewer = relationshipObj?.optBoolean("followed_by") == true ||
                legacy?.optBoolean("followed_by") == true,
        )
    }

    fun parseLegacyUser(json: JSONObject): XUser {
        val handle = json.optString("screen_name", "user")
        val createdAt = json.optString("created_at")
        val entities = json.optJSONObject("entities")
        val (bio, bioLinks) = parseBioWithLinks(
            json.optString("description"),
            entities?.optJSONObject("description")?.optJSONArray("urls"),
        )
        val websiteUrl = LinkUtils.cleanUrl(
            entities?.optJSONObject("url")?.optJSONArray("urls")
                ?.optJSONObject(0)?.let { it.optString("expanded_url").ifBlank { it.optString("url") } }
                .orEmpty().ifBlank { json.optString("url") },
        )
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
            bioLinks = bioLinks,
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

        val parsedTweetsById = LinkedHashMap<String, Tweet>()
        val quotedIds = HashSet<String>()
        if (tweetsMap != null) {
            val keys = tweetsMap.keys()
            while (keys.hasNext()) {
                val tJson = tweetsMap.optJSONObject(keys.next()) ?: continue
                val uJson = usersMap?.optJSONObject(tJson.optString("user_id_str"))
                val qId = tJson.optString("quoted_status_id_str")
                if (qId.isNotBlank()) quotedIds.add(qId)
                val quoted = if (qId.isNotBlank()) {
                    tweetsMap.optJSONObject(qId)?.let { qtJson ->
                        val qUser = usersMap?.optJSONObject(qtJson.optString("user_id_str"))
                        QuotedTweet.fromTweet(parseLegacyTweet(qtJson, qUser, null))
                    }
                } else {
                    null
                }
                val parsed = parseLegacyTweet(tJson, uJson, quoted)
                parsedTweetsById[parsed.id] = parsed
            }
        }
        // Extract ordering & bottomCursor from timeline.instructions when present; avoid duplicating quoted tweets.
        val timelineInstructions = root.optJSONObject("timeline")?.optJSONArray("instructions")
        val orderedIds = mutableListOf<String>()
        var bottomCursor: String? = null
        if (timelineInstructions != null) {
            for (i in 0 until timelineInstructions.length()) {
                val inst = timelineInstructions.optJSONObject(i) ?: continue
                val addEntries = inst.optJSONObject("addEntries")?.optJSONArray("entries")
                    ?: inst.optJSONArray("entries")
                    ?: continue
                for (j in 0 until addEntries.length()) {
                    val entry = addEntries.optJSONObject(j) ?: continue
                    val entryId = entry.optString("entryId")
                    val content = entry.optJSONObject("content") ?: continue
                    val operation = content.optJSONObject("operation")
                    val cursor = operation?.optJSONObject("cursor")
                    if (cursor != null) {
                        val cType = cursor.optString("cursorType")
                        val cVal = cursor.optString("value")
                        if (cVal.isNotBlank() && (cType.equals("Bottom", ignoreCase = true) || entryId.startsWith("cursor-bottom"))) {
                            bottomCursor = cVal
                        }
                        continue
                    }
                    val tid = content.optJSONObject("item")?.optJSONObject("content")?.optJSONObject("tweet")?.optString("id").orEmpty()
                    if (tid.isNotBlank()) orderedIds.add(tid)
                }
            }
        }
        val sorted = if (orderedIds.isNotEmpty()) {
            orderedIds.distinct().mapNotNull { parsedTweetsById[it] }
        } else {
            parsedTweetsById.values.filter { it.id !in quotedIds }.sortedByDescending { it.createdAtEpochMs }
        }
        return TimelinePage(tweets = sorted, bottomCursor = bottomCursor) to parsedUsers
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
    // Notifications v2 & Direct Messages (delegated to XGraphqlSocialParser)
    // =========================================================================

    fun parseNotifications(rawJson: String): Pair<List<XNotification>, String?> =
        XGraphqlSocialParser.parseNotifications(rawJson)

    fun parseDmInbox(rawJson: String, currentUserId: String): List<DmConversation> =
        XGraphqlSocialParser.parseDmInbox(rawJson, currentUserId)

    fun parseDmConversationMessages(rawJson: String): List<DmMessage> =
        XGraphqlSocialParser.parseDmConversationMessages(rawJson)

    fun parseNativeTranslation(rawJson: String): Pair<String, String>? =
        XGraphqlSocialParser.parseNativeTranslation(rawJson)

    // =========================================================================
    // Internal Helpers
    // =========================================================================

    internal fun parseLegacyTweet(json: JSONObject, userJson: JSONObject?, quotedTweet: QuotedTweet?): Tweet =
        XGraphqlSocialParser.parseLegacyTweet(json, userJson, quotedTweet)

    internal fun parseMediaList(entities: JSONObject?): List<MediaAttachment> {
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

    internal fun parseLinkPreview(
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
                val exp = LinkUtils.cleanUrl(u.optString("expanded_url").ifBlank { shortU })
                if (exp.isBlank()) continue
                val host = LinkUtils.extractHost(exp)
                val isXInternal = host == "x.com" || host.endsWith(".x.com") ||
                    host == "twitter.com" || host.endsWith(".twitter.com") || host == "t.co"
                if (!isXInternal) {
                    externalUrl = exp
                    externalShort = shortU
                    externalDisplay = LinkUtils.formatDisplayUrl(exp).ifBlank { u.optString("display_url").ifBlank { host } }
                    break
                }
            }
        }

        val legacyCard = cardObj?.optJSONObject("legacy") ?: cardObj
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
                val cardUrl = LinkUtils.cleanUrl(externalUrl.ifBlank { strings["card_url"].orEmpty() })
                val title = strings["title"].orEmpty()
                val desc = strings["description"].orEmpty()
                val domain = strings["domain"].orEmpty().removePrefix("www.").ifBlank { LinkUtils.extractHost(cardUrl) }
                val imgUrl = images["summary_photo_image_large"]
                    ?: images["summary_photo_image_original"]
                    ?: images["photo_image_full_size_large"]
                    ?: images["thumbnail_image_large"]
                    ?: images["thumbnail_image"]
                    ?: images.values.firstOrNull()
                    ?: ""
                if (cardUrl.isNotBlank() && (title.isNotBlank() || desc.isNotBlank() || imgUrl.isNotBlank())) {
                    return LinkPreview(
                        url = cardUrl,
                        displayUrl = LinkUtils.formatDisplayUrl(cardUrl).ifBlank { externalDisplay.ifBlank { domain } },
                        domain = domain,
                        title = title,
                        description = desc,
                        imageUrl = imgUrl,
                    ) to externalShort
                }
            }
        }
        if (externalUrl.isNotBlank()) {
            val domain = LinkUtils.extractHost(externalUrl)
            return LinkPreview(
                url = externalUrl,
                displayUrl = externalDisplay.ifBlank { LinkUtils.formatDisplayUrl(externalUrl).ifBlank { domain } },
                domain = domain,
            ) to externalShort
        }
        return null to ""
    }

    internal fun expandUrls(
        text: String,
        entities: JSONObject?,
        quotedShortUrl: String = "",
        extraMediaEntities: JSONObject? = null,
    ): String {
        var cleaned = text
        if (quotedShortUrl.isNotBlank()) cleaned = cleaned.replace(quotedShortUrl, "")
        val urls = entities?.optJSONArray("urls")
        if (urls != null) {
            for (i in 0 until urls.length()) {
                val u = urls.optJSONObject(i) ?: continue
                val shortUrl = u.optString("url")
                val rawExpanded = u.optString("expanded_url").ifBlank { u.optString("url") }
                val cleanExpanded = LinkUtils.cleanUrl(rawExpanded)
                if (shortUrl.isNotBlank() && cleanExpanded.isNotBlank()) {
                    cleaned = cleaned.replace(shortUrl, cleanExpanded)
                }
            }
        }
        fun stripMediaUrls(mediaOwner: JSONObject?) {
            val media = mediaOwner?.optJSONArray("media") ?: return
            for (i in 0 until media.length()) {
                val mUrl = media.optJSONObject(i)?.optString("url").orEmpty()
                if (mUrl.isNotBlank()) cleaned = cleaned.replace(mUrl, "")
            }
        }
        stripMediaUrls(entities)
        if (extraMediaEntities != null) stripMediaUrls(extraMediaEntities)
        return cleaned
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
            .replace(MULTI_SPACE_REGEX, " ")
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .trim()
    }

    private data class RawTextSpan(
        val startChar: Int,
        val endChar: Int,
        val replacementText: String?,
        val url: String,
    )

    private fun codePointOffsetToCharIndex(text: String, cpOffset: Int): Int {
        if (cpOffset <= 0 || text.isEmpty()) return 0
        val totalCodePoints = text.codePointCount(0, text.length)
        if (cpOffset >= totalCodePoints) return text.length
        return text.offsetByCodePoints(0, cpOffset)
    }

    private fun decodeBasicHtml(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&amp;", "&")

    private fun rebuildTextWithLinkRanges(
        rawText: String,
        spans: List<RawTextSpan>,
        trimEdges: Boolean,
    ): Pair<String, List<ArticleLinkRange>> {
        if (rawText.isEmpty()) return "" to emptyList()
        val sorted = spans
            .filter { it.startChar in 0 until rawText.length && it.endChar > it.startChar && it.url.isNotBlank() }
            .sortedBy { it.startChar }

        val sb = StringBuilder(rawText.length + 16)
        val outLinks = mutableListOf<ArticleLinkRange>()
        var cursor = 0
        for (span in sorted) {
            if (span.startChar < cursor) continue
            val safeEnd = span.endChar.coerceAtMost(rawText.length)
            if (span.startChar > cursor) {
                sb.append(decodeBasicHtml(rawText.substring(cursor, span.startChar)))
            }
            val newStart = sb.length
            val label = span.replacementText ?: decodeBasicHtml(rawText.substring(span.startChar, safeEnd))
            sb.append(label)
            val newEnd = sb.length
            if (newEnd > newStart) {
                outLinks.add(ArticleLinkRange(start = newStart, end = newEnd, url = span.url))
            }
            cursor = safeEnd
        }
        if (cursor < rawText.length) {
            sb.append(decodeBasicHtml(rawText.substring(cursor)))
        }

        val built = sb.toString()
        if (!trimEdges) return built to outLinks

        val leadingTrim = built.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) built.length else it }
        val trimmed = built.trim()
        if (trimmed.isEmpty()) return "" to emptyList()
        val shifted = outLinks.mapNotNull { range ->
            val s = (range.start - leadingTrim).coerceIn(0, trimmed.length)
            val e = (range.end - leadingTrim).coerceIn(s, trimmed.length)
            if (e > s) range.copy(start = s, end = e) else null
        }
        return trimmed to shifted
    }

    /**
     * Parses X RichText `{ text, entities: [{ fromIndex, toIndex, ref: { url } }] }` (used in Community Notes).
     */
    internal fun parseRichTextWithEntities(rawText: String, entities: JSONArray?): Pair<String, List<ArticleLinkRange>> {
        if (rawText.isBlank()) return "" to emptyList()
        if (entities == null || entities.length() == 0) {
            return decodeBasicHtml(rawText).trim() to emptyList()
        }
        val spans = mutableListOf<RawTextSpan>()
        for (i in 0 until entities.length()) {
            val e = entities.optJSONObject(i) ?: continue
            val fromCp = e.optInt("fromIndex", e.optInt("from_index", -1))
            val toCp = e.optInt("toIndex", e.optInt("to_index", -1))
            if (fromCp < 0 || toCp <= fromCp) continue
            val ref = e.optJSONObject("ref")
            val rawUrl = ref?.optString("url").orEmpty()
                .ifBlank { ref?.optString("timeline_url").orEmpty() }
                .ifBlank { e.optString("expanded_url") }
                .ifBlank { e.optString("url") }
                .trim()
            if (rawUrl.isBlank()) continue
            val normalizedRaw = if (rawUrl.startsWith("/")) "${XConstants.BASE_URL}$rawUrl" else rawUrl
            val cleanUrl = LinkUtils.cleanUrl(normalizedRaw).ifBlank { LinkUtils.normalizeUrl(normalizedRaw) }
            if (cleanUrl.isBlank()) continue
            val startChar = codePointOffsetToCharIndex(rawText, fromCp)
            val endChar = codePointOffsetToCharIndex(rawText, toCp)
            if (endChar > startChar) {
                spans.add(RawTextSpan(startChar = startChar, endChar = endChar, replacementText = null, url = cleanUrl))
            }
        }
        return rebuildTextWithLinkRanges(rawText, spans, trimEdges = true)
    }

    /**
     * Expands profile bio `entities.description.urls` using X's exact code-point `indices` (falling back
     * to substring lookup when indices are missing) and returns the clean bio plus exact clickable
     * [ArticleLinkRange] boundaries so adjacent text (`|Writer`, `•NYC`, emojis) is never swallowed.
     */
    internal fun parseBioWithLinks(bio: String, descriptionUrls: JSONArray?): Pair<String, List<ArticleLinkRange>> {
        if (bio.isBlank()) return "" to emptyList()
        if (descriptionUrls == null || descriptionUrls.length() == 0) {
            return decodeBasicHtml(bio) to emptyList()
        }
        val spans = mutableListOf<RawTextSpan>()
        var fallbackSearchFrom = 0
        for (i in 0 until descriptionUrls.length()) {
            val u = descriptionUrls.optJSONObject(i) ?: continue
            val shortUrl = u.optString("url").trim()
            val rawExpanded = u.optString("expanded_url")
                .ifBlank { u.optString("display_url") }
                .ifBlank { shortUrl }
                .trim()
            val cleanExpanded = LinkUtils.cleanUrl(rawExpanded).ifBlank { LinkUtils.normalizeUrl(rawExpanded) }
            if (cleanExpanded.isBlank()) continue

            val rawDisplay = u.optString("display_url").trim()
            val displayLabel = if (rawDisplay.isNotBlank() && !rawDisplay.startsWith("http://t.co", true) && !rawDisplay.startsWith("https://t.co", true)) {
                rawDisplay
            } else {
                LinkUtils.formatDisplayUrl(cleanExpanded).ifBlank { cleanExpanded }
            }

            val indices = u.optJSONArray("indices")
            var startChar = -1
            var endChar = -1
            if (indices != null && indices.length() >= 2) {
                val cpStart = indices.optInt(0, -1)
                val cpEnd = indices.optInt(1, -1)
                if (cpStart >= 0 && cpEnd > cpStart) {
                    val s = codePointOffsetToCharIndex(bio, cpStart)
                    val e = codePointOffsetToCharIndex(bio, cpEnd)
                    if (e > s) {
                        if (shortUrl.isBlank() || bio.substring(s, e) == shortUrl) {
                            startChar = s
                            endChar = e
                        } else {
                            // If X's indices drifted slightly due to HTML escaping in raw bio, locate shortUrl nearby.
                            val nearIdx = bio.indexOf(shortUrl, startIndex = (s - 12).coerceAtLeast(0))
                            if (nearIdx >= 0 && nearIdx <= s + 24) {
                                startChar = nearIdx
                                endChar = nearIdx + shortUrl.length
                            } else {
                                startChar = s
                                endChar = e
                            }
                        }
                    }
                }
            }
            if (startChar < 0 && shortUrl.isNotBlank()) {
                val idx = bio.indexOf(shortUrl, startIndex = fallbackSearchFrom)
                    .takeIf { it >= 0 }
                    ?: bio.indexOf(shortUrl)
                if (idx >= 0) {
                    startChar = idx
                    endChar = idx + shortUrl.length
                    fallbackSearchFrom = endChar
                }
            }
            if (startChar >= 0 && endChar > startChar) {
                spans.add(
                    RawTextSpan(
                        startChar = startChar,
                        endChar = endChar,
                        replacementText = displayLabel,
                        url = cleanExpanded,
                    ),
                )
            }
        }
        return rebuildTextWithLinkRanges(bio, spans, trimEdges = false)
    }

    internal fun hasSensitiveMediaInEntities(entities: JSONObject?): Boolean {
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

    private fun containsFocalTweet(instructions: JSONArray, focalTweetId: String): Boolean {
        if (focalTweetId.isBlank()) return false
        for (i in 0 until instructions.length()) {
            val inst = instructions.optJSONObject(i) ?: continue
            val entries = inst.optJSONArray("entries") ?: inst.optJSONArray("moduleItems") ?: continue
            for (j in 0 until entries.length()) {
                val entry = entries.optJSONObject(j) ?: continue
                val content = entry.optJSONObject("content") ?: entry.optJSONObject("item") ?: continue
                val itemContent = content.optJSONObject("itemContent")
                if (itemContent != null) {
                    val res = itemContent.optJSONObject("tweet_results")?.optJSONObject("result")
                    if (res?.optString("rest_id") == focalTweetId || res?.optJSONObject("tweet")?.optString("rest_id") == focalTweetId) {
                        return true
                    }
                }
                val items = content.optJSONArray("items") ?: continue
                for (k in 0 until items.length()) {
                    val res = items.optJSONObject(k)?.optJSONObject("item")?.optJSONObject("itemContent")
                        ?.optJSONObject("tweet_results")?.optJSONObject("result")
                    if (res?.optString("rest_id") == focalTweetId || res?.optJSONObject("tweet")?.optString("rest_id") == focalTweetId) {
                        return true
                    }
                }
            }
        }
        return false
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

    private fun stripHtml(input: String): String = input.replace(HTML_TAG_REGEX, "").trim()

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
