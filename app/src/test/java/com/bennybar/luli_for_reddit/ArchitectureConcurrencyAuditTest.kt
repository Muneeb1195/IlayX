package com.bennybar.luli_for_reddit

import android.content.SharedPreferences
import com.bennybar.luli_for_reddit.core.net.RequestCoalescer
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.feature.feed.FeedController
import com.bennybar.luli_for_reddit.feature.foryou.ExplicitPrefsStore
import com.bennybar.luli_for_reddit.feature.foryou.ForYouModule
import com.bennybar.luli_for_reddit.feature.foryou.ImpressionStore
import com.bennybar.luli_for_reddit.feature.foryou.TypeStatsStore
import com.bennybar.luli_for_reddit.feature.foryou.WeightedMapStore
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.state.HistoryStore
import com.bennybar.luli_for_reddit.state.KeyedMutexPool
import com.bennybar.luli_for_reddit.state.TweetOverridesStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class ArchitectureConcurrencyAuditTest {

    // =========================================================================
    // Wave 1: Cancellation Integrity & Waiter-Isolated RequestCoalescer
    // =========================================================================

    @Test
    fun `runCatchingCancellable rethrows CancellationException and wraps normal failures`() {
        var rethrown = false
        try {
            runCatchingCancellable { throw CancellationException("cancelled") }
        } catch (_: CancellationException) {
            rethrown = true
        }
        assertTrue("CancellationException must never be swallowed", rethrown)

        val failure = runCatchingCancellable<String> { throw IllegalStateException("boom") }
        assertTrue(failure.isFailure)
        assertEquals("boom", failure.exceptionOrNull()?.message)

        val ok = runCatchingCancellable { "ok" }
        assertEquals("ok", ok.getOrNull())
    }

    @Test
    fun `request coalescer isolates waiter cancellation so sibling caller still receives result`() = runBlocking {
        val coalescer = RequestCoalescer<String, String>()
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val calls = AtomicInteger(0)

        val callerA = async(Dispatchers.Default) {
            coalescer.run("feed:home") {
                calls.incrementAndGet()
                started.complete(Unit)
                gate.await()
                Result.success("fresh-payload")
            }
        }
        started.await()

        val callerB = async(Dispatchers.Default) {
            coalescer.run("feed:home") {
                calls.incrementAndGet()
                Result.success("should-not-run")
            }
        }
        // Give callerB time to join the existing single-flight entry
        delay(40L)

        // Cancel callerA while callerB is still waiting
        callerA.cancel()
        runCatching { callerA.await() }

        gate.complete(Unit)
        assertEquals("fresh-payload", callerB.await().getOrThrow())
        assertEquals(1, calls.get())
        assertEquals(0, coalescer.inFlightSize())
    }

    @Test
    fun `request coalescer cancels upstream work and cleans up when all waiters cancel`() = runBlocking {
        val coalescer = RequestCoalescer<String, String>()
        val started = CompletableDeferred<Unit>()
        val upstreamCancelled = CompletableDeferred<Boolean>()

        val caller = launch(Dispatchers.Default) {
            coalescer.run("feed:only") {
                started.complete(Unit)
                try {
                    delay(10_000L)
                    Result.success("never")
                } catch (e: CancellationException) {
                    upstreamCancelled.complete(true)
                    throw e
                }
            }
        }
        started.await()
        caller.cancel()
        caller.join()

        assertTrue("Upstream job must be cancelled once waiters drop to 0", upstreamCancelled.await())
        assertEquals(0, coalescer.inFlightSize())
    }

    // =========================================================================
    // Wave 2: FeedController Races, Filter Precedence, Thread-Safe Stores, Caps
    // =========================================================================

    @Test
    fun `feed controller refresh and clear cancel in-flight loadMore without stale append`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val loadMoreStarted = CompletableDeferred<Unit>()
        val loadMoreCancelled = AtomicBoolean(false)

        val controller = FeedController.forTesting(scope = scope) { cursor, forceRefresh ->
            when {
                cursor == null && !forceRefresh -> TimelinePage(
                    tweets = listOf(fakeTweet("1", "initial")),
                    bottomCursor = "page2",
                )
                cursor == "page2" -> {
                    loadMoreStarted.complete(Unit)
                    try {
                        delay(5_000L)
                        TimelinePage(tweets = listOf(fakeTweet("stale", "should not append")), bottomCursor = "page3")
                    } catch (e: CancellationException) {
                        loadMoreCancelled.set(true)
                        throw e
                    }
                }
                else -> TimelinePage(
                    tweets = listOf(fakeTweet("2", "refreshed")),
                    bottomCursor = "fresh2",
                )
            }
        }

        controller.start()
        advanceUntilIdle()
        assertEquals(listOf("1"), controller.state.value.tweets.map { it.id })

        controller.loadMore()
        testScheduler.runCurrent()
        assertTrue(loadMoreStarted.isCompleted)

        controller.refresh()
        advanceUntilIdle()

        assertTrue("In-flight loadMore must be cancelled by refresh()", loadMoreCancelled.get())
        assertEquals(listOf("2"), controller.state.value.tweets.map { it.id })
        assertFalse(controller.state.value.loadingMore)

        controller.clear()
        advanceUntilIdle()
        assertTrue(controller.state.value.tweets.isEmpty())
        scope.cancel()
    }

    @Test
    fun `feed filter applies muted and blocked filters even when hidePromoted is false`() {
        val normal = fakeTweet("1", "hello world", isPromoted = false)
        val promotedMuted = fakeTweet("2", "buy spam now", isPromoted = true)
        val promotedAllowed = fakeTweet("3", "promoted legit", isPromoted = true)

        val filtered = FeedController.filterFeedTweets(
            tweets = listOf(normal, promotedMuted, promotedAllowed),
            hidePromoted = false,
            isHiddenByContentFilters = { it.text.contains("spam") },
        )

        assertEquals(listOf("1", "3"), filtered.map { it.id })

        val filteredHidePromoted = FeedController.filterFeedTweets(
            tweets = listOf(normal, promotedMuted, promotedAllowed),
            hidePromoted = true,
            isHiddenByContentFilters = { it.text.contains("spam") },
        )
        assertEquals(listOf("1"), filteredHidePromoted.map { it.id })
    }

    @Test
    fun `for you stores survive heavy multi-threaded writes and snapshots without CME`() {
        val prefs = Prefs(InMemorySharedPreferences())
        val authors = WeightedMapStore(prefs, "fy_authors", track = { true }, maxEntries = 64)
        val types = TypeStatsStore(prefs, track = { true })
        val impressions = ImpressionStore(prefs, track = { true }, maxEntries = 64)
        val explicit = ExplicitPrefsStore(prefs)

        val errors = ConcurrentHashMap.newKeySet<Throwable>()
        val done = CountDownLatch(4)

        val threads = listOf(
            Thread {
                try {
                    repeat(600) { i ->
                        authors.bump("user_${i % 90}", 0.5)
                        types.recordSeen(if (i % 2 == 0) "photo" else "text")
                        impressions.record("tweet_$i")
                        explicit.setAuthor("user_${i % 30}", if (i % 2 == 0) 1 else -1)
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                } finally {
                    done.countDown()
                }
            },
            Thread {
                try {
                    repeat(600) { i ->
                        authors.bump("user_${(i * 3) % 90}", -0.25)
                        types.recordEngaged("photo")
                        impressions.record("tweet_${i % 100}")
                        explicit.setKeyword("kw_${i % 20}", 1)
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                } finally {
                    done.countDown()
                }
            },
            Thread {
                try {
                    repeat(600) {
                        authors.snapshot()
                        types.snapshot()
                        impressions.snapshot()
                        explicit.value.authors.size
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                } finally {
                    done.countDown()
                }
            },
            Thread {
                try {
                    repeat(120) {
                        authors.flush()
                        types.flush()
                        impressions.flush()
                    }
                } catch (t: Throwable) {
                    errors.add(t)
                } finally {
                    done.countDown()
                }
            },
        )
        threads.forEach { it.start() }
        assertTrue("Stress test timed out", done.await(15, TimeUnit.SECONDS))
        assertTrue("Unexpected concurrency errors: $errors", errors.isEmpty())
        assertTrue(authors.snapshot().size <= 64)
        assertTrue(impressions.snapshot().size <= 64)
    }

    @Test
    fun `for you meta map cap retains newest entries up to max limit`() {
        val source = LinkedHashMap<String, Int>()
        for (i in 1..500) source["id_$i"] = i
        val capped = ForYouModule.capMap(source, ForYouModule.MAX_META_ENTRIES)
        assertEquals(ForYouModule.MAX_META_ENTRIES, capped.size)
        assertFalse(capped.containsKey("id_1"))
        assertTrue(capped.containsKey("id_500"))
    }

    @Test
    fun `tweet overrides applies idempotent atomic toggles and enforces entry bound`() {
        val store = TweetOverridesStore(maxEntries = 3)
        val t1 = fakeTweet("1", "one", likes = 10L)

        // Calling setLiked(true) twice must add only +1, never +2
        store.setLiked(t1, true)
        store.setLiked(t1, true)
        val applied = store.apply(t1)
        assertTrue(applied.viewerState.isLiked)
        assertEquals(11L, applied.metrics.likes)

        // Eviction cap: adding 4 distinct tweets evicts oldest ("1")
        store.setLiked(fakeTweet("2", "two"), true)
        store.setLiked(fakeTweet("3", "three"), true)
        store.setLiked(fakeTweet("4", "four"), true)
        assertEquals(3, store.state.value.size)
        assertFalse(store.state.value.containsKey("1"))
        assertTrue(store.state.value.containsKey("4"))
    }

    // =========================================================================
    // Wave 3: KeyedMutexPool Leak Cleanup, HistoryStore Async Drain, NavCache
    // =========================================================================

    @Test
    fun `keyed mutex pool serializes same-key work and prunes idle keys`() = runBlocking {
        val pool = KeyedMutexPool()
        val concurrentInside = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)

        val jobs = (1..8).map {
            async(Dispatchers.Default) {
                pool.withKeyLock("like:tweet_42") {
                    val now = concurrentInside.incrementAndGet()
                    maxObservedConcurrency.accumulateAndGet(now, ::maxOf)
                    delay(10L)
                    concurrentInside.decrementAndGet()
                }
            }
        }
        jobs.forEach { it.await() }

        assertEquals(1, maxObservedConcurrency.get())
        assertEquals("Idle mutex entries must be removed after completion", 0, pool.activeKeyCount())
    }

    @Test
    fun `history store drains dirty writes asynchronously and flushes previous user on account switch`() = runTest {
        val sp = InMemorySharedPreferences()
        val prefs = Prefs(sp)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val history = HistoryStore(
            prefs = prefs,
            saveScope = scope,
            ioDispatcher = dispatcher,
            debounceMs = 100L,
        )

        history.onUserChanged("alice")
        history.markViewed(fakeTweet("a1", "Alice first post"))
        history.markViewed(fakeTweet("a2", "Alice second post"))

        // Switch immediately BEFORE debounce fires — outgoing dirty state must still persist for Alice!
        history.onUserChanged("bob")
        history.markViewed(fakeTweet("b1", "Bob post"))
        advanceUntilIdle()

        assertTrue(history.contains("b1"))
        assertFalse(history.contains("a1"))

        // Switching back to Alice reloads her persisted entries cleanly
        history.onUserChanged("alice")
        advanceUntilIdle()
        assertTrue(history.contains("a1"))
        assertTrue(history.contains("a2"))
        assertFalse(history.contains("b1"))
        scope.cancel()
    }

    @Test
    fun `nav cache clear wipes both cached tweets and articles`() {
        NavCache.clear()
        val tweet = fakeTweet("nav_1", "cached")
        val article = XArticle(id = "art_1", title = "Title")
        NavCache.putTweet(tweet)
        NavCache.putArticle("nav_1", article)

        assertNotNull(NavCache.getTweet("nav_1"))
        assertNotNull(NavCache.getArticle("nav_1"))

        NavCache.clear()
        assertNull(NavCache.getTweet("nav_1"))
        assertNull(NavCache.getArticle("nav_1"))
    }

    // =========================================================================
    // Test Fixtures
    // =========================================================================

    private fun fakeTweet(
        id: String,
        text: String,
        likes: Long = 0L,
        isPromoted: Boolean = false,
    ): Tweet = Tweet(
        id = id,
        author = XUser(id = "u_$id", handle = "user_$id", displayName = "User $id"),
        text = text,
        metrics = TweetMetrics(likes = likes),
        viewerState = ViewerState(),
        isPromoted = isPromoted,
    )

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = ConcurrentHashMap<String, Any>()

        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }
}
