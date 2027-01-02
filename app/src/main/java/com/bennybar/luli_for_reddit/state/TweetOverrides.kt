package com.bennybar.luli_for_reddit.state

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Optimistic local state overrides for likes, reposts, bookmarks, polls, and deletions
 * so every screen (Home, Thread, Profile, Search, Bookmarks, Lists) reflects actions instantly.
 */
@Immutable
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

class TweetOverridesStore(
    private val maxEntries: Int = MAX_ENTRIES,
) : UserScoped {
    private val _overrides = MutableStateFlow<Map<String, TweetOverride>>(emptyMap())
    val overrides: StateFlow<Map<String, TweetOverride>> = _overrides
    val state: StateFlow<Map<String, TweetOverride>> get() = _overrides

    override fun onUserChanged(username: String) {
        clear()
    }

    fun apply(tweet: Tweet): Tweet = applyTo(tweet) ?: tweet

    fun applySingle(tweet: Tweet, ov: TweetOverride?): Tweet = applyOverrideOrNull(tweet, ov) ?: tweet

    fun applyTo(tweet: Tweet, map: Map<String, TweetOverride> = _overrides.value): Tweet? =
        applyOverrideOrNull(tweet, map[tweet.id])

    internal fun applyOverrideOrNull(tweet: Tweet, ov: TweetOverride?): Tweet? {
        if (ov == null) return tweet
        if (ov.deleted) return null
        val liked = ov.isLiked ?: tweet.viewerState.isLiked
        val reposted = ov.isReposted ?: tweet.viewerState.isReposted
        val bookmarked = ov.isBookmarked ?: tweet.viewerState.isBookmarked
        val likeDelta = when {
            ov.isLiked == null || ov.isLiked == tweet.viewerState.isLiked -> 0L
            ov.isLiked -> 1L
            else -> -1L
        }
        val repostDelta = when {
            ov.isReposted == null || ov.isReposted == tweet.viewerState.isReposted -> 0L
            ov.isReposted -> 1L
            else -> -1L
        }
        val bookmarkDelta = when {
            ov.isBookmarked == null || ov.isBookmarked == tweet.viewerState.isBookmarked -> 0L
            ov.isBookmarked -> 1L
            else -> -1L
        }
        return tweet.copy(
            poll = ov.poll ?: tweet.poll,
            viewerState = tweet.viewerState.copy(
                isLiked = liked,
                isReposted = reposted,
                isBookmarked = bookmarked,
            ),
            metrics = tweet.metrics.copy(
                likes = (tweet.metrics.likes + likeDelta).coerceAtLeast(0L),
                reposts = (tweet.metrics.reposts + repostDelta).coerceAtLeast(0L),
                bookmarks = (tweet.metrics.bookmarks + bookmarkDelta).coerceAtLeast(0L),
            ),
        )
    }

    fun setLiked(tweet: Tweet, liked: Boolean) {
        _overrides.update { m ->
            val cur = m[tweet.id] ?: TweetOverride()
            val was = cur.isLiked ?: tweet.viewerState.isLiked
            if (was == liked) return@update m
            val delta = if (liked) 1L else -1L
            putBounded(m, tweet.id, cur.copy(isLiked = liked, likeDelta = cur.likeDelta + delta))
        }
    }

    fun setReposted(tweet: Tweet, reposted: Boolean) {
        _overrides.update { m ->
            val cur = m[tweet.id] ?: TweetOverride()
            val was = cur.isReposted ?: tweet.viewerState.isReposted
            if (was == reposted) return@update m
            val delta = if (reposted) 1L else -1L
            putBounded(m, tweet.id, cur.copy(isReposted = reposted, repostDelta = cur.repostDelta + delta))
        }
    }

    fun setBookmarked(tweet: Tweet, bookmarked: Boolean) {
        _overrides.update { m ->
            val cur = m[tweet.id] ?: TweetOverride()
            val was = cur.isBookmarked ?: tweet.viewerState.isBookmarked
            if (was == bookmarked) return@update m
            val delta = if (bookmarked) 1L else -1L
            putBounded(m, tweet.id, cur.copy(isBookmarked = bookmarked, bookmarkDelta = cur.bookmarkDelta + delta))
        }
    }

    fun setPoll(tweetId: String, poll: Poll) {
        _overrides.update { m ->
            val cur = m[tweetId] ?: TweetOverride()
            putBounded(m, tweetId, cur.copy(poll = poll))
        }
    }

    fun markDeleted(tweetId: String) {
        _overrides.update { m ->
            val cur = m[tweetId] ?: TweetOverride()
            putBounded(m, tweetId, cur.copy(deleted = true))
        }
    }

    fun clear() {
        _overrides.value = emptyMap()
    }

    private fun putBounded(
        map: Map<String, TweetOverride>,
        key: String,
        value: TweetOverride,
    ): Map<String, TweetOverride> {
        val next = LinkedHashMap<String, TweetOverride>(map.size + 1)
        next.putAll(map)
        next.remove(key)
        next[key] = value
        while (next.size > maxEntries) {
            val oldest = next.keys.firstOrNull() ?: break
            next.remove(oldest)
        }
        return next
    }

    companion object {
        internal const val MAX_ENTRIES = 500
    }
}
