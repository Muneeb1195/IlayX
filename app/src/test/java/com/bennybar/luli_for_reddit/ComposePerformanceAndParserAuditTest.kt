package com.bennybar.luli_for_reddit

import androidx.compose.ui.graphics.Color
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.feature.feed.buildTweetAnnotatedString
import com.bennybar.luli_for_reddit.feature.feed.computePrefetchUrls
import com.bennybar.luli_for_reddit.feature.feed.shouldTriggerLoadMore
import com.bennybar.luli_for_reddit.feature.feed.tweetContentType
import com.bennybar.luli_for_reddit.feature.media.selectInlineVideoWinner
import com.bennybar.luli_for_reddit.model.ArticleLinkRange
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Poll
import com.bennybar.luli_for_reddit.model.PollChoice
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.state.TweetOverride
import com.bennybar.luli_for_reddit.state.TweetOverridesStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit Phase 3 verification suite covering Compose performance helpers, fling-aware inline video
 * winner selection, scoped overrides, rich-text entity parsing boundaries, and GraphQL/Social
 * parser edge cases.
 */
class ComposePerformanceAndParserAuditTest {

    private fun sampleUser(handle: String = "alice") = XUser(
        id = "u_$handle",
        handle = handle,
        displayName = handle.replaceFirstChar { it.uppercase() },
        avatarUrl = "https://pbs.twimg.com/profile_images/1/pic_normal.jpg",
    )

    private fun sampleTweet(
        id: String = "100",
        media: List<MediaAttachment> = emptyList(),
        poll: Poll? = null,
        quoted: QuotedTweet? = null,
        linkPreview: LinkPreview? = null,
        article: XArticle? = null,
        likes: Long = 5L,
    ) = Tweet(
        id = id,
        author = sampleUser(),
        text = "Sample post $id",
        media = media,
        poll = poll,
        quotedTweet = quoted,
        linkPreview = linkPreview,
        article = article,
        metrics = TweetMetrics(likes = likes),
    )

    // =========================================================================
    // 1. Inline Video Winner Selection, Hysteresis & Fling Deferral
    // =========================================================================

    @Test
    fun inlineVideoWinner_respectsThresholdAndHysteresis() {
        // Below or equal to 0.6 threshold -> none eligible
        assertNull(
            selectInlineVideoWinner(
                candidates = mapOf("a" to 0.55f, "b" to 0.60f),
                currentActive = null,
                isFlinging = false,
            ),
        )

        // Most visible above threshold wins
        assertEquals(
            "b",
            selectInlineVideoWinner(
                candidates = mapOf("a" to 0.70f, "b" to 0.90f),
                currentActive = null,
                isFlinging = false,
            ),
        )

        // Hysteresis keeps current active within 0.05f of challenger
        assertEquals(
            "a",
            selectInlineVideoWinner(
                candidates = mapOf("a" to 0.86f, "b" to 0.90f),
                currentActive = "a",
                isFlinging = false,
            ),
        )

        // Switches once challenger leads by more than 0.05f
        assertEquals(
            "b",
            selectInlineVideoWinner(
                candidates = mapOf("a" to 0.80f, "b" to 0.90f),
                currentActive = "a",
                isFlinging = false,
            ),
        )
    }

    @Test
    fun inlineVideoWinner_defersNewSwitchesWhileFlingingButStopsOffScreenActive() {
        // Flinging with no active video: defer starting a new decoder until scroll settles
        assertNull(
            selectInlineVideoWinner(
                candidates = mapOf("a" to 1.0f),
                currentActive = null,
                isFlinging = true,
            ),
        )

        // Flinging while current active is still partially visible: keep current without switching
        assertEquals(
            "a",
            selectInlineVideoWinner(
                candidates = mapOf("a" to 0.30f, "b" to 0.95f),
                currentActive = "a",
                isFlinging = true,
            ),
        )

        // Flinging after current active scrolled completely off-screen: stop immediately
        assertNull(
            selectInlineVideoWinner(
                candidates = mapOf("a" to 0.0f, "b" to 0.95f),
                currentActive = "a",
                isFlinging = true,
            ),
        )

        // Once fling settles, challenger immediately becomes active
        assertEquals(
            "b",
            selectInlineVideoWinner(
                candidates = mapOf("a" to 0.0f, "b" to 0.95f),
                currentActive = null,
                isFlinging = false,
            ),
        )
    }

    // =========================================================================
    // 2. Pagination Predicate, Content-Type Classification, Prefetch & Scoped Overrides
    // =========================================================================

