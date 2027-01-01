package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.core.net.XErrorClassifier
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.state.ScreenStateStore
import com.bennybar.luli_for_reddit.state.TweetOverridesStore
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksAndActionsHardeningTest {

    // ── LinkUtils ────────────────────────────────────────────────────────────────

    @Test
    fun `cleanUrl strips tracking params while preserving YouTube timestamps and X search params`() {
        val cleaned = LinkUtils.cleanUrl(
            "https://example.com/blog/post?utm_source=twitter&utm_medium=social&fbclid=abc123&ref=keep#section",
        )
        assertEquals("https://example.com/blog/post?ref=keep#section", cleaned)

        val yt = LinkUtils.cleanUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s&si=track123")
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s", yt)

        val xStatus = LinkUtils.cleanUrl("https://x.com/jack/status/20?s=20&t=abc_xyz")
        assertEquals("https://x.com/jack/status/20", xStatus)

        val xSearch = LinkUtils.cleanUrl("https://x.com/search?q=kotlin&s=09&t=live")
        assertEquals("https://x.com/search?q=kotlin&s=09&t=live", xSearch)
    }

    @Test
    fun `cleanUrl unwraps X redirect wrapper and normalizes bare www URLs`() {
        val unwrapped = LinkUtils.cleanUrl(
            "https://x.com/i/redirect?url=https%3A%2F%2Fdeveloper.android.com%2Fcompose%3Futm_source%3Dx",
        )
        assertEquals("https://developer.android.com/compose", unwrapped)

        assertEquals("https://www.kotlinlang.org/docs", LinkUtils.normalizeUrl("www.kotlinlang.org/docs"))
        assertEquals("kotlinlang.org/docs", LinkUtils.formatDisplayUrl("www.kotlinlang.org/docs/"))
    }

    @Test
    fun `trimUrlTrailingPunctuation preserves balanced parentheses and trims trailing sentence marks`() {
        val (wiki, wikiTrail) = LinkUtils.trimUrlTrailingPunctuation(
            "https://en.wikipedia.org/wiki/Kotlin_(programming_language).",
        )
        assertEquals("https://en.wikipedia.org/wiki/Kotlin_(programming_language)", wiki)
        assertEquals(".", wikiTrail)

        val (paren, parenTrail) = LinkUtils.trimUrlTrailingPunctuation(
            "https://example.com/docs).",
        )
        assertEquals("https://example.com/docs", paren)
        assertEquals(").", parenTrail)
    }

    @Test
    fun `stripTrailingDuplicateUrl only removes matching trailing URL when preview card renders`() {
        val text = "Great release notes here https://developer.android.com/jetpack/compose?utm_source=x"
        val previewUrl = "https://developer.android.com/jetpack/compose"

        assertEquals(
            "Great release notes here",
            LinkUtils.stripTrailingDuplicateUrl(text, previewUrl, shouldStrip = true),
        )
        assertEquals(
            text,
            LinkUtils.stripTrailingDuplicateUrl(text, previewUrl, shouldStrip = false),
        )

        val midSentence = "Check https://developer.android.com/jetpack/compose for details!"
        assertEquals(
            midSentence,
            LinkUtils.stripTrailingDuplicateUrl(midSentence, previewUrl, shouldStrip = true),
        )
    }

    @Test
    fun `extractHtmlRedirectUrl extracts meta refresh and location replace targets safely`() {
        val metaHtml = """<html><head><META http-equiv="refresh" content="0;URL=https://kotlinlang.org/docs?a=1&amp;b=2"></head></html>"""
        assertEquals("https://kotlinlang.org/docs?a=1&b=2", LinkUtils.extractHtmlRedirectUrl(metaHtml))

        val jsHtml = """<script>location.replace("https:\/\/example.com\/article")</script>"""
        assertEquals("https://example.com/article", LinkUtils.extractHtmlRedirectUrl(jsHtml))

        val unsafeHtml = """<script>location.replace("javascript:alert(1)")</script>"""
        assertNull(LinkUtils.extractHtmlRedirectUrl(unsafeHtml))
    }

    // ── XDeepLinks ───────────────────────────────────────────────────────────────

    @Test
    fun `deep links route articles, hubs, bare www, and reject unsafe schemes`() {
        assertEquals(
            Route.Article(tweetId = "1900111222333", title = ""),
            XDeepLinks.routeForUrlString("https://x.com/i/articles/1900111222333"),
        )
        assertEquals(
            Route.Article(tweetId = "1900111222333", title = ""),
            XDeepLinks.routeForUrlString("https://x.com/kotlin/article/1900111222333"),
        )
        assertEquals(Route.Lists, XDeepLinks.routeForUrlString("https://x.com/i/lists"))
        assertEquals(Route.Communities, XDeepLinks.routeForUrlString("https://x.com/i/communities"))
        assertEquals(
            Route.User(handle = "AndroidDev"),
            XDeepLinks.routeForUrlString("www.x.com/AndroidDev"),
        )
        assertFalse(XDeepLinks.isSafeExternalUrl("javascript:alert(1)"))
        assertFalse(XDeepLinks.isSafeExternalUrl("file:///etc/passwd"))
        assertFalse(XDeepLinks.isSafeExternalUrl("data:text/html,hi"))
        assertTrue(XDeepLinks.isSafeExternalUrl("https://kotlinlang.org"))
        assertTrue(XDeepLinks.isSafeExternalUrl("mailto:hello@example.com"))
    }

    // ── XGraphqlParser Link Parsing ──────────────────────────────────────────────

    @Test
    fun `graphql parser preserves full cleaned expanded url and extracts article links and DM previews`() {
        val tweetJson = """
            {
              "data": {
                "home": {
                  "home_timeline_urt": {
                    "instructions": [{
                      "type": "TimelineAddEntries",
                      "entries": [{
                        "entryId": "tweet-1001",
                        "content": {
                          "itemContent": {
                            "tweet_results": {
                              "result": {
                                "__typename": "Tweet",
                                "rest_id": "1001",
                                "core": {
                                  "user_results": {
                                    "result": {
                                      "rest_id": "42",
                                      "legacy": {
                                        "screen_name": "dev",
                                        "name": "Dev",
                                        "url": "https://t.co/prof1",
                                        "entities": {
                                          "url": {
                                            "urls": [{
                                              "url": "https://t.co/prof1",
                                              "expanded_url": "https://dev.example.com/home?utm_source=twitter",
                                              "display_url": "dev.example.com/home"
                                            }]
                                          }
                                        }
                                      }
                                    }
                                  }
                                },
                                "legacy": {
                                  "full_text": "Read https://t.co/abc123",
                                  "created_at": "Wed Oct 10 20:19:24 +0000 2024",
                                  "entities": {
                                    "urls": [{
                                      "url": "https://t.co/abc123",
                                      "expanded_url": "https://developer.android.com/jetpack/compose/layouts?utm_campaign=x",
                                      "display_url": "developer.android.com/jetpack/compos…"
                                    }]
                                  }
                                }
                              }
                            }
                          }
                        }
                      }]
                    }]
                  }
                }
              }
            }
        """.trimIndent()

        val page = XGraphqlParser.parseTimelinePage(tweetJson)
        assertEquals(1, page.tweets.size)
        val tweet = page.tweets.first()
        assertEquals("Read https://developer.android.com/jetpack/compose/layouts", tweet.text)
        assertEquals("https://developer.android.com/jetpack/compose/layouts", tweet.linkPreview?.url)
        assertEquals("https://dev.example.com/home", tweet.author.websiteUrl)

        val dmJson = """
            {
              "conversation_timeline": {
                "entries": [{
                  "message": {
                    "id": "999",
                    "conversation_id": "42-99",
                    "time": "1700000000000",
                    "message_data": {
                      "sender_id": "42",
                      "text": "Check https://t.co/dmLink",
                      "entities": {
                        "urls": [{
                          "url": "https://t.co/dmLink",
                          "expanded_url": "https://kotlinlang.org/docs/coroutines-guide.html?fbclid=xyz",
                          "display_url": "kotlinlang.org/docs/coroutine…"
                        }]
                      }
                    }
                  }
                }]
              }
            }
        """.trimIndent()
        val msgs = XGraphqlParser.parseDmConversationMessages(dmJson)
        assertEquals(1, msgs.size)
        assertEquals("Check https://kotlinlang.org/docs/coroutines-guide.html", msgs.first().text)
        assertEquals("https://kotlinlang.org/docs/coroutines-guide.html", msgs.first().linkPreview?.url)
    }

    // ── GraphQL Mutation Validation & Payload Construction ───────────────────────

    @Test
    fun `error classifier accepts scalar mutation Done, flags empty data errors, and treats idempotent codes as success`() {
        val bookmarkDone = XErrorClassifier.classifyResponse(
            operationName = "CreateBookmark",
            httpCode = 200,
            body = """{"data":{"tweet_bookmark_put":"Done"}}""",
            requireUsableData = true,
        )
        assertNull(bookmarkDone)

        val unbookmarkDone = XErrorClassifier.classifyResponse(
            operationName = "DeleteBookmark",
            httpCode = 200,
            body = """{"data":{"tweet_bookmark_delete":"Done"}}""",
            requireUsableData = true,
        )
        assertNull(unbookmarkDone)

        val emptyDataError = XErrorClassifier.classifyResponse(
            operationName = "CreateBookmark",
            httpCode = 200,
            body = """{"data":{},"errors":[{"code":34,"message":"Sorry, that page does not exist."}]}""",
            requireUsableData = true,
        )
        assertTrue(emptyDataError is XApiException.GraphqlError)

        val alreadyFavorited = XErrorClassifier.classifyResponse(
            operationName = "FavoriteTweet",
            httpCode = 200,
            body = """{"errors":[{"code":139,"message":"You have already favorited this status."}]}""",
            requireUsableData = true,
        )
        assertNull(alreadyFavorited)

        val alreadyRetweeted = XErrorClassifier.classifyResponse(
            operationName = "CreateRetweet",
            httpCode = 200,
            body = """{"errors":[{"code":327,"message":"You have already retweeted this Tweet."}]}""",
            requireUsableData = true,
        )
        assertNull(alreadyRetweeted)

        val alreadyBookmarked = XErrorClassifier.classifyResponse(
            operationName = "CreateBookmark",
            httpCode = 200,
            body = """{"errors":[{"code":405,"message":"Tweet is already bookmarked"}]}""",
            requireUsableData = true,
        )
        assertNull(alreadyBookmarked)
    }

    @Test
    fun `buildGraphqlPostPayload omits empty features for mutations like CreateBookmark`() {
        val vars = JSONObject().put("tweet_id", "1234567890")
        val noFeatPayload = XClient.buildGraphqlPostPayload(
            variables = vars,
            featuresJson = "{}",
            queryId = "aoDbu3RHznuiSkQ9aNM67Q",
        )
        assertFalse(noFeatPayload.has("features"))
        assertFalse(noFeatPayload.has("fieldToggles"))
        assertEquals("aoDbu3RHznuiSkQ9aNM67Q", noFeatPayload.getString("queryId"))
        assertEquals("1234567890", noFeatPayload.getJSONObject("variables").getString("tweet_id"))

        val withFeatPayload = XClient.buildGraphqlPostPayload(
            variables = vars,
            featuresJson = """{"view_counts_everywhere_api_enabled":true}""",
            queryId = "CreateTweetHash",
            fieldTogglesJson = """{"withArticlePlainText":false}""",
        )
        assertTrue(withFeatPayload.has("features"))
        assertTrue(withFeatPayload.getJSONObject("features").getBoolean("view_counts_everywhere_api_enabled"))
        assertTrue(withFeatPayload.has("fieldToggles"))
    }

    @Test
    fun `endpoint registry classifies mutations and prioritizes mutation chunks`() {
        assertTrue("CreateBookmark" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)
        assertTrue("DeleteBookmark" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)
        assertTrue("FavoriteTweet" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)
        assertFalse("HomeTimeline" in XEndpointRegistry.KNOWN_NO_FEATURES_MUTATIONS)

        val html = """
            <script src="https://abs.twimg.com/responsive-web/client-web/main.aaa11111a.js"></script>
            <script>
              var names = {1001:"shared~bundle.Home~bundle.Tweet", 1002:"bundle.Settings", 1003:"bundle.Bookmarks"};
              var hashes = {1001:"1111aaaa", 1002:"2222bbbb", 1003:"3333cccc"};
            </script>
        """.trimIndent()
        val selected = XEndpointRegistry.selectBundleUrls(html, targetOperation = "CreateBookmark", maxChunks = 6)
        assertTrue(selected.any { it.contains("main.aaa11111a.js") })
        assertTrue(selected.any { it.contains("bundle.Bookmarks") })
        assertTrue(selected.any { it.contains("shared~bundle.Home~bundle.Tweet") })
    }

    // ── TweetOverrides & ScreenStateStore ────────────────────────────────────────

    @Test
    fun `tweet overrides and screen state store synchronize bookmarks, deletions, lists, and communities`() {
        val overrides = TweetOverridesStore()
        val sample = Tweet(
            id = "9001",
            author = XUser(id = "7", handle = "alice", displayName = "Alice"),
            text = "Hello",
            metrics = TweetMetrics(likes = 5, reposts = 2, bookmarks = 1),
            viewerState = ViewerState(isLiked = false, isReposted = false, isBookmarked = false),
        )

        overrides.setBookmarked(sample, true)
        val bookmarked = overrides.apply(sample)
        assertTrue(bookmarked.viewerState.isBookmarked)
        assertEquals(2L, bookmarked.metrics.bookmarks)

        // Rollback returns exact original state and count
        overrides.setBookmarked(sample, false)
        val unbookmarked = overrides.apply(sample)
        assertFalse(unbookmarked.viewerState.isBookmarked)
        assertEquals(1L, unbookmarked.metrics.bookmarks)

        overrides.markDeleted(sample.id)
        assertNull(overrides.applyTo(sample))

        val store = ScreenStateStore()
        store.putCommunityMembership("comm-1", true)
        assertEquals(true, store.communityMembershipsFlow.value["comm-1"])

        store.setListMembership("user-7", "list-10", true)
        assertEquals(setOf("list-10"), store.listMembershipsFlow.value["user-7"])
        store.setListMembership("user-7", "list-10", false)
        assertTrue(store.listMembershipsFlow.value["user-7"].orEmpty().isEmpty())

        store.putThread("9001", ThreadConversation(focalTweet = sample))
        assertNotNull(store.getThread("9001"))
        store.invalidateThread("9001")
        assertNull(store.getThread("9001"))

        store.onUserChanged("bob")
        assertTrue(store.communityMembershipsFlow.value.isEmpty())
        assertTrue(store.listMembershipsFlow.value.isEmpty())
    }
}
