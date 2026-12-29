package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.XClientTransactionMath
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.data.XRepository
import com.bennybar.luli_for_reddit.feature.settings.SettingsCategory
import com.bennybar.luli_for_reddit.feature.settings.SettingsSearchIndex
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XGraphqlAndSettingsPolishTest {

    @Test
    fun `exact-scoped buildFeaturesJson strips unrelated flags and prioritizes live defaults`() {
        val out = XEndpointRegistry.buildFeaturesJson(
            requiredSwitches = listOf("switch_live_true", "switch_live_false", "switch_curated_only", "switch_brand_new"),
            liveDefaults = mapOf(
                "switch_live_true" to true,
                "switch_live_false" to false,
            ),
            fallbackBaseJson = """{"switch_live_false":true,"switch_curated_only":true,"bloated_unused_flag":true}""",
        )
        val obj = JSONObject(out)
        assertEquals(4, obj.length())
        assertTrue(obj.getBoolean("switch_live_true"))
        assertFalse(obj.getBoolean("switch_live_false"))
        assertTrue(obj.getBoolean("switch_curated_only"))
        assertFalse(obj.getBoolean("switch_brand_new"))
        assertFalse(obj.has("bloated_unused_flag"))
    }

    @Test
    fun `selectCandidateOperations ranks verified and dynamically discovered community ops first`() {
        val selected = XEndpointRegistry.selectCandidateOperations(
            candidates = XConstants.COMMUNITIES_EXPLORE_CANDIDATES,
            knownQueryIds = mapOf(
                "CommunitiesExploreTimeline" to "hash_explore",
                "CommunitiesDiscoverNewV2Timeline" to "hash_v2",
                "CommunitiesRankedTimeline" to "hash_ranked",
                "CommunitiesMainPageTimeline" to "hash_main",
            ),
            verifiedOperations = setOf("CommunitiesExploreTimeline", "CommunitiesDiscoverNewV2Timeline"),
            patternFallback = Regex("""Communit(?:y|ies).*(?:Explore|Ranked|Discover|Main|Home|Tab|Timeline)""", RegexOption.IGNORE_CASE),
        )
        assertEquals("CommunitiesExploreTimeline", selected.first())
        assertTrue(selected.contains("CommunitiesDiscoverNewV2Timeline"))
        assertTrue(selected.contains("CommunitiesRankedTimeline"))
        assertTrue(selected.indexOf("CommunitiesDiscoverNewV2Timeline") < selected.indexOf("CommunitiesMainPageTimeline"))
    }

    @Test
    fun `parseIndicesFromOndemandJs extracts indices across classic and alternate Webpack patterns`() {
        val classic = "var x=(e[7], 16), y=(e[12], 16), z=(e[25], 16), w=(e[31], 16);"
        assertEquals(
            XClientTransactionMath.KeyIndices(rowIndex = 7, keyByteIndices = listOf(12, 25, 31)),
            XClientTransactionMath.parseIndicesFromOndemandJs(classic),
        )

        val parseIntPattern = "let a=parseInt(t[5],16),b=parseInt(t[14],16),c=parseInt(t[19],16),d=parseInt(t[28],16);"
        assertEquals(
            XClientTransactionMath.KeyIndices(rowIndex = 5, keyByteIndices = listOf(14, 19, 28)),
            XClientTransactionMath.parseIndicesFromOndemandJs(parseIntPattern),
        )

        val modPattern = "const r=n[3]%16,s=n[9]%16,u=n[17]%16,v=n[22]%16;"
        assertEquals(
            XClientTransactionMath.KeyIndices(rowIndex = 3, keyByteIndices = listOf(9, 17, 22)),
            XClientTransactionMath.parseIndicesFromOndemandJs(modPattern),
        )
    }

    @Test
    fun `shouldEscalateToLiveCapture always escalates empty first page for Profile Replies even when verified`() {
        // Profile Replies: verified hash returning 0 tweets on page 1 MUST escalate
        assertTrue(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = true,
                isOperationVerified = true,
                primarySucceeded = true,
                parsedCount = 0,
                alwaysEscalateOnEmptyFirstPage = true,
            ),
        )
        // Profile Replies on page 2 must NEVER escalate
        assertFalse(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = false,
                isOperationVerified = true,
                primarySucceeded = true,
                parsedCount = 0,
                alwaysEscalateOnEmptyFirstPage = true,
            ),
        )
        // Non-empty Replies page 1 does NOT escalate
        assertFalse(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = true,
                isOperationVerified = true,
                primarySucceeded = true,
                parsedCount = 5,
                alwaysEscalateOnEmptyFirstPage = true,
            ),
        )
    }

    @Test
    fun `parseCommunitiesHub splits joined vs discover communities and extracts discover feed tweets`() {
        val membershipsPayload = """
            {
              "data": {
                "viewer": {
                  "user_results": {
                    "result": {
                      "communities_memberships": {
                        "items": [
                          {
                            "community_results": {
                              "result": {
                                "__typename": "Community",
                                "id_str": "1001",
                                "name": "Kotlin Builders",
                                "description": "Jetpack Compose & Kotlin",
                                "member_count": 12400,
                                "role": "Member",
                                "custom_banner_media": {
                                  "media_info": {
                                    "original_img_url": "https://pbs.twimg.com/banner_kotlin.jpg"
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
            }
        """.trimIndent()

        val explorePayload = """
            {
              "data": {
                "communities_explore_timeline": {
                  "timeline": {
                    "instructions": [
                      {
                        "type": "TimelineAddEntries",
                        "entries": [
                          {
                            "entryId": "community-card-1001",
                            "content": {
                              "itemContent": {
                                "community_results": {
                                  "result": {
                                    "__typename": "Community",
                                    "id_str": "1001",
                                    "name": "Kotlin Builders",
                                    "description": "",
                                    "member_count": 12400
                                  }
                                }
                              }
                            }
                          },
                          {
                            "entryId": "community-card-2002",
                            "content": {
                              "itemContent": {
                                "community_results": {
                                  "result": {
                                    "__typename": "Community",
                                    "id_str": "2002",
                                    "name": "Android Design",
                                    "description": "Material 3 Expressive UI",
                                    "member_count": 8900,
                                    "role": "NonMember"
                                  }
                                }
                              }
                            }
                          },
                          {
                            "entryId": "tweet-99001",
                            "content": {
                              "entryType": "TimelineTimelineItem",
                              "itemContent": {
                                "tweet_results": {
                                  "result": {
                                    "__typename": "Tweet",
                                    "rest_id": "99001",
                                    "core": {
                                      "user_results": {
                                        "result": {
                                          "rest_id": "u_dev",
                                          "legacy": {
                                            "screen_name": "compose_dev",
                                            "name": "Compose Dev"
                                          }
                                        }
                                      }
                                    },
                                    "legacy": {
                                      "id_str": "99001",
                                      "conversation_id_str": "99001",
                                      "full_text": "Check out this smooth 120fps spring transition!",
                                      "created_at": "Mon Jan 01 12:00:00 +0000 2026"
                                    }
                                  }
                                }
                              }
                            }
                          },
                          {
                            "entryId": "cursor-bottom-0",
                            "content": {
                              "entryType": "TimelineTimelineCursor",
                              "cursorType": "Bottom",
                              "value": "EXPLORE_CURSOR_2"
                            }
                          }
                        ]
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val hub = XGraphqlParser.parseCommunitiesHub(
            mapOf(
                "CommunitiesMembershipsSlice" to membershipsPayload,
                "CommunitiesExploreTimeline" to explorePayload,
            ),
        )

        assertEquals(1, hub.joined.size)
        assertEquals("1001", hub.joined.first().id)
        assertTrue(hub.joined.first().isJoined)
        assertEquals("https://pbs.twimg.com/banner_kotlin.jpg", hub.joined.first().bannerUrl)

        assertEquals(1, hub.discovered.size)
        assertEquals("2002", hub.discovered.first().id)
        assertFalse(hub.discovered.first().isJoined)

        assertEquals(1, hub.feedTweets.size)
        assertEquals("99001", hub.feedTweets.first().id)
        assertEquals("EXPLORE_CURSOR_2", hub.bottomCursor)
    }

    @Test
    fun `SettingsSearchIndex finds individual settings by title, keyword, and multi-token queries`() {
        assertTrue(SettingsSearchIndex.search("").isEmpty())
        assertTrue(SettingsSearchIndex.search("   ").isEmpty())

        val amoledHits = SettingsSearchIndex.search("amoled")
        assertTrue(amoledHits.isNotEmpty())
        assertEquals(SettingsCategory.APPEARANCE, amoledHits.first().category)
        assertTrue(amoledHits.first().title.contains("AMOLED", ignoreCase = true))

        val swipeHits = SettingsSearchIndex.search("swipe")
        assertTrue(swipeHits.any { it.category == SettingsCategory.GESTURES })

        val cacheHits = SettingsSearchIndex.search("cache")
        assertTrue(cacheHits.any { it.category == SettingsCategory.DATA_HEALTH })

        val graphqlHits = SettingsSearchIndex.search("graphql")
        assertTrue(graphqlHits.any { it.category == SettingsCategory.DATA_HEALTH })

        val updateHits = SettingsSearchIndex.search("update")
        assertTrue(updateHits.any { it.category == SettingsCategory.PRIVACY_ABOUT })

        val multiToken = SettingsSearchIndex.search("video autoplay")
        assertTrue(multiToken.isNotEmpty())
        assertEquals(SettingsCategory.FEED_MEDIA, multiToken.first().category)

        assertNotNull(SettingsSearchIndex.entries.firstOrNull { it.category == SettingsCategory.MIX_FILTERS })
        assertTrue(SettingsSearchIndex.search("zzzznonexistentsetting").isEmpty())
    }
}
