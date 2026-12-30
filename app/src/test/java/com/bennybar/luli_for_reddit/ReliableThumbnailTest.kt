package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.feature.feed.computePrefetchUrls
import com.bennybar.luli_for_reddit.feature.media.ThumbnailCandidate
import com.bennybar.luli_for_reddit.feature.media.buildThumbnailCandidates
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReliableThumbnailTest {

    @Test
    fun selectImageUrl_stripsExtensionAndLegacySuffixOnPbsMedia() {
        val jpg = "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde.jpg"
        assertEquals(
            "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=jpg&name=medium",
            AdaptiveImageQualitySelector.selectImageUrl(jpg, AdaptiveImageQualitySelector.Usage.FEED_CARD, dataSaver = false),
        )
        assertEquals(
            "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=jpg&name=small",
            AdaptiveImageQualitySelector.selectImageUrl(jpg, AdaptiveImageQualitySelector.Usage.THUMBNAIL, dataSaver = false),
        )

        val jpegLegacy = "http://pbs.twimg.com/media/Gb9xYz1WoAAbcde.jpeg:large"
        assertEquals(
            "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=jpg&name=medium",
            AdaptiveImageQualitySelector.selectImageUrl(jpegLegacy, AdaptiveImageQualitySelector.Usage.FEED_CARD, dataSaver = false),
        )

        val png = "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde.png"
        assertEquals(
            "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=png&name=orig",
            AdaptiveImageQualitySelector.selectImageUrl(png, AdaptiveImageQualitySelector.Usage.FULLSCREEN, dataSaver = false),
        )

        val alreadyCanonical = "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=webp&name=large"
        assertEquals(
            "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=webp&name=small",
            AdaptiveImageQualitySelector.selectImageUrl(alreadyCanonical, AdaptiveImageQualitySelector.Usage.THUMBNAIL, dataSaver = false),
        )
    }

    @Test
    fun selectImageUrl_preservesVideoThumbnailPathsUntouched() {
        val extThumb = "http://pbs.twimg.com/ext_tw_video_thumb/1890123456789/pu/img/AbCdEfGh.jpg"
        assertEquals(
            "https://pbs.twimg.com/ext_tw_video_thumb/1890123456789/pu/img/AbCdEfGh.jpg",
            AdaptiveImageQualitySelector.selectImageUrl(extThumb, AdaptiveImageQualitySelector.Usage.FEED_CARD, dataSaver = false),
        )

        val amplifyThumb = "https://pbs.twimg.com/amplify_video_thumb/1890123456789/img/XyZ123.jpg"
        assertEquals(
            amplifyThumb,
            AdaptiveImageQualitySelector.selectImageUrl(amplifyThumb, AdaptiveImageQualitySelector.Usage.THUMBNAIL, dataSaver = false),
        )
    }

    @Test
    fun thumbnailCandidates_ordersOptimizedBeforeOriginalAndDeduplicates() {
        val raw = "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde.jpg"
        val normal = AdaptiveImageQualitySelector.thumbnailCandidates(
            primaryRawUrl = raw,
            usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
            dataSaver = false,
        )
        assertEquals(
            listOf(
                "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=jpg&name=medium",
                "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde.jpg",
            ),
            normal,
        )

        val dataSaverThumb = AdaptiveImageQualitySelector.thumbnailCandidates(
            primaryRawUrl = raw,
            usage = AdaptiveImageQualitySelector.Usage.THUMBNAIL,
            dataSaver = true,
        )
        assertEquals(
            listOf(
                "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=jpg&name=thumb",
                "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde?format=jpg&name=small",
                "https://pbs.twimg.com/media/Gb9xYz1WoAAbcde.jpg",
            ),
            dataSaverThumb,
        )
    }

    @Test
    fun buildThumbnailCandidates_appendsMp4VideoFrameFallbackOnlyWhenAllowed() {
        val poster = "https://pbs.twimg.com/ext_tw_video_thumb/12345/pu/img/poster.jpg"
        val mp4 = "https://video.twimg.com/ext_tw_video/12345/pu/vid/avc1/720x1280/clip.mp4?tag=12"
        val hls = "https://video.twimg.com/ext_tw_video/12345/pu/pl/master.m3u8?tag=12"

        val withMp4 = buildThumbnailCandidates(
            primaryUrl = poster,
            videoFallbackUrl = mp4,
            usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
            dataSaver = false,
        )
        assertEquals(
            listOf(
                ThumbnailCandidate(url = poster, isVideoFrame = false),
                ThumbnailCandidate(url = mp4, isVideoFrame = true),
            ),
            withMp4,
        )

        val withDataSaver = buildThumbnailCandidates(
            primaryUrl = poster,
            videoFallbackUrl = mp4,
            usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
            dataSaver = true,
        )
        assertTrue(withDataSaver.none { it.isVideoFrame })

        val withHls = buildThumbnailCandidates(
            primaryUrl = poster,
            videoFallbackUrl = hls,
            usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
            dataSaver = false,
        )
        assertTrue(withHls.none { it.isVideoFrame })
    }

    @Test
    fun computePrefetchUrls_matchesCanonicalFeedAndGridCacheKeys() {
        val user = XUser(
            id = "u1",
            handle = "alice",
            displayName = "Alice",
            avatarUrl = "https://pbs.twimg.com/profile_images/1/pic_normal.jpg",
        )
        val anchor = Tweet(id = "t0", author = user, text = "visible")
        val singlePhoto = Tweet(
            id = "t1",
            author = user,
            text = "single photo",
            media = listOf(
                MediaAttachment(
                    id = "m1",
                    type = MediaType.PHOTO,
                    url = "https://pbs.twimg.com/media/SinglePhoto1.jpg",
                    thumbnailUrl = "https://pbs.twimg.com/media/SinglePhoto1.jpg",
                ),
            ),
        )
        val multiPhoto = Tweet(
            id = "t2",
            author = user,
            text = "grid",
            media = listOf(
                MediaAttachment(id = "m2a", type = MediaType.PHOTO, url = "https://pbs.twimg.com/media/GridA.jpg", thumbnailUrl = "https://pbs.twimg.com/media/GridA.jpg"),
                MediaAttachment(id = "m2b", type = MediaType.PHOTO, url = "https://pbs.twimg.com/media/GridB.png", thumbnailUrl = "https://pbs.twimg.com/media/GridB.png"),
            ),
            quotedTweet = QuotedTweet(
                id = "q1",
                text = "quoted",
                media = listOf(
                    MediaAttachment(
                        id = "qm1",
                        type = MediaType.VIDEO,
                        url = "https://pbs.twimg.com/ext_tw_video_thumb/99/pu/img/q.jpg",
                        thumbnailUrl = "https://pbs.twimg.com/ext_tw_video_thumb/99/pu/img/q.jpg",
                    ),
                ),
            ),
        )

        val prefetched = computePrefetchUrls(
            tweets = listOf(anchor, singlePhoto, multiPhoto),
            lastVisibleIndex = 0,
            lookahead = 2,
            dataSaver = false,
        )

        assertTrue(prefetched.contains("https://pbs.twimg.com/profile_images/1/pic_200x200.jpg"))
        assertTrue(prefetched.contains("https://pbs.twimg.com/media/SinglePhoto1?format=jpg&name=medium"))
        assertTrue(prefetched.contains("https://pbs.twimg.com/media/GridA?format=jpg&name=small"))
        assertTrue(prefetched.contains("https://pbs.twimg.com/media/GridB?format=png&name=small"))
        assertTrue(prefetched.contains("https://pbs.twimg.com/ext_tw_video_thumb/99/pu/img/q.jpg"))
        assertFalse(prefetched.any { it.contains(".jpg?format=") })
    }
}
