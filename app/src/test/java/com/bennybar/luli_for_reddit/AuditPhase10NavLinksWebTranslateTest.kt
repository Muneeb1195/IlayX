package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.core.LauncherShortcuts
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.Translate
import com.bennybar.luli_for_reddit.core.TranslationCache
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.feature.web.resolveShareableWebUrl
import com.bennybar.luli_for_reddit.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.URLEncoder
import java.nio.file.Files
import java.util.Locale

class AuditPhase10NavLinksWebTranslateTest {

    @Test
    fun `cleanUrl bounds nested and self-referential redirect wrappers and blocks non-http redirect targets`() {
        var nested = "https://kotlinlang.org/docs?utm_source=x"
        repeat(8) {
            nested = "https://x.com/i/redirect?url=${URLEncoder.encode(nested, "UTF-8")}"
        }
        // Must terminate safely without StackOverflowError
        val cleanedNested = LinkUtils.cleanUrl(nested)
        assertTrue(cleanedNested.startsWith("https://x.com/i/redirect"))

        // 2-hop redirect still unwraps cleanly
        val inner = "https://kotlinlang.org/docs?utm_medium=social"
        val twoHop = "https://x.com/i/redirect?url=${URLEncoder.encode("https://x.com/i/redirect?url=${URLEncoder.encode(inner, "UTF-8")}", "UTF-8")}"
        assertEquals("https://kotlinlang.org/docs", LinkUtils.cleanUrl(twoHop))

        // mailto: or javascript: inside /i/redirect must NOT be unwrapped
        val mailtoRedirect = "https://x.com/i/redirect?url=${URLEncoder.encode("mailto:victim@example.com", "UTF-8")}"
        assertTrue(LinkUtils.cleanUrl(mailtoRedirect).startsWith("https://x.com/i/redirect"))

        val jsRedirect = "https://x.com/i/redirect?url=${URLEncoder.encode("javascript:alert(1)", "UTF-8")}"
        assertTrue(LinkUtils.cleanUrl(jsRedirect).startsWith("https://x.com/i/redirect"))
    }

    @Test
    fun `extractHtmlRedirectUrl rejects mailto and non-http schemes while keeping https`() {
        val mailtoMeta = """<meta http-equiv="refresh" content="0;url=mailto:attacker@evil.com">"""
        assertNull(LinkUtils.extractHtmlRedirectUrl(mailtoMeta))

        val jsMeta = """<meta http-equiv="refresh" content="0;url=javascript:alert(1)">"""
        assertNull(LinkUtils.extractHtmlRedirectUrl(jsMeta))

        val safeMeta = """<meta http-equiv="refresh" content="0;url=https://example.com/news?a=1&amp;b=2">"""
        assertEquals("https://example.com/news?a=1&b=2", LinkUtils.extractHtmlRedirectUrl(safeMeta))
    }

    @Test
    fun `isSafeExternalUrl and isSafeHttpUrl reject control chars and malformed mailto links`() {
        assertTrue(XDeepLinks.isSafeExternalUrl("mailto:support@example.com"))
        assertTrue(XDeepLinks.isSafeExternalUrl("mailto:support@example.com?subject=Hello"))
        assertFalse(XDeepLinks.isSafeExternalUrl("mailto:   "))
        assertFalse(XDeepLinks.isSafeExternalUrl("mailto:not-an-email"))
        assertFalse(XDeepLinks.isSafeExternalUrl("mailto:a@b.com\r\nBcc:evil@x.com"))
        assertFalse(XDeepLinks.isSafeExternalUrl("https://x.com/test\nheader:bad"))

        assertTrue(XDeepLinks.isSafeHttpUrl("https://x.com/home"))
        assertTrue(XDeepLinks.isSafeHttpUrl("http://example.org/path"))
        assertFalse(XDeepLinks.isSafeHttpUrl("mailto:support@example.com"))
        assertFalse(XDeepLinks.isSafeHttpUrl("javascript:alert(1)"))
        assertFalse(XDeepLinks.isSafeHttpUrl("about:blank"))
    }

    @Test
    fun `routeForUrlString handles home explore compose and dm conversation deep links`() {
        assertEquals(Route.Home, XDeepLinks.routeForUrlString("https://x.com/home"))
        assertEquals(Route.Home, XDeepLinks.routeForUrlString("https://x.com/explore"))
        assertEquals(Route.Compose(), XDeepLinks.routeForUrlString("https://x.com/compose/post"))
        assertEquals(Route.Compose(), XDeepLinks.routeForUrlString("https://twitter.com/compose/tweet"))
        assertEquals(
            Route.DmThread(conversationId = "12345-67890", title = "Messages"),
            XDeepLinks.routeForUrlString("https://x.com/messages/12345-67890"),
        )
        assertEquals(
            Route.Inbox(initialTab = 3),
            XDeepLinks.routeForUrlString("https://x.com/messages/settings"),
        )
        assertEquals(
            Route.Inbox(initialTab = 3),
            XDeepLinks.routeForUrlString("https://x.com/messages"),
        )
    }

    @Test
    fun `xUrlInText bounds scan size and extracts valid X link cleanly`() {
        val hugePrefix = "a ".repeat(20_000)
        assertNull(XDeepLinks.xUrlInText("$hugePrefix https://x.com/jack/status/20"))

        val normal = "Check this out: https://x.com/AndroidDev/status/123456789?s=20."
        assertEquals("https://x.com/AndroidDev/status/123456789", XDeepLinks.xUrlInText(normal))
    }

