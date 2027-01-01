package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.Backup
import com.bennybar.luli_for_reddit.core.SafeFiles
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.LinkPreviewResolver
import com.bennybar.luli_for_reddit.core.net.ResponseCache
import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XHiddenBrowser
import com.bennybar.luli_for_reddit.core.net.XMediaUploader
import com.bennybar.luli_for_reddit.core.net.XWebViewSupport
import com.bennybar.luli_for_reddit.feature.about.InAppUpdateManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.nio.file.Files

class SecurityAuditHardeningTest {

    @Test
    fun `webview navigation restricts schemes to https and about and sanitizes display urls`() {
        assertFalse(XWebViewSupport.shouldBlockExternalScheme("https"))
        assertFalse(XWebViewSupport.shouldBlockExternalScheme("about"))
        assertTrue(XWebViewSupport.shouldBlockExternalScheme("http"))
        assertTrue(XWebViewSupport.shouldBlockExternalScheme("javascript"))
        assertTrue(XWebViewSupport.shouldBlockExternalScheme("data"))
        assertTrue(XWebViewSupport.shouldBlockExternalScheme("blob"))
        assertTrue(XWebViewSupport.shouldBlockExternalScheme("file"))
        assertTrue(XWebViewSupport.shouldBlockExternalScheme("intent"))
        assertTrue(XWebViewSupport.shouldBlockExternalScheme("twitter"))

        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://x.com/i/flow/login"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://accounts.google.com/o/oauth2/v2/auth"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://idmsa.apple.com/appleauth/auth"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://www.recaptcha.net/recaptcha/api2/anchor"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://challenges.cloudflare.com/cdn-cgi/challenge-platform"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("about:blank"))
        assertFalse(XWebViewSupport.isTrustedInteractiveXUrl("http://x.com/i/flow/login"))
        assertFalse(XWebViewSupport.isTrustedInteractiveXUrl("https://evilx.com/login"))
        assertFalse(XWebViewSupport.isTrustedInteractiveXUrl("https://phishing.example.com/oauth"))

        assertEquals(
            "https://accounts.google.com/o/oauth2/auth",
            XWebViewSupport.sanitizeUrlForDisplay("https://user:secret@accounts.google.com/o/oauth2/auth?code=abc123&state=xyz#token=999"),
        )
        assertEquals("about:blank", XWebViewSupport.sanitizeUrlForDisplay("about:blank"))
    }

    @Test
    fun `session cookies mark auth_token HttpOnly while leaving ct0 readable for csrf`() {
        assertTrue(WebSessionCookies.cookieAttributes("auth_token").contains("HttpOnly"))
        assertTrue(WebSessionCookies.cookieAttributes("auth_token").contains("Secure"))
        assertFalse(WebSessionCookies.cookieAttributes("ct0").contains("HttpOnly"))
        assertTrue(WebSessionCookies.cookieAttributes("ct0").contains("Secure"))
    }

    @Test
    fun `headless js bridge validates operation names payload bounds and xpff token bounds`() {
        assertTrue(XHiddenBrowser.isValidBridgePayload("HomeTimeline", """{"data":{"home":{"tweets":[1,2,3]}}}"""))
        assertFalse(XHiddenBrowser.isValidBridgePayload("../evil", """{"data":{"home":{"tweets":[1,2,3]}}}"""))
        assertFalse(XHiddenBrowser.isValidBridgePayload("a", """{"data":{"home":{"tweets":[1,2,3]}}}"""))
        assertFalse(XHiddenBrowser.isValidBridgePayload("HomeTimeline", "too_short"))
        assertFalse(
            XHiddenBrowser.isValidBridgePayload(
                "HomeTimeline",
                "x".repeat(XHiddenBrowser.MAX_BRIDGE_PAYLOAD_CHARS + 1),
            ),
        )

        assertTrue(XHiddenBrowser.isValidXpffToken("a".repeat(64)))
        assertFalse(XHiddenBrowser.isValidXpffToken("short"))
        assertFalse(XHiddenBrowser.isValidXpffToken("a".repeat(3000)))
    }

