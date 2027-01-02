package com.bennybar.luli_for_reddit

import androidx.media3.common.Player
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.core.net.ResponseCache
import com.bennybar.luli_for_reddit.data.XRepository
import com.bennybar.luli_for_reddit.feature.feed.ProfileTab
import com.bennybar.luli_for_reddit.feature.feed.visibleProfileTabs
import com.bennybar.luli_for_reddit.feature.media.resolveRepeatMode
import com.bennybar.luli_for_reddit.feature.post.computeMediaGridLayout
import com.bennybar.luli_for_reddit.feature.settings.formatCacheCapMb
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.settings.Settings
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class MediaShareAndCacheHardeningTest {

    @Test
    fun `data saver photo urls are detected as upgradable and rewrite cleanly to orig`() {
        val raw = "https://pbs.twimg.com/media/Gb12345.jpg"
        val saverFull = AdaptiveImageQualitySelector.imageUrlFor(raw, fullScreen = true, dataSaver = true)
        assertTrue(saverFull.contains("name=large"))
        assertTrue(AdaptiveImageQualitySelector.canUpgradeToFullRes(saverFull))

        val upgraded = AdaptiveImageQualitySelector.fullResolutionUrl(saverFull)
        assertTrue(upgraded.contains("name=orig"))
        assertFalse(AdaptiveImageQualitySelector.canUpgradeToFullRes(upgraded))

        val formatOnly = "https://pbs.twimg.com/media/Gb12345?format=png"
        assertTrue(AdaptiveImageQualitySelector.canUpgradeToFullRes(formatOnly))
        assertEquals(
            "https://pbs.twimg.com/media/Gb12345?format=png&name=orig",
            AdaptiveImageQualitySelector.fullResolutionUrl(formatOnly),
        )

        val nonTwitter = "https://example.com/photo.jpg"
        assertFalse(AdaptiveImageQualitySelector.canUpgradeToFullRes(nonTwitter))
        assertEquals(nonTwitter, AdaptiveImageQualitySelector.fullResolutionUrl(nonTwitter))
    }

    @Test
    fun `video upgrade detection distinguishes data saver stream from full HD mp4`() {
        val saver = "https://video.twimg.com/ext_tw_video/1/pu/vid/480x270/clip.mp4"
        val hd = "https://video.twimg.com/ext_tw_video/1/pu/vid/1280x720/clip.mp4"
        val hls = "https://video.twimg.com/ext_tw_video/1/pu/pl/master.m3u8"

        assertTrue(AdaptiveImageQualitySelector.canUpgradeVideo(saver, hd))
        assertFalse(AdaptiveImageQualitySelector.canUpgradeVideo(hd, hd))
        assertFalse(AdaptiveImageQualitySelector.canUpgradeVideo(saver, hls))
        assertFalse(AdaptiveImageQualitySelector.canUpgradeVideo(saver, null))
    }

    @Test
    fun `share card media grid computes valid non-overlapping tiles for 0 to 4+ images`() {
        val width = 880f

        val empty = computeMediaGridLayout(0, width)
        assertEquals(0f, empty.totalHeight, 0.01f)
        assertTrue(empty.tiles.isEmpty())

        val single = computeMediaGridLayout(1, width, firstAspect = 16f / 9f)
        assertEquals(1, single.tiles.size)
        assertEquals(width, single.tiles.first().width, 0.01f)
        assertTrue(single.totalHeight in 320f..880f)

        val pair = computeMediaGridLayout(2, width, gap = 10f)
        assertEquals(2, pair.tiles.size)
        assertTrue(pair.tiles[0].right < pair.tiles[1].left)
        assertEquals(width, pair.tiles[1].right, 0.01f)

        val trio = computeMediaGridLayout(3, width, gap = 10f)
        assertEquals(3, trio.tiles.size)
        assertEquals(trio.totalHeight, trio.tiles[0].height, 0.01f)
        assertTrue(trio.tiles[1].bottom < trio.tiles[2].top)
        assertEquals(trio.totalHeight, trio.tiles[2].bottom, 0.01f)

        val quad = computeMediaGridLayout(5, width, gap = 10f)
        assertEquals(4, quad.tiles.size)
        assertEquals(width, quad.tiles[3].right, 0.01f)
        assertEquals(quad.totalHeight, quad.tiles[3].bottom, 0.01f)
    }

    @Test
    fun `video repeat defaults to off for regular videos and stays on for GIFs`() {
        assertFalse(Settings().loopVideos)
        assertEquals(Player.REPEAT_MODE_OFF, resolveRepeatMode(isGif = false, repeatEnabled = false))
        assertEquals(Player.REPEAT_MODE_ONE, resolveRepeatMode(isGif = false, repeatEnabled = true))
        assertEquals(Player.REPEAT_MODE_ONE, resolveRepeatMode(isGif = true, repeatEnabled = false))
    }

    @Test
    fun `profile tabs hide premium-only highlights on free own profile`() {
        val freeSelf = visibleProfileTabs(isSelf = true, verifiedType = VerifiedType.NONE)
        assertFalse(ProfileTab.HIGHLIGHTS in freeSelf)
        assertTrue(ProfileTab.LIKES in freeSelf)

        val verifiedSelf = visibleProfileTabs(isSelf = true, verifiedType = VerifiedType.BLUE)
        assertTrue(ProfileTab.HIGHLIGHTS in verifiedSelf)
        assertTrue(ProfileTab.LIKES in verifiedSelf)

        val otherProfile = visibleProfileTabs(isSelf = false, verifiedType = VerifiedType.NONE)
        assertFalse(ProfileTab.HIGHLIGHTS in otherProfile)
        assertFalse(ProfileTab.LIKES in otherProfile)

        val verifiedOtherProfile = visibleProfileTabs(isSelf = false, verifiedType = VerifiedType.BLUE)
        assertTrue(ProfileTab.HIGHLIGHTS in verifiedOtherProfile)
        assertFalse(ProfileTab.LIKES in verifiedOtherProfile)
    }

    @Test
    fun `bookmarks disk cache persists and removes cleanly and cache cap formats properly`() = runBlocking {
        val tempDir = Files.createTempDirectory("ilay_bookmarks_cache_test").toFile()
        try {
            val cache = ResponseCache(tempDir)
            val key = XRepository.bookmarksCacheKey(userId = "42", cursor = null)
            val page = TimelinePage(
                tweets = listOf(
                    Tweet(
                        id = "1001",
                        author = XUser(id = "7", handle = "alice", displayName = "Alice"),
                        text = "Saved thread",
                    ),
                ),
                bottomCursor = "cursor_next",
            )
            cache.write(key, AppJson.encodeToString(page))
            val readElem = cache.read(key, maxAgeMillis = XRepository.BOOKMARKS_DISK_TTL_MS)
            assertNotNull(readElem)
            val decoded = AppJson.decodeFromJsonElement(TimelinePage.serializer(), readElem!!)
            assertEquals(1, decoded.tweets.size)
            assertEquals("1001", decoded.tweets.first().id)

            cache.remove(key)
            assertNull(cache.read(key, maxAgeMillis = XRepository.BOOKMARKS_DISK_TTL_MS))

            assertEquals("512 MB", formatCacheCapMb(512))
            assertEquals("1 GB", formatCacheCapMb(1024))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
