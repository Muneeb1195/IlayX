package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.feature.about.InAppUpdateManager
import com.bennybar.luli_for_reddit.feature.digest.aggregateDigestSources
import com.bennybar.luli_for_reddit.feature.inbox.InboxNotifications
import com.bennybar.luli_for_reddit.feature.post.AiService
import com.bennybar.luli_for_reddit.feature.reminders.buildReminderNotificationTitle
import com.bennybar.luli_for_reddit.feature.reminders.reminderWorkName
import com.bennybar.luli_for_reddit.feature.reminders.resolveSafeReminderPermalink
import com.bennybar.luli_for_reddit.feature.web.shouldAutoRecoverWebViewCrash
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.state.ContentFilters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Audit Phase 5 verification suite covering secondary features and background flows:
 * In-App Updater auto-check throttling and generation guards, Post Reminders unique naming &
 * safe permalink resolution, Background Inbox DM seeding & bounded retry logic,
 * Daily Digest source aggregation, AI structured content-part parsing, blocked-account filtering,
 * and X Web renderer crash auto-recovery limits.
 */
class AuditPhase5SecondaryAndBackgroundTest {

    private fun sampleTweet(id: String, handle: String = "alice") = Tweet(
        id = id,
        author = XUser(id = "u_$handle", handle = handle, displayName = handle),
        text = "Tweet $id",
    )

    // =========================================================================
    // 1. In-App Updater guards
    // =========================================================================

    @Test
    fun shouldRecordAutoCheckTimestamp_onlyRecordsWhenFetchSucceeded() {
        assertTrue(InAppUpdateManager.shouldRecordAutoCheckTimestamp(fetchSucceeded = true))
        assertFalse(InAppUpdateManager.shouldRecordAutoCheckTimestamp(fetchSucceeded = false))
    }

    @Test
    fun shouldApplyGeneration_rejectsStaleGenerations() {
        assertTrue(InAppUpdateManager.shouldApplyGeneration(currentGeneration = 4, requestGeneration = 4))
        assertFalse(InAppUpdateManager.shouldApplyGeneration(currentGeneration = 5, requestGeneration = 4))
        assertFalse(InAppUpdateManager.shouldApplyGeneration(currentGeneration = 2, requestGeneration = 3))
    }

    // =========================================================================
    // 2. Post Reminders
    // =========================================================================

    @Test
    fun reminderWorkName_isStableAndTrimmedPerTweet() {
        assertEquals("reminder_12345", reminderWorkName("12345"))
        assertEquals("reminder_12345", reminderWorkName("  12345  "))
    }

    @Test
    fun buildReminderNotificationTitle_formatsHandleCleanlyWithoutDoubleAt() {
        assertEquals("Reminder: @alice", buildReminderNotificationTitle("alice"))
        assertEquals("Reminder: @alice", buildReminderNotificationTitle(" @alice "))
        assertEquals("Post reminder", buildReminderNotificationTitle(""))
        assertEquals("Post reminder", buildReminderNotificationTitle(" @ "))
    }

    @Test
    fun resolveSafeReminderPermalink_preservesTrustedXUrlsAndRejectsUntrustedHosts() {
        assertEquals(
            "https://x.com/alice/status/99",
            resolveSafeReminderPermalink("https://x.com/alice/status/99", "alice", "99"),
        )
        assertEquals(
            "https://twitter.com/alice/status/99",
            resolveSafeReminderPermalink("https://twitter.com/alice/status/99", "alice", "99"),
        )
        // Untrusted host or non-HTTPS scheme falls back to safe x.com URL
        assertEquals(
            "https://x.com/alice/status/99",
            resolveSafeReminderPermalink("https://evil.example.com/alice/status/99", "@alice", "99"),
        )
        assertEquals(
            "https://x.com/alice/status/99",
            resolveSafeReminderPermalink("javascript:alert(1)", "alice", "99"),
        )
        assertEquals(
            "https://x.com/i/status/99",
            resolveSafeReminderPermalink("", "", "99"),
        )
    }

    // =========================================================================
    // 3. Background Inbox Poller
    // =========================================================================

    @Test
    fun evaluateDmNotification_seedsEmptyInboxAndNotifiesFirstRealDm() {
        // Initial poll with no unread DMs seeds EMPTY_DM_SEED_MARKER without notifying
        val (seedMarker, shouldNotifyEmpty) = InboxNotifications.evaluateDmNotification(
            lastMarker = null,
            unreadConvoId = null,
            unreadTimestampMs = 0L,
        )
        assertEquals(InboxNotifications.EMPTY_DM_SEED_MARKER, seedMarker)
        assertFalse(shouldNotifyEmpty)

        // First genuine unread DM arriving later MUST notify
        val (dmMarker, shouldNotifyFirst) = InboxNotifications.evaluateDmNotification(
            lastMarker = seedMarker,
            unreadConvoId = "convo-1",
            unreadTimestampMs = 1_700_000_000_000L,
        )
        assertEquals("convo-1:1700000000000", dmMarker)
        assertTrue(shouldNotifyFirst)

        // Same DM on next poll is suppressed
        val (sameMarker, shouldNotifyDup) = InboxNotifications.evaluateDmNotification(
            lastMarker = dmMarker,
            unreadConvoId = "convo-1",
            unreadTimestampMs = 1_700_000_000_000L,
        )
        assertEquals(dmMarker, sameMarker)
        assertFalse(shouldNotifyDup)
    }

