package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.feature.compose.computeComposerCharRing
import com.bennybar.luli_for_reddit.feature.feed.ProfileTab
import com.bennybar.luli_for_reddit.feature.feed.visibleProfileTabs
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.ui.theme.effectiveDensityFontScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiUxMd3eAuditTest {

    @Test
    fun `effectiveDensityFontScale combines system font scale with app text scale and clamps safely`() {
        assertEquals(1.0f, effectiveDensityFontScale(1.0f, 1.0), 1e-5f)
        assertEquals(1.5f, effectiveDensityFontScale(1.5f, 1.0), 1e-5f)
        assertEquals(1.65f, effectiveDensityFontScale(1.5f, 1.1), 1e-5f)
        assertEquals(2.0f, effectiveDensityFontScale(2.0f, 1.25), 1e-5f)
        assertEquals(0.75f, effectiveDensityFontScale(0.5f, 0.8), 1e-5f)
        assertEquals(1.2f, effectiveDensityFontScale(Float.NaN, 1.2), 1e-5f)
        assertEquals(1.0f, effectiveDensityFontScale(0f, Double.NaN), 1e-5f)
    }

    @Test
    fun `visibleProfileTabs hides Highlights for non-verified accounts on both self and other profiles`() {
        assertFalse(ProfileTab.HIGHLIGHTS in visibleProfileTabs(isSelf = true, verifiedType = VerifiedType.NONE))
        assertFalse(ProfileTab.HIGHLIGHTS in visibleProfileTabs(isSelf = false, verifiedType = VerifiedType.NONE))
        assertTrue(ProfileTab.HIGHLIGHTS in visibleProfileTabs(isSelf = true, verifiedType = VerifiedType.BLUE))
        assertTrue(ProfileTab.HIGHLIGHTS in visibleProfileTabs(isSelf = false, verifiedType = VerifiedType.GOLD))
        assertTrue(ProfileTab.HIGHLIGHTS in visibleProfileTabs(isSelf = false, verifiedType = VerifiedType.GREY))
        assertTrue(ProfileTab.LIKES in visibleProfileTabs(isSelf = true, verifiedType = VerifiedType.NONE))
        assertFalse(ProfileTab.LIKES in visibleProfileTabs(isSelf = false, verifiedType = VerifiedType.BLUE))
    }

    @Test
    fun `computeComposerCharRing tracks progress and warning or overflow thresholds accurately`() {
        val empty = computeComposerCharRing(0, 280)
        assertEquals(0f, empty.progress, 1e-5f)
        assertEquals(280, empty.remaining)
        assertFalse(empty.showNumber)
        assertFalse(empty.isWarning)
        assertFalse(empty.isOverLimit)

        val comfortable = computeComposerCharRing(249, 280)
        assertEquals(31, comfortable.remaining)
        assertFalse(comfortable.showNumber)
        assertFalse(comfortable.isWarning)
        assertFalse(comfortable.isOverLimit)

        val warningEdge = computeComposerCharRing(250, 280)
        assertEquals(30, warningEdge.remaining)
        assertTrue(warningEdge.showNumber)
        assertTrue(warningEdge.isWarning)
        assertFalse(warningEdge.isOverLimit)

        val exactLimit = computeComposerCharRing(280, 280)
        assertEquals(1f, exactLimit.progress, 1e-5f)
        assertEquals(0, exactLimit.remaining)
        assertTrue(exactLimit.showNumber)
        assertTrue(exactLimit.isWarning)
        assertFalse(exactLimit.isOverLimit)

        val overLimit = computeComposerCharRing(300, 280)
        assertEquals(1f, overLimit.progress, 1e-5f)
        assertEquals(-20, overLimit.remaining)
        assertTrue(overLimit.showNumber)
        assertFalse(overLimit.isWarning)
        assertTrue(overLimit.isOverLimit)
    }
}
