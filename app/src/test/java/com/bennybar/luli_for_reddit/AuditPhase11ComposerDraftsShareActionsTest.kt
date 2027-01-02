package com.bennybar.luli_for_reddit

import android.content.SharedPreferences
import com.bennybar.luli_for_reddit.core.compactNumber
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.feature.compose.ComposerAttachmentCandidate
import com.bennybar.luli_for_reddit.feature.compose.ComposerMediaKind
import com.bennybar.luli_for_reddit.feature.compose.MAX_COMPOSER_IMAGES
import com.bennybar.luli_for_reddit.feature.compose.classifyComposerMediaMime
import com.bennybar.luli_for_reddit.feature.compose.isSafeKeyboardMediaScheme
import com.bennybar.luli_for_reddit.feature.compose.mergeComposerAttachments
import com.bennybar.luli_for_reddit.feature.compose.normalizeComposerReplyHandle
import com.bennybar.luli_for_reddit.feature.post.MAX_SHARE_BITMAP_HEIGHT
import com.bennybar.luli_for_reddit.feature.post.buildShareCardPalette
import com.bennybar.luli_for_reddit.feature.post.clampQuotedMediaAspect
import com.bennybar.luli_for_reddit.feature.post.computeBoundedCardHeight
import com.bennybar.luli_for_reddit.state.ActionIntentTracker
import com.bennybar.luli_for_reddit.state.Drafts
import com.bennybar.luli_for_reddit.state.userScopedKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Phase 11 audit regression tests covering Composer attachment rules & IME scheme validation,
 * Drafts/UserScope Turkish-locale & concurrency hardening, viral Long count formatting,
 * Share-Post-as-Image OOM/NaN/alpha guards, and ActionCoordinator intent version tracking.
 */
class AuditPhase11ComposerDraftsShareActionsTest {

    // ---- 1. Keyboard Media Scheme Validation ----

    @Test
    fun keyboardMediaScheme_acceptsOnlyContentScheme() {
        assertTrue(isSafeKeyboardMediaScheme("content"))
        assertTrue(isSafeKeyboardMediaScheme("CONTENT"))
        assertTrue(isSafeKeyboardMediaScheme("Content"))

        assertFalse(isSafeKeyboardMediaScheme("file"))
        assertFalse(isSafeKeyboardMediaScheme("javascript"))
        assertFalse(isSafeKeyboardMediaScheme("http"))
        assertFalse(isSafeKeyboardMediaScheme("https"))
        assertFalse(isSafeKeyboardMediaScheme("data"))
        assertFalse(isSafeKeyboardMediaScheme(""))
        assertFalse(isSafeKeyboardMediaScheme(null))
    }

    // ---- 2. Composer Media Rules & Reply Handle Normalization ----

    @Test
    fun classifyComposerMediaMime_distinguishesVideoGifAndImage() {
        assertEquals(ComposerMediaKind.VIDEO, classifyComposerMediaMime("video/mp4"))
        assertEquals(ComposerMediaKind.VIDEO, classifyComposerMediaMime("  VIDEO/QUICKTIME "))
        assertEquals(ComposerMediaKind.GIF, classifyComposerMediaMime("image/gif"))
        assertEquals(ComposerMediaKind.GIF, classifyComposerMediaMime("Image/GIF"))
        assertEquals(ComposerMediaKind.IMAGE, classifyComposerMediaMime("image/jpeg"))
        assertEquals(ComposerMediaKind.IMAGE, classifyComposerMediaMime("image/webp"))
        assertEquals(ComposerMediaKind.IMAGE, classifyComposerMediaMime(null))
    }

