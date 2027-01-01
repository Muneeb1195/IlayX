package com.bennybar.luli_for_reddit.state

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.AppNavigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Reference-counted keyed mutex pool that serializes concurrent operations sharing the same key
 * while automatically removing idle entries once no waiters remain (preventing unbounded growth).
 */
internal class KeyedMutexPool {
    private class Entry(val mutex: Mutex = Mutex(), var refs: Int = 0)

    private val lock = Any()
    private val entries = HashMap<String, Entry>()

    internal fun activeKeyCount(): Int = synchronized(lock) { entries.size }

    suspend fun <T> withKeyLock(key: String, block: suspend () -> T): T {
        val entry = synchronized(lock) {
            entries.getOrPut(key) { Entry() }.also { it.refs++ }
        }
        return try {
            entry.mutex.withLock { block() }
        } finally {
            synchronized(lock) {
                entry.refs--
                if (entry.refs <= 0 && entries[key] === entry) {
                    entries.remove(key)
                }
            }
        }
    }

    fun clearIdle() = synchronized(lock) {
        entries.entries.removeAll { it.value.refs <= 0 }
    }
}

/**
 * Centralized, app-scoped action runner for all X mutations (likes, reposts, bookmarks, polls,
 * follows, mutes, blocks, deletions, lists, and community memberships).
 *
 * Design guarantees:
 * 1. Runs on [AppContainer.scope] so navigating away, dismissing a bottom sheet, or removing a
 *    row from a `LazyColumn` (e.g. unbookmarking inside Bookmarks) NEVER cancels an in-flight API call.
 * 2. Serializes concurrent taps on the same target via [KeyedMutexPool] and prunes idle locks.
 * 3. Resolves [AppContainer.navigatorOrNull] lazily at feedback time so destroyed Activities are
 *    never retained across long-running network calls or configuration changes.
 * 4. Synchronizes optimistic state, in-memory feeds (`bookmarks`), [ScreenStateStore], and
 *    [ContentFiltersStore], rolling back cleanly whenever a mutation fails.
 */
class XActionCoordinator(private val app: AppContainer) : UserScoped {
    private val lockPool = KeyedMutexPool()

    private fun liveNav(): AppNavigator? = app.navigatorOrNull

    override fun onUserChanged(username: String) {
        lockPool.clearIdle()
    }

    fun toggleLike(
        tweet: Tweet,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        targetLabel: String = "post",
    ) {
        val current = app.tweetOverrides.apply(tweet)
        val target = !current.viewerState.isLiked
        app.tweetOverrides.setLiked(tweet, target)
        app.forYou.learner.like(tweet, target)
        app.scope.launch {
            lockPool.withKeyLock("like:${tweet.id}") {
                try {
                    app.repository.setLike(tweet.id, target).getOrThrow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    app.tweetOverrides.setLiked(tweet, !target)
                    app.forYou.learner.like(tweet, !target)
                    liveNav()?.showActionError(if (target) "like $targetLabel" else "unlike $targetLabel", e)
                }
            }
        }
    }

    fun toggleRepost(
        tweet: Tweet,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        targetLabel: String = "post",
    ) {
        val current = app.tweetOverrides.apply(tweet)
        val target = !current.viewerState.isReposted
        app.tweetOverrides.setReposted(tweet, target)
        app.forYou.learner.repost(tweet, target)
        app.scope.launch {
            lockPool.withKeyLock("repost:${tweet.id}") {
                try {
                    app.repository.setRepost(tweet.id, target).getOrThrow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    app.tweetOverrides.setReposted(tweet, !target)
                    app.forYou.learner.repost(tweet, !target)
                    liveNav()?.showActionError(if (target) "repost $targetLabel" else "undo repost", e)
                }
            }
        }
    }

    fun toggleBookmark(
        tweet: Tweet,
        nav: AppNavigator? = null,
        showSnackbar: Boolean = true,
    ) {
        val current = app.tweetOverrides.apply(tweet)
        val target = !current.viewerState.isBookmarked
        setBookmark(
            tweet = tweet,
            target = target,
            nav = nav,
            showSnackbar = showSnackbar,
        )
    }