    @Test
    fun `exact domain suffix matching blocks lookalike hostnames`() {
        assertTrue(XDeepLinks.matchesDomain("x.com", "x.com"))
        assertTrue(XDeepLinks.matchesDomain("mobile.x.com", "x.com"))
        assertTrue(XDeepLinks.isXMediaOrWebHost("pbs.twimg.com"))
        assertTrue(XDeepLinks.isXMediaOrWebHost("video.twimg.com"))
        assertTrue(XDeepLinks.isXMediaOrWebHost("api.twitter.com"))

        assertFalse(XDeepLinks.matchesDomain("evilx.com", "x.com"))
        assertFalse(XDeepLinks.isXMediaOrWebHost("evilx.com"))
        assertFalse(XDeepLinks.isXMediaOrWebHost("faketwimg.com"))
        assertFalse(XDeepLinks.isXMediaOrWebHost("not-twitter.com"))
        assertFalse(XDeepLinks.isXMediaOrWebHost(null))
    }

    @Test
    fun `public ip filter rejects reserved ipv4, nat64, and ipv4-mapped private ipv6 addresses`() {
        assertTrue(LinkPreviewResolver.isPublicInetAddress(InetAddress.getByName("1.1.1.1")))
        assertTrue(LinkPreviewResolver.isPublicInetAddress(InetAddress.getByName("8.8.8.8")))
        assertTrue(LinkPreviewResolver.isPublicInetAddress(InetAddress.getByName("2606:4700:4700::1111")))

        val blocked = listOf(
            "127.0.0.1",
            "10.0.0.5",
            "172.16.0.1",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "192.0.0.1",
            "192.0.2.1",
            "198.51.100.1",
            "203.0.113.1",
            "240.0.0.1",
            "fc00::1",
            "2001:db8::1",
            "::ffff:127.0.0.1",
            "::ffff:169.254.169.254",
            "64:ff9b::10.0.0.1",
            "64:ff9b::169.254.169.254",
        )
        for (ip in blocked) {
            assertFalse("Expected $ip to be blocked", LinkPreviewResolver.isPublicInetAddress(InetAddress.getByName(ip)))
        }
    }

    @Test
    fun `in-app updater validates redirect hosts, apk size caps, and signing certificate digests`() {
        val startUrl = "https://github.com/Muneeb1195/IlayX/releases/download/v3.0.0/app.apk"
        assertEquals(
            "https://objects.githubusercontent.com/github-production-release-asset/12345",
            InAppUpdateManager.resolveTrustedRedirect(
                startUrl,
                "https://objects.githubusercontent.com/github-production-release-asset/12345",
            ),
        )
        assertNull(InAppUpdateManager.resolveTrustedRedirect(startUrl, "https://evil.example.com/malicious.apk"))
        assertNull(InAppUpdateManager.resolveTrustedRedirect(startUrl, "http://objects.githubusercontent.com/downgrade.apk"))
        assertNull(InAppUpdateManager.resolveTrustedRedirect(startUrl, ""))

        assertTrue(InAppUpdateManager.isAllowedApkSize(25L * 1024L * 1024L))
        assertFalse(InAppUpdateManager.isAllowedApkSize(512L))
        assertFalse(InAppUpdateManager.isAllowedApkSize(InAppUpdateManager.MAX_APK_DOWNLOAD_BYTES + 1L))

        assertTrue(InAppUpdateManager.signingDigestsMatch(setOf("aabbcc"), setOf("AABBCC")))
        assertFalse(InAppUpdateManager.signingDigestsMatch(setOf("aabbcc"), setOf("ddeeff")))
        assertFalse(InAppUpdateManager.signingDigestsMatch(setOf("aabbcc"), emptySet()))
    }