    @Test
    fun `sanitizeProfileShortcuts strips at sign rejects invalid handles and deduplicates case-insensitively`() {
        val raw = listOf(
            " @Kotlin " to "https://pbs.twimg.com/a.jpg",
            "kotlin" to "https://pbs.twimg.com/b.jpg",
            "" to "https://pbs.twimg.com/c.jpg",
            "bad handle!" to "",
            "way_too_long_handle_12345" to "",
            "AndroidDev" to "https://pbs.twimg.com/d.jpg",
            "Compose" to "https://pbs.twimg.com/e.jpg",
        )
        val clean = LauncherShortcuts.sanitizeProfileShortcuts(raw, maxProfiles = 2)
        assertEquals(
            listOf("Kotlin" to "https://pbs.twimg.com/a.jpg", "AndroidDev" to "https://pbs.twimg.com/d.jpg"),
            clean,
        )
    }

    @Test
    fun `resolveSafeSummarizeOpenUrl validates X permalinks and falls back safely to numeric tweet id`() {
        assertEquals(
            "https://x.com/AndroidDev/status/999",
            resolveSafeSummarizeOpenUrl("https://x.com/AndroidDev/status/999?s=20", "999"),
        )
        assertEquals(
            "https://x.com/i/status/123456",
            resolveSafeSummarizeOpenUrl("https://evil.example/phish", "123456"),
        )
        assertEquals(
            "https://x.com/i/status/123456",
            resolveSafeSummarizeOpenUrl("mailto:test@example.com", "123456"),
        )
        assertNull(resolveSafeSummarizeOpenUrl("javascript:alert(1)", "not-numeric"))
    }

    @Test
    fun `resolveShareableWebUrl never exposes about blank or unsafe schemes`() {
        assertEquals(
            "https://x.com/settings/account",
            resolveShareableWebUrl("about:blank", "https://x.com/settings/account"),
        )
        assertEquals(
            "https://x.com/settings/account",
            resolveShareableWebUrl("javascript:alert(1)", "https://x.com/settings/account"),
        )
        assertEquals(
            XConstants.ACCOUNT_SETTINGS_URL,
            resolveShareableWebUrl("about:blank", "javascript:void(0)"),
        )
        assertEquals(
            "https://x.com/settings/security",
            resolveShareableWebUrl("https://x.com/settings/security?utm_source=x", XConstants.ACCOUNT_SETTINGS_URL),
        )
    }

    @Test
    fun `Translate helpers are Turkish-locale safe handle short batches and normalize cached labels`() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("tr", "TR"))
            assertEquals("IT", Translate.deeplTargetLang("it"))
            assertEquals("EN-US", Translate.deeplTargetLang("en"))
            assertEquals("id-Latn-ID", Translate.normalizeLanguageCode("in_latn_id"))
        } finally {
            Locale.setDefault(originalLocale)
        }

        // Short provider response must not throw IndexOutOfBoundsException
        val merged = Translate.mergeBatchTranslations(
            originals = listOf("a", "b", "c"),
            cached = listOf("A_cached", null, null),
            missingIndices = listOf(1, 2),
            fresh = listOf("B_fresh"), // missing index 2
        )
        assertEquals(listOf("A_cached", "B_fresh", "c"), merged)

        // Cached source label normalization
        assertEquals("Detected", Translate.formatCachedSourceLabel(""))
        assertEquals("Detected", Translate.formatCachedSourceLabel("und"))
        assertTrue(Translate.formatCachedSourceLabel("ja").isNotBlank())

        // Zero or negative maxCount must not spin or fail
        val batches = Translate.batches(listOf("one", "two"), maxChars = 100, maxCount = 0)
        assertEquals(listOf(listOf("one"), listOf("two")), batches)
    }

    @Test
    fun `TranslationCache writes atomically ignores temp files and evicts accurately`() {
        val dir = Files.createTempDirectory("ilay_translate_cache_test").toFile()
        try {
            // Pre-seed a stray .tmp file and a subdirectory — neither should be counted in bytes()
            File(dir, "orphan.tmp").writeText("ignore me")
            File(dir, "nested_dir").mkdirs()

            val cache = TranslationCache(dir = dir, maxBytes = 60L, memoryEntries = 10)
            assertEquals(0L, cache.bytes())

            cache.put("x_native", "en", "hello", "Hello World 1234567890")
            assertEquals("Hello World 1234567890", cache.get("x_native", "en", "hello"))
            assertTrue(cache.bytes() > 0L)

            // Adding more entries triggers eviction down to <= 80% of cap without going negative
            cache.put("x_native", "en", "second", "Second translated value 1234567890")
            cache.put("x_native", "en", "third", "Third translated value 1234567890")
            assertTrue(cache.bytes() in 0L..60L)
            assertNotNull(cache.get("x_native", "en", "third"))

            cache.clear()
            assertEquals(0L, cache.bytes())
            assertNull(cache.get("x_native", "en", "third"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `AppLock unlock increments reactive unlockEvents counter`() {
        val before = AppLock.unlockEvents.value
        AppLock.resetForTest(isUnlocked = false, leftAtMs = 1_000L)
        AppLock.unlock()
        assertEquals(before + 1, AppLock.unlockEvents.value)
        assertEquals(true to null, AppLock.snapshotStateForTest())
    }
}
