package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.feature.compose.resolveDraftComposeTarget
import com.bennybar.luli_for_reddit.feature.feed.resolveMediaIndexForKind
import com.bennybar.luli_for_reddit.feature.inbox.InboxModule
import com.bennybar.luli_for_reddit.feature.inbox.dmTailScrollIndex
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.NotificationType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.settings.BrowseMediaKind
import com.bennybar.luli_for_reddit.state.Draft
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit Phase 6 verification suite covering core interactive flows:
 * Draft target reconstruction (reply/quote/community + legacy key fallback),
 * Inbox unread marking for All vs filtered Mentions/Verified tabs,
 * DM tail scroll indexing with optional Load Older header, and
 * Media Browser matching attachment selection for mixed-media tweets.
 */
class AuditPhase6CoreFlowsTest {

    // =========================================================================
    // 1. Draft compose target restoration
    // =========================================================================

    @Test
    fun resolveDraftComposeTarget_restoresReplyQuoteAndCommunityMetadata() {
        val replyDraft = Draft(
            key = "reply_1001",
            text = "Great point!",
            info = buildJsonObject {
                put("replyToTweetId", "1001")
                put("replyTo", "@alice")
            },
            savedAt = 1_700_000_000_000L,
        )
        val replyTarget = resolveDraftComposeTarget(replyDraft)
        assertEquals("1001", replyTarget.replyToTweetId)
        assertEquals("alice", replyTarget.replyToHandle)
        assertEquals("Reply to @alice", replyTarget.label)

        val quoteDraft = Draft(
            key = "quote_2002",
            text = "Adding context",
            info = buildJsonObject {
                put("quoteTweetId", "2002")
                put("quoteTweetUrl", "https://x.com/bob/status/2002")
                put("quotePreviewText", "Original quote")
            },
            savedAt = 1_700_000_000_000L,
        )
        val quoteTarget = resolveDraftComposeTarget(quoteDraft)
        assertEquals("2002", quoteTarget.quoteTweetId)
        assertEquals("https://x.com/bob/status/2002", quoteTarget.quoteTweetUrl)
        assertEquals("Original quote", quoteTarget.quotePreviewText)
        assertEquals("Quote post", quoteTarget.label)

        val communityDraft = Draft(
            key = "community_3003",
            text = "Hello devs",
            info = buildJsonObject {
                put("communityId", "3003")
                put("communityName", "Android Devs")
            },
            savedAt = 1_700_000_000_000L,
        )
        val commTarget = resolveDraftComposeTarget(communityDraft)
        assertEquals("3003", commTarget.communityId)
        assertEquals("Android Devs", commTarget.communityName)
        assertEquals("Community: Android Devs", commTarget.label)
    }

    @Test
    fun resolveDraftComposeTarget_fallsBackToLegacyKeyPrefixesAndTopLevelPost() {
        val legacyReply = resolveDraftComposeTarget(
            Draft(key = "reply_555", text = "hi", info = null, savedAt = 0L),
        )
        assertEquals("555", legacyReply.replyToTweetId)
        assertEquals("Reply", legacyReply.label)

        val legacyCommunity = resolveDraftComposeTarget(
            Draft(key = "community_777", text = "hi", info = null, savedAt = 0L),
        )
        assertEquals("777", legacyCommunity.communityId)
        assertEquals("Community post", legacyCommunity.label)

        val normalPost = resolveDraftComposeTarget(
            Draft(key = "compose_post", text = "Standalone thought", info = null, savedAt = 0L),
        )
        assertNull(normalPost.replyToTweetId)
        assertNull(normalPost.quoteTweetId)
        assertNull(normalPost.communityId)
        assertNull(normalPost.label)
    }

    // =========================================================================
    // 2. Inbox unread marking (All vs Mentions/Verified)
    // =========================================================================

    private fun notif(id: String, ts: Long, unread: Boolean = false) = XNotification(
        id = id,
        type = NotificationType.MENTION,
        message = "Notification $id",
        timestampMs = ts,
        isUnread = unread,
    )

    @Test
    fun markAllNotificationsUnread_marksOnlyItemsAboveLastSeenId() {
        val items = listOf(
            notif("n3", 3000L),
            notif("n2", 2000L),
            notif("n1", 1000L),
        )
        val marked = InboxModule.markAllNotificationsUnread(items, lastSeenId = "n2")
        assertTrue(marked[0].isUnread)
        assertFalse(marked[1].isUnread)
        assertFalse(marked[2].isUnread)
    }

    @Test
    fun markFilteredNotificationsUnread_usesTimestampWatermarkInsteadOfAllTabId() {
        val mentions = listOf(
            notif("m3", 3500L),
            notif("m2", 2000L),
            notif("m1", 1000L),
        )
        val marked = InboxModule.markFilteredNotificationsUnread(mentions, lastSeenTimestampMs = 2000L)
        assertTrue(marked[0].isUnread)
        assertFalse(marked[1].isUnread)
        assertFalse(marked[2].isUnread)

        // When no watermark is stored yet, preserve incoming flags untouched
        val raw = listOf(notif("m1", 1000L, unread = true), notif("m2", 500L, unread = false))
        assertEquals(raw, InboxModule.markFilteredNotificationsUnread(raw, lastSeenTimestampMs = 0L))
    }

    // =========================================================================
    // 3. DM tail scroll indexing
    // =========================================================================

    @Test
    fun dmTailScrollIndex_accountsForOptionalLoadOlderHeader() {
        assertEquals(0, dmTailScrollIndex(messageCount = 0, hasLoadOlderHeader = false))
        assertEquals(0, dmTailScrollIndex(messageCount = 0, hasLoadOlderHeader = true))
        assertEquals(4, dmTailScrollIndex(messageCount = 5, hasLoadOlderHeader = false))
        assertEquals(5, dmTailScrollIndex(messageCount = 5, hasLoadOlderHeader = true))
    }

    // =========================================================================
    // 4. Media Browser matching attachment index
    // =========================================================================

    @Test
    fun resolveMediaIndexForKind_selectsMatchingAttachmentInMixedMediaTweet() {
        val photo = MediaAttachment(id = "p1", type = MediaType.PHOTO, url = "https://pbs.twimg.com/media/p1.jpg")
        val video = MediaAttachment(id = "v1", type = MediaType.VIDEO, url = "https://video.twimg.com/v1.mp4")
        val gif = MediaAttachment(id = "g1", type = MediaType.GIF, url = "https://video.twimg.com/g1.mp4")

        val photoFirst = Tweet(
            id = "t1",
            author = XUser(id = "u1", handle = "alice", displayName = "Alice"),
            text = "Mixed",
            media = listOf(photo, video, gif),
        )
        assertEquals(0, resolveMediaIndexForKind(photoFirst, BrowseMediaKind.ALL))
        assertEquals(0, resolveMediaIndexForKind(photoFirst, BrowseMediaKind.IMAGES))
        assertEquals(1, resolveMediaIndexForKind(photoFirst, BrowseMediaKind.VIDEOS))

        val videoFirst = photoFirst.copy(media = listOf(video, photo))
        assertEquals(0, resolveMediaIndexForKind(videoFirst, BrowseMediaKind.VIDEOS))
        assertEquals(1, resolveMediaIndexForKind(videoFirst, BrowseMediaKind.IMAGES))

        val emptyMedia = photoFirst.copy(media = emptyList())
        assertEquals(0, resolveMediaIndexForKind(emptyMedia, BrowseMediaKind.VIDEOS))
    }
}