    @Test
    fun mergeComposerAttachments_enforcesMaxFourPhotosAndDeduplicates() {
        val fivePhotos = (1..5).map { idx ->
            ComposerAttachmentCandidate("content://media/photo/$idx", ComposerMediaKind.IMAGE)
        }
        val res = mergeComposerAttachments(emptyList(), fivePhotos)
        assertEquals(MAX_COMPOSER_IMAGES, res.merged.size)
        assertNotNull(res.rejectedReason)

        // Duplicate URIs and blank URIs are ignored silently without rejecting.
        val dupRes = mergeComposerAttachments(
            existing = listOf(ComposerAttachmentCandidate("content://media/photo/1", ComposerMediaKind.IMAGE)),
            incoming = listOf(
                ComposerAttachmentCandidate("content://media/photo/1", ComposerMediaKind.IMAGE),
                ComposerAttachmentCandidate("   ", ComposerMediaKind.IMAGE),
                ComposerAttachmentCandidate("content://media/photo/2", ComposerMediaKind.IMAGE),
            ),
        )
        assertEquals(2, dupRes.merged.size)
        assertNull(dupRes.rejectedReason)
    }

    @Test
    fun mergeComposerAttachments_blocksMixingVideoOrGifWithPhotosOrSecondVideo() {
        val existingPhoto = listOf(ComposerAttachmentCandidate("content://media/p1", ComposerMediaKind.IMAGE))
        val incomingVideo = listOf(ComposerAttachmentCandidate("content://media/v1", ComposerMediaKind.VIDEO))
        val mixVideoIntoPhoto = mergeComposerAttachments(existingPhoto, incomingVideo)
        assertEquals(1, mixVideoIntoPhoto.merged.size)
        assertEquals(ComposerMediaKind.IMAGE, mixVideoIntoPhoto.merged.first().kind)
        assertNotNull(mixVideoIntoPhoto.rejectedReason)

        val incomingGif = listOf(ComposerAttachmentCandidate("content://media/g1", ComposerMediaKind.GIF))
        val mixGifIntoPhoto = mergeComposerAttachments(existingPhoto, incomingGif)
        assertEquals(1, mixGifIntoPhoto.merged.size)
        assertNotNull(mixGifIntoPhoto.rejectedReason)

        val existingVideo = listOf(ComposerAttachmentCandidate("content://media/v1", ComposerMediaKind.VIDEO))
        val photoAfterVideo = mergeComposerAttachments(
            existing = existingVideo,
            incoming = listOf(ComposerAttachmentCandidate("content://media/p2", ComposerMediaKind.IMAGE)),
        )
        assertEquals(1, photoAfterVideo.merged.size)
        assertEquals(ComposerMediaKind.VIDEO, photoAfterVideo.merged.first().kind)
        assertNotNull(photoAfterVideo.rejectedReason)

        val secondVideo = mergeComposerAttachments(
            existing = existingVideo,
            incoming = listOf(ComposerAttachmentCandidate("content://media/v2", ComposerMediaKind.VIDEO)),
        )
        assertEquals(1, secondVideo.merged.size)
        assertNotNull(secondVideo.rejectedReason)
    }

    @Test
    fun normalizeComposerReplyHandle_trimsAndStripsAtPrefix() {
        assertEquals("jack", normalizeComposerReplyHandle("  @jack  "))
        assertEquals("jack", normalizeComposerReplyHandle("jack"))
        assertNull(normalizeComposerReplyHandle("@"))
        assertNull(normalizeComposerReplyHandle("   "))
        assertNull(normalizeComposerReplyHandle(null))
    }

    // ---- 3. Drafts & UserScope Turkish-Locale & Concurrency Hardening ----

    @Test
    fun draftsAndUserScope_useLocaleUsSafelyUnderTurkishLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            val prefs = Prefs(Phase11InMemorySharedPreferences())
            assertEquals("draft_compose_ilay_admin", userScopedKey(prefs, "@ILAY_ADMIN", "draft_compose"))

            var activeUser = "@ILAY_ADMIN"
            val drafts = Drafts(prefs) { activeUser }
            drafts.save("compose_post", "Hello from Turkish locale")

            assertEquals("Hello from Turkish locale", drafts.get("compose_post"))
            val listed = drafts.list()
            assertEquals(1, listed.size)
            assertEquals("compose_post", listed.first().key)

