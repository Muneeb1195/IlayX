package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.BoundedTtlCache
import com.bennybar.luli_for_reddit.core.net.RequestCoalescer
import com.bennybar.luli_for_reddit.core.net.XBrowserIdentity
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.core.net.XHiddenBrowser
import com.bennybar.luli_for_reddit.core.net.XRequestPacer
import com.bennybar.luli_for_reddit.core.net.XRequestPriority
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class SpeedAndAccountSafetyTest {

    @Test
    fun `XBrowserIdentity aligns User-Agent and Sec-CH-UA to exact Chromium version and locale`() {
        val deviceUa =
            "Mozilla/5.0 (Linux; Android 15; Pixel 9 Pro) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.200 Mobile Safari/537.36"
        val id = XBrowserIdentity.fromDefaultUserAgent(deviceUa, Locale.forLanguageTag("fr-FR"))

        assertEquals("131.0.6778.200", id.chromiumVersion)
        assertTrue(id.userAgent.contains("Chrome/131.0.6778.200"))
        assertTrue(id.secChUa.contains("""v="131""""))
        assertEquals("?0", id.secChUaMobile)
        assertEquals("\"Windows\"", id.secChUaPlatform)
        assertEquals("fr", id.clientLanguage)
        assertEquals("fr-FR,fr;q=0.9,en;q=0.8", id.acceptLanguage)
    }

    @Test
    fun `XBrowserIdentity falls back cleanly when default WebView UA is blank`() {
        val id = XBrowserIdentity.fromDefaultUserAgent("", Locale.US)
        assertTrue(id.chromiumVersion.startsWith("135"))
        assertTrue(id.secChUa.contains("""v="135""""))
        assertEquals("en", id.clientLanguage)
        assertEquals("en-US,en;q=0.9", id.acceptLanguage)
    }

    @Test
    fun `XRequestPacer gives isolated interactive taps zero delay and gently paces tight bursts`() = runBlocking {
        val now = AtomicLong(10_000L)
        val sleeps = mutableListOf<Long>()
        val pacer = XRequestPacer(
            maxConcurrent = 3,
            clock = { now.get() },
            jitterMs = { 0L },
            sleepFn = { ms ->
                sleeps += ms
                now.addAndGet(ms)
            },
        )

        // Isolated interactive request -> 0ms sleep
        val r1 = pacer.withPermit("acct1", XRequestPriority.INTERACTIVE) { "ok1" }
        assertEquals("ok1", r1)
        assertTrue("Isolated tap should not sleep", sleeps.isEmpty())

        // Simulate 3 more interactive requests within 50ms -> burst > 2 triggers gentle spacing
        now.addAndGet(20L)
        pacer.withPermit("acct1", XRequestPriority.INTERACTIVE) { "ok2" }
        now.addAndGet(20L)
        pacer.withPermit("acct1", XRequestPriority.INTERACTIVE) { "ok3" }
        now.addAndGet(20L)
        pacer.withPermit("acct1", XRequestPriority.INTERACTIVE) { "ok4" }

        assertTrue("Burst of 4 rapid requests should trigger gentle pacing", sleeps.any { it > 0L })
    }

    @Test
    fun `XRequestPacer pauses prefetch on low rate-limit headroom while allowing interactive calls`() = runBlocking {
        val now = AtomicLong(50_000L)
        val pacer = XRequestPacer(
            maxConcurrent = 3,
            clock = { now.get() },
            jitterMs = { 0L },
            sleepFn = { now.addAndGet(it) },
        )

        // Healthy headroom: 40/50 (80%) -> prefetch allowed
        pacer.recordHeadroom("acct1", remaining = 40, limit = 50)
        assertTrue(pacer.canPrefetch("acct1"))

        // Low headroom: 10/50 (20%) -> prefetch paused, interactive still allowed
        pacer.recordHeadroom("acct1", remaining = 10, limit = 50)
        assertFalse(pacer.canPrefetch("acct1"))

        var prefetchExecuted = false
        val prefetchResult = pacer.withPermit("acct1", XRequestPriority.PREFETCH) {
            prefetchExecuted = true
            "should-not-run"
        }
        assertNull(prefetchResult)
        assertFalse(prefetchExecuted)

        val interactiveResult = pacer.withPermit("acct1", XRequestPriority.INTERACTIVE) { "foreground-ok" }
        assertEquals("foreground-ok", interactiveResult)
        assertFalse(pacer.diagnostics.value.prefetchAllowed)
    }

    @Test
    fun `XRequestPacer pauses prefetch during 429 and Code 326 cooldowns and resumes after expiry`() = runBlocking {
        val now = AtomicLong(100_000L)
        val pacer = XRequestPacer(
            maxConcurrent = 3,
            clock = { now.get() },
            jitterMs = { 0L },
            sleepFn = { now.addAndGet(it) },
        )

        // 429 triggers 5-minute prefetch cooldown
        pacer.recordRateLimitOrChallenge("acct1", isChallenge = false)
        assertFalse(pacer.canPrefetch("acct1"))
        assertTrue(pacer.diagnostics.value.statusLabel.contains("Cooldown", ignoreCase = true))

        // After 6 minutes, cooldown expires
        now.addAndGet(6 * 60 * 1000L)
        assertTrue(pacer.canPrefetch("acct1"))

        // Code 326 challenge triggers 15-minute cooldown
        pacer.recordRateLimitOrChallenge("acct1", isChallenge = true)
        now.addAndGet(10 * 60 * 1000L)
        assertFalse("15m challenge cooldown should still be active at 10m", pacer.canPrefetch("acct1"))
        now.addAndGet(6 * 60 * 1000L)
        assertTrue("15m challenge cooldown should expire by 16m", pacer.canPrefetch("acct1"))
    }

    @Test
    fun `XRequestPacer enforces maxConcurrent per account`() = runBlocking {
        val pacer = XRequestPacer(
            maxConcurrent = 2,
            jitterMs = { 0L },
            sleepFn = {},
        )
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)

        (1..6).map { idx ->
            async {
                pacer.withPermit("acct_sem", XRequestPriority.INTERACTIVE) {
                    val cur = active.incrementAndGet()
                    peak.updateAndGet { prev -> maxOf(prev, cur) }
                    delay(25L)
                    active.decrementAndGet()
                    idx
                }
            }
        }.awaitAll()

        assertTrue("Peak concurrency should never exceed 2, was ${peak.get()}", peak.get() <= 2)
    }

    @Test
    fun `selectCandidateOperations ranks persisted preferredWinner #0 ahead of all other candidates`() {
        val selected = XEndpointRegistry.selectCandidateOperations(
            candidates = XConstants.COMMUNITIES_EXPLORE_CANDIDATES,
            knownQueryIds = mapOf(
                "CommunitiesExploreTimeline" to "hash_explore",
                "CommunitiesMainPageTimeline" to "hash_main",
                "CommunitiesRankedTimeline" to "hash_ranked",
            ),
            verifiedOperations = setOf("CommunitiesExploreTimeline", "CommunitiesMainPageTimeline"),
            preferredWinner = "CommunitiesRankedTimeline",
        )
        assertEquals("CommunitiesRankedTimeline", selected.first())
        assertEquals(3, selected.size)

        // Unknown preferredWinner (not in knownQueryIds) is ignored safely
        val withoutUnknown = XEndpointRegistry.selectCandidateOperations(
            candidates = XConstants.COMMUNITIES_EXPLORE_CANDIDATES,
            knownQueryIds = mapOf("CommunitiesExploreTimeline" to "hash_explore"),
            verifiedOperations = setOf("CommunitiesExploreTimeline"),
            preferredWinner = "StaleDeletedOp",
        )
        assertEquals(listOf("CommunitiesExploreTimeline"), withoutUnknown)
    }

    @Test
    fun `shouldBlockHeadlessAsset strips heavy media and trackers while preserving X API and JS bundles`() {
        // Must ALLOW
        assertFalse(XHiddenBrowser.shouldBlockHeadlessAsset("https://x.com/i/api/graphql/abc123/UserTweetsAndReplies"))
        assertFalse(XHiddenBrowser.shouldBlockHeadlessAsset("https://api.x.com/1.1/statuses/home_timeline.json"))
        assertFalse(XHiddenBrowser.shouldBlockHeadlessAsset("https://abs.twimg.com/responsive-web/client-web/ondemand.s.12345a.js"))
        assertFalse(XHiddenBrowser.shouldBlockHeadlessAsset("https://abs.twimg.com/responsive-web/client-web/main.abc123.js"))
        assertFalse(XHiddenBrowser.shouldBlockHeadlessAsset("https://abs.twimg.com/responsive-web/client-web/crypto.wasm"))

        // Must BLOCK
        assertTrue(XHiddenBrowser.shouldBlockHeadlessAsset("https://pbs.twimg.com/media/F12345.jpg?format=jpg&name=large"))
        assertTrue(XHiddenBrowser.shouldBlockHeadlessAsset("https://pbs.twimg.com/profile_images/12345/avatar_normal.jpg"))
        assertTrue(XHiddenBrowser.shouldBlockHeadlessAsset("https://pbs.twimg.com/profile_banners/12345/1700000000/1500x500"))
        assertTrue(XHiddenBrowser.shouldBlockHeadlessAsset("https://video.twimg.com/ext_tw_video/123/pu/vid/720x1280/clip.mp4"))
        assertTrue(XHiddenBrowser.shouldBlockHeadlessAsset("https://abs.twimg.com/fonts/chirp-regular-web.woff2"))
        assertTrue(XHiddenBrowser.shouldBlockHeadlessAsset("https://analytics.twitter.com/i/adsct?txn_id=1"))
        assertTrue(XHiddenBrowser.shouldBlockHeadlessAsset("https://www.googletagmanager.com/gtag/js?id=G-123"))
    }

    @Test
    fun `RequestCoalescer deduplicates concurrent identical requests and BoundedTtlCache evicts LRU`() = runBlocking {
        val coalescer = RequestCoalescer<String, String>()
        val executions = AtomicInteger(0)

        val results = (1..5).map {
            async {
                coalescer.run("profile_replies_42") {
                    executions.incrementAndGet()
                    delay(40L)
                    Result.success("payload")
                }
            }
        }.awaitAll()

        assertEquals(1, executions.get())
        assertTrue(results.all { it.getOrNull() == "payload" })

        val cache = BoundedTtlCache<String, Int>(maxEntries = 2, ttlMs = 60_000L)
        cache.put("a", 1)
        cache.put("b", 2)
        // Touch "a" so "b" becomes LRU
        assertEquals(1, cache.get("a"))
        cache.put("c", 3)
        assertNull(cache.get("b"))
        assertEquals(1, cache.get("a"))
        assertEquals(3, cache.get("c"))
    }
}
