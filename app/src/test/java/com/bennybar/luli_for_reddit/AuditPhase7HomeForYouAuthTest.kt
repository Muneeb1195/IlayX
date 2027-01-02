package com.bennybar.luli_for_reddit

import android.content.SharedPreferences
import com.bennybar.luli_for_reddit.auth.AuthException
import com.bennybar.luli_for_reddit.auth.AuthRepository
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.feature.auth.shouldAcceptWebLoginCallback
import com.bennybar.luli_for_reddit.feature.auth.shouldRestoreActiveWebCookiesOnExit
import com.bennybar.luli_for_reddit.feature.foryou.ExplicitPrefs
import com.bennybar.luli_for_reddit.feature.foryou.ExplicitPrefsStore
import com.bennybar.luli_for_reddit.feature.foryou.ForYouModule
import com.bennybar.luli_for_reddit.feature.foryou.ImpressionStore
import com.bennybar.luli_for_reddit.feature.foryou.TypeStatsStore
import com.bennybar.luli_for_reddit.feature.foryou.WeightedMapStore
import com.bennybar.luli_for_reddit.feature.foryou.XCandidate
import com.bennybar.luli_for_reddit.feature.foryou.XRankInputs
import com.bennybar.luli_for_reddit.feature.foryou.lowerBoundVelocityPercentile
import com.bennybar.luli_for_reddit.feature.foryou.rankXForYou
import com.bennybar.luli_for_reddit.feature.home.resolveFrontpageFeedKey
import com.bennybar.luli_for_reddit.feature.home.resolveInitialHomeTab
import com.bennybar.luli_for_reddit.feature.home.resolvePillDragTarget
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.XUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class AuditPhase7HomeForYouAuthTest {

    private val now = 1_760_000_000_000L

    private fun tweet(
        id: String,
        handle: String,
        text: String,
        likes: Long = 10,
        reposts: Long = 2,
        replies: Long = 1,
        ageHours: Long = 2,
    ): Tweet = Tweet(
        id = id,
        author = XUser(id = "u_$handle", handle = handle, displayName = handle),
        text = text,
        createdAtEpochMs = now - ageHours * 3_600_000L,
        metrics = TweetMetrics(likes = likes, reposts = reposts, replies = replies),
    )

    // ── Home Shell & Frontpage Selector ──────────────────────────────────────────

    @Test
    fun `resolveInitialHomeTab preserves external notification override over stale savedTab`() {
        // Notification launch sets openTab=2 before HomeScreen mounts while savedTab starts at 0
        assertEquals(2, resolveInitialHomeTab(liveOpenTab = 2, savedTab = 0))
        // Process recreation starts liveOpenTab=0 while savedTab restored 3
        assertEquals(3, resolveInitialHomeTab(liveOpenTab = 0, savedTab = 3))
        // Clamps out-of-range inputs cleanly
        assertEquals(3, resolveInitialHomeTab(liveOpenTab = 9, savedTab = 0))
        assertEquals(0, resolveInitialHomeTab(liveOpenTab = -2, savedTab = -1))
    }

    @Test
    fun `resolvePillDragTarget respects LTR and inverts direction in RTL`() {
        // LTR: dragging right moves toward higher index
        assertEquals(2, resolvePillDragTarget(startTab = 1, dragAccumPx = 60f, stepPx = 48f, isRtl = false))
        assertEquals(0, resolvePillDragTarget(startTab = 1, dragAccumPx = -60f, stepPx = 48f, isRtl = false))

        // RTL: slots are mirrored right-to-left, so dragging right moves toward lower index
        assertEquals(0, resolvePillDragTarget(startTab = 1, dragAccumPx = 60f, stepPx = 48f, isRtl = true))
        assertEquals(2, resolvePillDragTarget(startTab = 1, dragAccumPx = -60f, stepPx = 48f, isRtl = true))

        // Guard zero/negative stepPx
        assertEquals(2, resolvePillDragTarget(startTab = 2, dragAccumPx = 120f, stepPx = 0f, isRtl = false))
    }

    @Test
    fun `resolveFrontpageFeedKey stays anchored when earlier pinned list is removed`() {
        val afterUnpinningEarlierList = listOf("ilay_mix", "for_you", "following", "community:c1")
        // User was viewing community:c1 when list:l1 (previously at index 3) was unpinned
        assertEquals(
            "community:c1",
            resolveFrontpageFeedKey(
                availableKeys = afterUnpinningEarlierList,
                selectedFeedKey = "community:c1",
                defaultFeedKey = "ilay_mix",
            ),
        )
        // If the active pinned list itself is removed, fall back cleanly to defaultFeedKey
        assertEquals(
            "following",
            resolveFrontpageFeedKey(
                availableKeys = afterUnpinningEarlierList,
                selectedFeedKey = "list:removed",
                defaultFeedKey = "following",
            ),
        )
    }

    // ── For You Ranker, Progressive Loader & On-Device Stores ────────────────────

    @Test
    fun `rankXForYou short one-word tweet never drops unrelated longer tweets as duplicates`() {
        val pool = listOf(
            // High-scoring 1-word tweet ("android") accepted first
            XCandidate(tweet("short", "vip", "Android", likes = 5_000), "following"),
            // Unrelated multi-word tweets mentioning "android" MUST NOT be dropped
            XCandidate(tweet("long1", "dev1", "Android Jetpack Compose navigation stability improvements released", likes = 100), "following"),
            XCandidate(tweet("long2", "dev2", "Building Android camera pipelines with Vulkan shaders today", likes = 80), "foryou"),
        )
        val result = rankXForYou(pool, XRankInputs(nowMs = now))
        val ids = result.ranked.map { it.id }
        assertEquals(listOf("short", "long1", "long2"), ids)
    }

    @Test
    fun `rankXForYou still collapses genuine near-duplicate four-plus-word stories`() {
        val pool = listOf(
            XCandidate(tweet("orig", "news1", "Kotlin compiler release brings faster incremental builds", likes = 800), "following"),
            XCandidate(tweet("dup", "news2", "Kotlin compiler release brings faster incremental builds today", likes = 200), "foryou"),
            XCandidate(tweet("other", "news3", "Space telescope discovers distant exoplanet atmosphere signals", likes = 150), "foryou"),
        )
        val result = rankXForYou(pool, XRankInputs(nowMs = now))
        val ids = result.ranked.map { it.id }
        assertTrue("orig" in ids)
        assertTrue("other" in ids)
        assertFalse("dup" in ids)
    }

    @Test
    fun `lowerBoundVelocityPercentile matches exact percentile boundaries`() {
        assertEquals(0.5, lowerBoundVelocityPercentile(doubleArrayOf(42.0), 42.0), 1e-6)
        val sorted = doubleArrayOf(1.0, 5.0, 5.0, 10.0, 20.0)
        assertEquals(0.0, lowerBoundVelocityPercentile(sorted, 1.0), 1e-6)
        assertEquals(0.25, lowerBoundVelocityPercentile(sorted, 5.0), 1e-6)
        assertEquals(0.75, lowerBoundVelocityPercentile(sorted, 10.0), 1e-6)
        assertEquals(1.0, lowerBoundVelocityPercentile(sorted, 20.0), 1e-6)
    }

    @Test
    fun `rankXForYou explains explicit keyword boost and clamps multiplier`() {
        val pool = listOf(
            XCandidate(
                tweet("boosted", "indie", "Kotlin compose graphics vulkan shaders coroutines guide", likes = 15),
                "foryou",
            ),
            XCandidate(
                tweet("viral", "popular", "Random sports headline update tonight", likes = 400),
                "foryou",
            ),
        )
        val result = rankXForYou(
            pool = pool,
            inputs = XRankInputs(
                explicit = ExplicitPrefs(
                    keywords = mapOf(
                        "kotlin" to 1,
                        "compose" to 1,
                        "graphics" to 1,
                        "vulkan" to 1,
                        "shaders" to 1,
                        "coroutines" to 1,
                    ),
                ),
                nowMs = now,
            ),
        )
        assertEquals("boosted", result.ranked.first().id)
        val meta = result.meta["boosted"]
        assertNotNull(meta)
        assertTrue(meta!!.reason.startsWith("Boosted topic:"))
        assertTrue(meta.why.any { it.startsWith("Boosted topic:") })
    }

    @Test
    fun `resolveIlayMixFailure surfaces prioritized error only when all sources fail`() {
        val timeout = SocketTimeoutException("timeout")
        val rateLimited = XApiException.RateLimited("HomeTimeline", now + 60_000L)
        val authErr = XApiException.AuthOrChallengeError("Session expired", httpCode = 401, xErrorCode = 32)

        // If any source succeeded (even empty), no error is thrown
        assertNull(
            ForYouModule.resolveIlayMixFailure(
                listOf(Result.failure(authErr), Result.success(TimelinePage(emptyList()))),
            ),
        )

        // Auth error beats RateLimited and generic timeout
        assertSame(
            authErr,
            ForYouModule.resolveIlayMixFailure(
                listOf(Result.failure(timeout), Result.failure(rateLimited), Result.failure(authErr)),
            ),
        )

        // RateLimited beats generic timeout
        assertSame(
            rateLimited,
            ForYouModule.resolveIlayMixFailure(
                listOf(Result.failure(timeout), Result.failure(rateLimited)),
            ),
        )
    }

    @Test
    fun `ForYouStores sanitize corrupted values, normalize prefixes, and cap loaded entries`() {
        val prefs = Prefs(InMemorySharedPreferences())

        // WeightedMapStore: strip @, clamp [-6, 12], drop zero, cap to maxEntries=2 keeping strongest
        prefs.setString("x_fy_authors_alice", """{"@Weak":0.2,"@Strong":99.0,"neg":-40.0,"zero":0.0}""")
        val authorStore = WeightedMapStore(prefs, "x_fy_authors", track = { true }, maxEntries = 2)
        authorStore.load("alice")
        val authors = authorStore.snapshot()
        assertEquals(2, authors.size)
        assertEquals(12.0, authors["strong"]!!, 1e-6)
        assertEquals(-6.0, authors["neg"]!!, 1e-6)

        // TypeStatsStore: drop negative values
        prefs.setString("x_fy_typestats_alice", """{"photo":[10.0,3.0],"bad":[-5.0,1.0]}""")
        val typeStore = TypeStatsStore(prefs, track = { true })
        typeStore.load("alice")
        assertEquals(mapOf("photo" to (10.0 to 3.0)), typeStore.snapshot())

        // ImpressionStore: drop non-positive and cap to maxEntries=2
        prefs.setString("x_fy_impressions_alice", """{"t1":1,"t2":2,"t3":3,"bad":0,"neg":-2}""")
        val impStore = ImpressionStore(prefs, track = { true }, maxEntries = 2)
        impStore.load("alice")
        val imps = impStore.snapshot()
        assertEquals(2, imps.size)
        assertFalse("bad" in imps)
        assertFalse("neg" in imps)

        // ExplicitPrefsStore: strip @ / # and clamp [-1, 1]
        prefs.setString("x_fy_explicit_alice", """{"authors":{"@Alice":5,"bob":-3},"keywords":{"#Kotlin":9}}""")
        val expStore = ExplicitPrefsStore(prefs)
        expStore.load("alice")
        assertEquals(mapOf("alice" to 1, "bob" to -1), expStore.value.authors)
        assertEquals(mapOf("kotlin" to 1), expStore.value.keywords)
    }

    // ── Auth Verification, WebLogin Guards, Deep Links & AppLock ─────────────────

    @Test
    fun `evaluateUnverifiedFallback rejects explicit auth, CSRF, and 401 errors even with twid`() {
        assertThrows(AuthException::class.java) {
            AuthRepository.evaluateUnverifiedFallback(
                twidUserId = "12345",
                probeErrors = listOf(XApiException.AuthOrChallengeError("Expired", httpCode = 401)),
            )
        }
        assertThrows(AuthException::class.java) {
            AuthRepository.evaluateUnverifiedFallback(
                twidUserId = "12345",
                probeErrors = listOf(XApiException.CsrfMismatch()),
            )
        }
        assertThrows(AuthException::class.java) {
            AuthRepository.evaluateUnverifiedFallback(
                twidUserId = "12345",
                probeErrors = listOf(IllegalStateException("HTTP 403 Forbidden")),
            )
        }
    }

    @Test
    fun `evaluateUnverifiedFallback allows twid fallback only on transient rate-limit or 5xx`() {
        val fallback = AuthRepository.evaluateUnverifiedFallback(
            twidUserId = "98765",
            probeErrors = listOf(XApiException.RateLimited("Viewer", now + 60_000L)),
        )
        assertEquals("98765", fallback.id)
        assertEquals("user_98765", fallback.handle)

        assertThrows(AuthException::class.java) {
            AuthRepository.evaluateUnverifiedFallback(
                twidUserId = "",
                probeErrors = listOf(XApiException.RateLimited("Viewer", now + 60_000L)),
            )
        }
    }

    @Test
    fun `WebLogin guards reject stale WebView callbacks and restore active cookies on aborted add-account`() {
        assertTrue(shouldAcceptWebLoginCallback(101, 101))
        assertFalse(shouldAcceptWebLoginCallback(101, 202))
        assertFalse(shouldAcceptWebLoginCallback(null, 101))

        assertTrue(shouldRestoreActiveWebCookiesOnExit(clearFirst = true, loginSucceeded = false, activeAccountCookieHeader = "auth_token=a; ct0=b"))
        assertFalse(shouldRestoreActiveWebCookiesOnExit(clearFirst = true, loginSucceeded = true, activeAccountCookieHeader = "auth_token=a; ct0=b"))
        assertFalse(shouldRestoreActiveWebCookiesOnExit(clearFirst = false, loginSucceeded = false, activeAccountCookieHeader = "auth_token=a; ct0=b"))
        assertFalse(shouldRestoreActiveWebCookiesOnExit(clearFirst = true, loginSucceeded = false, activeAccountCookieHeader = ""))
    }

    @Test
    fun `isAllowedIncomingXIntentUri blocks non-web schemes even with x dot com host`() {
        assertTrue(XDeepLinks.isAllowedIncomingXIntentUri("https", "x.com"))
        assertTrue(XDeepLinks.isAllowedIncomingXIntentUri("http", "mobile.twitter.com"))
        assertTrue(XDeepLinks.isAllowedIncomingXIntentUri("https", "t.co"))
        assertTrue(XDeepLinks.isAllowedIncomingXIntentUri("https", "fxtwitter.com"))

        assertFalse(XDeepLinks.isAllowedIncomingXIntentUri("javascript", "x.com"))
        assertFalse(XDeepLinks.isAllowedIncomingXIntentUri("file", "x.com"))
        assertFalse(XDeepLinks.isAllowedIncomingXIntentUri("intent", "x.com"))
        assertFalse(XDeepLinks.isAllowedIncomingXIntentUri("https", "evil-x.com"))
        assertFalse(XDeepLinks.isAllowedIncomingXIntentUri(null, "x.com"))
    }

    @Test
    fun `AppLock evaluates away timeout accurately and clears stale leftAt on unlock`() {
        // Not expired at 59,999ms away -> stays unlocked
        assertFalse(
            AppLock.shouldLock(
                appLockEnabled = true,
                isUnlocked = true,
                deviceSecure = true,
                leftAt = 1_000L,
                now = 1_000L + AppLock.AWAY_MS - 1L,
            ),
        )
        // Expired at 60,000ms away -> relocks
        assertTrue(
            AppLock.shouldLock(
                appLockEnabled = true,
                isUnlocked = true,
                deviceSecure = true,
                leftAt = 1_000L,
                now = 1_000L + AppLock.AWAY_MS,
            ),
        )
        // Unlocking clears any stale leftAt timestamp
        AppLock.resetForTest(isUnlocked = false, leftAtMs = 1_000L)
        AppLock.unlock()
        val (unlocked, leftAt) = AppLock.snapshotStateForTest()
        assertTrue(unlocked)
        assertNull(leftAt)
        AppLock.resetForTest(isUnlocked = false, leftAtMs = null)
    }

    /** Minimal pure-JVM [SharedPreferences] implementation for deterministic store tests. */
    private class InMemorySharedPreferences : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
        override fun getString(key: String, defValue: String?): String? = map[key] as? String ?: defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String): Boolean = map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removed = HashSet<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { removed.add(key); pending.remove(key) }
            override fun clear() = apply { clearAll = true; pending.clear(); removed.clear() }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) map.clear()
                removed.forEach(map::remove)
                map.putAll(pending)
            }
        }
    }
}
