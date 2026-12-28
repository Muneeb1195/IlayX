package com.bennybar.luli_for_reddit.state

import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Optimistic local state overrides for likes, reposts, bookmarks, polls, and deletions
 * so every screen (Home, Thread, Profile, Search, Bookmarks, Lists) reflects actions instantly.
 */
data class TweetOverride(
    val isLiked: Boolean? = null,
    val likeDelta: Long = 0L,
    val isReposted: Boolean? = null,
    val repostDelta: Long = 0L,
    val isBookmarked: Boolean? = null,
    val bookmarkDelta: Long = 0L,
    val poll: Poll? = null,
    val deleted: Boolean = false,
)

typealias TweetOverrides = TweetOverridesStore

class TweetOverridesStore : UserScoped {
    private val _overrides = MutableStateFlow<Map<String, TweetOverride>>(emptyMap())
    val overrides: StateFlow<Map<String, TweetOverride>> = _overrides
    val state: StateFlow<Map<String, TweetOverride>> get() = _overrides

    override fun onUserChanged(username: String) {
        clear()
    }

    fun apply(tweet: Tweet): Tweet = applyTo(tweet) ?: tweet

    fun applyTo(tweet: Tweet, map: Map<String, TweetOverride> = _overrides.value): Tweet? {
        val ov = map[tweet.id] ?: return tweet
        if (ov.deleted) return null
        val liked = ov.isLiked ?: tweet.viewerState.isLiked
        val reposted = ov.isReposted ?: tweet.viewerState.isReposted
        val bookmarked = ov.isBookmarked ?: tweet.viewerState.isBookmarked
        return tweet.copy(
            poll = ov.poll ?: tweet.poll,
            viewerState = tweet.viewerState.copy(
                isLiked = liked,
                isReposted = reposted,
                isBookmarked = bookmarked,
            ),
            metrics = tweet.metrics.copy(
                likes = (tweet.metrics.likes + ov.likeDelta).coerceAtLeast(0L),
                reposts = (tweet.metrics.reposts + ov.repostDelta).coerceAtLeast(0L),
                bookmarks = (tweet.metrics.bookmarks + ov.bookmarkDelta).coerceAtLeast(0L),
            ),
        )
    }

    fun setLiked(tweet: Tweet, liked: Boolean) {
        val was = (_overrides.value[tweet.id]?.isLiked) ?: tweet.viewerState.isLiked
        if (was == liked) return
        val delta = if (liked) 1L else -1L
        _overrides.update { m ->
            val cur = m[tweet.id] ?: TweetOverride()
            m + (tweet.id to cur.copy(isLiked = liked, likeDelta = cur.likeDelta + delta))
        }
    }

    fun setReposted(tweet: Tweet, reposted: Boolean) {
        val was = (_overrides.value[tweet.id]?.isReposted) ?: tweet.viewerState.isReposted
        if (was == reposted) return
        val delta = if (reposted) 1L else -1L
        _overrides.update { m ->
            val cur = m[tweet.id] ?: TweetOverride()
            m + (tweet.id to cur.copy(isReposted = reposted, repostDelta = cur.repostDelta + delta))
        }
    }

    fun setBookmarked(tweet: Tweet, bookmarked: Boolean) {
        val was = (_overrides.value[tweet.id]?.isBookmarked) ?: tweet.viewerState.isBookmarked
        if (was == bookmarked) return
        val delta = if (bookmarked) 1L else -1L
        _overrides.update { m ->
            val cur = m[tweet.id] ?: TweetOverride()
            m + (tweet.id to cur.copy(isBookmarked = bookmarked, bookmarkDelta = cur.bookmarkDelta + delta))
        }
    }

    fun setPoll(tweetId: String, poll: Poll) {
        _overrides.update { m ->
            val cur = m[tweetId] ?: TweetOverride()
            m + (tweetId to cur.copy(poll = poll))
        }
    }

    fun markDeleted(tweetId: String) {
        _overrides.update { m ->
            val cur = m[tweetId] ?: TweetOverride()
            m + (tweetId to cur.copy(deleted = true))
        }
    }

    fun clear() {
        _overrides.value = emptyMap()
    }
}
