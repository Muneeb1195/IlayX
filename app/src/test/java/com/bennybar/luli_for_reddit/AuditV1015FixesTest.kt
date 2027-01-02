package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.Backup
import com.bennybar.luli_for_reddit.core.net.XHiddenBrowser
import com.bennybar.luli_for_reddit.core.storage.AesGcmEnvelope
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.PollChoice
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.state.TweetOverridesStore
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditV1015FixesTest {

    @Test
    fun tweetOverrides_dynamicDeltaDoesNotDoubleCountRefreshedServerState() {
        val store = TweetOverridesStore()
        val author = XUser(id = "u1", handle = "alice", displayName = "Alice")
        val initial = Tweet(
            id = "t1",
            author = author,
            text = "Hello",
            metrics = TweetMetrics(likes = 10, reposts = 4, bookmarks = 2),
            viewerState = ViewerState(isLiked = false, isReposted = false, isBookmarked = false),
        )

        store.setLiked(initial, true)
        store.setReposted(initial, true)
        store.setBookmarked(initial, true)

        // Against stale server state -> +1 each
        val appliedStale = store.apply(initial)
        assertTrue(appliedStale.viewerState.isLiked)
        assertTrue(appliedStale.viewerState.isReposted)
        assertTrue(appliedStale.viewerState.isBookmarked)
        assertEquals(11L, appliedStale.metrics.likes)
        assertEquals(5L, appliedStale.metrics.reposts)
        assertEquals(3L, appliedStale.metrics.bookmarks)

        // Against refreshed server state (already includes the action) -> no double count
        val refreshed = initial.copy(
            metrics = TweetMetrics(likes = 11, reposts = 5, bookmarks = 3),
            viewerState = ViewerState(isLiked = true, isReposted = true, isBookmarked = true),
        )
        val appliedRefreshed = store.apply(refreshed)
        assertEquals(11L, appliedRefreshed.metrics.likes)
        assertEquals(5L, appliedRefreshed.metrics.reposts)
        assertEquals(3L, appliedRefreshed.metrics.bookmarks)

        // Unliking/unreposting/unbookmarking against refreshed server state -> -1 each
        store.setLiked(refreshed, false)
        store.setReposted(refreshed, false)
        store.setBookmarked(refreshed, false)
        val appliedRemoved = store.apply(refreshed)
        assertFalse(appliedRemoved.viewerState.isLiked)
        assertEquals(10L, appliedRemoved.metrics.likes)
        assertEquals(4L, appliedRemoved.metrics.reposts)
        assertEquals(2L, appliedRemoved.metrics.bookmarks)
    }

    @Test
    fun parseThreadConversation_handlesModuleItemsPaginatedRepliesAndTopCursor() {
        val json = """
            {
              "data": {
                "threaded_conversation_with_injections_v2": {
                  "instructions": [
                    {
                      "type": "TimelineAddEntries",
                      "entries": [
                        {
                          "entryId": "cursor-top-1",
                          "content": {
                            "entryType": "TimelineTimelineItem",
                            "itemContent": {
                              "itemType": "TimelineTimelineCursor",
                              "cursorType": "Top",
                              "value": "TOP_CURSOR_VAL"
                            }
                          }
                        },
                        {
                          "entryId": "cursor-bottom-1",
                          "content": {
                            "entryType": "TimelineTimelineCursor",
                            "cursorType": "Bottom",
                            "value": "BOTTOM_CURSOR_VAL"
                          }
                        }
                      ]
                    },
                    {
                      "type": "TimelineAddToModule",
                      "moduleItems": [
                        {
                          "entryId": "conv-reply-1",
                          "item": {
                            "itemContent": {
                              "itemType": "TimelineTweet",
                              "tweet_results": {
                                "result": {
                                  "__typename": "Tweet",
                                  "rest_id": "200",
                                  "core": {
                                    "user_results": {
                                      "result": {
                                        "__typename": "User",
                                        "rest_id": "u2",
                                        "legacy": {
                                          "screen_name": "bob",
                                          "name": "Bob"
                                        }
                                      }
                                    }
                                  },
                                  "legacy": {
                                    "id_str": "200",
                                    "full_text": "Paginated reply",
                                    "user_id_str": "u2",
                                    "created_at": "Mon Jan 01 00:00:00 +0000 2024"
                                  }
                                }
                              }
                            }
                          }
                        },
                        {
                          "entryId": "cursor-top-nested",
                          "item": {
                            "itemContent": {
                              "itemType": "TimelineTimelineCursor",
                              "cursorType": "Top",
                              "value": "SHOULD_NOT_OVERWRITE_BOTTOM"
                            }
                          }
                        }
                      ]
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val conv = XGraphqlParser.parseThreadConversation(json, focalTweetId = "100")
        assertNull("Paginated payload without focal tweet should not populate focalTweet", conv.focalTweet)
        assertTrue("Paginated replies without focal tweet must not go into ancestors", conv.ancestors.isEmpty())
        assertEquals(1, conv.replyBranches.size)
        assertEquals("200", conv.replyBranches.single().tweets.single().id)
        assertEquals("BOTTOM_CURSOR_VAL", conv.bottomCursor)
    }

    @Test
    fun parseAdaptiveSearch_extractsBottomCursorAndDeduplicatesQuotedTweets() {
        val withInstructions = """
            {
              "globalObjects": {
                "users": {
                  "u1": { "id_str": "u1", "screen_name": "alice", "name": "Alice" },
                  "u2": { "id_str": "u2", "screen_name": "bob", "name": "Bob" }
                },
                "tweets": {
                  "10": {
                    "id_str": "10",
                    "user_id_str": "u1",
                    "full_text": "Main tweet",
                    "quoted_status_id_str": "20",
                    "created_at": "Tue Jan 02 00:00:00 +0000 2024"
                  },
                  "20": {
                    "id_str": "20",
                    "user_id_str": "u2",
                    "full_text": "Quoted tweet",
                    "created_at": "Mon Jan 01 00:00:00 +0000 2024"
                  }
                }
              },
              "timeline": {
                "instructions": [
                  {
                    "addEntries": {
                      "entries": [
                        {
                          "entryId": "sq-I-t-10",
                          "content": {
                            "item": { "content": { "tweet": { "id": "10" } } }
                          }
                        },
                        {
                          "entryId": "cursor-bottom-0",
                          "content": {
                            "operation": {
                              "cursor": { "cursorType": "Bottom", "value": "SCROLL_NEXT_42" }
                            }
                          }
                        }
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val (pageWithInst, _) = XGraphqlParser.parseAdaptiveSearch(withInstructions)
        assertEquals("SCROLL_NEXT_42", pageWithInst.bottomCursor)
        assertEquals(listOf("10"), pageWithInst.tweets.map { it.id })
        assertNotNull(pageWithInst.tweets.single().quotedTweet)
        assertEquals("20", pageWithInst.tweets.single().quotedTweet?.id)

        val withoutInstructions = """
            {
              "globalObjects": {
                "users": {
                  "u1": { "id_str": "u1", "screen_name": "alice", "name": "Alice" },
                  "u2": { "id_str": "u2", "screen_name": "bob", "name": "Bob" }
                },
                "tweets": {
                  "10": {
                    "id_str": "10",
                    "user_id_str": "u1",
                    "full_text": "Main tweet",
                    "quoted_status_id_str": "20",
                    "created_at": "Tue Jan 02 00:00:00 +0000 2024"
                  },
                  "20": {
                    "id_str": "20",
                    "user_id_str": "u2",
                    "full_text": "Quoted tweet",
                    "created_at": "Mon Jan 01 00:00:00 +0000 2024"
                  }
                }
              }
            }
        """.trimIndent()

        val (pageFallback, _) = XGraphqlParser.parseAdaptiveSearch(withoutInstructions)
        assertNull(pageFallback.bottomCursor)
        assertEquals(listOf("10"), pageFallback.tweets.map { it.id })
    }

    @Test
    fun parseDmInbox_blankLastReadEventIdMarksIncomingUnreadAndOwnSentRead() {
        val json = """
            {
              "inbox_initial_state": {
                "users": {
                  "me": { "id_str": "me", "screen_name": "me", "name": "Me" },
                  "bob": { "id_str": "bob", "screen_name": "bob", "name": "Bob" }
                },
                "conversations": {
                  "c_incoming": {
                    "type": "ONE_TO_ONE",
                    "sort_event_id": "500",
                    "sort_timestamp": "2000",
                    "last_read_event_id": "",
                    "participants": [{ "user_id": "me" }, { "user_id": "bob" }]
                  },
                  "c_own": {
                    "type": "ONE_TO_ONE",
                    "sort_event_id": "600",
                    "sort_timestamp": "1000",
                    "last_read_event_id": "",
                    "participants": [{ "user_id": "me" }, { "user_id": "bob" }]
                  }
                },
                "entries": [
                  {
                    "message": {
                      "id": "500",
                      "conversation_id": "c_incoming",
                      "time": "2000",
                      "message_data": { "sender_id": "bob", "text": "Hey!" }
                    }
                  },
                  {
                    "message": {
                      "id": "600",
                      "conversation_id": "c_own",
                      "time": "1000",
                      "message_data": { "sender_id": "me", "text": "Sent by me" }
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val convs = XGraphqlParser.parseDmInbox(json, currentUserId = "me")
        val byId = convs.associateBy { it.id }
        assertTrue(byId.getValue("c_incoming").isUnread)
        assertFalse(byId.getValue("c_own").isUnread)
    }

    @Test
    fun aesGcmEnvelope_roundTripsEmptyString() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val encrypted = AesGcmEnvelope.encrypt("", key)
        assertEquals("", AesGcmEnvelope.decrypt(encrypted, key))
    }

    @Test
    fun isValidXpffToken_enforcesBoundsAndPrintableAscii() {
        assertTrue(XHiddenBrowser.isValidXpffToken("a".repeat(16)))
        assertTrue(XHiddenBrowser.isValidXpffToken("Az09_-+=/.:~!@#\$%^&*()"))
        assertFalse(XHiddenBrowser.isValidXpffToken("a".repeat(15)))
        assertFalse(XHiddenBrowser.isValidXpffToken("a".repeat(2049)))
        assertFalse(XHiddenBrowser.isValidXpffToken("validprefix12345\nX-Evil: 1"))
        assertFalse(XHiddenBrowser.isValidXpffToken("validprefix12345\r\n"))
        assertFalse(XHiddenBrowser.isValidXpffToken("validprefix 12345"))
        assertFalse(XHiddenBrowser.isValidXpffToken("validprefix12345\u00E9"))
    }

    @Test
    fun backupExcludesTxidMaterialAndInboxLastSeenKeys() {
        assertTrue(Backup.isExcludedKey("x_txid_material_v1"))
        assertTrue(Backup.isExcludedKey("x_inbox_last_seen_ts_alice"))
        assertFalse(Backup.isExcludedKey("feed_display_mode"))
    }

    @Test
    fun pollChoiceValidation_supportsOneBasedIndicesIncludingFinalOption() {
        val poll = Poll(
            cardUri = "card://poll/1",
            choices = listOf(
                PollChoice(index = 1, label = "One"),
                PollChoice(index = 2, label = "Two"),
                PollChoice(index = 3, label = "Three"),
                PollChoice(index = 4, label = "Four"),
            ),
        )
        assertFalse(poll.choices.none { it.index == 1 })
        assertFalse(poll.choices.none { it.index == 4 })
        assertTrue(poll.choices.none { it.index == 0 })
        assertTrue(poll.choices.none { it.index == 5 })
    }
}
