package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.core.net.XClientTransactionMath
import com.bennybar.luli_for_reddit.core.net.XErrorClassifier
import com.bennybar.luli_for_reddit.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class XProtocolTest {

    @Test
    fun `transaction id math produces valid non-empty base64 token`() {
        val keyBytes = IntArray(48) { (it * 7 + 11) and 0xFF }
        val token = XClientTransactionMath.generateTransactionId(
            method = "GET",
            path = "/i/api/graphql/abc123/HomeTimeline",
            keyBytes = keyBytes,
            animationKey = "f1a2b3c4d5",
            timeNowSeconds = 100_000_000L,
            randomByte = 42,
        )
        assertTrue(token.isNotBlank())
        assertFalse(token.contains("="))
        val padded = token + "=".repeat((4 - token.length % 4) % 4)
        val decoded = Base64.getDecoder().decode(padded)
        // [randomByte] + [48 keyBytes] + [4 time bytes] + [16 digest bytes] + [1 extra byte] = 70 bytes
        assertEquals(70, decoded.size)
        assertEquals(42, decoded[0].toInt() and 0xFF)
    }

    @Test
    fun `error classifier distinguishes 401, 403 CSRF, 326 challenge, 336 missing features, 404, 429`() {
        val authErr = XErrorClassifier.classifyResponse(
            operationName = "HomeTimeline",
            httpCode = 401,
            body = """{"errors":[{"code":32,"message":"Could not authenticate you"}]}""",
        )
        assertTrue(authErr is XApiException.AuthOrChallengeError)
        assertFalse((authErr as XApiException.AuthOrChallengeError).isChallengeLocked)

        val csrfErr = XErrorClassifier.classifyResponse(
            operationName = "CreateTweet",
            httpCode = 403,
            body = """{"errors":[{"code":353,"message":"This request requires a matching csrf cookie and header."}]}""",
        )
        assertTrue(csrfErr is XApiException.CsrfMismatch)

        val challengeErr = XErrorClassifier.classifyResponse(
            operationName = "HomeTimeline",
            httpCode = 403,
            body = """{"errors":[{"code":326,"message":"Account temporarily locked"}]}""",
        )
        assertTrue(challengeErr is XApiException.AuthOrChallengeError)
        assertTrue((challengeErr as XApiException.AuthOrChallengeError).isChallengeLocked)

        val featureBody = """{"errors":[{"code":336,"message":"The following features cannot be null: responsive_web_grok_analyze_button_fetch_trends_enabled, rweb_video_screen_enabled"}]}"""
        val featureErr = XErrorClassifier.classifyResponse(
            operationName = "HomeTimeline",
            httpCode = 400,
            body = featureBody,
        )
        assertTrue(featureErr is XApiException.MissingFeatureFlags)
        assertEquals(
            setOf("responsive_web_grok_analyze_button_fetch_trends_enabled", "rweb_video_screen_enabled"),
            (featureErr as XApiException.MissingFeatureFlags).missingFlags,
        )

        val staleErr = XErrorClassifier.classifyResponse("HomeTimeline", 404, "Not Found")
        assertTrue(staleErr is XApiException.NotFoundOrInvalidTxId)

        val rateErr = XErrorClassifier.classifyResponse("SearchTimeline", 429, "Rate limit exceeded")
        assertTrue(rateErr is XApiException.RateLimited)
    }

    @Test
    fun `cookie merger preserves existing cookies and updates rotated ct0 and att`() {
        val initial = "auth_token=abc123; ct0=old_ct0; twid=u%3D123456789; guest_id=v1%3A999"
        val merged = WebSessionCookies.mergeSetCookies(
            currentHeader = initial,
            setCookies = listOf(
                "ct0=new_rotated_ct0; Max-Age=157680000; Domain=.x.com; Path=/; Secure",
                "att=1-fresh-att; Path=/; HttpOnly",
            ),
        )
        assertEquals("abc123", WebSessionCookies.cookieValue(merged, "auth_token"))
        assertEquals("new_rotated_ct0", WebSessionCookies.cookieValue(merged, "ct0"))
        assertEquals("1-fresh-att", WebSessionCookies.cookieValue(merged, "att"))
        assertEquals("123456789", WebSessionCookies.extractTwidUserId(merged))
    }

    @Test
    fun `deep link parser handles x, twitter, fxtwitter, fixupx, vxtwitter, lists, communities, and profiles`() {
        val t1 = XDeepLinks.routeForUrlString("https://x.com/jack/status/20?s=20")
        assertEquals(Route.Thread(tweetId = "20", authorHandle = "jack"), t1)

        val t2 = XDeepLinks.routeForUrlString("https://fxtwitter.com/elonmusk/status/1888111222333")
        assertEquals(Route.Thread(tweetId = "1888111222333", authorHandle = "elonmusk"), t2)

        val t3 = XDeepLinks.routeForUrlString("https://fixupx.com/i/web/status/1999000111222")
        assertEquals(Route.Thread(tweetId = "1999000111222", authorHandle = ""), t3)

        val t4 = XDeepLinks.routeForUrlString("https://vxtwitter.com/androiddev/status/1234567890")
        assertEquals(Route.Thread(tweetId = "1234567890", authorHandle = "androiddev"), t4)

        val list = XDeepLinks.routeForUrlString("https://x.com/i/lists/17123456789")
        assertEquals(Route.ListFeed(listId = "17123456789", listName = "List"), list)

        val comm = XDeepLinks.routeForUrlString("https://x.com/i/communities/16655443322")
        assertEquals(Route.CommunityFeed(communityId = "16655443322", communityName = "Community"), comm)

        val profile = XDeepLinks.routeForUrlString("https://twitter.com/AndroidDev")
        assertEquals(Route.User(handle = "AndroidDev"), profile)

        val extracted = XDeepLinks.xUrlInText("Check this out https://fixupx.com/kotlin/status/9876543210 right now!")
        assertNotNull(extracted)
        assertEquals("https://fixupx.com/kotlin/status/9876543210", extracted)
    }

    @Test
    fun `webview mobile and desktop user agents strip wv token and preserve real chromium version`() {
        val defaultWebViewUa =
            "Mozilla/5.0 (Linux; Android 14; sdk_gphone64_x86_64 Build/UE1A.230829.036; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/124.0.6367.219 Mobile Safari/537.36"

        val mobileUa = com.bennybar.luli_for_reddit.core.net.XWebViewSupport.sanitizeMobileUserAgent(defaultWebViewUa)
        assertFalse(mobileUa.contains("; wv"))
        assertFalse(mobileUa.contains("Version/4.0"))
        assertTrue(mobileUa.contains("Chrome/124.0.6367.219"))
        assertTrue(mobileUa.contains("Mobile Safari/537.36"))

        val desktopUa = com.bennybar.luli_for_reddit.core.net.XWebViewSupport.buildDesktopUserAgent(defaultWebViewUa)
        assertTrue(desktopUa.contains("Windows NT 10.0; Win64; x64"))
        assertTrue(desktopUa.contains("Chrome/124.0.6367.219"))
        assertFalse(desktopUa.contains("Mobile"))
    }

    @Test
    fun `emulator property detector distinguishes virtualized emulators from physical phones`() {
        val isCuttlefish = com.bennybar.luli_for_reddit.core.net.XWebViewSupport.isEmulatorDeviceProperties(
            fingerprint = "google/aosp_cf_x86_64_phone/vsoc_x86_64:14/UP1A/123:userdebug/dev-keys",
            hardware = "cutf_cvm",
            product = "aosp_cf_x86_64_phone",
            model = "Cuttlefish x86_64 phone",
            device = "vsoc_x86_64",
            manufacturer = "Google",
            brand = "google",
        )
        assertTrue(isCuttlefish)

        val isPhysicalPixel = com.bennybar.luli_for_reddit.core.net.XWebViewSupport.isEmulatorDeviceProperties(
            fingerprint = "google/tokay/tokay:15/AP3A.241005.015/123456:user/release-keys",
            hardware = "tokay",
            product = "tokay",
            model = "Pixel 9",
            device = "tokay",
            manufacturer = "Google",
            brand = "google",
        )
        assertFalse(isPhysicalPixel)
    }

    @Test
    fun `hydration probe parser distinguishes splash stall from mounted login form`() {
        val splashRaw =
            "\"{\\\"readyState\\\":\\\"complete\\\",\\\"inputs\\\":0,\\\"interactive\\\":0,\\\"textLen\\\":0,\\\"hasSplash\\\":true,\\\"scripts\\\":14,\\\"title\\\":\\\"X\\\"}\""
        val splash = com.bennybar.luli_for_reddit.core.net.XWebViewSupport.parseHydrationProbeResult(splashRaw)
        assertNotNull(splash)
        assertFalse(splash!!.isHydrated)
        assertTrue(splash.hasSplashLogo)
        assertEquals(14, splash.scriptCount)

        val mountedRaw =
            "\"{\\\"readyState\\\":\\\"complete\\\",\\\"inputs\\\":1,\\\"interactive\\\":4,\\\"textLen\\\":112,\\\"hasSplash\\\":false,\\\"scripts\\\":18,\\\"title\\\":\\\"Log in to X / X\\\"}\""
        val mounted = com.bennybar.luli_for_reddit.core.net.XWebViewSupport.parseHydrationProbeResult(mountedRaw)
        assertNotNull(mounted)
        assertTrue(mounted!!.isHydrated)
        assertEquals(1, mounted.inputCount)
    }

    @Test
    fun `link preview resolver blocks loopback, private, metadata, and non-web urls`() {
        val resolver = com.bennybar.luli_for_reddit.core.net.LinkPreviewResolver
        assertTrue(resolver.isSafePublicUrl("https://example.com/news/story"))
        assertTrue(resolver.isSafePublicUrl("https://github.com/Muneeb1195/IlayX"))

        assertFalse(resolver.isSafePublicUrl("http://127.0.0.1/admin"))
        assertFalse(resolver.isSafePublicUrl("http://localhost:8080/"))
        assertFalse(resolver.isSafePublicUrl("http://169.254.169.254/latest/meta-data/"))
        assertFalse(resolver.isSafePublicUrl("http://10.0.0.5/internal"))
        assertFalse(resolver.isSafePublicUrl("http://192.168.1.1/router"))
        assertFalse(resolver.isSafePublicUrl("http://100.64.0.1/cgnat"))
        assertFalse(resolver.isSafePublicUrl("http://[::1]/"))
        assertFalse(resolver.isSafePublicUrl("file:///etc/passwd"))
        assertFalse(resolver.isSafePublicUrl("javascript:alert(1)"))
        assertFalse(resolver.isSafePublicUrl("https://user:pass@example.com/"))
    }

    @Test
    fun `ai base url validator enforces https for remote hosts and allows local ollama`() {
        assertEquals(
            "https://api.openai.com",
            com.bennybar.luli_for_reddit.feature.post.validateAiBaseUrl("https://api.openai.com"),
        )
        assertEquals(
            "http://localhost:11434",
            com.bennybar.luli_for_reddit.feature.post.validateAiBaseUrl("http://localhost:11434"),
        )
        assertEquals(
            "http://10.0.2.2:11434",
            com.bennybar.luli_for_reddit.feature.post.validateAiBaseUrl("http://10.0.2.2:11434"),
        )

        var rejectedCleartextRemote = false
        try {
            com.bennybar.luli_for_reddit.feature.post.validateAiBaseUrl("http://api.openai.com")
        } catch (_: IllegalArgumentException) {
            rejectedCleartextRemote = true
        }
        assertTrue(rejectedCleartextRemote)
    }

    @Test
    fun `github release checker compares versions accurately and restricts release links to Muneeb1195 IlayX`() {
        val checker = com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
        assertTrue(checker.isNewerVersion("3.0.0", "v3.1.0"))
        assertTrue(checker.isNewerVersion("3.0.0", "v3.0.1"))
        assertFalse(checker.isNewerVersion("3.0.0", "v3.0.0"))
        assertFalse(checker.isNewerVersion("3.0.0", "v2.9.9"))

        val json = """
            {
              "tag_name": "v3.1.0",
              "name": "Ilay for X v3.1.0",
              "html_url": "https://github.com/Muneeb1195/IlayX/releases/tag/v3.1.0",
              "assets": [
                {
                  "name": "Ilay-for-X-v3.1.0.apk",
                  "browser_download_url": "https://github.com/Muneeb1195/IlayX/releases/download/v3.1.0/Ilay-for-X-v3.1.0.apk"
                }
              ]
            }
        """.trimIndent()
        val parsed = checker.parseLatestReleaseJson(json)
        assertNotNull(parsed)
        assertEquals("v3.1.0", parsed!!.tagName)
        assertEquals("https://github.com/Muneeb1195/IlayX/releases/tag/v3.1.0", parsed.htmlUrl)
        assertEquals(
            "https://github.com/Muneeb1195/IlayX/releases/download/v3.1.0/Ilay-for-X-v3.1.0.apk",
            parsed.apkDownloadUrl,
        )

        // Spoofed external URL in release payload must fall back to official releases page
        val spoofed = checker.parseLatestReleaseJson(
            """{"tag_name":"v9.0.0","html_url":"https://evil.example/phish","assets":[]}""",
        )
        assertNotNull(spoofed)
        assertEquals(checker.RELEASES_URL, spoofed!!.htmlUrl)
    }

    @Test
    fun `github release checker matches device ABI split apk and falls back to universal`() {
        val checker = com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
        val splitJson = """
            {
              "tag_name": "v3.2.0",
              "name": "Ilay for X v3.2.0",
              "html_url": "https://github.com/Muneeb1195/IlayX/releases/tag/v3.2.0",
              "assets": [
                {
                  "name": "Ilay-for-X-v3.2.0-armeabi-v7a.apk",
                  "browser_download_url": "https://github.com/Muneeb1195/IlayX/releases/download/v3.2.0/Ilay-for-X-v3.2.0-armeabi-v7a.apk"
                },
                {
                  "name": "Ilay-for-X-v3.2.0-arm64-v8a.apk",
                  "browser_download_url": "https://github.com/Muneeb1195/IlayX/releases/download/v3.2.0/Ilay-for-X-v3.2.0-arm64-v8a.apk"
                },
                {
                  "name": "Ilay-for-X-v3.2.0-universal.apk",
                  "browser_download_url": "https://github.com/Muneeb1195/IlayX/releases/download/v3.2.0/Ilay-for-X-v3.2.0-universal.apk"
                }
              ]
            }
        """.trimIndent()

        val arm64 = checker.parseLatestReleaseJson(splitJson, listOf("arm64-v8a", "armeabi-v7a"))
        assertEquals(
            "https://github.com/Muneeb1195/IlayX/releases/download/v3.2.0/Ilay-for-X-v3.2.0-arm64-v8a.apk",
            arm64?.apkDownloadUrl,
        )

        val fallbackUniversal = checker.parseLatestReleaseJson(splitJson, listOf("riscv64"))
        assertEquals(
            "https://github.com/Muneeb1195/IlayX/releases/download/v3.2.0/Ilay-for-X-v3.2.0-universal.apk",
            fallbackUniversal?.apkDownloadUrl,
        )
    }

    @Test
    fun `fieldTogglesFor covers Bookmarks, Lists, and Communities timelines`() {
        val bookmarkToggles = com.bennybar.luli_for_reddit.core.XConstants.fieldTogglesFor("Bookmarks")
        val listToggles = com.bennybar.luli_for_reddit.core.XConstants.fieldTogglesFor("ListLatestTweetsTimeline")
        val commToggles = com.bennybar.luli_for_reddit.core.XConstants.fieldTogglesFor("CommunityTweetsTimeline")
        val exploreToggles = com.bennybar.luli_for_reddit.core.XConstants.fieldTogglesFor("CommunitiesExploreTimeline")
        assertNotNull(bookmarkToggles)
        assertNotNull(listToggles)
        assertNotNull(commToggles)
        assertNotNull(exploreToggles)
        assertTrue(bookmarkToggles!!.contains("withArticlePlainText"))
    }

    @Test
    fun `profileTabUrl maps each profile operation to its X web sub-route`() {
        val fn = com.bennybar.luli_for_reddit.core.net.XClient.Companion::profileTabUrl
        assertEquals("https://x.com/jack", fn("@jack", "UserTweets"))
        assertEquals("https://x.com/jack/with_replies", fn("jack", "UserTweetsAndReplies"))
        assertEquals("https://x.com/jack/media", fn("jack", "UserMedia"))
        assertEquals("https://x.com/jack/highlights", fn("jack", "UserHighlightsTweets"))
        assertEquals("https://x.com/jack/likes", fn("jack", "Likes"))
    }

    @Test
    fun `release checker compares 1_0_1 against v1_0_2 accurately`() {
        val checker = com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
        assertTrue(checker.isNewerVersion("1.0.1", "v1.0.2"))
        assertFalse(checker.isNewerVersion("1.0.1", "v1.0.1"))
        assertFalse(checker.isNewerVersion("1.0.2", "v1.0.1"))
    }

    @Test
    fun `buildTweetAnnotatedString normalizes www links to https`() {
        val annotated = com.bennybar.luli_for_reddit.feature.feed.buildTweetAnnotatedString(
            text = "Visit www.example.com/docs and @ilayforx #Bloom",
            linkColor = androidx.compose.ui.graphics.Color.Blue,
        )
        val urlAnnotation = annotated.getStringAnnotations("url", 0, annotated.length).firstOrNull()
        assertNotNull(urlAnnotation)
        assertEquals("https://www.example.com/docs", urlAnnotation!!.item)
        assertEquals("ilayforx", annotated.getStringAnnotations("mention", 0, annotated.length).firstOrNull()?.item?.removePrefix("@"))
        assertEquals("#Bloom", annotated.getStringAnnotations("hashtag", 0, annotated.length).firstOrNull()?.item)
    }

    @Test
    fun `AdaptiveImageQualitySelector respects usage slots and dataSaver`() {
        val sel = com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
        val base = "https://pbs.twimg.com/media/abc123.jpg"
        assertTrue(sel.selectImageUrl(base, com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.Usage.THUMBNAIL, dataSaver = true).endsWith("name=thumb"))
        assertTrue(sel.selectImageUrl(base, com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.Usage.THUMBNAIL, dataSaver = false).endsWith("name=small"))
        assertTrue(sel.selectImageUrl(base, com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.Usage.FEED_CARD, dataSaver = true).endsWith("name=small"))
        assertTrue(sel.selectImageUrl(base, com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.Usage.FEED_CARD, dataSaver = false).endsWith("name=medium"))
        assertTrue(sel.selectImageUrl(base, com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.Usage.FULLSCREEN, dataSaver = true).endsWith("name=large"))
        assertTrue(sel.selectImageUrl(base, com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.Usage.FULLSCREEN, dataSaver = false).endsWith("name=orig"))

        val av = "https://pbs.twimg.com/profile_images/1/pic_normal.jpg"
        assertTrue(sel.avatarUrl(av, highRes = false, dataSaver = true).contains("_bigger."))
        assertTrue(sel.avatarUrl(av, highRes = false, dataSaver = false).contains("_200x200."))
        assertTrue(sel.avatarUrl(av, highRes = true, dataSaver = false).contains("_400x400."))
    }

    @Test
    fun `PostDisplay restores all 7 layouts and migrates legacy ordinals`() {
        val pd = com.bennybar.luli_for_reddit.settings.PostDisplay.entries
        assertEquals(7, pd.size)
        assertEquals(com.bennybar.luli_for_reddit.settings.PostDisplay.CALM, com.bennybar.luli_for_reddit.settings.PostDisplay.fromStored(null, 0))
        assertEquals(com.bennybar.luli_for_reddit.settings.PostDisplay.CARD, com.bennybar.luli_for_reddit.settings.PostDisplay.fromStored(null, 1))
        assertEquals(com.bennybar.luli_for_reddit.settings.PostDisplay.COMPACT, com.bennybar.luli_for_reddit.settings.PostDisplay.fromStored(null, 2))
        pd.forEach { layout ->
            assertEquals(layout, com.bennybar.luli_for_reddit.settings.PostDisplay.fromStored(layout.name, 0))
        }
        assertTrue(com.bennybar.luli_for_reddit.settings.PostDisplay.CALM.isCalm)
        assertTrue(com.bennybar.luli_for_reddit.settings.PostDisplay.CALM_CARDS.isCalm)
        assertFalse(com.bennybar.luli_for_reddit.settings.PostDisplay.COMPACT_CARDS.isCalm)
    }

    @Test
    fun `parseTimelinePage handles TimelineReplaceEntry and module items`() {
        val sample = """
            {
              "data": {
                "user": {
                  "result": {
                    "timeline": {
                      "instructions": [
                        {
                          "type": "TimelineReplaceEntry",
                          "entry": {
                            "entryId": "tweet-9001",
                            "content": {
                              "entryType": "TimelineTimelineItem",
                              "itemContent": {
                                "tweet_results": {
                                  "result": {
                                    "rest_id": "9001",
                                    "core": {
                                      "user_results": {
                                        "result": {
                                          "rest_id": "42",
                                          "legacy": {
                                            "screen_name": "tester",
                                            "name": "Tester"
                                          }
                                        }
                                      }
                                    },
                                    "legacy": {
                                      "full_text": "Replace entry reply test",
                                      "created_at": "Mon Dec 28 10:00:00 +0000 2026"
                                    }
                                  }
                                }
                              }
                            }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val page = com.bennybar.luli_for_reddit.data.XGraphqlParser.parseTimelinePage(sample)
        assertEquals(1, page.tweets.size)
        assertEquals("9001", page.tweets.first().id)
        assertEquals("Replace entry reply test", page.tweets.first().text)
    }
}