            drafts.setSending("compose_post", "@ILAY_ADMIN", true)
            assertTrue(drafts.isSending("compose_post", "ilay_admin"))
            drafts.setSending("compose_post", "ilay_admin", false)
            assertFalse(drafts.isSending("compose_post", "@ILAY_ADMIN"))

            drafts.clear("compose_post", "ilay_admin")
            assertNull(drafts.get("compose_post"))
            assertTrue(drafts.list().isEmpty())
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun draftsSendingSet_isThreadSafeAcrossConcurrentAccountToggles() {
        val prefs = Prefs(Phase11InMemorySharedPreferences())
        val drafts = Drafts(prefs) { "alice" }
        val pool = Executors.newFixedThreadPool(4)
        val error = AtomicReference<Throwable?>(null)
        val latch = CountDownLatch(4)
        try {
            repeat(4) { worker ->
                pool.submit {
                    try {
                        val user = "user_$worker"
                        repeat(200) { i ->
                            val key = "reply_$i"
                            drafts.setSending(key, user, true)
                            assertTrue(drafts.isSending(key, user))
                            drafts.setSending(key, user, false)
                            assertFalse(drafts.isSending(key, user))
                        }
                    } catch (t: Throwable) {
                        error.compareAndSet(null, t)
                    } finally {
                        latch.countDown()
                    }
                }
            }
            assertTrue(latch.await(10, TimeUnit.SECONDS))
            assertNull("Unexpected concurrent Drafts error: ${error.get()}", error.get())
        } finally {
            pool.shutdownNow()
        }
    }

    // ---- 4. Compact Number Formatting for Viral Long Counts ----

    @Test
    fun compactNumberAndFormatCount_formatBillionScaleLongWithoutIntOverflow() {
        assertEquals("2.5B", compactNumber(2_500_000_000L))
        assertEquals("1.0B", formatCount(1_000_000_000L))
        assertEquals("2.2B", formatCount(Int.MAX_VALUE.toLong() + 100_000_000L))
        assertEquals("1.5M", compactNumber(1_500_000L))
        assertEquals("12.3k", compactNumber(12_300L))
        assertEquals("999", compactNumber(999L))
        assertEquals("0", compactNumber(0L))
    }

    // ---- 5. Share-Post-as-Image Guards ----

    @Test
    fun clampQuotedMediaAspect_guardsNonFiniteAndNonPositiveValues() {
        val defaultAspect = 16f / 9f
        assertEquals(defaultAspect, clampQuotedMediaAspect(Float.NaN), 1e-4f)
        assertEquals(defaultAspect, clampQuotedMediaAspect(Float.POSITIVE_INFINITY), 1e-4f)
        assertEquals(defaultAspect, clampQuotedMediaAspect(Float.NEGATIVE_INFINITY), 1e-4f)
        assertEquals(defaultAspect, clampQuotedMediaAspect(0f), 1e-4f)
        assertEquals(defaultAspect, clampQuotedMediaAspect(-2.5f), 1e-4f)

        assertEquals(1.1f, clampQuotedMediaAspect(0.4f), 1e-4f)
        assertEquals(2.1f, clampQuotedMediaAspect(5.0f), 1e-4f)
        assertEquals(1.5f, clampQuotedMediaAspect(1.5f), 1e-4f)
    }

    @Test
    fun computeBoundedCardHeight_clampsExtremeAndNonFiniteHeights() {
        val bounded = computeBoundedCardHeight(outerPad = 48, innerPad = 52, contentHeight = 20_000f)
        assertEquals(MAX_SHARE_BITMAP_HEIGHT, bounded)

        val nanHeight = computeBoundedCardHeight(outerPad = 48, innerPad = 52, contentHeight = Float.NaN)
        assertEquals(48 * 2 + 52 * 2 + 1, nanHeight)

        val normalHeight = computeBoundedCardHeight(outerPad = 48, innerPad = 52, contentHeight = 800f)
        assertEquals(1000, normalHeight)
    }

