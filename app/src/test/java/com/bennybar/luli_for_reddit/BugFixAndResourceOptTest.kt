package com.bennybar.luli_for_reddit

import androidx.compose.ui.graphics.Color
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.core.net.XMediaAuth
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.data.XGraphqlSocialParser
import com.bennybar.luli_for_reddit.data.XRepository
import com.bennybar.luli_for_reddit.feature.feed.buildTweetAnnotatedString
import com.bennybar.luli_for_reddit.feature.feed.isLongCommunityNote
import com.bennybar.luli_for_reddit.feature.inbox.resolveDirectDmPeer
import com.bennybar.luli_for_reddit.feature.inbox.shouldAutoLoadDmMedia
import com.bennybar.luli_for_reddit.feature.post.isThreadSnapshotFresh
import com.bennybar.luli_for_reddit.model.CommunityNote
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.DmMessage
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.SearchTab
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.state.ScreenStateStore
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BugFixAndResourceOptTest {

    // =========================================================================
    // 1. Search speed, pagination, & state preservation
    // =========================================================================

    @Test
    fun `prioritizeChunkUrls puts search and bookmark chunks ahead of generic and secondary bundles`() {
        val chunks = listOf(
            "https://abs.twimg.com/responsive-web/client-web/random-feature.111.js",
            "https://abs.twimg.com/responsive-web/client-web/bundle.Profile.555.js",
            "https://abs.twimg.com/responsive-web/client-web/bundle.Bookmarks.222.js",
            "https://abs.twimg.com/responsive-web/client-web/bundle.Search.333.js",
            "https://abs.twimg.com/responsive-web/client-web/settings-privacy.444.js",
        )
        val ordered = XEndpointRegistry.prioritizeChunkUrls(chunks, targetOperation = "SearchTimeline", maxChunks = 5)
        assertFalse(ordered.contains("https://abs.twimg.com/responsive-web/client-web/random-feature.111.js"))
        assertEquals("https://abs.twimg.com/responsive-web/client-web/bundle.Search.333.js", ordered[0])
        assertEquals("https://abs.twimg.com/responsive-web/client-web/bundle.Bookmarks.222.js", ordered[1])
        assertEquals("https://abs.twimg.com/responsive-web/client-web/bundle.Profile.555.js", ordered[2])
    }

    @Test
    fun `sanitizeNextCursor drops blank, repeated, or empty-tail cursors to terminate search pagination cleanly`() {
        val sampleTweet = Tweet(id = "t1", author = XUser("u1", "alice", "Alice"), text = "hello")
        val sameCursorPage = TimelinePage(tweets = listOf(sampleTweet), bottomCursor = "cursor_abc")
        val sanitizedRepeat = XRepository.sanitizeNextCursor(sameCursorPage, requestedCursor = "cursor_abc")
        assertNull(sanitizedRepeat.bottomCursor)

        val emptyTweetPage = TimelinePage(tweets = emptyList(), bottomCursor = "cursor_next")
        val sanitizedEmpty = XRepository.sanitizeNextCursor(emptyTweetPage, requestedCursor = "cursor_prev")
        assertNull(sanitizedEmpty.bottomCursor)

        val advancingPage = TimelinePage(tweets = listOf(sampleTweet), bottomCursor = "cursor_page2")
        val sanitizedValid = XRepository.sanitizeNextCursor(advancingPage, requestedCursor = "cursor_page1")
        assertEquals("cursor_page2", sanitizedValid.bottomCursor)
    }

    @Test
    fun `ScreenStateStore preserves accumulated Search tab pages when returning from a tweet`() {
        val store = ScreenStateStore()
        val page = TimelinePage(
            tweets = listOf(Tweet(id = "101", author = XUser("1", "dev", "Dev"), text = "Kotlin")),
            bottomCursor = "cur_2",
        )
        store.updateSearch("kotlin") { prev ->
            prev.copy(tabPages = prev.tabPages + (SearchTab.TOP.name to page))
        }
        val snap = store.getSearch("kotlin")
        assertNotNull(snap)
        assertEquals(1, snap!!.tabPages[SearchTab.TOP.name]?.tweets?.size)
        assertEquals("cur_2", snap.tabPages[SearchTab.TOP.name]?.bottomCursor)
    }

    // =========================================================================
    // 2. Bookmarks live endpoint reliability
    // =========================================================================

    @Test
    fun `Bookmarks is in CRITICAL_OPERATIONS and escalates to live capture on page 1 failure only`() {
        assertTrue("Bookmarks" in XEndpointRegistry.CRITICAL_OPERATIONS)
        assertTrue(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = true,
                isOperationVerified = true,
                primarySucceeded = false,
                parsedCount = 0,
            ),
        )
        assertFalse(
            XRepository.shouldEscalateToLiveCapture(
                isFirstPage = false,
                isOperationVerified = true,
                primarySucceeded = false,
                parsedCount = 0,
            ),
        )
    }

    // =========================================================================
    // 3. Messages profile navigation, inline DM media, & Data Saver
    // =========================================================================

    @Test
    fun `XMediaAuth strictly scopes auth headers to HTTPS ton twitter and ton x hosts only`() {
        assertTrue(XMediaAuth.isAuthenticatedDmMediaHost("ton.twitter.com"))
        assertTrue(XMediaAuth.isAuthenticatedDmMediaHost("ton.x.com"))
        assertTrue(XMediaAuth.isAuthenticatedDmMediaHost("media.ton.twitter.com"))
        assertFalse(XMediaAuth.isAuthenticatedDmMediaHost("pbs.twimg.com"))
        assertFalse(XMediaAuth.isAuthenticatedDmMediaHost("evil-ton.twitter.com.attacker.com"))
        assertFalse(XMediaAuth.isAuthenticatedDmMediaHost("example.com"))

        val allowedReq = Request.Builder().url("https://ton.twitter.com/i/ton/data/dm/123/456/img.jpg").build()
        val allowedBuilder = allowedReq.newBuilder()
        assertTrue(XMediaAuth.applyHeadersIfScoped(allowedBuilder, allowedReq, "auth_token=abc; ct0=xyz", "xyz"))
        val signed = allowedBuilder.build()
        assertEquals("auth_token=abc; ct0=xyz", signed.header("Cookie"))
        assertEquals("xyz", signed.header("x-csrf-token"))
        assertTrue(signed.header("Authorization")?.startsWith("Bearer ") == true)

        // Plain HTTP or third-party HTTPS must NEVER receive cookies/tokens
        val httpReq = Request.Builder().url("http://ton.twitter.com/i/ton/data/dm/123/img.jpg").build()
        assertFalse(XMediaAuth.applyHeadersIfScoped(httpReq.newBuilder(), httpReq, "auth_token=abc", "xyz"))

        val thirdPartyReq = Request.Builder().url("https://example.com/photo.jpg").build()
        assertFalse(XMediaAuth.applyHeadersIfScoped(thirdPartyReq.newBuilder(), thirdPartyReq, "auth_token=abc", "xyz"))
    }

    @Test
    fun `shouldAutoLoadDmMedia auto-loads normally and respects Data Saver until user taps`() {
        assertTrue(shouldAutoLoadDmMedia(dataSaver = false, userRevealed = false))
        assertFalse(shouldAutoLoadDmMedia(dataSaver = true, userRevealed = false))
        assertTrue(shouldAutoLoadDmMedia(dataSaver = true, userRevealed = true))
    }

    @Test
    fun `resolveDirectDmPeer returns the other participant for 1-to-1 chats and null for group chats`() {
        val me = XUser(id = "1", handle = "me", displayName = "Me")
        val alice = XUser(id = "2", handle = "alice", displayName = "Alice")
        val bob = XUser(id = "3", handle = "bob", displayName = "Bob")

        val direct = DmConversation(id = "1-2", title = "Alice", participants = listOf(me, alice), isGroup = false)
        assertEquals("alice", resolveDirectDmPeer(direct, selfHandle = "me")?.handle)

        val group = DmConversation(id = "g1", title = "Team", participants = listOf(me, alice, bob), isGroup = true)
        assertNull(resolveDirectDmPeer(group, selfHandle = "me"))
    }

    @Test
    fun `parseDmConversationWithUsers parses photo, video, GIF, shared tweet and strips raw attachment links`() {
        val payload = """
            {
              "conversation_timeline": {
                "users": {
                  "10": { "id_str": "10", "screen_name": "alice", "name": "Alice", "profile_image_url_https": "https://pbs.twimg.com/a_normal.jpg" }
                },
                "entries": [
                  {
                    "message": {
                      "id": "m1",
                      "conversation_id": "1-10",
                      "time": "1700000001000",
                      "message_data": {
                        "sender_id": "10",
                        "text": "Check this photo https://t.co/img1",
                        "entities": { "urls": [] },
                        "attachment": {
                          "photo": {
                            "id_str": "p1",
                            "url": "https://t.co/img1",
                            "media_url_https": "https://ton.twitter.com/i/ton/data/dm/1/2/photo.jpg",
                            "original_info": { "width": 1200, "height": 900 }
                          }
                        }
                      }
                    }
                  },
                  {
                    "message": {
                      "id": "m2",
                      "conversation_id": "1-10",
                      "time": "1700000002000",
                      "message_data": {
                        "sender_id": "10",
                        "text": "https://t.co/vid1",
                        "attachment": {
                          "video": {
                            "id_str": "v1",
                            "url": "https://t.co/vid1",
                            "media_url_https": "https://ton.twitter.com/i/ton/data/dm/1/2/poster.jpg",
                            "video_info": {
                              "duration_millis": 5400,
                              "variants": [
                                { "content_type": "video/mp4", "bitrate": 832000, "url": "https://video.twimg.com/dm_video/1/med.mp4" },
                                { "content_type": "video/mp4", "bitrate": 2176000, "url": "https://video.twimg.com/dm_video/1/hd.mp4" }
                              ]
                            }
                          }
                        }
                      }
                    }
                  },
                  {
                    "message": {
                      "id": "m3",
                      "conversation_id": "1-10",
                      "time": "1700000003000",
                      "message_data": {
                        "sender_id": "10",
                        "text": "Look at this post https://t.co/tw1",
                        "attachment": {
                          "tweet": {
                            "id": "999888",
                            "url": "https://t.co/tw1",
                            "expanded_url": "https://x.com/bob/status/999888",
                            "status": {
                              "full_text": "Shared tweet body",
                              "user": { "screen_name": "bob" }
                            }
                          }
                        }
                      }
                    }
                  }
                ]
              }
            }
        """.trimIndent()

        val (messages, users) = XGraphqlSocialParser.parseDmConversationWithUsers(payload)
        assertEquals(1, users.size)
        assertEquals("alice", users.first().handle)
        assertEquals(3, messages.size)

        val photoMsg = messages[0]
        assertEquals("Check this photo", photoMsg.text)
        assertNotNull(photoMsg.resolvedMedia)
        assertEquals(MediaType.PHOTO, photoMsg.resolvedMedia!!.type)
        assertEquals("https://ton.twitter.com/i/ton/data/dm/1/2/photo.jpg", photoMsg.resolvedMedia!!.url)

        val videoMsg = messages[1]
        assertEquals("", videoMsg.text)
        assertNotNull(videoMsg.resolvedMedia)
        assertEquals(MediaType.VIDEO, videoMsg.resolvedMedia!!.type)
        assertEquals("https://video.twimg.com/dm_video/1/hd.mp4", videoMsg.resolvedMedia!!.videoUrl)
        assertEquals("https://video.twimg.com/dm_video/1/med.mp4", videoMsg.resolvedMedia!!.dataSaverVideoUrl)

        val tweetMsg = messages[2]
        assertEquals("Look at this post", tweetMsg.text)
        assertEquals("999888", tweetMsg.sharedTweetId)
        assertEquals("bob", tweetMsg.sharedTweetAuthorHandle)
        assertEquals("Shared tweet body", tweetMsg.sharedTweetText)
    }

    // =========================================================================
    // 4. Community Notes parsing, clickable entity links, & long-note expansion
    // =========================================================================

    @Test
    fun `parseCommunityNote extracts full summary, clickable entity links, footer, and Birdwatch fallback URL`() {
        val rawNote = JSONObject(
            """
            {
              "birdwatch_pivot": {
                "title": "Readers added context they thought people might want to know",
                "subtitle": {
                  "text": "Short preview",
                  "entities": []
                },
                "note": {
                  "rest_id": "1888123456",
                  "summary": {
                    "text": "🔍 According to NASA &amp; ESA official records, the mission launched in 2024 rather than 2022. Full report: official source here.",
                    "entities": [
                      {
                        "fromIndex": 108,
                        "toIndex": 128,
                        "ref": { "type": "TimelineUrl", "url": "https://nasa.gov/report?utm_source=x" }
                      }
                    ]
                  }
                },
                "footer": {
                  "text": "Context is written by people who use X"
                }
              }
            }
            """.trimIndent(),
        )

        val note = XGraphqlParser.parseCommunityNote(rawNote)
        assertNotNull(note)
        assertEquals("1888123456", note!!.id)
        assertTrue(note.summary.contains("NASA & ESA"))
        assertEquals("Context is written by people who use X", note.footerText)
        assertEquals("https://x.com/i/birdwatch/n/1888123456", note.resolvedDestinationUrl)
        assertEquals(1, note.links.size)
        val link = note.links.first()
        assertEquals("https://nasa.gov/report", link.url)
        assertEquals("official source here", note.summary.substring(link.start, link.end))

        // Verify AnnotatedString attaches clickable URL annotation to the exact entity span
        val annotated = buildTweetAnnotatedString(note.summary, Color.Blue, underlineLinks = true, explicitLinks = note.links)
        val urlAnns = annotated.getStringAnnotations("url", 0, annotated.length)
        assertEquals(1, urlAnns.size)
        assertEquals("https://nasa.gov/report", urlAnns.first().item)
        assertEquals("official source here", annotated.text.substring(urlAnns.first().start, urlAnns.first().end))
    }

    @Test
    fun `isLongCommunityNote detects multi-paragraph and long notes for inline expansion`() {
        assertFalse(isLongCommunityNote("Short factual correction with one citation."))
        assertTrue(isLongCommunityNote("A".repeat(230)))
        assertTrue(isLongCommunityNote("Line 1\nLine 2\nLine 3\nLine 4\nLine 5"))
    }

    // =========================================================================
    // 5. Profile Bio exact link boundaries & fallback URL boundary detection
    // =========================================================================

    @Test
    fun `parseBioWithLinks isolates bio links from adjacent text, pipes, bullets, and emojis`() {
        // Note: 🔥 is a 2-char UTF-16 surrogate pair (1 Unicode code point).
        // Code-point indices for "🔥Portfolio:https://t.co/abc|Writer•https://t.co/def🚀":
        // 0: 🔥, 1..10: "Portfolio:", 11..26: "https://t.co/abc" (length 16 -> cp 11..27),
        // 27..34: "|Writer•", 35..50: "https://t.co/def" (cp 35..51), 51: 🚀
        val rawBio = "🔥Portfolio:https://t.co/abc|Writer•https://t.co/def🚀"
        val descUrls = JSONArray(
            """
            [
              {
                "url": "https://t.co/abc",
                "expanded_url": "https://mysite.dev/work?utm_medium=bio",
                "display_url": "mysite.dev/work",
                "indices": [11, 27]
              },
              {
                "url": "https://t.co/def",
                "expanded_url": "https://blog.mysite.dev",
                "display_url": "blog.mysite.dev",
                "indices": [35, 51]
              }
            ]
            """.trimIndent(),
        )

        val (bio, links) = XGraphqlParser.parseBioWithLinks(rawBio, descUrls)
        assertEquals("🔥Portfolio:mysite.dev/work|Writer•blog.mysite.dev🚀", bio)
        assertEquals(2, links.size)
        assertEquals("mysite.dev/work", bio.substring(links[0].start, links[0].end))
        assertEquals("https://mysite.dev/work", links[0].url)
        assertEquals("blog.mysite.dev", bio.substring(links[1].start, links[1].end))
        assertEquals("https://blog.mysite.dev", links[1].url)

        val annotated = buildTweetAnnotatedString(bio, Color.Blue, explicitLinks = links)
        val urlAnns = annotated.getStringAnnotations("url", 0, annotated.length)
        assertEquals(2, urlAnns.size)
        assertEquals("mysite.dev/work", annotated.text.substring(urlAnns[0].start, urlAnns[0].end))
        assertEquals("blog.mysite.dev", annotated.text.substring(urlAnns[1].start, urlAnns[1].end))
    }

    @Test
    fun `fallback TweetText URL regex stops cleanly at pipes, bullets, dashes, and emojis`() {
        val rawBio = "Dev:https://example.com/app|Writer•www.site.org/bio🔥—NYC"
        val annotated = buildTweetAnnotatedString(rawBio, Color.Blue)
        val urlAnns = annotated.getStringAnnotations("url", 0, annotated.length)
        assertEquals(2, urlAnns.size)
        assertEquals("https://example.com/app", urlAnns[0].item)
        assertEquals("https://www.site.org/bio", urlAnns[1].item)
        assertTrue(annotated.text.contains("|Writer•"))
        assertTrue(annotated.text.contains("🔥—NYC"))
    }

    @Test
    fun `LinkUtils trimUrlTrailingPunctuation strips separator punctuation while keeping balanced parens`() {
        val (clean1, trail1) = LinkUtils.trimUrlTrailingPunctuation("https://example.com/a|")
        assertEquals("https://example.com/a", clean1)
        assertEquals("|", trail1)

        val (clean2, trail2) = LinkUtils.trimUrlTrailingPunctuation("https://en.wikipedia.org/wiki/Kotlin_(language)).")
        assertEquals("https://en.wikipedia.org/wiki/Kotlin_(language)", clean2)
        assertEquals(").", trail2)
    }

    // =========================================================================
    // 6. Resource & Caching optimizations (Quoted Tweet, Profile, Thread, DM)
    // =========================================================================

    @Test
    fun `QuotedTweet toTweet preserves full metadata and NavCache indexes both tweet and quoted tweet`() {
        val author = XUser(id = "u2", handle = "quoted_user", displayName = "Quoted User", bio = "Bio")
        val quoted = QuotedTweet(
            id = "q_500",
            author = author,
            text = "Already loaded quoted post",
            createdAtEpochMs = 1_700_000_000_000L,
            media = listOf(MediaAttachment(id = "m1", type = MediaType.PHOTO, url = "https://pbs.twimg.com/q.jpg")),
            metrics = TweetMetrics(likes = 42, replies = 3),
            viewerState = ViewerState(isLiked = true),
            communityNote = CommunityNote(id = "cn1", summary = "Extra context"),
        )
        val converted = quoted.toTweet()
        assertNotNull(converted)
        assertEquals("q_500", converted!!.id)
        assertEquals(42L, converted.metrics.likes)
        assertTrue(converted.viewerState.isLiked)
        assertEquals("cn1", converted.communityNote?.id)

        val parent = Tweet(
            id = "p_900",
            author = XUser(id = "u1", handle = "parent_user", displayName = "Parent"),
            text = "Quoting this",
            quotedTweet = quoted,
        )
        NavCache.putTweet(parent)
        assertEquals("q_500", NavCache.getTweet("q_500")?.id)
        assertEquals("quoted_user", NavCache.getUser("quoted_user")?.handle)
        assertEquals("parent_user", NavCache.getUser("parent_user")?.handle)
    }

    @Test
    fun `isThreadSnapshotFresh caches freshly fetched 0-reply threads while refreshing disk-seeded snapshots`() {
        val now = 1_700_000_100_000L
        // Fresh fetch (even with 0 replies) within 90s hits cache
        assertTrue(isThreadSnapshotFresh(fetchedAtMs = now - 30_000L, nowMs = now))
        // Expired snapshot refreshes
        assertFalse(isThreadSnapshotFresh(fetchedAtMs = now - 95_000L, nowMs = now))
        // Disk-seeded snapshot (fetchedAtMs == 0L) always refreshes
        assertFalse(isThreadSnapshotFresh(fetchedAtMs = 0L, nowMs = now))
    }

    @Test
    fun `userRichnessScore prefers full profile metadata over sparse stubs and DM cache stores and invalidates`() {
        val sparse = XUser(id = "1", handle = "alice", displayName = "Alice")
        val rich = sparse.copy(
            avatarUrl = "https://pbs.twimg.com/a.jpg",
            bannerUrl = "https://pbs.twimg.com/b.jpg",
            bio = "Android dev",
            followersCount = 1200,
        )
        assertTrue(XRepository.userRichnessScore(rich) > XRepository.userRichnessScore(sparse))

        val store = ScreenStateStore()
        val msgs = listOf(DmMessage(id = "dm1", conversationId = "1-2", senderId = "1", text = "Hi", timestampMs = 1000L))
        store.putDmThread("1-2", msgs, peer = rich, nowMs = 5000L)
        val cached = store.getDmThread("1-2")
        assertNotNull(cached)
        assertEquals(1, cached!!.messages.size)
        assertEquals("alice", cached.peer?.handle)

        store.invalidateDmThread("1-2")
        assertNull(store.getDmThread("1-2"))
    }
}