    fun setBookmark(
        tweet: Tweet,
        target: Boolean,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        showSnackbar: Boolean = true,
        restoreIndex: Int? = null,
        onRemovedFromBookmarks: ((Tweet, Int) -> Unit)? = null,
    ) {
        app.tweetOverrides.setBookmarked(tweet, target)
        app.forYou.learner.bookmark(tweet, target)

        val bookmarksController = app.feed.existingController("bookmarks")
        var insertedIntoBookmarks = false
        var removedFromBookmarks: Pair<Tweet, Int>? = null

        if (bookmarksController != null) {
            val bmState = bookmarksController.state.value
            if (target) {
                if (restoreIndex != null) {
                    bookmarksController.restoreTweet(app.tweetOverrides.apply(tweet), restoreIndex)
                    insertedIntoBookmarks = true
                } else if (bmState.hasLoaded || bmState.tweets.isNotEmpty()) {
                    bookmarksController.prependTweet(app.tweetOverrides.apply(tweet))
                    insertedIntoBookmarks = true
                }
            } else {
                removedFromBookmarks = bookmarksController.removeTweet(tweet.id)
                if (removedFromBookmarks != null) {
                    onRemovedFromBookmarks?.invoke(removedFromBookmarks.first, removedFromBookmarks.second)
                }
            }
        }

        app.scope.launch {
            lockPool.withKeyLock("bookmark:${tweet.id}") {
                try {
                    app.repository.setBookmark(tweet.id, target).getOrThrow()
                    if (showSnackbar) {
                        if (target) {
                            liveNav()?.showSnackbar("Bookmarked")
                        } else {
                            liveNav()?.showSnackbar(
                                message = "Removed from Bookmarks",
                                actionLabel = "Undo",
                                onAction = {
                                    setBookmark(
                                        tweet = removedFromBookmarks?.first ?: tweet,
                                        target = true,
                                        showSnackbar = false,
                                        restoreIndex = removedFromBookmarks?.second,
                                    )
                                },
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    app.tweetOverrides.setBookmarked(tweet, !target)
                    app.forYou.learner.bookmark(tweet, !target)
                    if (target && insertedIntoBookmarks) {
                        bookmarksController?.removeTweet(tweet.id)
                    } else if (!target && removedFromBookmarks != null) {
                        bookmarksController?.restoreTweet(removedFromBookmarks.first, removedFromBookmarks.second)
                    }
                    liveNav()?.showActionError(if (target) "bookmark post" else "remove bookmark", e)
                }
            }
        }
    }

    fun votePoll(
        tweetId: String,
        poll: Poll,
        choiceIndex: Int,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
    ) {
        app.scope.launch {
            lockPool.withKeyLock("poll:$tweetId") {
                try {
                    val updated = app.repository.votePoll(tweetId, poll, choiceIndex).getOrThrow()
                    app.tweetOverrides.setPoll(tweetId, updated)
                    liveNav()?.showSnackbar("Vote recorded")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    liveNav()?.showActionError("vote in poll", e)
                }
            }
        }
    }

    fun deleteTweet(
        tweet: Tweet,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        onDeleted: (() -> Unit)? = null,
    ) {
        app.scope.launch {
            lockPool.withKeyLock("delete:${tweet.id}") {
                try {
                    app.repository.deleteTweet(tweet.id).getOrThrow()
                    app.tweetOverrides.markDeleted(tweet.id)
                    app.feed.existingController("bookmarks")?.removeTweet(tweet.id)
                    app.screenState.invalidateThread(tweet.id)
                    liveNav()?.showSnackbar("Post deleted")
                    onDeleted?.invoke()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    liveNav()?.showActionError("delete post", e)
                }
            }
        }
    }

    fun setFollow(
        userId: String,
        handle: String,
        follow: Boolean,
        onStateChange: (Boolean) -> Unit,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
    ) {
        val cleanHandle = handle.trim().removePrefix("@")
        onStateChange(follow)
        if (cleanHandle.isNotBlank()) {
            app.screenState.updateProfileFollowing(cleanHandle, follow)
        }
        val key = "follow:${userId.ifBlank { cleanHandle.lowercase() }}"
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    app.repository.setFollow(userId, follow, cleanHandle).getOrThrow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    onStateChange(!follow)
                    if (cleanHandle.isNotBlank()) {
                        app.screenState.updateProfileFollowing(cleanHandle, !follow)
                    }
                    liveNav()?.showActionError(if (follow) "follow @$cleanHandle" else "unfollow @$cleanHandle", e)
                }
            }
        }
    }

