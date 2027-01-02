package com.bennybar.luli_for_reddit

import androidx.compose.ui.geometry.Offset
import com.bennybar.luli_for_reddit.feature.feed.formatFocalTimestamp
import com.bennybar.luli_for_reddit.feature.feed.safeMediaAspect
import com.bennybar.luli_for_reddit.feature.media.ActiveExportGuard
import com.bennybar.luli_for_reddit.feature.media.clampPan
import com.bennybar.luli_for_reddit.feature.media.computeGrowScale
import com.bennybar.luli_for_reddit.feature.media.computeZoomOffsetFor
import com.bennybar.luli_for_reddit.feature.media.inferExtension
import com.bennybar.luli_for_reddit.feature.media.safeVideoAspect
import com.bennybar.luli_for_reddit.feature.media.scrubberFraction
import com.bennybar.luli_for_reddit.feature.media.videoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class AuditPhase12CardsVideoMediaTest {

    // ── safeMediaAspect ───────────────────────────────────────────────────────

    @Test
    fun safeMediaAspect_rejectsInvalidAndNonPositiveInputsWithFallback() {
        val fallback = 16f / 9f
        assertEquals(fallback, safeMediaAspect(Float.NaN), 1e-4f)
        assertEquals(fallback, safeMediaAspect(Float.POSITIVE_INFINITY), 1e-4f)
        assertEquals(fallback, safeMediaAspect(Float.NEGATIVE_INFINITY), 1e-4f)
        assertEquals(fallback, safeMediaAspect(0f), 1e-4f)
        assertEquals(fallback, safeMediaAspect(-1.5f), 1e-4f)
    }

    @Test
    fun safeMediaAspect_clampsValidValuesWithinBounds() {
        assertEquals(0.65f, safeMediaAspect(0.1f), 1e-4f)
        assertEquals(2.0f, safeMediaAspect(5.0f), 1e-4f)
        assertEquals(1.25f, safeMediaAspect(1.25f), 1e-4f)
        assertEquals(1.0f, safeMediaAspect(Float.NaN, fallback = 1.0f), 1e-4f)
    }

    // ── formatFocalTimestamp ──────────────────────────────────────────────────

    @Test
    fun formatFocalTimestamp_returnsEmptyForNonPositiveEpochAndFormattedForValid() {
        assertEquals("", formatFocalTimestamp(0L))
        assertEquals("", formatFocalTimestamp(-1_000L))
        val formatted = formatFocalTimestamp(1_700_000_000_000L)
        assertTrue("Expected non-blank formatted timestamp", formatted.isNotBlank())
        assertTrue("Expected bullet separator in focal timestamp", formatted.contains("·"))
    }

    // ── safeVideoAspect ───────────────────────────────────────────────────────

    @Test
    fun safeVideoAspect_guardsZeroNegativeAndNonFiniteInputs() {
        assertEquals(0f, safeVideoAspect(0, 1080, 1f), 1e-4f)
        assertEquals(0f, safeVideoAspect(1920, 0, 1f), 1e-4f)
        assertEquals(0f, safeVideoAspect(-1920, 1080, 1f), 1e-4f)
        assertEquals(0f, safeVideoAspect(1920, 1080, 0f), 1e-4f)
        assertEquals(0f, safeVideoAspect(1920, 1080, -1f), 1e-4f)
        assertEquals(0f, safeVideoAspect(1920, 1080, Float.NaN), 1e-4f)
        assertEquals(0f, safeVideoAspect(1920, 1080, Float.POSITIVE_INFINITY), 1e-4f)
    }

    @Test
    fun safeVideoAspect_computesStandardAndAnamorphicRatios() {
        assertEquals(16f / 9f, safeVideoAspect(1920, 1080, 1f), 1e-4f)
        assertEquals(16f / 9f, safeVideoAspect(1440, 1080, 4f / 3f), 1e-4f)
    }

    // ── scrubberFraction ──────────────────────────────────────────────────────

    @Test
    fun scrubberFraction_returnsNullOnInvalidWidthOrCoordinateAndClampsValidRange() {
        assertNull(scrubberFraction(50f, 0))
        assertNull(scrubberFraction(50f, -100))
        assertNull(scrubberFraction(Float.NaN, 200))
        assertNull(scrubberFraction(Float.POSITIVE_INFINITY, 200))

        assertEquals(0f, scrubberFraction(-25f, 200)!!, 1e-4f)
        assertEquals(0.5f, scrubberFraction(100f, 200)!!, 1e-4f)
        assertEquals(1f, scrubberFraction(350f, 200)!!, 1e-4f)
    }

    // ── clampPan ──────────────────────────────────────────────────────────────

    @Test
    fun clampPan_handlesUnzoomedOrInvalidInputsWithoutThrowing() {
        assertEquals(Offset.Zero, clampPan(Offset(100f, 100f), zoom = 1f, width = 1000f, height = 2000f))
        assertEquals(Offset.Zero, clampPan(Offset(100f, 100f), zoom = 0.9999f, width = 1000f, height = 2000f))
        assertEquals(Offset.Zero, clampPan(Offset(100f, 100f), zoom = Float.NaN, width = 1000f, height = 2000f))
        assertEquals(Offset.Zero, clampPan(Offset(100f, 100f), zoom = 2f, width = 0f, height = 2000f))
        assertEquals(Offset.Zero, clampPan(Offset(100f, 100f), zoom = 2f, width = 1000f, height = -5f))
        assertEquals(Offset.Zero, clampPan(Offset(Float.NaN, Float.POSITIVE_INFINITY), zoom = 2f, width = 1000f, height = 2000f))
    }

    @Test
    fun clampPan_clampsSymmetricallyWhenZoomedIn() {
        // At zoom = 2f, maxX = width * 0.5 = 500f, maxY = height * 0.5 = 1000f
        val clamped = clampPan(Offset(900f, -1500f), zoom = 2f, width = 1000f, height = 2000f)
        assertEquals(500f, clamped.x, 1e-4f)
        assertEquals(-1000f, clamped.y, 1e-4f)

        val inside = clampPan(Offset(-120f, 340f), zoom = 2f, width = 1000f, height = 2000f)
        assertEquals(-120f, inside.x, 1e-4f)
        assertEquals(340f, inside.y, 1e-4f)
    }

    // ── videoTime ─────────────────────────────────────────────────────────────

    @Test
    fun videoTime_formatsAsciiDigitsEvenUnderArabicLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            assertEquals("00:00", videoTime(-5000L))
            assertEquals("01:05", videoTime(65_000L))
            assertEquals("1:01:01", videoTime(3_661_000L))
        } finally {
            Locale.setDefault(prev)
        }
    }

    // ── computeZoomOffsetFor ──────────────────────────────────────────────────

    @Test
    fun computeZoomOffsetFor_guardsZeroScaleAndNonFiniteInputs() {
        val center = Offset(500f, 500f)
        val pivot = Offset(600f, 400f)
        assertEquals(Offset.Zero, computeZoomOffsetFor(pivot, center, fromScale = 0f, toScale = 2f, currentOffset = Offset.Zero))
        assertEquals(Offset.Zero, computeZoomOffsetFor(pivot, center, fromScale = -1f, toScale = 2f, currentOffset = Offset.Zero))
        assertEquals(Offset.Zero, computeZoomOffsetFor(pivot, center, fromScale = Float.NaN, toScale = 2f, currentOffset = Offset.Zero))
        assertEquals(Offset.Zero, computeZoomOffsetFor(Offset(Float.NaN, 0f), center, fromScale = 1f, toScale = 2f, currentOffset = Offset.Zero))
        assertEquals(Offset.Zero, computeZoomOffsetFor(pivot, center, fromScale = 1f, toScale = Float.POSITIVE_INFINITY, currentOffset = Offset.Zero))
    }

    @Test
    fun computeZoomOffsetFor_preservesPivotMathOnValidScale() {
        val center = Offset(500f, 500f)
        val pivot = Offset(600f, 400f) // delta from center = (+100, -100)
        // Scaling 1f -> 2f with currentOffset = (0, 0) yields (-100, +100)
        val offset = computeZoomOffsetFor(pivot, center, fromScale = 1f, toScale = 2f, currentOffset = Offset.Zero)
        assertEquals(-100f, offset.x, 1e-4f)
        assertEquals(100f, offset.y, 1e-4f)
    }

    // ── computeGrowScale ──────────────────────────────────────────────────────

    @Test
    fun computeGrowScale_returnsNullOnZeroNegativeOrNonFiniteInputs() {
        assertNull(computeGrowScale(0f, 100f, 1000f, 2000f, 1.5f))
        assertNull(computeGrowScale(100f, 0f, 1000f, 2000f, 1.5f))
        assertNull(computeGrowScale(100f, 100f, 0f, 2000f, 1.5f))
        assertNull(computeGrowScale(100f, 100f, 1000f, -10f, 1.5f))
        assertNull(computeGrowScale(100f, 100f, 1000f, 2000f, 0f))
        assertNull(computeGrowScale(100f, 100f, 1000f, 2000f, Float.NaN))
        assertNull(computeGrowScale(Float.POSITIVE_INFINITY, 100f, 1000f, 2000f, 1.5f))
    }

    @Test
    fun computeGrowScale_returnsFinitePositiveCoverScaleForValidInputs() {
        // Layer 1000x2000 (aspect 0.5), media aspect 1.0 -> fit is 1000x1000.
        // Spot 250x500 -> max(250/1000, 500/1000) = 0.5f.
        val scale = computeGrowScale(spotW = 250f, spotH = 500f, layerW = 1000f, layerH = 2000f, aspect = 1f)
        assertNotNull(scale)
        assertEquals(0.5f, scale!!, 1e-4f)
    }

    // ── ActiveExportGuard ─────────────────────────────────────────────────────

    @Test
    fun activeExportGuard_deduplicatesKeysAndReleasesCleanly() {
        val guard = ActiveExportGuard()
        assertEquals(0, guard.activeCount())
        assertTrue(guard.tryAcquire("https://example.com/a.jpg"))
        assertFalse(guard.tryAcquire("https://example.com/a.jpg"))
        assertTrue(guard.tryAcquire("https://example.com/b.jpg"))
        assertEquals(2, guard.activeCount())

        guard.release("https://example.com/a.jpg")
        assertEquals(1, guard.activeCount())
        assertTrue(guard.tryAcquire("https://example.com/a.jpg"))

        guard.release("https://example.com/a.jpg")
        guard.release("https://example.com/b.jpg")
        assertEquals(0, guard.activeCount())
    }

    @Test
    fun activeExportGuard_isThreadSafeUnderConcurrentAcquires() {
        val guard = ActiveExportGuard()
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val wins = AtomicInteger(0)
        try {
            repeat(threads) {
                pool.submit {
                    try {
                        start.await()
                        if (guard.tryAcquire("same-media-key")) {
                            wins.incrementAndGet()
                        }
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            done.await()
            assertEquals(1, wins.get())
            assertEquals(1, guard.activeCount())
        } finally {
            pool.shutdownNow()
        }
    }

    // ── inferExtension ────────────────────────────────────────────────────────

    @Test
    fun inferExtension_isLocaleSafeUnderTurkishLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals("gif", inferExtension("https://pbs.twimg.com/media/abc?FORMAT=GIF&name=orig", isVideo = false))
            assertEquals("gif", inferExtension("https://pbs.twimg.com/media/abc.GIF", isVideo = false))
            assertEquals("mp4", inferExtension("https://video.twimg.com/ext_tw_video/123/pl/MASTER.M3U8", isVideo = true))
            assertEquals("jpg", inferExtension("https://pbs.twimg.com/media/noext", isVideo = false))
        } finally {
            Locale.setDefault(prev)
        }
    }
}