    @Test
    fun shouldTriggerLoadMore_handlesThresholdsErrorsAndEmptyLists() {
        assertFalse(shouldTriggerLoadMore(lastVisibleTweetIndex = 0, totalTweets = 0, canLoadMore = true, hasLoadMoreError = false))
        assertFalse(shouldTriggerLoadMore(lastVisibleTweetIndex = 10, totalTweets = 20, canLoadMore = true, hasLoadMoreError = false))
        assertTrue(shouldTriggerLoadMore(lastVisibleTweetIndex = 16, totalTweets = 20, canLoadMore = true, hasLoadMoreError = false))
        assertFalse(shouldTriggerLoadMore(lastVisibleTweetIndex = 19, totalTweets = 20, canLoadMore = false, hasLoadMoreError = false))
        assertFalse(shouldTriggerLoadMore(lastVisibleTweetIndex = 19, totalTweets = 20, canLoadMore = true, hasLoadMoreError = true))
        // Small list (smaller than prefetchThreshold) still triggers at index 0
        assertTrue(shouldTriggerLoadMore(lastVisibleTweetIndex = 0, totalTweets = 2, canLoadMore = true, hasLoadMoreError = false))
    }

    @Test
    fun tweetContentType_classifiesAllMajorCardLayouts() {
        val photo = MediaAttachment(id = "m1", type = MediaType.PHOTO, url = "https://pbs.twimg.com/media/1.jpg")
        val video = MediaAttachment(id = "m2", type = MediaType.VIDEO, url = "https://video.twimg.com/1.mp4")

        assertEquals("tweet_article", tweetContentType(sampleTweet(article = XArticle(id = "a1", title = "Title"))))
        assertEquals("tweet_video", tweetContentType(sampleTweet(media = listOf(video))))
        assertEquals("tweet_gallery", tweetContentType(sampleTweet(media = listOf(photo, photo.copy(id = "m3")))))
        assertEquals("tweet_photo", tweetContentType(sampleTweet(media = listOf(photo))))
        assertEquals(
            "tweet_poll",
            tweetContentType(sampleTweet(poll = Poll(cardUri = "card://1", choices = listOf(PollChoice(1, "Yes", 1))))),
        )
        assertEquals("tweet_quote", tweetContentType(sampleTweet(quoted = QuotedTweet.unavailable("99"))))
        assertEquals("tweet_link", tweetContentType(sampleTweet(linkPreview = LinkPreview(url = "https://example.com"))))
        assertEquals("tweet_text", tweetContentType(sampleTweet()))
    }

    @Test
    fun computePrefetchUrls_respectsDataSaverAndLookaheadBounds() {
        val photo = MediaAttachment(id = "p1", type = MediaType.PHOTO, url = "https://pbs.twimg.com/media/photo1.jpg")
        val tweets = listOf(
            sampleTweet(id = "1"),
            sampleTweet(id = "2", media = listOf(photo)),
        )
        val normalUrls = computePrefetchUrls(tweets, lastVisibleIndex = 0, lookahead = 2, dataSaver = false)
        assertTrue(normalUrls.any { it.contains("profile_images") })
        assertTrue(normalUrls.any { it.contains("media/photo1") && it.contains("format=jpg") })

        val saverUrls = computePrefetchUrls(tweets, lastVisibleIndex = 0, lookahead = 2, dataSaver = true)
        assertTrue(saverUrls.any { it.contains("profile_images") })
        assertFalse(saverUrls.any { it.contains("media/photo1") })
    }

    @Test
    fun tweetOverrides_applySingleClampsCountsAndPreservesUnchangedTweets() {
        val store = TweetOverridesStore()
        val base = sampleTweet(id = "42", likes = 1L)
        assertSame(base, store.applySingle(base, null))

        val liked = store.applySingle(base, TweetOverride(isLiked = true))
        assertTrue(liked.viewerState.isLiked)
        assertEquals(2L, liked.metrics.likes)

        val alreadyUnliked = store.applySingle(base, TweetOverride(isLiked = false))
        assertFalse(alreadyUnliked.viewerState.isLiked)
        assertEquals(1L, alreadyUnliked.metrics.likes)

        val zeroLiked = base.copy(
            metrics = base.metrics.copy(likes = 0L),
            viewerState = ViewerState(isLiked = true),
        )
        val clamped = store.applySingle(zeroLiked, TweetOverride(isLiked = false))
        assertFalse(clamped.viewerState.isLiked)
        assertEquals(0L, clamped.metrics.likes)
    }

    // =========================================================================
    // 3. Rich Text Entity Parsing & LRU Cache Edge Cases
    // =========================================================================

    @Test
    fun richText_doesNotMatchEmailsOrCurrencyOrEmbeddedHashes() {
        val text = "Email alice.smith@example.com or pay \$100 or code foo#bar, USD\$NVDA — ping (@alice), #Kotlin2025, #日本語, and (\$AAPL)."
        val annotated = buildTweetAnnotatedString(text = text, linkColor = Color(0xFF1D9BF0))

        val mentions = annotated.getStringAnnotations("mention", 0, annotated.length).map { it.item }
        val hashtags = annotated.getStringAnnotations("hashtag", 0, annotated.length).map { it.item }
        val cashtags = annotated.getStringAnnotations("cashtag", 0, annotated.length).map { it.item }

        assertEquals(listOf("@alice"), mentions)
        assertEquals(listOf("#Kotlin2025", "#日本語"), hashtags)
        assertEquals(listOf("\$AAPL"), cashtags)
    }

