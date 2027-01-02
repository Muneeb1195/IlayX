package com.bennybar.luli_for_reddit.state

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.AppNavigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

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
 * Tracks per-key monotonic intent versions so rapid double-taps (e.g., like -> unlike)
 * never allow a superseded earlier network failure to roll back the newer optimistic state.
 * Idle keys are pruned automatically on completion or account switch.
 */
internal class ActionIntentTracker {
    private val lock = Any()
    private val versions = HashMap<String, Long>()

    fun nextVersion(key: String): Long = synchronized(lock) {
        val next = (versions[key] ?: 0L) + 1L
        versions[key] = next
        next
    }

    fun isLatest(key: String, version: Long): Boolean = synchronized(lock) {
        versions[key] == version
    }

    fun complete(key: String, version: Long) = synchronized(lock) {
        if (versions[key] == version) {
            versions.remove(key)
        }
    }

    fun clear() = synchronized(lock) {
        versions.clear()
    }

    internal fun trackedKeyCount(): Int = synchronized(lock) { versions.size }
}

/**
 * Centralized, app-scoped action runner for all X mutations (likes, reposts, bookmarks, polls,
 * follows, mutes, blocks, deletions, lists, and community memberships).
 *
 * Design guarantees:
 * 1. Runs on [AppContainer.scope] so navigating away, dismissing a bottom sheet, or removing a
 *    row from a `LazyColumn` (e.g. unbookmarking inside Bookmarks) NEVER cancels an in-flight API call.
 * 2. Serializes concurrent taps on the same target via [KeyedMutexPool] and tracks intent versions
 *    via [ActionIntentTracker] so superseded failures never corrupt newer optimistic state.
 * 3. Guards every async completion/rollback with a monotonic [userGeneration] counter so switching
 *    accounts mid-flight never mutates the newly active account's state or shows stale snackbars.
 * 4. Resolves [AppContainer.navigatorOrNull] lazily at feedback time so destroyed Activities are
 *    never retained across long-running network calls or configuration changes.
 * 5. Synchronizes optimistic state, in-memory feeds (`bookmarks`), [ScreenStateStore], and
 *    [ContentFiltersStore], rolling back cleanly whenever a mutation fails.
 */
class XActionCoordinator(private val app: AppContainer) : UserScoped {
    private val lockPool = KeyedMutexPool()
    private val intentTracker = ActionIntentTracker()
    private val userGeneration = AtomicLong(0L)

    private fun liveNav(): AppNavigator? = app.navigatorOrNull

    private fun isSameGeneration(gen: Long): Boolean = userGeneration.get() == gen

    private fun requireSignedIn(actionPhrase: String): Boolean {
        if (app.session.isSignedIn) return true
        liveNav()?.showSnackbar("Sign in to $actionPhrase")
        return false
    }

    override fun onUserChanged(username: String) {
        userGeneration.incrementAndGet()
        intentTracker.clear()
        lockPool.clearIdle()
    }

