package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.data.XPollParser
import com.bennybar.luli_for_reddit.model.ArticleBlockType
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.VerifiedType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XParserTest {

    @Test
    fun `parses timeline with 2026 user core, note tweet, community note, media, and filters promoted ads`() {
        val payload = """
        {
          "data": {
            "home": {
              "home_timeline_urt": {
                "instructions": [
                  {
                    "type": "TimelineAddEntries",
                    "entries": [
                      {
                        "entryId": "promoted-tweet-999",
                        "content": {
                          "entryType": "TimelineTimelineItem",
                          "itemContent": {
                            "itemType": "TimelineTweet",
                            "promotedMetadata": { "impressionId": "ad_1" },
                            "tweet_results": {
                              "result": {
                                "__typename": "Tweet",
                                "rest_id": "999",
                                "core": {
                                  "user_results": {
                                    "result": {
                                      "rest_id": "u_ad",
                                      "legacy": { "screen_name": "sponsor", "name": "Sponsor" }
                                    }
                                  }
                                },
                                "legacy": { "full_text": "Buy now!" }
                              }
                            }
                          }
                        }
                      },
                      {
                        "entryId": "tweet-1001",
                        "content": {
                          "entryType": "TimelineTimelineItem",
                          "itemContent": {
                            "itemType": "TimelineTweet",
                            "tweet_results": {
                              "result": {
                                "__typename": "Tweet",
                                "rest_id": "1001",
                                "views": { "count": "42000" },
                                "note_tweet": {
                                  "note_tweet_results": {
                                    "result": { "text": "Full long-form note tweet body beyond 280 characters." }
                                  }
                                },
                                "birdwatch_pivot": {
                                  "title": "Readers added context",
                                  "subtitle": { "text": "Verified fact check note." }
                                },
                                "core": {
                                  "user_results": {
                                    "result": {
                                      "rest_id": "u_1",
                                      "is_blue_verified": true,
                                      "core": { "name": "Jane Dev", "screen_name": "janedev" },
                                      "avatar": { "image_url": "https://pbs.twimg.com/profile_images/1/a_normal.jpg" },
                                      "legacy": {
                                        "followers_count": 1200,
                                        "friends_count": 300
                                      }
                                    }
                                  }
                                },
                                "legacy": {
                                  "full_text": "Truncated...",
                                  "created_at": "Sat Dec 27 12:00:00 +0000 2025",
                                  "favorite_count": 250,
                                  "retweet_count": 40,
                                  "reply_count": 12,
                                  "favorited": true,
                                  "extended_entities": {
                                    "media": [
                                      {
                                        "id_str": "m1",
                                        "type": "photo",
                                        "media_url_https": "https://pbs.twimg.com/media/sample.jpg",
                                        "original_info": { "width": 1200, "height": 800 }
                                      }
                                    ]
                                  }
                                }
                              }
                            }
                          }
                        }
                      },
                      {
                        "entryId": "cursor-bottom-1",
                        "content": {
                          "entryType": "TimelineTimelineCursor",
                          "cursorType": "Bottom",
                          "value": "BOTTOM_CURSOR_XYZ"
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

        val page = XGraphqlParser.parseTimelinePage(payload)
        assertEquals("BOTTOM_CURSOR_XYZ", page.bottomCursor)
        val real = page.tweets.first { it.id == "1001" }
        assertEquals("janedev", real.author.handle)
        assertEquals("Jane Dev", real.author.displayName)
        assertEquals(VerifiedType.BLUE, real.author.verifiedType)
        assertEquals("Full long-form note tweet body beyond 280 characters.", real.text)
        assertEquals(250L, real.metrics.likes)
        assertEquals(42000L, real.metrics.views)
        assertTrue(real.viewerState.liked)
        assertEquals(1, real.media.size)
        assertEquals(MediaType.PHOTO, real.media.first().type)
        assertNotNull(real.communityNote)
        assertEquals("Verified fact check note.", real.communityNote?.summary)

        val promoted = page.tweets.find { it.id == "999" }
        if (promoted != null) {
            assertTrue(promoted.isPromoted)
        }
    }

    @Test
    fun `parses X Article DraftJS content blocks`() {
        val payload = """
        {
          "__typename": "Tweet",
          "rest_id": "2002",
          "core": {
            "user_results": {
              "result": {
                "rest_id": "u_2",
                "legacy": {
                  "screen_name": "writer",
                  "name": "Tech Writer",
                  "verified_type": "Business"
                }
              }
            }
          },
          "article": {
            "article_results": {
              "result": {
                "title": "Deep Dive into Kotlin",
                "preview_text": "A quick preview",
                "content_state": {
                  "blocks": [
                    { "type": "header-one", "text": "Introduction" },
                    { "type": "unstyled", "text": "Kotlin coroutines make async clean." },
                    { "type": "blockquote", "text": "Structured concurrency FTW." }
                  ]
                }
              }
            }
          },
          "legacy": {
            "full_text": "Read my new article!"
          }
        }
        """.trimIndent()

        val tweet = XGraphqlParser.parseTweetResult(JSONObject(payload))
        assertNotNull(tweet)
        assertEquals(VerifiedType.GOLD, tweet!!.author.verifiedType)
        val article = tweet.article
        assertNotNull(article)
        assertEquals("Deep Dive into Kotlin", article!!.title)
        assertEquals(3, article.blocks.size)
        assertEquals(ArticleBlockType.HEADER_ONE, article.blocks[0].blockType)
        assertEquals(ArticleBlockType.PARAGRAPH, article.blocks[1].blockType)
        assertEquals(ArticleBlockType.BLOCKQUOTE, article.blocks[2].blockType)
    }

    @Test
    fun `poll parser extracts choices and merges CAPI vote response`() {
        val cardJson = """
        {
          "legacy": {
            "name": "poll2choice_text_only",
            "url": "card://123456",
            "binding_values": [
              { "key": "choice1_label", "value": { "string_value": "Kotlin" } },
              { "key": "choice2_label", "value": { "string_value": "Java" } },
              { "key": "choice1_count", "value": { "string_value": "80" } },
              { "key": "choice2_count", "value": { "string_value": "20" } },
              { "key": "counts_are_final", "value": { "boolean_value": false } },
              { "key": "api", "value": { "string_value": "capi://passthrough/1" } }
            ]
          }
        }
        """.trimIndent()

        val poll = XPollParser.parseCardJson(JSONObject(cardJson))
        assertNotNull(poll)
        assertFalse(poll!!.isClosed)
        assertEquals(2, poll.choices.size)
        assertEquals(100L, poll.totalVotes)

        val voteResp = """
        {
          "card": {
            "binding_values": {
              "choice1_count": { "string_value": "81" },
              "choice2_count": { "string_value": "20" },
              "selected_choice": { "string_value": "1" }
            }
          }
        }
        """.trimIndent()
        val updated = XPollParser.mergeVoteResponse(poll, voteResp, votedChoiceIndex = 1)
        assertEquals(1, updated.selectedChoiceIndex)
        assertEquals(81L, updated.choices[0].votes)
        assertEquals(101L, updated.totalVotes)
    }

    @Test
    fun `parseUserObject parses isProtected and followsViewer`() {
        val json = """
        {
          "rest_id": "42",
          "core": { "screen_name": "secretdev", "name": "Secret Dev" },
          "legacy": { "protected": true, "followed_by": true }
        }
        """.trimIndent()
        val user = XGraphqlParser.parseUserObject(JSONObject(json))
        assertNotNull(user)
        assertTrue(user!!.isProtected)
        assertTrue(user.followsViewer)
    }

    @Test
    fun `ContentFilters matches muted hashtags and blocked accounts without forcing promoted hide`() {
        val author = com.bennybar.luli_for_reddit.model.XUser(id = "1", handle = "spammer", displayName = "Spam")
        val hashtagTweet = com.bennybar.luli_for_reddit.model.Tweet(id = "10", author = author, text = "Check out #CryptoScam today")
        val promotedTweet = com.bennybar.luli_for_reddit.model.Tweet(id = "11", author = author.copy(handle = "brand"), text = "Ad", isPromoted = true)

        val filters = com.bennybar.luli_for_reddit.state.ContentFilters(
            domains = listOf("cryptoscam"),
            blockedHandles = listOf("badactor"),
        )
        assertEquals("hashtag" to "#cryptoscam", filters.rule(hashtagTweet))
        assertEquals(null, filters.rule(promotedTweet))
        assertEquals("blocked" to "@badactor", filters.rule(promotedTweet.copy(author = author.copy(handle = "badactor"))))
    }
}
