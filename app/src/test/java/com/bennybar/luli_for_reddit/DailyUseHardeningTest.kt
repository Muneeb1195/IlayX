package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.feature.media.inferExtension
import com.bennybar.luli_for_reddit.feature.media.mimeFor
import com.bennybar.luli_for_reddit.feature.media.resolveRepeatMode
import com.bennybar.luli_for_reddit.feature.media.savedFileName
import com.bennybar.luli_for_reddit.ui.theme.XActionColors
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.media3.common.Player
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyUseHardeningTest {

    @Test
    fun inferExtension_handlesXFormatQueryAndFallbacks() {
        assertEquals(
            "png",
            inferExtension("https://pbs.twimg.com/media/GJ123abc?format=png&name=orig", isVideo = false),
        )
        assertEquals(
            "webp",
            inferExtension("https://pbs.twimg.com/media/GJ123abc?name=large&format=WEBP", isVideo = false),
        )
        assertEquals(
            "jpg",
            inferExtension("https://pbs.twimg.com/media/GJ123abc?format=jpg&name=4096x4096", isVideo = false),
        )
        assertEquals(
            "mp4",
            inferExtension("https://video.twimg.com/ext_tw_video/123/pu/vid/720x1280/abc.mp4?tag=12", isVideo = true),
        )
        assertEquals(
            "mp4",
            inferExtension("https://video.twimg.com/ext_tw_video/123/pl/master.m3u8?tag=12", isVideo = true),
        )
        assertEquals(
            "jpg",
            inferExtension("https://pbs.twimg.com/media/NoExtensionAtAll", isVideo = false),
        )
        assertEquals("image/png", mimeFor("png", isVideo = false))
        assertEquals("image/webp", mimeFor("webp", isVideo = false))
        assertEquals("video/mp4", mimeFor("mp4", isVideo = true))
    }

    @Test
    fun savedFileName_sanitizesIllegalCharsAndFallsBack() {
        assertEquals("Hello world test", savedFileName("Hello/world:*?\"<>|test", 12345L))
        assertEquals("ilay_999", savedFileName("   ...///   ", 999L))
    }

    @Test
    fun resolveRepeatMode_alwaysLoopsGifsAndRespectsSettingForVideos() {
        assertEquals(Player.REPEAT_MODE_ONE, resolveRepeatMode(isGif = true, repeatEnabled = false))
        assertEquals(Player.REPEAT_MODE_ONE, resolveRepeatMode(isGif = true, repeatEnabled = true))
        assertEquals(Player.REPEAT_MODE_OFF, resolveRepeatMode(isGif = false, repeatEnabled = false))
        assertEquals(Player.REPEAT_MODE_ONE, resolveRepeatMode(isGif = false, repeatEnabled = true))
    }

    @Test
    fun activeRepostAndLikeColors_selectHighContrastForeground() {
        fun contrastRatio(a: Color, b: Color): Float {
            val l1 = maxOf(a.luminance(), b.luminance())
            val l2 = minOf(a.luminance(), b.luminance())
            return (l1 + 0.05f) / (l2 + 0.05f)
        }
        for (palette in listOf(XActionColors.light, XActionColors.dark)) {
            val repostFg = if (palette.repost.luminance() > 0.35f) Color(0xFF002912) else Color.White
            val likeFg = if (palette.like.luminance() > 0.42f) Color(0xFF2B0010) else Color.White
            assertTrue(
                "Repost pill contrast must stay readable (>= 3.0 for bold UI/icons), got ${contrastRatio(palette.repost, repostFg)}",
                contrastRatio(palette.repost, repostFg) >= 3.0f,
            )
            assertTrue(
                "Like pill contrast must stay readable (>= 3.0 for bold UI/icons), got ${contrastRatio(palette.like, likeFg)}",
                contrastRatio(palette.like, likeFg) >= 3.0f,
            )
        }
    }
}