    fun toggleLike(
        tweet: Tweet,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        targetLabel: String = "post",
    ) {
        if (tweet.id.isBlank()) return
        if (!requireSignedIn("like posts")) return
        val current = app.tweetOverrides.apply(tweet)
        val target = !current.viewerState.isLiked
        val key = "like:${tweet.id}"
        val gen = userGeneration.get()
        val version = intentTracker.nextVersion(key)
        app.tweetOverrides.setLiked(tweet, target)
        app.forYou.learner.like(tweet, target)
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.setLike(tweet.id, target).getOrThrow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        app.tweetOverrides.setLiked(tweet, !target)
                        app.forYou.learner.like(tweet, !target)
                        liveNav()?.showActionError(if (target) "like $targetLabel" else "unlike $targetLabel", e)
                    }
                } finally {
                    intentTracker.complete(key, version)
                }
            }
        }
    }

    fun toggleRepost(
        tweet: Tweet,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        targetLabel: String = "post",
    ) {
        if (tweet.id.isBlank()) return
        if (!requireSignedIn("repost")) return
        val current = app.tweetOverrides.apply(tweet)
        val target = !current.viewerState.isReposted
        val key = "repost:${tweet.id}"
        val gen = userGeneration.get()
        val version = intentTracker.nextVersion(key)
        app.tweetOverrides.setReposted(tweet, target)
        app.forYou.learner.repost(tweet, target)
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.setRepost(tweet.id, target).getOrThrow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        app.tweetOverrides.setReposted(tweet, !target)
                        app.forYou.learner.repost(tweet, !target)
                        liveNav()?.showActionError(if (target) "repost $targetLabel" else "undo repost", e)
                    }
                } finally {
                    intentTracker.complete(key, version)
                }
            }
        }
    }

    fun toggleBookmark(
        tweet: Tweet,
        nav: AppNavigator? = null,
        showSnackbar: Boolean = true,
    ) {
        if (tweet.id.isBlank()) return
        if (!requireSignedIn("bookmark posts")) return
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
        if (tweet.id.isBlank()) return
        if (!requireSignedIn("bookmark posts")) return
        val key = "bookmark:${tweet.id}"
        val gen = userGeneration.get()
        val version = intentTracker.nextVersion(key)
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
            lockPool.withKeyLock(key) {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.setBookmark(tweet.id, target).getOrThrow()
                    if (showSnackbar && isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        if (target) {
                            liveNav()?.showSnackbar("Bookmarked")
                        } else {
                            liveNav()?.showSnackbar(
                                message = "Removed from Bookmarks",
                                actionLabel = "Undo",
                                onAction = {
                                    if (isSameGeneration(gen)) {
                                        setBookmark(
                                            tweet = removedFromBookmarks?.first ?: tweet,
                                            target = true,
                                            showSnackbar = false,
                                            restoreIndex = removedFromBookmarks?.second,
                                        )
                                    }
                                },
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        app.tweetOverrides.setBookmarked(tweet, !target)
                        app.forYou.learner.bookmark(tweet, !target)
                        if (target && insertedIntoBookmarks) {
                            bookmarksController?.removeTweet(tweet.id)
                        } else if (!target && removedFromBookmarks != null) {
                            bookmarksController?.restoreTweet(removedFromBookmarks.first, removedFromBookmarks.second)
                        }
                        liveNav()?.showActionError(if (target) "bookmark post" else "remove bookmark", e)
                    }
                } finally {
                    intentTracker.complete(key, version)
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
        if (tweetId.isBlank() || choiceIndex !in poll.choices.indices) return
        if (!requireSignedIn("vote in polls")) return
        val gen = userGeneration.get()
        app.scope.launch {
            lockPool.withKeyLock("poll:$tweetId") {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    val updated = app.repository.votePoll(tweetId, poll, choiceIndex).getOrThrow()
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.tweetOverrides.setPoll(tweetId, updated)
                    liveNav()?.showSnackbar("Vote recorded")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen)) {
                        liveNav()?.showActionError("vote in poll", e)
                    }
                }
            }
        }
    }

    fun deleteTweet(
        tweet: Tweet,
        @Suppress("UNUSED_PARAMETER") nav: AppNavigator? = null,
        onDeleted: (() -> Unit)? = null,
    ) {
        if (tweet.id.isBlank()) return
        if (!requireSignedIn("delete posts")) return
        val gen = userGeneration.get()
        app.scope.launch {
            lockPool.withKeyLock("delete:${tweet.id}") {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.deleteTweet(tweet.id).getOrThrow()
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.tweetOverrides.markDeleted(tweet.id)
                    app.feed.existingController("bookmarks")?.removeTweet(tweet.id)
                    app.screenState.invalidateThread(tweet.id)
                    liveNav()?.showSnackbar("Post deleted")
                    onDeleted?.invoke()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen)) {
                        liveNav()?.showActionError("delete post", e)
                    }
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
        if (userId.isBlank() && cleanHandle.isBlank()) return
        if (!requireSignedIn("follow accounts")) return
        val key = "follow:${userId.ifBlank { cleanHandle.lowercase(Locale.US) }}"
        val gen = userGeneration.get()
        val version = intentTracker.nextVersion(key)
        onStateChange(follow)
        if (cleanHandle.isNotBlank()) {
            app.screenState.updateProfileFollowing(cleanHandle, follow)
        }
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.setFollow(userId, follow, cleanHandle).getOrThrow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        onStateChange(!follow)
                        if (cleanHandle.isNotBlank()) {
                            app.screenState.updateProfileFollowing(cleanHandle, !follow)
                        }
                        liveNav()?.showActionError(if (follow) "follow @$cleanHandle" else "unfollow @$cleanHandle", e)
                    }
                } finally {
                    intentTracker.complete(key, version)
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
        val normalized = cleanHandle.lowercase(Locale.US)
        if (userId.isBlank() && normalized.isBlank()) return
        val wasMutedLocally = normalized.isNotBlank() && normalized in app.contentFilters.value.mutedHandles
        val key = "mute:${userId.ifBlank { normalized }}"
        val gen = userGeneration.get()
        val version = intentTracker.nextVersion(key)
        if (normalized.isNotBlank()) {
            if (mute) app.contentFilters.muteAccount(cleanHandle)
            else app.contentFilters.unmuteAccount(normalized)
        }
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    if (app.session.isSignedIn && (userId.isNotBlank() || cleanHandle.isNotBlank())) {
                        app.repository.setMuteUser(userId, cleanHandle, mute).getOrThrow()
                    }
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        liveNav()?.showSnackbar(if (mute) "Muted @$cleanHandle" else "Unmuted @$cleanHandle")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        if (normalized.isNotBlank()) {
                            if (wasMutedLocally) app.contentFilters.muteAccount(cleanHandle)
                            else app.contentFilters.unmuteAccount(normalized)
                        }
                        liveNav()?.showActionError(if (mute) "mute @$cleanHandle" else "unmute @$cleanHandle", e)
                    }
                } finally {
                    intentTracker.complete(key, version)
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
        val normalized = cleanHandle.lowercase(Locale.US)
        if (userId.isBlank() && normalized.isBlank()) return
        val wasBlockedLocally = normalized.isNotBlank() && normalized in app.contentFilters.value.blockedHandles
        val key = "block:${userId.ifBlank { normalized }}"
        val gen = userGeneration.get()
        val version = intentTracker.nextVersion(key)
        if (normalized.isNotBlank()) {
            if (block) app.contentFilters.add("blocked", cleanHandle)
            else app.contentFilters.remove("blocked", normalized)
        }
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    if (app.session.isSignedIn && (userId.isNotBlank() || cleanHandle.isNotBlank())) {
                        app.repository.setBlockUser(userId, cleanHandle, block).getOrThrow()
                    }
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        liveNav()?.showSnackbar(if (block) "Blocked @$cleanHandle" else "Unblocked @$cleanHandle")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        if (normalized.isNotBlank()) {
                            if (wasBlockedLocally) app.contentFilters.add("blocked", cleanHandle)
                            else app.contentFilters.remove("blocked", normalized)
                        }
                        liveNav()?.showActionError(if (block) "block @$cleanHandle" else "unblock @$cleanHandle", e)
                    }
                } finally {
                    intentTracker.complete(key, version)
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
        if (communityId.isBlank()) return
        if (!requireSignedIn("manage communities")) return
        val key = "community:$communityId"
        val gen = userGeneration.get()
        val version = intentTracker.nextVersion(key)
        app.screenState.putCommunityMembership(communityId, join)
        app.scope.launch {
            lockPool.withKeyLock(key) {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.setCommunityMembership(communityId, join).getOrThrow()
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        liveNav()?.showSnackbar(if (join) "Joined $communityName" else "Left $communityName")
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen) && intentTracker.isLatest(key, version)) {
                        app.screenState.putCommunityMembership(communityId, previousJoined)
                        liveNav()?.showActionError(if (join) "join community" else "leave community", e)
                    }
                } finally {
                    intentTracker.complete(key, version)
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
        if (listId.isBlank() || userId.isBlank()) {
            onFinished?.invoke(false)
            return
        }
        if (!requireSignedIn("manage lists")) {
            onFinished?.invoke(false)
            return
        }
        val cleanHandle = handle.trim().removePrefix("@")
        val gen = userGeneration.get()
        app.scope.launch {
            lockPool.withKeyLock("list_member:$listId:$userId") {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.setListMember(listId, userId, add).getOrThrow()
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.screenState.setListMembership(userId, listId, add)
                    app.screenState.invalidateLists()
                    liveNav()?.showSnackbar(
                        if (add) "Added @$cleanHandle to $listName" else "Removed @$cleanHandle from $listName",
                    )
                    onFinished?.invoke(true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen)) {
                        liveNav()?.showActionError(if (add) "add to list" else "remove from list", e)
                        onFinished?.invoke(false)
                    }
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
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) return
        if (!requireSignedIn("create lists")) return
        val gen = userGeneration.get()
        app.scope.launch {
            lockPool.withKeyLock("list_create") {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.createList(trimmedName, description, isPrivate).getOrThrow()
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.screenState.invalidateLists()
                    liveNav()?.showSnackbar("Created list \"$trimmedName\"")
                    onSuccess?.invoke()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen)) {
                        liveNav()?.showActionError("create list", e)
                    }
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
        if (listId.isBlank()) return
        if (!requireSignedIn("delete lists")) return
        val gen = userGeneration.get()
        app.scope.launch {
            lockPool.withKeyLock("list_delete:$listId") {
                try {
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.repository.deleteList(listId).getOrThrow()
                    if (!isSameGeneration(gen)) return@withKeyLock
                    app.screenState.invalidateLists()
                    liveNav()?.showSnackbar("Deleted $listName")
                    onSuccess?.invoke()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    if (isSameGeneration(gen)) {
                        liveNav()?.showActionError("delete list", e)
                    }
                }
            }
        }
    }
}