    @Test
    fun richText_trimsUrlTrailingPunctuationAndHandlesOverlappingExplicitLinks() {
        val text = "Read (https://example.com/guide?utm_source=x). Also visit www.kotlinlang.org!"
        val annotated = buildTweetAnnotatedString(text = text, linkColor = Color(0xFF1D9BF0))
        val urls = annotated.getStringAnnotations("url", 0, annotated.length).map { it.item }
        assertEquals(2, urls.size)
        assertEquals("https://example.com/guide", urls[0])
        assertEquals("https://www.kotlinlang.org", urls[1])
        assertTrue(annotated.text.contains(")."))
        assertTrue(annotated.text.endsWith("!"))

        // Overlapping & out-of-bounds explicit links must not crash or duplicate text
        val articleText = "Kotlin Compose rocks"
        val explicit = listOf(
            ArticleLinkRange(start = 0, end = 6, url = "https://kotlinlang.org"),
            ArticleLinkRange(start = 3, end = 6, url = "https://duplicate.example"),
            ArticleLinkRange(start = 7, end = 999, url = "https://developer.android.com/compose"),
            ArticleLinkRange(start = -5, end = 2, url = "https://invalid.example"),
        )
        val built = buildTweetAnnotatedString(articleText, Color(0xFF1D9BF0), explicitLinks = explicit)
        assertEquals("Kotlin Compose rocks", built.text)
        val explicitUrls = built.getStringAnnotations("url", 0, built.length).map { it.item }
        assertEquals(listOf("https://kotlinlang.org", "https://developer.android.com/compose"), explicitUrls)

        // Repeated identical calls return cached instance
        val cached = buildTweetAnnotatedString(articleText, Color(0xFF1D9BF0), explicitLinks = explicit)
        assertSame(built, cached)
    }

    // =========================================================================
    // 4. GraphQL & Social Parser Edge Cases
    // =========================================================================

    @Test
    fun graphqlParser_noteTweetStripsExtendedMediaTcoUrlAndDecodesEntitiesWithoutDoubleDecoding() {
        val tweetJson = JSONObject(
            """
            {
              "__typename": "TweetWithVisibilityResults",
              "tweet": {
                "rest_id": "9001",
                "core": {
                  "user_results": {
                    "result": {
                      "rest_id": "u1",
                      "core": { "screen_name": "dev", "name": "Dev" }
                    }
                  }
                },
                "note_tweet": {
                  "note_tweet_results": {
                    "result": {
                      "text": "Long note &amp;lt;tag&gt; &quot;hi&quot; &#39;ok&#39;   extra\n\n\n\nnext https://t.co/mediaXYZ",
                      "entity_set": { "urls": [] }
                    }
                  }
                },
                "legacy": {
                  "id_str": "9001",
                  "full_text": "Truncated https://t.co/mediaXYZ",
                  "created_at": "Wed Oct 10 20:19:24 +0000 2024",
                  "extended_entities": {
                    "media": [
                      {
                        "id_str": "m1",
                        "type": "photo",
                        "url": "https://t.co/mediaXYZ",
                        "media_url_https": "https://pbs.twimg.com/media/abc.jpg"
                      }
                    ]
                  }
                },
                "source": "<a href=\"https://mobile.twitter.com\" rel=\"nofollow\">X Web App</a>"
              }
            }
            """.trimIndent(),
        )

        val parsed = XGraphqlParser.parseTweetResult(tweetJson)
        assertNotNull(parsed)
        // Trailing media t.co stripped even though note_tweet.entity_set had no media array
        assertFalse(parsed!!.text.contains("t.co/mediaXYZ"))
        // &amp;lt; decodes once to &lt; (never double-decoded to <), spaces & newlines collapsed
        assertEquals("Long note &lt;tag> \"hi\" 'ok' extra\n\nnext", parsed.text)
        assertEquals("X Web App", parsed.sourceLabel)
        assertEquals(1, parsed.media.size)
    }

