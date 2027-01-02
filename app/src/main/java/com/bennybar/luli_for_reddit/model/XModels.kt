package com.bennybar.luli_for_reddit.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class VerifiedType { NONE, BLUE, GOLD, GREY }

@Immutable
@Serializable
data class XUser(
    val id: String,
    val handle: String,
    val displayName: String,
    val avatarUrl: String = "",
    val bannerUrl: String = "",
    val bio: String = "",
    val bioLinks: List<ArticleLinkRange> = emptyList(),
    val location: String = "",
    val websiteUrl: String = "",
    val isVerified: Boolean = false,
    val verifiedType: VerifiedType = VerifiedType.NONE,
    val followersCount: Long = 0L,
    val followingCount: Long = 0L,
    val tweetsCount: Long = 0L,
    val joinedLabel: String = "",
    val joinedAtEpochMs: Long = 0L,
    val isFollowing: Boolean = false,
    val isMuted: Boolean = false,
    val isBlocked: Boolean = false,
    val isSensitive: Boolean = false,
    val isProtected: Boolean = false,
    val followsViewer: Boolean = false,
) {
    val website: String get() = websiteUrl
    val joinedDate: String get() = joinedLabel
}

@Serializable
enum class MediaType { PHOTO, VIDEO, GIF }

@Immutable
@Serializable
data class MediaAttachment(
    val id: String,
    val type: MediaType,
    val url: String,
    val thumbnailUrl: String = "",
    val videoUrl: String = "",
    val dataSaverVideoUrl: String = "",
    val width: Int = 1200,
    val height: Int = 675,
    val altText: String = "",
    val durationMs: Long = 0L,
) {
    val aspectRatio: Float get() = if (height > 0) (width.toFloat() / height.toFloat()).coerceIn(0.45f, 2.5f) else 16f / 9f
    val previewUrl: String get() = thumbnailUrl.ifBlank { url }
    val hlsUrl: String? get() = videoUrl.takeIf { it.contains(".m3u8") }
}

@Immutable
@Serializable
data class PollChoice(
    val index: Int,
    val label: String,
    val votes: Long = 0L,
)

@Immutable
@Serializable
data class Poll(
    val cardUri: String,
    val choices: List<PollChoice>,
    val totalVotes: Long = 0L,
    val endsAtEpochMs: Long = 0L,
    val isFinal: Boolean = false,
    val votedChoiceIndex: Int? = null,
    val cardName: String = "",
) {
    val isClosed: Boolean get() = isFinal || (endsAtEpochMs > 0L && endsAtEpochMs <= System.currentTimeMillis())
    val selectedChoiceIndex: Int? get() = votedChoiceIndex
    val endsAtLabel: String
        get() {
            if (isClosed) return "Final results"
            if (endsAtEpochMs <= 0L) return ""
            val rem = (endsAtEpochMs - System.currentTimeMillis()).coerceAtLeast(0L)
            val mins = rem / 60_000L
            val hrs = mins / 60L
            val days = hrs / 24L
            return when {
                days >= 1L -> "${days}d left"
                hrs >= 1L -> "${hrs}h left"
                mins >= 1L -> "${mins}m left"
                else -> "Ending soon"
            }
        }

    fun withLocalVote(choiceIndex: Int): Poll {
        val updated = choices.map { c ->
            if (c.index == choiceIndex) c.copy(votes = c.votes + 1L) else c
        }
        return copy(
            choices = updated,
            totalVotes = maxOf(totalVotes + 1L, updated.sumOf { it.votes }),
            votedChoiceIndex = choiceIndex,
        )
    }
}

enum class ArticleBlockType {
    HEADER_ONE,
    HEADER_TWO,
    HEADER_THREE,
    BLOCKQUOTE,
    CODE_BLOCK,
    UNORDERED_LIST_ITEM,
    ORDERED_LIST_ITEM,
    IMAGE,
    PARAGRAPH,
}

@Immutable
@Serializable
data class ArticleLinkRange(
    val start: Int,
    val end: Int,
    val url: String,
)

@Immutable
@Serializable
data class ArticleBlock(
    val type: String = "unstyled", // unstyled, header-one, header-two, header-three, blockquote, unordered-list-item, ordered-list-item, code-block, atomic
    val text: String = "",
    val imageUrl: String = "",
    val caption: String = "",
    val links: List<ArticleLinkRange> = emptyList(),
) {
    val blockType: ArticleBlockType
        get() = when (type.lowercase()) {
            "header-one", "h1" -> ArticleBlockType.HEADER_ONE
            "header-two", "h2" -> ArticleBlockType.HEADER_TWO
            "header-three", "h3" -> ArticleBlockType.HEADER_THREE
            "blockquote" -> ArticleBlockType.BLOCKQUOTE
            "code-block" -> ArticleBlockType.CODE_BLOCK
            "unordered-list-item" -> ArticleBlockType.UNORDERED_LIST_ITEM
            "ordered-list-item" -> ArticleBlockType.ORDERED_LIST_ITEM
            "atomic", "image" -> if (imageUrl.isNotBlank()) ArticleBlockType.IMAGE else ArticleBlockType.PARAGRAPH
            else -> ArticleBlockType.PARAGRAPH
        }
}

