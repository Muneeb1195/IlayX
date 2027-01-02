package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.XClientTransactionIdProvider
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.feature.feed.shouldHideReadTweet
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolishFollowAndBookmarkFoldersTest {

    @Test
    fun shouldHideReadTweet_neverHidesTweetsMarkedReadInCurrentScrollSession() {
        val readIds = setOf("old_read", "scrolled_now")
        val sessionMarked = setOf("scrolled_now")

        assertTrue(shouldHideReadTweet("old_read", hideReadPosts = true, readIds = readIds, sessionScrollMarkedIds = sessionMarked))
        assertFalse(shouldHideReadTweet("scrolled_now", hideReadPosts = true, readIds = readIds, sessionScrollMarkedIds = sessionMarked))
        assertFalse(shouldHideReadTweet("unread", hideReadPosts = true, readIds = readIds, sessionScrollMarkedIds = sessionMarked))
        assertFalse(shouldHideReadTweet("old_read", hideReadPosts = false, readIds = readIds, sessionScrollMarkedIds = sessionMarked))
    }

    @Test
    fun parseUsersTimelinePage_extractsDirectUsersModuleUsersAndBottomCursor() {
        val json = """
            {
              "data": {
                "user": {
                  "result": {
                    "timeline": {
                      "timeline": {
                        "instructions": [
                          {
                            "type": "TimelineAddEntries",
                            "entries": [
                              {
                                "entryId": "user-1",
                                "content": {
                                  "entryType": "TimelineTimelineItem",
                                  "itemContent": {
                                    "itemType": "TimelineUser",
                                    "user_results": {
                                      "result": {
                                        "__typename": "User",
                                        "rest_id": "1",
                                        "core": { "screen_name": "alice", "name": "Alice" }
                                      }
                                    }
                                  }
                                }
                              },
                              {
                                "entryId": "users-mod",
                                "content": {
                                  "entryType": "TimelineTimelineModule",
                                  "items": [
                                    {
                                      "entryId": "user-2",
                                      "item": {
                                        "itemContent": {
                                          "itemType": "TimelineUser",
                                          "user_results": {
                                            "result": {
                                              "__typename": "UserWithVisibilityResults",
                                              "user": {
                                                "rest_id": "2",
                                                "core": { "screen_name": "bob", "name": "Bob" }
                                              }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "entryId": "cursor-bottom-0",
                                "content": {
                                  "entryType": "TimelineTimelineCursor",
                                  "cursorType": "Bottom",
                                  "value": "NEXT_FOLLOW_CURSOR"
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

        val (users, cursor) = XGraphqlParser.parseUsersTimelinePage(json)
        assertEquals(listOf("alice", "bob"), users.map { it.handle })
        assertEquals("NEXT_FOLLOW_CURSOR", cursor)
    }

    @Test
    fun parseBookmarkFolders_andCreatedFolder_extractFieldsAndCursor() {
        val sliceJson = """
            {
              "data": {
                "viewer": {
                  "user_results": {
                    "result": {
                      "__typename": "User",
                      "bookmark_collections_slice": {
                        "items": [
                          {
                            "id": "101",
                            "name": "Android",
                            "media": {
                              "media_info": {
                                "original_img_url": "https://pbs.twimg.com/media/folder1.jpg"
                              }
                            }
                          },
                          {
                            "id": "102",
                            "name": "Reading List"
                          }
                        ],
                        "slice_info": {
                          "next_cursor": "BM_CURSOR_2"
                        }
                      }
                    }
                  }
                }
              }
            }
        """.trimIndent()

        val (folders, nextCursor) = XGraphqlParser.parseBookmarkFolders(sliceJson)
        assertEquals(2, folders.size)
        assertEquals("101", folders[0].id)
        assertEquals("Android", folders[0].name)
        assertEquals("https://pbs.twimg.com/media/folder1.jpg", folders[0].thumbnailUrl)
        assertEquals("102", folders[1].id)
        assertEquals("", folders[1].thumbnailUrl)
        assertEquals("BM_CURSOR_2", nextCursor)

        val createJson = """
            {
              "data": {
                "bookmark_collection_create": {
                  "id": "205",
                  "name": "Kotlin"
                }
              }
            }
        """.trimIndent()
        val created = XGraphqlParser.parseCreatedBookmarkFolder(createJson)
        assertNotNull(created)
        assertEquals("205", created!!.id)
        assertEquals("Kotlin", created.name)
        assertNull(XGraphqlParser.parseCreatedBookmarkFolder("{}"))
    }

    @Test
    fun bookmarkFolderOps_haveExactLiveFeatureScopingAndToggles() {
        val zeroFeatureOps = listOf(
            "BookmarkFoldersSlice",
            "createBookmarkFolder",
            "bookmarkTweetToFolder",
            "RemoveTweetFromBookmarkFolder",
            "DeleteBookmarkFolder",
            "EditBookmarkFolder",
        )
        for (op in zeroFeatureOps) {
            assertTrue("Missing $op in DEFAULT_QUERY_IDS", op in XConstants.DEFAULT_QUERY_IDS)
            assertEquals("Expected 0 features for $op", 0, JSONObject(XConstants.defaultFeaturesFor(op)).length())
            assertTrue("$op must be in KNOWN_NO_FEATURES_OPS", op in XEndpointRegistry.KNOWN_NO_FEATURES_OPS)
        }
        assertTrue("BookmarkFolderTimeline" in XConstants.DEFAULT_QUERY_IDS)
        assertEquals(43, JSONObject(XConstants.defaultFeaturesFor("BookmarkFolderTimeline")).length())
        assertEquals("""{"withArticlePlainText":false}""", XConstants.fieldTogglesFor("BookmarkFolderTimeline"))
    }

    @Test
    fun xWebForwardProofing_detectsShellAndParsesBacktickAndRelayDescriptors() {
        assertTrue(
            XClientTransactionIdProvider.isXWebHtml(
                """<script>window.__INITIAL_DATA__={}</script><script src="https://abs.twimg.com/x-web/x-web/entry.js"></script>""",
            ),
        )
        assertFalse(
            XClientTransactionIdProvider.isXWebHtml(
                """<script src="https://abs.twimg.com/responsive-web/client-web/main.abc123a.js"></script>""",
            ),
        )

        val backtickAndRelayJs = """
            const op1 = {queryId:`gAjp1FPX2H4BOg7InW6LUA`,operationName:`HomeTimeline`,operationType:`query`,metadata:{featureSwitches:[`rweb_cashtags_enabled`],fieldToggles:[`withArticlePlainText`]}};
            const op2 = {params:{id:`XDnXQiTvqHPuGYj-cyt0dQ`,name:`CreateTweet`,operationKind:`mutation`}};
            const op3 = {params:{name:`DeleteBookmark`,id:`Wlmlj2-xzyS1GN3a6cj-mQ`,operationKind:`mutation`}};
        """.trimIndent()
        val parsed = XEndpointRegistry.parseOperationDescriptorsFromJs(backtickAndRelayJs)
        assertEquals("gAjp1FPX2H4BOg7InW6LUA", parsed["HomeTimeline"]?.queryId)
        assertEquals("query", parsed["HomeTimeline"]?.operationType)
        assertEquals(listOf("rweb_cashtags_enabled"), parsed["HomeTimeline"]?.featureSwitches)
        assertEquals(listOf("withArticlePlainText"), parsed["HomeTimeline"]?.fieldToggles)

        assertEquals("XDnXQiTvqHPuGYj-cyt0dQ", parsed["CreateTweet"]?.queryId)
        assertEquals("mutation", parsed["CreateTweet"]?.operationType)
        assertEquals("Wlmlj2-xzyS1GN3a6cj-mQ", parsed["DeleteBookmark"]?.queryId)
        assertEquals("mutation", parsed["DeleteBookmark"]?.operationType)
    }
}