    @Test
    fun `media uploader enforces per-category upload size caps`() {
        XMediaUploader.validateUploadSize(5L * 1024L * 1024L, XMediaUploader.MediaCategory.TWEET_IMAGE)
        XMediaUploader.validateUploadSize(200L * 1024L * 1024L, XMediaUploader.MediaCategory.TWEET_VIDEO)

        var rejectedZero = false
        try {
            XMediaUploader.validateUploadSize(0L, XMediaUploader.MediaCategory.TWEET_IMAGE)
        } catch (_: IllegalArgumentException) {
            rejectedZero = true
        }
        assertTrue(rejectedZero)

        var rejectedHugeImage = false
        try {
            XMediaUploader.validateUploadSize(20L * 1024L * 1024L, XMediaUploader.MediaCategory.TWEET_IMAGE)
        } catch (_: IllegalArgumentException) {
            rejectedHugeImage = true
        }
        assertTrue(rejectedHugeImage)

        var rejectedHugeVideo = false
        try {
            XMediaUploader.validateUploadSize(600L * 1024L * 1024L, XMediaUploader.MediaCategory.TWEET_VIDEO)
        } catch (_: IllegalArgumentException) {
            rejectedHugeVideo = true
        }
        assertTrue(rejectedHugeVideo)
    }

    @Test
    fun `safe files neutralize path traversal segments and confine child files to parent`() {
        val root = Files.createTempDirectory("ilay_safefiles_test").toFile()
        try {
            val sanitized = SafeFiles.safePathSegment("../../etc/passwd")
            assertFalse(sanitized.startsWith("."))
            assertFalse(sanitized.contains('/'))
            assertFalse(SafeFiles.safePathSegment("..\\..\\secret").contains('\\'))
            assertEquals("item", SafeFiles.safePathSegment(".."))
            assertEquals("item", SafeFiles.safePathSegment("."))
            assertEquals("item", SafeFiles.safePathSegment("..."))

            val child = SafeFiles.childFile(root, "../../../outside/file", ".json")
            assertTrue(child.canonicalPath.startsWith(root.canonicalPath + File.separator))
            assertTrue(child.name.endsWith(".json"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `backup excludes private metadata and rogue ai endpoints and caps stream size`() {
        assertTrue(Backup.isExcludedKey("draft_reply_123"))
        assertTrue(Backup.isExcludedKey("draftinfo_reply_123"))
        assertTrue(Backup.isExcludedKey("aiBaseUrl"))
        assertTrue(Backup.isExcludedKey("aiUseCustomUrl"))
        assertTrue(Backup.isExcludedKey("mediaFolderUri"))
        assertTrue(Backup.isExcludedKey("mediaFolderName"))
        assertTrue(Backup.isExcludedKey("x_inbox_last_seen_id_alice"))
        assertTrue(Backup.isExcludedKey("x_last_notified_id"))
        assertTrue(Backup.isExcludedKey("in_app_update_skipped_tag"))
        assertFalse(Backup.isExcludedKey("themeMode"))
        assertFalse(Backup.isExcludedKey("fontSize"))

        val small = Backup.readBoundedUtf8(ByteArrayInputStream("{\"app\":\"ilay_for_x\"}".toByteArray()), maxBytes = 64)
        assertEquals("{\"app\":\"ilay_for_x\"}", small)

        var rejectedOversize = false
        try {
            Backup.readBoundedUtf8(ByteArrayInputStream(ByteArray(128)), maxBytes = 64)
        } catch (_: IllegalArgumentException) {
            rejectedOversize = true
        }
        assertTrue(rejectedOversize)
    }

    @Test
    fun `response cache uses sha-256 filenames and round-trips json`() = runBlocking {
        val tempRoot = Files.createTempDirectory("ilay_sha256_cache").toFile()
        try {
            val cache = ResponseCache(tempRoot)
            cache.write("home:following", """{"ok":true}""")
            val loaded = cache.read("home:following")
            assertNotNull(loaded)

            val files = File(tempRoot, "luli_cache").listFiles()?.filter { it.name.endsWith(".json") }.orEmpty()
            assertEquals(1, files.size)
            // 64 hex chars (SHA-256) + ".json" = 69 chars
            assertEquals(69, files.first().name.length)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `browser identity derives version from package versionName without loading webview`() {
        val id = com.bennybar.luli_for_reddit.core.net.XBrowserIdentity.fromPackageVersion("131.0.6778.260")
        assertEquals("131.0.6778.260", id.chromiumVersion)
        assertTrue(id.userAgent.contains("Chrome/131.0.6778.260"))
        assertTrue(id.secChUa.contains("""v="131""""))

        val fallback = com.bennybar.luli_for_reddit.core.net.XBrowserIdentity.fromPackageVersion(null)
        assertEquals("135.0.0.0", fallback.chromiumVersion)
    }
}