@Immutable
@Serializable
data class XArticle(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val previewText: String = "",
    val coverImageUrl: String = "",
    val blocks: List<ArticleBlock> = emptyList(),
    val tweetId: String = "",
    val authorHandle: String = "",
    val url: String = "",
)

@Immutable
@Serializable
data class CommunityNote(
    val id: String = "",
    val title: String = "Readers added context",
    val summary: String,
    val destinationUrl: String = "",
    val links: List<ArticleLinkRange> = emptyList(),
    val footerText: String = "",
) {
    /** Best external URL to view the full note on X (falls back to Birdwatch URL when [id] is known). */
    val resolvedDestinationUrl: String
        get() = destinationUrl.ifBlank {
            if (id.isNotBlank()) "https://x.com/i/birdwatch/n/$id" else ""
        }
}

@Immutable
@Serializable
data class LinkPreview(
    val url: String,
    val displayUrl: String = "",
    val domain: String = "",
    val title: String = "",
    val description: String = "",
    val imageUrl: String = "",
)

@Immutable
@Serializable
data class TweetMetrics(
    val replies: Long = 0L,
    val reposts: Long = 0L,
    val quotes: Long = 0L,
    val likes: Long = 0L,
    val bookmarks: Long = 0L,
    val views: Long = 0L,
)

@Immutable
@Serializable
data class ViewerState(
    val isLiked: Boolean = false,
    val isReposted: Boolean = false,
    val isBookmarked: Boolean = false,
) {
    val liked: Boolean get() = isLiked
    val reposted: Boolean get() = isReposted
    val bookmarked: Boolean get() = isBookmarked
}

@Immutable
@Serializable
data class QuotedTweet(
    val id: String,
    val author: XUser? = null,
    val text: String = "",
    val createdAtEpochMs: Long = 0L,
    val media: List<MediaAttachment> = emptyList(),
    val isUnavailable: Boolean = false,
    val unavailableReason: String = "",
    val metrics: TweetMetrics = TweetMetrics(),
    val viewerState: ViewerState = ViewerState(),
    val poll: Poll? = null,
    val linkPreview: LinkPreview? = null,
    val article: XArticle? = null,
    val communityNote: CommunityNote? = null,
    val isSensitive: Boolean = false,
    val lang: String = "",
) {
    /** Converts an already-loaded quoted tweet into a full [Tweet] snapshot for instant zero-flash opening. */
    fun toTweet(): Tweet? {
        val u = author ?: return null
        if (id.isBlank() || isUnavailable) return null
        return Tweet(
            id = id,
            conversationId = id,
            author = u,
            text = text,
            createdAtEpochMs = createdAtEpochMs,
            media = media,
            poll = poll,
            linkPreview = linkPreview,
            article = article,
            communityNote = communityNote,
            metrics = metrics,
            viewerState = viewerState,
            isSensitive = isSensitive,
            lang = lang,
        )
    }

    companion object {
        fun fromTweet(t: Tweet) = QuotedTweet(
            id = t.id,
            author = t.author,
            text = t.text,
            createdAtEpochMs = t.createdAtEpochMs,
            media = t.media,
            metrics = t.metrics,
            viewerState = t.viewerState,
            poll = t.poll,
            linkPreview = t.linkPreview,
            article = t.article,
            communityNote = t.communityNote,
            isSensitive = t.isSensitive,
            lang = t.lang,
        )

        fun unavailable(id: String, reason: String = "This post is unavailable.") = QuotedTweet(
            id = id,
            isUnavailable = true,
            unavailableReason = reason,
        )
    }
}

@Immutable
@Serializable
data class Tweet(
    val id: String,
    val conversationId: String = id,
    val author: XUser,
    val text: String,
    val createdAtEpochMs: Long = 0L,
    val media: List<MediaAttachment> = emptyList(),
    val poll: Poll? = null,
    val quotedTweet: QuotedTweet? = null,
    val quotedTweetId: String? = null,
    val linkPreview: LinkPreview? = null,
    val article: XArticle? = null,
    val communityNote: CommunityNote? = null,
    val replyToHandle: String? = null,
    val replyToTweetId: String? = null,
    val repostedByName: String? = null,
    val repostedByHandle: String? = null,
    val isPinned: Boolean = false,
    val metrics: TweetMetrics = TweetMetrics(),
    val viewerState: ViewerState = ViewerState(),
    val isSensitive: Boolean = false,
    val isPromoted: Boolean = false,
    val lang: String = "",
    val sourceLabel: String = "",
    val communityName: String? = null,
    val communityId: String? = null,
    val threadConnectsBelow: Boolean = false,
    val threadConnectsAbove: Boolean = false,
) {
    val permalink: String get() = "https://x.com/${author.handle}/status/$id"
    val hasMedia: Boolean get() = media.isNotEmpty()
    val isVideo: Boolean get() = media.any { it.type == MediaType.VIDEO || it.type == MediaType.GIF }
    val repostedBy: String? get() = repostedByName?.takeIf { it.isNotBlank() } ?: repostedByHandle
    val inReplyToHandle: String? get() = replyToHandle
    val createdAtMs: Long get() = createdAtEpochMs
}

