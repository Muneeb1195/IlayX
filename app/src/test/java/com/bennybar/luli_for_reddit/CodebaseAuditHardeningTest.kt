package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
import com.bennybar.luli_for_reddit.core.net.ResponseCache
import com.bennybar.luli_for_reddit.core.net.XWebViewSupport
import com.bennybar.luli_for_reddit.feature.about.InAppUpdateManager
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CodebaseAuditHardeningTest {

    @Test
    fun externalUrlValidation_allowsSafeSchemesAndBlocksDangerousSchemes() {
        assertTrue(XDeepLinks.isSafeExternalUrl("https://x.com/androiddev"))
        assertTrue(XDeepLinks.isSafeExternalUrl("http://example.org/path?a=1"))
        assertTrue(XDeepLinks.isSafeExternalUrl("mailto:hello@example.com"))

        assertFalse(XDeepLinks.isSafeExternalUrl("javascript:alert(1)"))
        assertFalse(XDeepLinks.isSafeExternalUrl("file:///etc/passwd"))
        assertFalse(XDeepLinks.isSafeExternalUrl("content://com.example/secret"))
        assertFalse(XDeepLinks.isSafeExternalUrl("intent://scan/#Intent;scheme=zxing;end"))
        assertFalse(XDeepLinks.isSafeExternalUrl("https://"))
        assertFalse(XDeepLinks.isSafeExternalUrl("   "))
        assertFalse(XDeepLinks.isSafeExternalUrl(null))
    }

    @Test
    fun webViewOriginAllowlists_confineHeadlessAndInteractiveNavigation() {
        assertTrue(XWebViewSupport.isTrustedHeadlessOrigin("https://x.com/home"))
        assertTrue(XWebViewSupport.isTrustedHeadlessOrigin("https://mobile.x.com/i/flow/login"))
        assertTrue(XWebViewSupport.isTrustedHeadlessOrigin("https://api.twitter.com/1.1/test"))
        assertFalse(XWebViewSupport.isTrustedHeadlessOrigin("http://x.com/home"))
        assertFalse(XWebViewSupport.isTrustedHeadlessOrigin("https://evil-x.com/home"))
        assertFalse(XWebViewSupport.isTrustedHeadlessOrigin("https://accounts.google.com/o/oauth2"))

        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://x.com/settings/account"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://accounts.google.com/signin"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("https://client-api.arkoselabs.com/challenge"))
        assertTrue(XWebViewSupport.isTrustedInteractiveXUrl("about:blank"))
        assertFalse(XWebViewSupport.isTrustedInteractiveXUrl("https://phishing.example.com/login"))
        assertFalse(XWebViewSupport.isTrustedInteractiveXUrl("http://x.com/settings"))
    }

    @Test
    fun inAppUpdate_verifiesTrustedHostsAntiDowngradeAndSha256Sums() {
        assertTrue(InAppUpdateManager.isTrustedUpdateDownloadUrl("https://github.com/Muneeb1195/IlayX/releases/download/v3.0.0/app.apk"))
        assertTrue(InAppUpdateManager.isTrustedUpdateDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertFalse(InAppUpdateManager.isTrustedUpdateDownloadUrl("http://github.com/Muneeb1195/IlayX/releases/download/v3.0.0/app.apk"))
        assertFalse(InAppUpdateManager.isTrustedUpdateDownloadUrl("https://evil.example.com/app.apk"))

        assertTrue(InAppUpdateManager.isAllowedUpdateVersionCode(installedVersionCode = 20249, candidateVersionCode = 20250))
        assertTrue(InAppUpdateManager.isAllowedUpdateVersionCode(installedVersionCode = 20249, candidateVersionCode = 20249))
        assertFalse(InAppUpdateManager.isAllowedUpdateVersionCode(installedVersionCode = 20249, candidateVersionCode = 20248))

        val tmpFile = Files.createTempFile("ilay-audit-sha", ".apk").toFile()
        try {
            tmpFile.writeText("synthetic-apk-payload")
            val expected = InAppUpdateManager.computeFileSha256Hex(tmpFile)
            val sums = """
                0000000000000000000000000000000000000000000000000000000000000000  Ilay-for-X-v3.1.0-x86_64.apk
                $expected  Ilay-for-X-v3.1.0-arm64-v8a.apk
            """.trimIndent()
            assertEquals(expected, InAppUpdateManager.parseExpectedSha256(sums, "Ilay-for-X-v3.1.0-arm64-v8a.apk"))
            assertNull(InAppUpdateManager.parseExpectedSha256(sums, "missing.apk"))
        } finally {
            tmpFile.delete()
        }

        val releaseJson = """
            {
              "tag_name": "v3.1.0",
              "name": "Ilay for X v3.1.0",
              "html_url": "https://github.com/Muneeb1195/IlayX/releases/tag/v3.1.0",
              "assets": [
                {
                  "name": "Ilay-for-X-v3.1.0-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/Muneeb1195/IlayX/releases/download/v3.1.0/Ilay-for-X-v3.1.0-arm64-v8a.apk",
                  "size": 12345678
                },
                {
                  "name": "SHA256SUMS.txt",
                  "browser_download_url": "https://github.com/Muneeb1195/IlayX/releases/download/v3.1.0/SHA256SUMS.txt",
                  "size": 420
                }
              ]
            }
        """.trimIndent()
        val parsed = GitHubReleaseChecker.parseLatestReleaseJson(releaseJson, listOf("arm64-v8a"))
        assertNotNull(parsed)
        assertEquals(
            "https://github.com/Muneeb1195/IlayX/releases/download/v3.1.0/SHA256SUMS.txt",
            parsed?.sha256SumsUrl,
        )
    }

    @Test
    fun responseCache_writesAtomicallyAndPrunesBeyondEntryCap() = runTest {
        val tempRoot = Files.createTempDirectory("ilay-cache-test").toFile()
        try {
            val cache = ResponseCache(tempRoot, maxEntries = 2, maxBytes = 1024 * 1024)
            cache.write("k1", """{"v":"one"}""")
            Thread.sleep(15)
            cache.write("k2", """{"v":"two"}""")
            Thread.sleep(15)
            // Touch k1 so k2 is oldest
            assertEquals("one", cache.read("k1")?.jsonObject?.get("v")?.jsonPrimitive?.content)
            Thread.sleep(15)
            cache.write("k3", """{"v":"three"}""")

            val jsonFiles = File(tempRoot, "luli_cache").listFiles()?.filter { it.name.endsWith(".json") }.orEmpty()
            val tmpFiles = File(tempRoot, "luli_cache").listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
            assertEquals(0, tmpFiles.size)
            assertTrue("Expected at most 2 cached JSON entries, got ${jsonFiles.size}", jsonFiles.size <= 2)
            assertNotNull(cache.read("k3"))

            cache.clear()
            assertNull(cache.read("k3"))
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