    fun setMuteUser(
        userId: String,
        handle: String,
        mute: Boolean,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
    ) {
        val cleanHandle = handle.trim().removePrefix("@")
        val normalized = cleanHandle.lowercase()
        val wasMutedLocally = normalized.isNotBlank() && normalized in app.contentFilters.value.mutedHandles
        if (normalized.isNotBlank()) {
            if (mute) app.contentFilters.muteAccount(cleanHandle)
            else app.contentFilters.unmuteAccount(normalized)
        }
        val key = "mute:${userId.ifBlank { normalized }}"
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (app.session.isSignedIn && (userId.isNotBlank() || cleanHandle.isNotBlank())) {
                        app.repository.setMuteUser(userId, cleanHandle, mute).getOrThrow()
                    }
                    liveNav()?.showSnackbar(if (mute) "Muted @$cleanHandle" else "Unmuted @$cleanHandle")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (normalized.isNotBlank()) {
                        if (wasMutedLocally) app.contentFilters.muteAccount(cleanHandle)
                        else app.contentFilters.unmuteAccount(normalized)
                    }
                    liveNav()?.showActionError(if (mute) "mute @$cleanHandle" else "unmute @$cleanHandle", e)
                }
            }
        }
    }

    fun setBlockUser(
        userId: String,
        handle: String,
        block: Boolean,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
    ) {
        val cleanHandle = handle.trim().removePrefix("@")
        val normalized = cleanHandle.lowercase()
        val wasBlockedLocally = normalized.isNotBlank() && normalized in app.contentFilters.value.blockedHandles
        if (normalized.isNotBlank()) {
            if (block) app.contentFilters.add("blocked", cleanHandle)
            else app.contentFilters.remove("blocked", normalized)
        }
        val key = "block:${userId.ifBlank { normalized }}"
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (app.session.isSignedIn && (userId.isNotBlank() || cleanHandle.isNotBlank())) {
                        app.repository.setBlockUser(userId, cleanHandle, block).getOrThrow()
                    }
                    liveNav()?.showSnackbar(if (block) "Blocked @$cleanHandle" else "Unblocked @$cleanHandle")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (normalized.isNotBlank()) {
                        if (wasBlockedLocally) app.contentFilters.add("blocked", cleanHandle)
                        else app.contentFilters.remove("blocked", normalized)
                    }
                    liveNav()?.showActionError(if (block) "block @$cleanHandle" else "unblock @$cleanHandle", e)
                }
            }
        }
    }

    fun setCommunityMembership(
        communityId: String,
        communityName: String,
        join: Boolean,
        previousJoined: Boolean = !join,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
    ) {
        app.screenState.putCommunityMembership(communityId, join)
        app.scope.launch {
            lockPool.withKeyLock("community:$communityId") {
                try {
                    app.repository.setCommunityMembership(communityId, join).getOrThrow()
                    liveNav()?.showSnackbar(if (join) "Joined $communityName" else "Left $communityName")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    app.screenState.putCommunityMembership(communityId, previousJoined)
                    liveNav()?.showActionError(if (join) "join community" else "leave community", e)
                }
            }
        }
    }

    fun setListMember(
        listId: String,
        listName: String,
        userId: String,
        handle: String,
        add: Boolean,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        val cleanHandle = handle.trim().removePrefix("@")
        app.scope.launch {
            lockPool.withKeyLock("list_member:$listId:$userId") {
                try {
                    app.repository.setListMember(listId, userId, add).getOrThrow()
                    app.screenState.setListMembership(userId, listId, add)
                    app.screenState.invalidateLists()
                    liveNav()?.showSnackbar(
                        if (add) "Added @$cleanHandle to $listName" else "Removed @$cleanHandle from $listName",
                    )
                    onFinished?.invoke(true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    liveNav()?.showActionError(if (add) "add to list" else "remove from list", e)
                    onFinished?.invoke(false)
                }
            }
        }
    }

    fun createList(
        name: String,
        description: String,
        isPrivate: Boolean,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        onSuccess: (() -> Unit)? = null,
    ) {
        app.scope.launch {
            lockPool.withKeyLock("list_create") {
                try {
                    app.repository.createList(name, description, isPrivate).getOrThrow()
                    app.screenState.invalidateLists()
                    liveNav()?.showSnackbar("Created list \"$name\"")
                    onSuccess?.invoke()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    liveNav()?.showActionError("create list", e)
                }
            }
        }
    }

    fun deleteList(
        listId: String,
        listName: String,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        onSuccess: (() -> Unit)? = null,
    ) {
        app.scope.launch {
            lockPool.withKeyLock("list_delete:$listId") {
                try {
                    app.repository.deleteList(listId).getOrThrow()
                    app.screenState.invalidateLists()
                    liveNav()?.showSnackbar("Deleted $listName")
                    onSuccess?.invoke()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    liveNav()?.showActionError("delete list", e)
                }
            }
        }
    }
}
