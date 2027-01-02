package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.XClientTransactionIdProvider
import com.bennybar.luli_for_reddit.core.net.XClientTransactionMath
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.core.net.XXpffGenerator
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XGraphqlProtocolOverhaulTest {

    @Test
    fun extractOndemandUrlFromHtml_supportsDirectTwoTableNumericAndLegacyStringMaps() {
        val directHtml = """<script src="https://abs.twimg.com/responsive-web/client-web/ondemand.s.2e32dcf866f59349a.js"></script>"""
        assertEquals(
            "https://abs.twimg.com/responsive-web/client-web/ondemand.s.2e32dcf866f59349a.js",
            XClientTransactionIdProvider.extractOndemandUrlFromHtml(directHtml),
        )

        val twoTableHtml = """
            <script>
            var names = {1234:"ondemand.s", 5678:"bundle.HomeTimeline"};
            var hashes = {1234:"2e32dcf866f59349", 5678:"b0bc4c5e758fba49"};
            </script>
        """.trimIndent()
        assertEquals(
            "https://abs.twimg.com/responsive-web/client-web/ondemand.s.2e32dcf866f59349a.js",
            XClientTransactionIdProvider.extractOndemandUrlFromHtml(twoTableHtml),
        )

        val legacyHtml = """<script>var m={"ondemand.s":"abcdef1234567890"};</script>"""
        assertEquals(
            "https://abs.twimg.com/responsive-web/client-web/ondemand.s.abcdef1234567890a.js",
            XClientTransactionIdProvider.extractOndemandUrlFromHtml(legacyHtml),
        )

        assertEquals("", XClientTransactionIdProvider.extractOndemandUrlFromHtml("<html>no bundle</html>"))
    }

    @Test
    fun transactionMath_floatToHexRoundJsAndCubicBoundariesMatchJs() {
        // 0.1 in hex repeats beyond 6 digits: 0.1999999999...
        val hex = XClientTransactionMath.floatToHex(0.1)
        assertTrue("Expected full precision hex (>8 chars), got $hex", hex.startsWith("0.1999999") && hex.length > 10)
        assertEquals("0", XClientTransactionMath.floatToHex(0.0))
        assertEquals("1", XClientTransactionMath.floatToHex(1.0))

        // JS Math.round half-up semantics
        assertEquals(1.0, XClientTransactionMath.roundJs(0.5), 1e-9)
        assertEquals(3.0, XClientTransactionMath.roundJs(2.5), 1e-9)
        assertEquals(2.0, XClientTransactionMath.roundJs(2.49), 1e-9)

        // Boundary slopes for cubic bezier extrapolation
        val below = XClientTransactionMath.evaluateCubicBezier(x1 = 0.5, y1 = 1.0, x2 = 0.8, y2 = 1.0, x = -0.25)
        assertEquals(-0.5, below, 1e-9)
        val above = XClientTransactionMath.evaluateCubicBezier(x1 = 0.2, y1 = 0.0, x2 = 0.5, y2 = 0.5, x = 1.2)
        assertEquals(1.2, above, 1e-9)
    }

    @Test
    fun xpffGenerator_roundTripsEncodesGuestIdAndCachesWithinTtl() {
        XXpffGenerator.clearCache()
        val guestEncoded = "v1%3A174849298500261196"
        val samplePlain = """{"navigator_properties":{"hasBeenActive":"true","userAgent":"UA","webdriver":"false"},"created_at":12345}"""
        val enc = XXpffGenerator.encryptPayload(samplePlain, guestEncoded)
        assertTrue(enc.matches(Regex("^[0-9a-f]+$")))
        assertEquals(samplePlain, XXpffGenerator.decryptPayload(enc, guestEncoded))
        assertNull(XXpffGenerator.decryptPayload(enc, "v1%3A999999999999999999"))

        // Unencoded guest_id cookie gets percent-encoded consistently and cached for 4 minutes
        val cookies = "auth_token=abc; ct0=def; guest_id=v1:174849298500261196"
        val ua = "Mozilla/5.0 Chrome/135.0.0.0"
        val t0 = 1_750_000_000_000L
        val first = XXpffGenerator.generateForCookies(cookies, ua, nowMs = t0)
        assertNotNull(first)
        val decoded = XXpffGenerator.decryptPayload(first!!, guestEncoded)
        assertNotNull(decoded)
        val obj = JSONObject(decoded!!)
        assertEquals(t0, obj.getLong("created_at"))
        assertEquals(ua, obj.getJSONObject("navigator_properties").getString("userAgent"))
        assertEquals("true", obj.getJSONObject("navigator_properties").getString("hasBeenActive"))
        assertEquals("false", obj.getJSONObject("navigator_properties").getString("webdriver"))

        // Within 4-min TTL -> returns cached token
        val cached = XXpffGenerator.generateForCookies(cookies, ua, nowMs = t0 + 120_000L)
        assertEquals(first, cached)

        // Past 4-min TTL -> generates fresh token
        val refreshed = XXpffGenerator.generateForCookies(cookies, ua, nowMs = t0 + 250_000L)
        assertNotNull(refreshed)
        assertEquals(t0 + 250_000L, JSONObject(XXpffGenerator.decryptPayload(refreshed!!, guestEncoded)!!).getLong("created_at"))

        // Missing guest_id -> returns null cleanly
        assertNull(XXpffGenerator.generateForCookies("auth_token=abc; ct0=def", ua, nowMs = t0))
    }

    @Test
    fun endpointRegistry_parsesStringBooleansLongSharedChunksAndDynamicImports() {
        val htmlWithFlags = """
            "featureSwitch":{"defaultConfig":{
                "rweb_cashtags_enabled":{"value":"true"},
                "rweb_video_screen_enabled":{"value":"false"},
                "articles_preview_enabled":{"value":true},
                "post_ctas_fetch_enabled":{"value":false}
            }}
        """.trimIndent()
        val parsed = XEndpointRegistry.parseFeatureSwitchDefaultsFromHtml(htmlWithFlags)
        assertEquals(true, parsed["rweb_cashtags_enabled"])
        assertEquals(false, parsed["rweb_video_screen_enabled"])
        assertEquals(true, parsed["articles_preview_enabled"])
        assertEquals(false, parsed["post_ctas_fetch_enabled"])

        val longSharedName =
            "shared~JetfuelWrapper~bundle.AudioSpaceDetail~bundle.AudioSpaceDiscovery~bundle.AudioSpacebarScreen~bundle.Bi"
        assertTrue(longSharedName.length > 80)
        val htmlWithChunks = """
            <script src="https://abs.twimg.com/responsive-web/client-web/main.51d5cafa4adbfa0aa.js"></script>
            <script>
            var names = {
                100:"$longSharedName",
                200:"bundle.Communities"
            };
            var hashes = {
                100:"0123456789abcdef",
                200:"b54ab99bc0caf238",
                30518:"abcdef0123456789"
            };
            </script>
        """.trimIndent()

        val idToUrl = XEndpointRegistry.extractChunkIdToUrlMap(htmlWithChunks)
        assertEquals(
            "https://abs.twimg.com/responsive-web/client-web/$longSharedName.0123456789abcdefa.js",
            idToUrl["100"],
        )
        assertEquals(
            "https://abs.twimg.com/responsive-web/client-web/30518.abcdef0123456789a.js",
            idToUrl["30518"],
        )

        val selected = XEndpointRegistry.selectBundleUrls(htmlWithChunks, targetOperation = "CreateList", maxChunks = 10)
        assertTrue(selected.any { it.contains(longSharedName) })
        assertTrue(selected.any { it.contains("main.51d5cafa4adbfa0aa.js") })

        val dynamicIds = XEndpointRegistry.extractDynamicChunkIds("Promise.all([n.e(30518),n.e(100),n.e(7)])")
        assertEquals(setOf("30518", "100", "7"), dynamicIds)
    }

    @Test
    fun xConstants_liveQueryIdsAndScopedFeatureCountsMatch2027Schema() {
        assertEquals(47, XConstants.DEFAULT_QUERY_IDS.size)
        assertTrue("CommunitiesMembershipsSlice" in XConstants.DEFAULT_QUERY_IDS)
        assertTrue("CommunitiesMembershipsTimeline" in XConstants.DEFAULT_QUERY_IDS)
        assertTrue("CommunitiesExploreTimeline" in XConstants.DEFAULT_QUERY_IDS)
        assertTrue("CommunitiesRankedTimeline" in XConstants.DEFAULT_QUERY_IDS)
        assertTrue("CommunitiesFetchOneQuery" in XConstants.DEFAULT_QUERY_IDS)

        fun count(op: String) = JSONObject(XConstants.defaultFeaturesFor(op)).length()

        assertEquals(0, count("FavoriteTweet"))
        assertEquals(0, count("CommunityQuery"))
        assertEquals(0, count("CommunitiesFetchOneQuery"))

        assertEquals(5, count("CreateList"))
        assertEquals(5, count("ListAddMember"))
        assertEquals(5, count("ListRemoveMember"))
        assertEquals(5, count("JoinCommunity"))
        assertEquals(5, count("LeaveCommunity"))
        assertEquals(5, count("CommunitiesMembershipsSlice"))

        assertEquals(7, count("Viewer"))
        assertEquals(10, count("UserByRestId"))
        assertEquals(12, count("UserByScreenName"))
        assertEquals(39, count("CreateTweet"))
        assertEquals(40, count("TweetResultByRestId"))
        assertEquals(43, count("HomeTimeline"))
        assertEquals(43, count("SearchTimeline"))

        // Known no-feature mutations no longer misclassify List/Community mutations requiring 5 switches
        assertFalse("ListAddMember" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)
        assertFalse("ListRemoveMember" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)
        assertFalse("JoinCommunity" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)
        assertFalse("LeaveCommunity" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)
        assertTrue("CommunityQuery" in XEndpointRegistry.KNOWN_NO_FEATURES_OPS)
        assertTrue("CommunitiesFetchOneQuery" in XEndpointRegistry.KNOWN_NO_FEATURES_OPS)
    }

    @Test
    fun parseUsersTimeline_parsesModuleItemsAndUnwrapsUserWithVisibilityResults() {
        val json = """
            {
              "data": {
                "search_by_raw_query": {
                  "search_timeline": {
                    "timeline": {
                      "instructions": [
                        {
                          "type": "TimelineAddEntries",
                          "entries": [
                            {
                              "entryId": "people-module-0",
                              "content": {
                                "entryType": "TimelineTimelineModule",
                                "items": [
                                  {
                                    "entryId": "user-1",
                                    "item": {
                                      "itemContent": {
                                        "itemType": "TimelineUser",
                                        "user_results": {
                                          "result": {
                                            "__typename": "UserWithVisibilityResults",
                                            "user": {
                                              "rest_id": "42",
                                              "is_blue_verified": true,
                                              "core": {
                                                "screen_name": "kotlin_dev",
                                                "name": "Kotlin Dev",
                                                "created_at": "Mon Jan 01 00:00:00 +0000 2024"
                                              },
                                              "location": { "location": "Earth" },
                                              "privacy": { "protected": true },
                                              "legacy": {
                                                "followers_count": 123,
                                                "friends_count": 45,
                                                "statuses_count": 67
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
                          ]
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val users = XGraphqlParser.parseUsersTimeline(json)
        assertEquals(1, users.size)
        val u = users.single()
        assertEquals("42", u.id)
        assertEquals("kotlin_dev", u.handle)
        assertEquals("Kotlin Dev", u.displayName)
        assertEquals("Earth", u.location)
        assertEquals(123L, u.followersCount)
        assertEquals(45L, u.followingCount)
        assertEquals(67L, u.tweetsCount)
        assertTrue(u.isVerified)
        assertTrue(u.isProtected)
    }
}