@Immutable
@Serializable
data class ReplyBranch(
    val tweets: List<Tweet>,
    val showMoreCursor: String? = null,
    val showMoreLabel: String = "Show more replies",
)

@Immutable
@Serializable
data class ThreadConversation(
    val ancestors: List<Tweet> = emptyList(),
    val focalTweet: Tweet? = null,
    val replyBranches: List<ReplyBranch> = emptyList(),
    val bottomCursor: String? = null,
)

@Immutable
@Serializable
data class TimelinePage(
    val tweets: List<Tweet>,
    val bottomCursor: String? = null,
    val topCursor: String? = null,
)

@Serializable
enum class SearchTab(val label: String, val product: String) {
    TOP("Top", "Top"),
    LATEST("Latest", "Latest"),
    PEOPLE("People", "People"),
    MEDIA("Media", "Media"),
}

@Immutable
@Serializable
data class TrendItem(
    val name: String,
    val query: String,
    val category: String = "",
    val tweetCountLabel: String = "",
    val rank: Int = 0,
)

@Immutable
@Serializable
data class UniversalSearchSuggestions(
    val topics: List<String> = emptyList(),
    val users: List<XUser> = emptyList(),
)

@Immutable
@Serializable
data class XList(
    val id: String,
    val name: String,
    val description: String = "",
    val bannerUrl: String = "",
    val memberCount: Long = 0L,
    val subscriberCount: Long = 0L,
    val isPrivate: Boolean = false,
    val isPinned: Boolean = false,
    val ownerHandle: String = "",
    val ownerName: String = "",
)

@Immutable
@Serializable
data class XCommunity(
    val id: String,
    val name: String,
    val description: String = "",
    val bannerUrl: String = "",
    val memberCount: Long = 0L,
    val isJoined: Boolean = false,
    val role: String = "",
    val rules: List<String> = emptyList(),
)

@Immutable
@Serializable
data class CommunitiesHubData(
    val joined: List<XCommunity> = emptyList(),
    val discovered: List<XCommunity> = emptyList(),
    val feedTweets: List<Tweet> = emptyList(),
    val bottomCursor: String? = null,
) {
    val allCommunities: List<XCommunity> get() = (joined + discovered).distinctBy { it.id }
    val isEmpty: Boolean get() = joined.isEmpty() && discovered.isEmpty() && feedTweets.isEmpty()
}

@Serializable
enum class NotificationType { LIKE, REPOST, REPLY, MENTION, FOLLOW, QUOTE, SYSTEM }

@Immutable
@Serializable
data class XNotification(
    val id: String,
    val type: NotificationType,
    val message: String,
    val timestampMs: Long = 0L,
    val actors: List<XUser> = emptyList(),
    val targetTweet: Tweet? = null,
    val targetTweetId: String? = null,
    val isUnread: Boolean = false,
) {
    val unread: Boolean get() = isUnread
    val previewText: String get() = targetTweet?.text.orEmpty()
}

@Immutable
@Serializable
data class DmMessage(
    val id: String,
    val conversationId: String,
    val senderId: String,
    val text: String,
    val timestampMs: Long = 0L,
    val imageUrl: String = "",
    val media: MediaAttachment? = null,
    val linkPreview: LinkPreview? = null,
    val sharedTweetId: String = "",
    val sharedTweetUrl: String = "",
    val sharedTweetAuthorHandle: String = "",
    val sharedTweetText: String = "",
) {
    val mediaUrl: String get() = media?.previewUrl?.ifBlank { imageUrl } ?: imageUrl
    val resolvedMedia: MediaAttachment?
        get() = media ?: imageUrl.takeIf { it.isNotBlank() }?.let { url ->
            MediaAttachment(id = "dm_img_$id", type = MediaType.PHOTO, url = url, thumbnailUrl = url)
        }
}

@Immutable
@Serializable
data class DmConversation(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val avatarUrl: String = "",
    val participantIds: List<String> = emptyList(),
    val participants: List<XUser> = emptyList(),
    val isGroup: Boolean = false,
    val lastMessageText: String = "",
    val lastActivityMs: Long = 0L,
    val lastReadEventId: String = "",
    val lastEventId: String = "",
    val isUnread: Boolean = false,
    val messages: List<DmMessage> = emptyList(),
) {
    val unread: Boolean get() = isUnread
    val lastTimestampMs: Long get() = lastActivityMs
    val lastMessagePreview: String get() = lastMessageText
}

@Immutable
@Serializable
data class BookmarkFolder(
    val id: String,
    val name: String,
    val thumbnailUrl: String = "",
)
