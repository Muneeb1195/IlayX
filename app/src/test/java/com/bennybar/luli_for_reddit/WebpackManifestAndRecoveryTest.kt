package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.net.XClientTransactionMath
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.data.XRepository
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebpackManifestAndRecoveryTest {

    @Test
    fun parseOperationDescriptorsExtractsFullMetadataAndIsolatesAdjacentOps() {
        val js = """
            101:e=>{e.exports={queryId:"SearchHashLive123456",operationName:"SearchTimeline",operationType:"query",metadata:{featureSwitches:["rweb_video_screen_enabled","custom_search_flag"],fieldToggles:["withArticleRichContentState","withArticlePlainText"]}}},
            102:e=>{e.exports={operationName:"CreateBookmark",queryId:"BookmarkMutHash98765",operationType:"mutation",metadata:{featureSwitches:["bookmarks_new_flag"],fieldToggles:[]}}},
            103:e=>{e.exports={queryId:"HighlightsHash555555",operationName:"UserHighlightsTweets",operationType:"query",metadata:{featureSwitches:["highlights_tweets_tab_ui_enabled"],fieldToggles:["withArticlePlainText"]}}}
        """.trimIndent()

        val parsed = XEndpointRegistry.parseOperationDescriptorsFromJs(js)
        assertEquals(3, parsed.size)

        val search = parsed["SearchTimeline"]
        assertNotNull(search)
        assertEquals("SearchHashLive123456", search!!.queryId)
        assertEquals("query", search.operationType)
        assertEquals(listOf("rweb_video_screen_enabled", "custom_search_flag"), search.featureSwitches)
        assertEquals(listOf("withArticleRichContentState", "withArticlePlainText"), search.fieldToggles)

        val bookmark = parsed["CreateBookmark"]
        assertNotNull(bookmark)
        assertEquals("BookmarkMutHash98765", bookmark!!.queryId)
        assertEquals("mutation", bookmark.operationType)
        assertEquals(listOf("bookmarks_new_flag"), bookmark.featureSwitches)
        assertTrue(bookmark.fieldToggles.isEmpty())

        val highlights = parsed["UserHighlightsTweets"]
        assertNotNull(highlights)
        assertEquals("HighlightsHash555555", highlights!!.queryId)
        assertEquals(listOf("highlights_tweets_tab_ui_enabled"), highlights.featureSwitches)
        assertEquals(listOf("withArticlePlainText"), highlights.fieldToggles)
    }

    @Test
    fun selectBundleUrlsSupportsNumericAndStringChunkMaps() {
        val html = """
            <script src="https://abs.twimg.com/responsive-web/client-web/main.abcdef12a.js"></script>
            <script>
              var names = {1001:"bundle.Search", 1002:"bundle.Profile", 1003:"i18n/en"};
              var hashes = {1001:"1111aaaa", 1002:"2222bbbb", 1003:"3333cccc"};
              var direct = {"endpoints.home":"4444dddd", "api":"5555eeee"};
            </script>
        """.trimIndent()

        val urls = XEndpointRegistry.selectBundleUrls(html, targetOperation = "SearchTimeline", maxChunks = 10)
        assertTrue(urls.any { it.contains("main.abcdef12a.js") })
        assertTrue(urls.any { it.contains("api.5555eeeea.js") })
        assertTrue(urls.any { it.contains("endpoints.home.4444dddda.js") })
        assertTrue(urls.any { it.contains("bundle.Search.1111aaaaa.js") })
        assertTrue(urls.any { it.contains("bundle.Profile.2222bbbba.js") })
        assertFalse(urls.any { it.contains("i18n/en") })
    }

    @Test
    fun featureDefaultsAndFieldTogglesMergeCleanly() {
        val html = """{"responsive_web_new_flag":{"value":true},"disabled_experiment":{"value":false}}"""
        val defaults = XEndpointRegistry.parseFeatureSwitchDefaultsFromHtml(html)
        assertEquals(true, defaults["responsive_web_new_flag"])
        assertEquals(false, defaults["disabled_experiment"])

        val featuresJson = XEndpointRegistry.buildFeaturesJson(
            requiredSwitches = listOf("responsive_web_new_flag", "disabled_experiment", "unknown_flag", "fallback_only_flag"),
            liveDefaults = defaults,
            fallbackBaseJson = """{"fallback_only_flag":true,"unrelated_flag":true}""",
        )
        val featObj = JSONObject(featuresJson)
        assertFalse(featObj.has("unrelated_flag"))
        assertTrue(featObj.getBoolean("fallback_only_flag"))
        assertTrue(featObj.getBoolean("responsive_web_new_flag"))
        assertFalse(featObj.getBoolean("disabled_experiment"))
        assertFalse(featObj.getBoolean("unknown_flag"))

        val fallbackOnlyJson = XEndpointRegistry.buildFeaturesJson(
            requiredSwitches = emptyList(),
            liveDefaults = defaults,
            fallbackBaseJson = """{"existing_flag":true}""",
        )
        assertTrue(JSONObject(fallbackOnlyJson).getBoolean("existing_flag"))

        val togglesJson = XEndpointRegistry.buildFieldTogglesJson(
            requiredToggles = listOf("withArticleRichContentState", "withArticlePlainText", "withAuxiliaryUserLabels"),
        )
        assertNotNull(togglesJson)
        val togObj = JSONObject(togglesJson!!)
        assertTrue(togObj.getBoolean("withArticleRichContentState"))
        assertFalse(togObj.getBoolean("withArticlePlainText"))
        assertTrue(togObj.getBoolean("withAuxiliaryUserLabels"))
    }

    @Test
    fun txIdMaterialSerializationRoundTripsAndRejectsInvalidJson() {
        val keyBytes = intArrayOf(1, 2, 127, 128, 255, 42)
        val json = XClientTransactionMath.serializeMaterialJson(
            keyBytes = keyBytes,
            animationKey = "abc123def456",
            fetchedAtMs = 1_750_000_000_000L,
            source = "Direct OkHttp",
        )
        val parsed = XClientTransactionMath.parseMaterialJson(json)
        assertNotNull(parsed)
        assertArrayEquals(keyBytes, parsed!!.keyBytes)
        assertEquals("abc123def456", parsed.animationKey)
        assertEquals(1_750_000_000_000L, parsed.fetchedAtMs)
        assertEquals("Direct OkHttp", parsed.source)

        assertNull(XClientTransactionMath.parseMaterialJson("{}"))
        assertNull(XClientTransactionMath.parseMaterialJson("not-json"))
    }

    @Test
    fun searchAndProfilePageUrlsFormatAllTabsAccurately() {
        assertEquals(
            "https://x.com/search?q=android+compose&src=typed_query",
            XClient.searchPageUrl("android compose", "Top"),
        )
        assertEquals(
            "https://x.com/search?q=android+compose&src=typed_query&f=live",
            XClient.searchPageUrl("android compose", "Latest"),
        )
        assertEquals(
            "https://x.com/search?q=android+compose&src=typed_query&f=user",
            XClient.searchPageUrl("android compose", "People"),
        )
        assertEquals(
            "https://x.com/search?q=android+compose&src=typed_query&f=media",
            XClient.searchPageUrl("android compose", "Media"),
        )

        assertEquals("https://x.com/jack/with_replies", XClient.profileTabUrl("@jack", "UserTweetsAndReplies"))
        assertEquals("https://x.com/jack/highlights", XClient.profileTabUrl("jack", "UserHighlightsTweets"))
        assertEquals("https://x.com/jack/media", XClient.profileTabUrl("@jack", "UserMedia"))
        assertEquals("https://x.com/jack/likes", XClient.profileTabUrl("@jack", "Likes"))
    }

    @Test
    fun shouldEscalateToLiveCaptureCoversAllRecoveryCases() {
        // Failed page 1 -> escalate
        assertTrue(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = true,
                isOperationVerified = true,
                primarySucceeded = false,
                parsedCount = 0,
            ),
        )
        // Unverified empty page 1 -> escalate (stale endpoint returning empty shell)
        assertTrue(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = true,
                isOperationVerified = false,
                primarySucceeded = true,
                parsedCount = 0,
            ),
        )
        // Verified empty page 1 -> do NOT escalate (genuinely empty tab returns immediately)
        assertFalse(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = true,
                isOperationVerified = true,
                primarySucceeded = true,
                parsedCount = 0,
            ),
        )
        // Non-empty page 1 -> do NOT escalate
        assertFalse(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = true,
                isOperationVerified = false,
                primarySucceeded = true,
                parsedCount = 12,
            ),
        )
        // Pagination cursor -> NEVER escalate
        assertFalse(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = false,
                isOperationVerified = false,
                primarySucceeded = false,
                parsedCount = 0,
            ),
        )
    }
}
