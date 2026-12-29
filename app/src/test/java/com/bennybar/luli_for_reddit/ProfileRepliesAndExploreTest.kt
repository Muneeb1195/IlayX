package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.core.net.XErrorClassifier
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.data.XRepository
import com.bennybar.luli_for_reddit.state.RecentProfile
import com.bennybar.luli_for_reddit.state.RecentProfilesStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRepliesAndExploreTest {

    private fun tweetResultJson(id: String, handle: String, text: String): String = """
        {
          "__typename": "Tweet",
          "rest_id": "$id",
          "core": {
            "user_results": {
              "result": {
                "rest_id": "u_$handle",
                "legacy": {
                  "screen_name": "$handle",
                  "name": "$handle"
                }
              }
            }
          },
          "legacy": {
            "id_str": "$id",
            "conversation_id_str": "100",
            "full_text": "$text",
            "created_at": "Mon Jan 01 12:00:00 +0000 2026"
          }
        }
    """.trimIndent()

    @Test
    fun `profile-conversation module links parent above reply and skips empty instructions`() {
        val raw = """
            {
              "data": {
                "user": {
                  "result": {
                    "timeline": {
                      "instructions": []
                    },
                    "timeline_v2": {
                      "timeline": {
                        "instructions": [
                          {
                            "type": "TimelineAddEntries",
                            "entries": [
                              {
                                "entryId": "profile-conversation-100",
                                "content": {
                                  "entryType": "TimelineTimelineModule",
                                  "displayType": "VerticalConversation",
                                  "items": [
                                    {
                                      "entryId": "profile-conversation-100-tweet-100",
                                      "item": {
                                        "itemContent": {
                                          "tweet_results": { "result": ${tweetResultJson("100", "alice", "Original question")} }
                                        }
                                      }
                                    },
                                    {
                                      "entryId": "profile-conversation-100-tweet-101",
                                      "item": {
                                        "itemContent": {
                                          "tweet_results": { "result": ${tweetResultJson("101", "bob", "Here is my reply")} }
                                        }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "entryId": "profile-conversation-200",
                                "content": {
                                  "entryType": "TimelineTimelineModule",
                                  "items": [
                                    {
                                      "entryId": "profile-conversation-200-tombstone",
                                      "item": {
                                        "itemContent": {
                                          "tweet_results": { "result": { "__typename": "TweetTombstone" } }
                                        }
                                      }
                                    },
                                    {
                                      "entryId": "profile-conversation-200-tweet-201",
                                      "item": {
                                        "itemContent": {
                                          "tweet_results": { "result": ${tweetResultJson("201", "bob", "Reply to deleted parent")} }
                                        }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "entryId": "cursor-bottom-1",
                                "content": {
                                  "entryType": "TimelineTimelineCursor",
                                  "cursorType": "Bottom",
                                  "value": "CURSOR_NEXT"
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
            }
        """.trimIndent()

        val page = XGraphqlParser.parseTimelinePage(raw)
        assertEquals(3, page.tweets.size)
        assertEquals("CURSOR_NEXT", page.bottomCursor)

        // Connected parent -> reply pair
        assertEquals("100", page.tweets[0].id)
        assertFalse(page.tweets[0].threadConnectsAbove)
        assertTrue(page.tweets[0].threadConnectsBelow)

        assertEquals("101", page.tweets[1].id)
        assertTrue(page.tweets[1].threadConnectsAbove)
        assertFalse(page.tweets[1].threadConnectsBelow)

        // Reply whose parent was a tombstone should stand alone without a dangling rail
        assertEquals("201", page.tweets[2].id)
        assertFalse(page.tweets[2].threadConnectsAbove)
        assertFalse(page.tweets[2].threadConnectsBelow)
    }

    @Test
    fun `UserMedia profile-grid and TimelineAddToModule parse all tweets cleanly`() {
        val raw = """
            {
              "data": {
                "user": {
                  "result": {
                    "timeline_v2": {
                      "timeline": {
                        "instructions": [
                          {
                            "type": "TimelineAddEntries",
                            "entries": [
                              {
                                "entryId": "profile-grid-0",
                                "content": {
                                  "entryType": "TimelineTimelineModule",
                                  "items": [
                                    {
                                      "entryId": "profile-grid-0-tweet-301",
                                      "item": {
                                        "itemContent": {
                                          "tweet_results": { "result": ${tweetResultJson("301", "carol", "Photo 1")} }
                                        }
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          },
                          {
                            "type": "TimelineAddToModule",
                            "moduleEntryId": "profile-grid-0",
                            "moduleItems": [
                              {
                                "entryId": "profile-grid-0-tweet-302",
                                "item": {
                                  "itemContent": {
                                    "tweet_results": { "result": ${tweetResultJson("302", "carol", "Photo 2")} }
                                  }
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
            }
        """.trimIndent()

        val page = XGraphqlParser.parseTimelinePage(raw)
        assertEquals(listOf("301", "302"), page.tweets.map { it.id })
        assertTrue(page.tweets.none { it.threadConnectsAbove || it.threadConnectsBelow })
    }

    @Test
    fun `XErrorClassifier rejects HTTP 200 GraphQL error with empty timeline container`() {
        val emptyWithError = """
            {
              "data": {
                "user": {
                  "result": {
                    "__typename": "User",
                    "timeline_v2": {}
                  }
                }
              },
              "errors": [
                { "message": "Query: Unspecified", "code": 366 }
              ]
            }
        """.trimIndent()

        val err = XErrorClassifier.classifyResponse(
            operationName = "UserTweetsAndReplies",
            httpCode = 200,
            body = emptyWithError,
            requireUsableData = true,
        )
        assertTrue(err is XApiException.GraphqlError)

        val populatedWithPartialError = """
            {
              "data": {
                "user": {
                  "result": {
                    "timeline_v2": {
                      "timeline": {
                        "instructions": [{"type": "TimelineAddEntries", "entries": []}]
                      }
                    }
                  }
                }
              },
              "errors": [
                { "message": "Some partial non-fatal warning" }
              ]
            }
        """.trimIndent()

        val ok = XErrorClassifier.classifyResponse(
            operationName = "UserTweetsAndReplies",
            httpCode = 200,
            body = populatedWithPartialError,
            requireUsableData = true,
        )
        assertNull(ok)
    }

    @Test
    fun `selectBundleUrls prioritizes endpoints and api chunks ahead of noisy generic chunks`() {
        val noisyChunks = (1..25).joinToString(",") { "\"UserWidget$it\":\"abcdef123$it\"" }
        val html = """
            <script src="https://abs.twimg.com/responsive-web/client-web/main.11223344a.js"></script>
            <script>{$noisyChunks,"api":"aabbccdd1","endpoints.UserProfile":"112233445","bundle.UserProfile":"556677889"}</script>
        """.trimIndent()

        val urls = XEndpointRegistry.selectBundleUrls(html, targetOperation = "UserTweetsAndReplies", maxChunks = 8)
        assertTrue(urls.any { it.contains("main.11223344a.js") })
        assertTrue(urls.any { it.contains("api.aabbccdd1a.js") })
        assertTrue(urls.any { it.contains("endpoints.UserProfile.112233445a.js") })
        assertTrue(urls.indexOfFirst { it.contains("api.") } < urls.indexOfFirst { it.contains("bundle.UserProfile") })
    }

    @Test
    fun `mergeSniffedVariableFlags adopts live boolean flags without clobbering userId or promoted setting`() {
        val base = JSONObject()
            .put("userId", "42")
            .put("count", 20)
            .put("includePromotedContent", false)
            .put("withVoice", true)
        val sniffed = """{"withCommunity":true,"withNewFlag":false,"includePromotedContent":true,"userId":"999"}"""

        val merged = XClient.mergeSniffedVariableFlags(base, sniffed)
        assertEquals("42", merged.getString("userId"))
        assertFalse(merged.getBoolean("includePromotedContent"))
        assertTrue(merged.getBoolean("withCommunity"))
        assertFalse(merged.getBoolean("withNewFlag"))
    }

    @Test
    fun `profile fallback queries target replies and media cleanly`() {
        assertEquals("from:jack filter:replies", XRepository.buildProfileFallbackQuery("@jack", "replies"))
        assertEquals("from:jack filter:media", XRepository.buildProfileFallbackQuery("jack", "media"))
        assertNull(XRepository.buildProfileFallbackQuery("jack", "posts"))
        assertNull(XRepository.buildProfileFallbackQuery("jack", "likes"))
        assertNull(XRepository.buildProfileFallbackQuery("   ", "replies"))
    }

    @Test
    fun `removeHandleFromList removes matching account case-insensitively`() {
        val recents = listOf(
            RecentProfile(handle = "Alice"),
            RecentProfile(handle = "bob"),
            RecentProfile(handle = "Carol"),
        )
        val afterRemove = RecentProfilesStore.removeHandleFromList(recents, "@alice")
        assertEquals(listOf("bob", "Carol"), afterRemove.map { it.handle })
        assertNotNull(afterRemove)
    }
}