    @Test
    fun buildShareCardPalette_enforcesOpaqueAlphaOnSeedColor() {
        val transparentSeed = 0x001D9BF0
        val light = buildShareCardPalette(dark = false, amoled = false, seedColor = transparentSeed)
        val dark = buildShareCardPalette(dark = true, amoled = false, seedColor = transparentSeed)
        val amoled = buildShareCardPalette(dark = true, amoled = true, seedColor = transparentSeed)

        assertEquals(0xFF, (light.accent ushr 24) and 0xFF)
        assertEquals(0xFF1D9BF0.toInt(), light.accent)
        assertEquals(0xFF, (dark.accent ushr 24) and 0xFF)
        assertEquals(0xFF, (amoled.accent ushr 24) and 0xFF)

        val defaultLight = buildShareCardPalette(dark = false, amoled = false, seedColor = 0)
        assertEquals(0xFF6750A4.toInt(), defaultLight.accent)
    }

    // ---- 6. Action Coordinator Intent Version Tracking ----

    @Test
    fun actionIntentTracker_suppressesStaleRollbacksAndPrunesIdleKeys() {
        val tracker = ActionIntentTracker()

        val v1 = tracker.nextVersion("like:123")
        assertTrue(tracker.isLatest("like:123", v1))
        assertEquals(1, tracker.trackedKeyCount())

        // Rapid second tap supersedes v1.
        val v2 = tracker.nextVersion("like:123")
        assertFalse(tracker.isLatest("like:123", v1))
        assertTrue(tracker.isLatest("like:123", v2))

        // Completing stale v1 must NOT prune v2.
        tracker.complete("like:123", v1)
        assertTrue(tracker.isLatest("like:123", v2))
        assertEquals(1, tracker.trackedKeyCount())

        // Completing latest v2 prunes the idle key.
        tracker.complete("like:123", v2)
        assertEquals(0, tracker.trackedKeyCount())
        assertFalse(tracker.isLatest("like:123", v2))
    }

    @Test
    fun actionIntentTracker_clearInvalidatesAllInFlightVersionsOnAccountSwitch() {
        val tracker = ActionIntentTracker()
        val vLike = tracker.nextVersion("like:1")
        val vFollow = tracker.nextVersion("follow:userA")
        assertEquals(2, tracker.trackedKeyCount())

        tracker.clear()

        assertEquals(0, tracker.trackedKeyCount())
        assertFalse(tracker.isLatest("like:1", vLike))
        assertFalse(tracker.isLatest("follow:userA", vFollow))
    }

    private class Phase11InMemorySharedPreferences : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = synchronized(map) { LinkedHashMap(map) }
        override fun getString(key: String?, defValue: String?): String? =
            synchronized(map) { (map[key] as? String) ?: defValue }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            synchronized(map) { (map[key] as? MutableSet<String>) ?: defValues }
        override fun getInt(key: String?, defValue: Int): Int =
            synchronized(map) { (map[key] as? Int) ?: defValue }
        override fun getLong(key: String?, defValue: Long): Long =
            synchronized(map) { (map[key] as? Long) ?: defValue }
        override fun getFloat(key: String?, defValue: Float): Float =
            synchronized(map) { (map[key] as? Float) ?: defValue }
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            synchronized(map) { (map[key] as? Boolean) ?: defValue }
        override fun contains(key: String?): Boolean = synchronized(map) { map.containsKey(key) }
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val ops = mutableListOf<() -> Unit>()
            override fun putString(key: String?, value: String?) = apply { ops += { if (key != null) map[key] = value } }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { ops += { if (key != null) map[key] = values } }
            override fun putInt(key: String?, value: Int) = apply { ops += { if (key != null) map[key] = value } }
            override fun putLong(key: String?, value: Long) = apply { ops += { if (key != null) map[key] = value } }
            override fun putFloat(key: String?, value: Float) = apply { ops += { if (key != null) map[key] = value } }
            override fun putBoolean(key: String?, value: Boolean) = apply { ops += { if (key != null) map[key] = value } }
            override fun remove(key: String?) = apply { ops += { if (key != null) map.remove(key) } }
            override fun clear() = apply { ops += { map.clear() } }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() { synchronized(map) { ops.forEach { it() } } }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
