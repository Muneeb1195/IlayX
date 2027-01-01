package com.bennybar.luli_for_reddit.data

import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.DmMessage
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.model.NotificationType
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.model.XUser
import org.json.JSONObject

/**
 * Cohesive internal parser module for X Notifications v2, Direct Messages, native Strato
 * translations, and legacy v1.1 tweet objects. Exposed via [XGraphqlParser] facade methods.
 */
internal object XGraphqlSocialParser {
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
                                usersMap?.optJSONObject(uid)?.let { actors.add(XGraphqlParser.parseLegacyUser(it)) }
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
                usersMap.optJSONObject(uid)?.let { parsedUsers[uid] = XGraphqlParser.parseLegacyUser(it) }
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

    fun parseNativeTranslation(rawJson: String): Pair<String, String>? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val text = root.optString("translation").trim()
        if (text.isBlank()) return null
        val sourceLang = root.optString("localizedSourceLanguage")
            .ifBlank { root.optString("sourceLanguage") }
        return text to sourceLang
    }

    internal fun parseLegacyTweet(json: JSONObject, userJson: JSONObject?, quotedTweet: QuotedTweet?): Tweet {
        val id = json.optString("id_str")
        val author = userJson?.let { XGraphqlParser.parseLegacyUser(it) }
            ?: XUser(id = json.optString("user_id_str"), handle = "xuser", displayName = "X User")
        val rawText = json.optString("full_text").ifBlank { json.optString("text") }
        val entitiesObj = json.optJSONObject("entities")
        val quotedPermalinkUrl = json.optJSONObject("quoted_status_permalink")?.optString("url").orEmpty()
        val (linkPreview, _) = XGraphqlParser.parseLinkPreview(json.optJSONObject("card"), entitiesObj, quotedPermalinkUrl)
        val mediaEntitiesObj = json.optJSONObject("extended_entities") ?: entitiesObj
        val expanded = XGraphqlParser.expandUrls(
            text = rawText,
            entities = entitiesObj,
            quotedShortUrl = quotedPermalinkUrl,
            extraMediaEntities = mediaEntitiesObj.takeIf { it !== entitiesObj },
        )
        val media = XGraphqlParser.parseMediaList(mediaEntitiesObj)
        val quotedStatusId = json.optString("quoted_status_id_str").takeIf { it.isNotBlank() }
        return Tweet(
            id = id,
            conversationId = json.optString("conversation_id_str").ifBlank { id },
            author = author,
            text = expanded,
            createdAtEpochMs = XGraphqlParser.parseTwitterDate(json.optString("created_at")),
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
            isSensitive = json.optBoolean("possibly_sensitive") || XGraphqlParser.hasSensitiveMediaInEntities(mediaEntitiesObj),
            lang = json.optString("lang"),
        )
    }

    private fun parseDmEntry(entry: JSONObject?): DmMessage? {
        val msg = entry?.optJSONObject("message") ?: return null
        val data = msg.optJSONObject("message_data") ?: return null
        val id = msg.optString("id").ifBlank { data.optString("id") }
        val convId = msg.optString("conversation_id")
        if (id.isBlank() || convId.isBlank()) return null
        val photo = data.optJSONObject("attachment")?.optJSONObject("photo")?.optString("media_url_https").orEmpty()
        val entities = data.optJSONObject("entities")
        val rawText = data.optString("text")
        val expandedText = XGraphqlParser.expandUrls(rawText, entities, quotedShortUrl = "")
        val cardObj = data.optJSONObject("attachment")?.optJSONObject("card")
        val (parsedPreview, _) = XGraphqlParser.parseLinkPreview(cardObj, entities, quotedShortUrl = "")
        val linkPreview = parsedPreview ?: LinkUtils.extractFirstExternalUrl(expandedText)?.let { url ->
            LinkPreview(
                url = url,
                displayUrl = LinkUtils.formatDisplayUrl(url),
                domain = LinkUtils.extractHost(url),
            )
        }
        return DmMessage(
            id = id,
            conversationId = convId,
            senderId = data.optString("sender_id"),
            text = expandedText,
            timestampMs = data.optString("time").toLongOrNull() ?: msg.optString("time").toLongOrNull() ?: 0L,
            imageUrl = photo,
            linkPreview = linkPreview,
        )
    }
}