    @Test
    fun evaluateDmNotification_initialPollWithExistingUnreadSuppressesBacklogSpam() {
        val (marker, shouldNotify) = InboxNotifications.evaluateDmNotification(
            lastMarker = null,
            unreadConvoId = "convo-old",
            unreadTimestampMs = 1_600_000_000_000L,
        )
        assertEquals("convo-old:1600000000000", marker)
        assertFalse(shouldNotify)

        // Newer message in same conversation notifies
        val (nextMarker, shouldNotifyNewer) = InboxNotifications.evaluateDmNotification(
            lastMarker = marker,
            unreadConvoId = "convo-old",
            unreadTimestampMs = 1_600_000_060_000L,
        )
        assertEquals("convo-old:1600000060000", nextMarker)
        assertTrue(shouldNotifyNewer)
    }

    @Test
    fun shouldRetryInboxPoll_boundsRetriesAndStopsImmediatelyOnAuthError() {
        assertTrue(InboxNotifications.shouldRetryInboxPoll(runAttemptCount = 0, isAuthError = false))
        assertTrue(InboxNotifications.shouldRetryInboxPoll(runAttemptCount = 2, isAuthError = false))
        assertFalse(InboxNotifications.shouldRetryInboxPoll(runAttemptCount = 3, isAuthError = false))
        assertFalse(InboxNotifications.shouldRetryInboxPoll(runAttemptCount = 0, isAuthError = true))
    }

    // =========================================================================
    // 4. Daily Digest source aggregation
    // =========================================================================

    @Test
    fun aggregateDigestSources_failsOnlyWhenEverySourceFails() {
        val ioErr = IOException("offline")
        val allFailed = aggregateDigestSources(
            listOf(Result.failure(ioErr), Result.failure(IllegalStateException("timeout"))),
        )
        assertTrue(allFailed.isFailure)
        assertEquals("offline", allFailed.exceptionOrNull()?.message)

        val partialSuccess = aggregateDigestSources(
            listOf(
                Result.failure(ioErr),
                Result.success(listOf(sampleTweet("1"), sampleTweet("2"))),
                Result.success(listOf(sampleTweet("2"), sampleTweet("3"))),
            ),
        )
        assertTrue(partialSuccess.isSuccess)
        assertEquals(listOf("1", "2", "3"), partialSuccess.getOrThrow().map { it.id })

        val emptySuccess = aggregateDigestSources(listOf(Result.success(emptyList())))
        assertTrue(emptySuccess.isSuccess)
        assertTrue(emptySuccess.getOrThrow().isEmpty())
    }

    // =========================================================================
    // 5. AI response content parsing
    // =========================================================================

    @Test
    fun replyText_supportsPlainStringAndStructuredContentArray() {
        val plain = AppJson.parseToJsonElement(
            """{"choices":[{"message":{"content":"  Hello summary  "}}]}""",
        )
        assertEquals("Hello summary", AiService.replyText(plain))

        val arrayParts = AppJson.parseToJsonElement(
            """{"choices":[{"message":{"content":[{"type":"text","text":"First point."},{"type":"text","text":"Second point."}]}}]}""",
        )
        assertEquals("First point.\nSecond point.", AiService.replyText(arrayParts))

        val empty = AppJson.parseToJsonElement("""{"choices":[]}""")
        assertEquals("", AiService.replyText(empty))
        assertEquals("", AiService.replyText(null))
    }

    // =========================================================================
    // 6. Content filters blocked accounts & X Web crash recovery
    // =========================================================================

    @Test
    fun contentFilters_blockedHandlesHidePostsEvenOnProfileView() {
        val filters = ContentFilters(
            mutedHandles = listOf("muteduser"),
            blockedHandles = listOf("blockeduser"),
        )
        val blockedTweet = sampleTweet("10", handle = "blockeduser")
        val mutedTweet = sampleTweet("11", handle = "muteduser")

        assertTrue(filters.hides(blockedTweet, viewingHandle = "blockeduser"))
        assertFalse(filters.hides(mutedTweet, viewingHandle = "muteduser"))
        assertTrue(filters.hides(mutedTweet, viewingHandle = null))
    }

    @Test
    fun shouldAutoRecoverWebViewCrash_capsAutoReloadAtTwoCrashes() {
        assertTrue(shouldAutoRecoverWebViewCrash(1))
        assertTrue(shouldAutoRecoverWebViewCrash(2))
        assertFalse(shouldAutoRecoverWebViewCrash(3))
        assertFalse(shouldAutoRecoverWebViewCrash(5))
    }
}