    @Test
    fun graphqlParser_handlesTweetUnavailableQuoteEvenWithoutQuotedStatusId() {
        val tweetJson = JSONObject(
            """
            {
              "rest_id": "9002",
              "core": {
                "user_results": {
                  "result": {
                    "rest_id": "u2",
                    "legacy": { "screen_name": "bob", "name": "Bob" }
                  }
                }
              },
              "quoted_status_result": {
                "result": {
                  "__typename": "TweetUnavailable",
                  "reason": "Protected"
                }
              },
              "legacy": {
                "id_str": "9002",
                "full_text": "Quoting a protected post",
                "created_at": "Wed Oct 10 20:19:24 +0000 2024"
              }
            }
            """.trimIndent(),
        )

        val parsed = XGraphqlParser.parseTweetResult(tweetJson)
        assertNotNull(parsed)
        val quoted = parsed!!.quotedTweet
        assertNotNull(quoted)
        assertTrue(quoted!!.isUnavailable)
        assertEquals("Protected", quoted.unavailableReason)
    }

    @Test
    fun graphqlParser_parsesArticleWithObjectEntityMapAndClampsOutOfBoundsRanges() {
        val tweetJson = JSONObject(
            """
            {
              "rest_id": "9003",
              "core": {
                "user_results": {
                  "result": {
                    "rest_id": "u3",
                    "legacy": { "screen_name": "writer", "name": "Writer" }
                  }
                }
              },
              "article": {
                "article_results": {
                  "result": {
                    "rest_id": "art_1",
                    "title": "Deep Dive",
                    "preview_text": "Summary",
                    "content_state": {
                      "entityMap": {
                        "0": { "type": "LINK", "data": { "url": "https://example.com/ref?utm_medium=social" } }
                      },
                      "blocks": [
                        {
                          "type": "unstyled",
                          "text": "Read more",
                          "entityRanges": [
                            { "key": 0, "offset": 5, "length": 100 }
                          ]
                        }
                      ]
                    }
                  }
                }
              },
              "legacy": {
                "id_str": "9003",
                "full_text": "Article link",
                "created_at": "Wed Oct 10 20:19:24 +0000 2024"
              }
            }
            """.trimIndent(),
        )

        val parsed = XGraphqlParser.parseTweetResult(tweetJson)
        val article = parsed?.article
        assertNotNull(article)
        assertEquals("Deep Dive", article!!.title)
        assertEquals(1, article.blocks.size)
        val link = article.blocks.first().links.single()
        assertEquals(5, link.start)
        assertEquals(9, link.end)
        assertEquals("https://example.com/ref", link.url)
    }

    @Test
    fun graphqlParser_delegatedSocialParsersHandleNotificationsDmsAndTranslation() {
        val notifJson = """
            {
              "globalObjects": {
                "users": { "10": { "id_str": "10", "screen_name": "carol", "name": "Carol" } },
                "tweets": { "500": { "id_str": "500", "user_id_str": "10", "full_text": "Hello @me" } },
                "notifications": {
                  "n1": {
                    "timestampMs": "1700000000000",
                    "icon": { "id": "heart_icon" },
                    "message": { "text": "Carol liked your post" },
                    "template": {
                      "aggregateUserActionsV1": {
                        "fromUsers": [{ "user": { "id": "10" } }],
                        "targetObjects": [{ "tweet": { "id": "500" } }]
                      }
                    }
                  }
                }
              },
              "timeline": {
                "instructions": [
                  {
                    "addEntries": {
                      "entries": [
                        { "content": { "item": { "content": { "notification": { "id": "n1" } } } } },
                        { "content": { "operation": { "cursor": { "cursorType": "Bottom", "value": "cur_next" } } } }
                      ]
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val (notifs, cursor) = XGraphqlParser.parseNotifications(notifJson)
        assertEquals(1, notifs.size)
        assertEquals("cur_next", cursor)
        assertEquals("carol", notifs.first().actors.first().handle)

        val dmJson = """
            {
              "inbox_initial_state": {
                "users": {
                  "1": { "id_str": "1", "screen_name": "me", "name": "Me" },
                  "2": { "id_str": "2", "screen_name": "dan", "name": "Dan" }
                },
                "conversations": {
                  "1-2": {
                    "type": "ONE_TO_ONE",
                    "participants": [{ "user_id": "1" }, { "user_id": "2" }],
                    "last_read_event_id": "100",
                    "sort_event_id": "200",
                    "sort_timestamp": "1700000005000"
                  }
                },
                "entries": [
                  {
                    "message": {
                      "id": "200",
                      "conversation_id": "1-2",
                      "time": "1700000005000",
                      "message_data": {
                        "sender_id": "2",
                        "text": "Check https://example.com/dm"
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()
        val convos = XGraphqlParser.parseDmInbox(dmJson, currentUserId = "1")
        assertEquals(1, convos.size)
        assertTrue(convos.first().isUnread)
        assertEquals("Dan", convos.first().title)
        assertEquals("https://example.com/dm", convos.first().messages.first().linkPreview?.url)

        val translation = XGraphqlParser.parseNativeTranslation("""{"translation":"Hello world","localizedSourceLanguage":"Spanish"}""")
        assertEquals("Hello world" to "Spanish", translation)
    }
}
