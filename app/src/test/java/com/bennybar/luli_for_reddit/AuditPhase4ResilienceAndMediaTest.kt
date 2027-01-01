package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.net.XClientTransport
import com.bennybar.luli_for_reddit.core.net.mapCatchingCancellable
import com.bennybar.luli_for_reddit.core.net.recoverCatchingCancellable
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.feed.nextPrewarmVideoUrl
import com.bennybar.luli_for_reddit.feature.media.canShareAsMedia
import com.bennybar.luli_for_reddit.feature.media.resolveDownloadableMedia
import com.bennybar.luli_for_reddit.feature.post.computeOrderedListNumbers
import com.bennybar.luli_for_reddit.model.ArticleBlock
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XUser
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Audit Phase 4 verification suite covering cancellation-safe Result combinators,
 * GraphQL transient retry idempotency, downloadable/shareable media resolution,
 * lookahead video prewarming URL selection, and article ordered-list numbering.
 */
class AuditPhase4ResilienceAndMediaTest {

    private fun sampleUser(handle: String = "alice") = XUser(
        id = "u_$handle",
        handle = handle,
        displayName = "Alice",
    )

    private fun sampleTweet(
        id: String = "1",
        media: List<MediaAttachment> = emptyList(),
    ) = Tweet(
        id = id,
        author = sampleUser(),
        text = "Post $id",
        media = media,
    )

    // =========================================================================
    // 1. Cancellation-safe Result combinators
    // =========================================================================

    @Test
    fun mapCatchingCancellable_transformsSuccessAndPreservesNormalFailure() {
        val mapped = Result.success(10).mapCatchingCancellable { it * 2 }
        assertEquals(20, mapped.getOrNull())

        val failedTransform = Result.success(10).mapCatchingCancellable<Int, Int> {
            throw IllegalArgumentException("bad value")
        }
        assertTrue(failedTransform.isFailure)
        assertTrue(failedTransform.exceptionOrNull() is IllegalArgumentException)

        val originalErr = IllegalStateException("upstream")
        val passthrough = Result.failure<Int>(originalErr).mapCatchingCancellable { it * 2 }
        assertTrue(passthrough.isFailure)
        assertEquals(originalErr, passthrough.exceptionOrNull())
    }

    @Test(expected = CancellationException::class)
    fun mapCatchingCancellable_rethrowsCancellationFromTransform() {
        Result.success(1).mapCatchingCancellable<Int, Int> {
            throw CancellationException("cancelled in transform")
        }
    }

    @Test(expected = CancellationException::class)
    fun mapCatchingCancellable_rethrowsCancellationAlreadyWrappedInFailure() {
        Result.failure<Int>(CancellationException("wrapped")).mapCatchingCancellable { it + 1 }
    }

    @Test
    fun recoverCatchingCancellable_recoversNormalFailureAndPassesSuccess() {
        val ok = Result.success("hello").recoverCatchingCancellable { "fallback" }
        assertEquals("hello", ok.getOrNull())

        val recovered = Result.failure<String>(RuntimeException("boom"))
            .recoverCatchingCancellable { "recovered:${it.message}" }
        assertEquals("recovered:boom", recovered.getOrNull())

        val failedRecovery = Result.failure<String>(RuntimeException("boom"))
            .recoverCatchingCancellable { throw IllegalStateException("still broken") }
        assertTrue(failedRecovery.isFailure)
        assertTrue(failedRecovery.exceptionOrNull() is IllegalStateException)
    }

    @Test(expected = CancellationException::class)
    fun recoverCatchingCancellable_rethrowsCancellationFromRecovery() {
        Result.failure<String>(RuntimeException("boom")).recoverCatchingCancellable {
            throw CancellationException("cancelled during fallback")
        }
    }

    @Test(expected = CancellationException::class)
    fun recoverCatchingCancellable_rethrowsCancellationFromOriginalFailure() {
        Result.failure<String>(CancellationException("upstream cancelled"))
            .recoverCatchingCancellable { "should not recover" }
    }

    @Test(expected = CancellationException::class)
    fun runCatchingCancellable_rethrowsCancellation() {
        runCatchingCancellable {
            throw CancellationException("cancelled")
        }
    }

    // =========================================================================
    // 2. GraphQL transient 5xx retry idempotency
    // =========================================================================

    @Test
    fun shouldRetryTransientGraphqlError_allowsOnlyFirstIdempotentGet() {
        assertTrue(
            XClientTransport.shouldRetryTransientGraphqlError(
                isPost = false,
                isMutation = false,
                transientRetries = 0,
            ),
        )
        // Already retried once -> stop
        assertFalse(
            XClientTransport.shouldRetryTransientGraphqlError(
                isPost = false,
                isMutation = false,
                transientRetries = 1,
            ),
        )
        // Never auto-retry POST requests (e.g. CreateTweet)
        assertFalse(
            XClientTransport.shouldRetryTransientGraphqlError(
                isPost = true,
                isMutation = false,
                transientRetries = 0,
            ),
        )
        // Never auto-retry mutation operations even if sent via non-POST
        assertFalse(
            XClientTransport.shouldRetryTransientGraphqlError(
                isPost = false,
                isMutation = true,
                transientRetries = 0,
            ),
        )
        // Never auto-retry POST mutations
        assertFalse(
            XClientTransport.shouldRetryTransientGraphqlError(
                isPost = true,
                isMutation = true,
                transientRetries = 0,
            ),
        )
    }

    // =========================================================================
    // 3. Downloadable & shareable media resolution
    // =========================================================================

    @Test
    fun resolveDownloadableMedia_handlesPhotosProgressiveVideoFallbackAndExcludesHls() {
        val photo = MediaAttachment(
            id = "p1",
            type = MediaType.PHOTO,
            url = "https://pbs.twimg.com/media/abc.jpg",
        )
        val progressiveVideo = MediaAttachment(
            id = "v1",
            type = MediaType.VIDEO,
            url = "https://pbs.twimg.com/ext_tw_video_thumb/1/img/poster.jpg",
            videoUrl = "https://video.twimg.com/ext_tw_video/1/pu/vid/720x1280/clip.mp4",
        )
        val dataSaverFallbackVideo = MediaAttachment(
            id = "v2",
            type = MediaType.VIDEO,
            url = "https://pbs.twimg.com/ext_tw_video_thumb/2/img/poster.jpg",
            videoUrl = "", // blank non-null default
            dataSaverVideoUrl = "https://video.twimg.com/ext_tw_video/2/pu/vid/320x568/low.mp4",
        )
        val hlsPrimaryWithMp4Fallback = MediaAttachment(
            id = "v3",
            type = MediaType.GIF,
            url = "https://pbs.twimg.com/tweet_video_thumb/3.jpg",
            videoUrl = "https://video.twimg.com/pl/playlist.m3u8",
            dataSaverVideoUrl = "https://video.twimg.com/tweet_video/3.mp4",
        )
        val hlsOnlyVideo = MediaAttachment(
            id = "v4",
            type = MediaType.VIDEO,
            url = "https://pbs.twimg.com/ext_tw_video_thumb/4/img/poster.jpg",
            videoUrl = "https://video.twimg.com/ext_tw_video/4/pu/pl/only.m3u8",
            dataSaverVideoUrl = "",
        )

        val mixedTweet = sampleTweet(
            id = "mixed",
            media = listOf(photo, progressiveVideo, dataSaverFallbackVideo, hlsPrimaryWithMp4Fallback, hlsOnlyVideo),
        )
        val resolved = resolveDownloadableMedia(mixedTweet)
        assertEquals(4, resolved.size)

        // Photo preserved with isVideo = false and canonical full-res twimg URL
        assertFalse(resolved[0].isVideo)
        assertTrue(resolved[0].url.startsWith("https://pbs.twimg.com/media/abc?"))
        assertTrue(resolved[0].url.contains("format=jpg"))
        assertTrue(resolved[0].url.contains("name=orig"))

        // Progressive MP4 preserved with isVideo = true
        assertTrue(resolved[1].isVideo)
        assertEquals(progressiveVideo.videoUrl, resolved[1].url)

        // Blank videoUrl falls back to dataSaverVideoUrl
        assertTrue(resolved[2].isVideo)
        assertEquals(dataSaverFallbackVideo.dataSaverVideoUrl, resolved[2].url)

        // HLS primary falls back to progressive dataSaverVideoUrl
        assertTrue(resolved[3].isVideo)
        assertEquals(hlsPrimaryWithMp4Fallback.dataSaverVideoUrl, resolved[3].url)

        // HLS-only video is excluded from direct download & share-as-media
        val hlsOnlyTweet = sampleTweet(id = "hls_only", media = listOf(hlsOnlyVideo))
        assertTrue(resolveDownloadableMedia(hlsOnlyTweet).isEmpty())
        assertFalse(canShareAsMedia(hlsOnlyTweet))
        assertTrue(canShareAsMedia(mixedTweet))
    }

    // =========================================================================
    // 4. Video prewarm lookahead URL selection
    // =========================================================================

    @Test
    fun nextPrewarmVideoUrl_returnsPlayableVideoUrlNeverPosterAndRespectsDataSaverAndWindow() {
        val posterUrl = "https://pbs.twimg.com/ext_tw_video_thumb/10/poster.jpg"
        val streamUrl = "https://video.twimg.com/ext_tw_video/10/pu/vid/720x1280/clip.mp4"
        val hlsUrl = "https://video.twimg.com/ext_tw_video/11/pu/pl/master.m3u8"

        val tweets = listOf(
            sampleTweet(id = "0"),
            sampleTweet(
                id = "1",
                media = listOf(MediaAttachment(id = "p1", type = MediaType.PHOTO, url = "https://pbs.twimg.com/media/p1.jpg")),
            ),
            sampleTweet(
                id = "2",
                media = listOf(
                    MediaAttachment(
                        id = "v1",
                        type = MediaType.VIDEO,
                        url = posterUrl,
                        videoUrl = streamUrl,
                    ),
                ),
            ),
            sampleTweet(
                id = "3",
                media = listOf(
                    MediaAttachment(
                        id = "v2",
                        type = MediaType.VIDEO,
                        url = "https://pbs.twimg.com/ext_tw_video_thumb/11/poster.jpg",
                        videoUrl = "",
                        dataSaverVideoUrl = hlsUrl,
                    ),
                ),
            ),
        )

        // From index 0 with lookahead 2 -> skips photo at index 1, picks streamUrl at index 2 (NOT posterUrl)
        val picked = nextPrewarmVideoUrl(tweets, lastVisibleIndex = 0, dataSaver = false, lookahead = 2)
        assertEquals(streamUrl, picked)
        assertFalse(picked == posterUrl)

        // Lookahead 1 from index 0 only inspects photo at index 1 -> null
        assertNull(nextPrewarmVideoUrl(tweets, lastVisibleIndex = 0, dataSaver = false, lookahead = 1))

        // Data Saver disables video prewarming
        assertNull(nextPrewarmVideoUrl(tweets, lastVisibleIndex = 0, dataSaver = true, lookahead = 3))

        // From index 2 -> picks HLS playable stream at index 3 when videoUrl is blank
        assertEquals(hlsUrl, nextPrewarmVideoUrl(tweets, lastVisibleIndex = 2, dataSaver = false, lookahead = 2))

        // Past end of list or invalid index -> null
        assertNull(nextPrewarmVideoUrl(tweets, lastVisibleIndex = 3, dataSaver = false, lookahead = 2))
        assertNull(nextPrewarmVideoUrl(tweets, lastVisibleIndex = -1, dataSaver = false, lookahead = 2))
    }

    // =========================================================================
    // 5. Article reader ordered-list numbering
    // =========================================================================

    @Test
    fun computeOrderedListNumbers_numbersConsecutiveRunsAndResetsAcrossInterveningBlocks() {
        val blocks = listOf(
            ArticleBlock(type = "header-one", text = "Intro"),
            ArticleBlock(type = "ordered-list-item", text = "First"),
            ArticleBlock(type = "ordered-list-item", text = "Second"),
            ArticleBlock(type = "ordered-list-item", text = "Third"),
            ArticleBlock(type = "unstyled", text = "A paragraph breaks the list"),
            ArticleBlock(type = "ordered-list-item", text = "Restarted first"),
            ArticleBlock(type = "unordered-list-item", text = "Bullet resets too"),
            ArticleBlock(type = "ordered-list-item", text = "Fresh first"),
            ArticleBlock(type = "ordered-list-item", text = "Fresh second"),
        )

        val numbers = computeOrderedListNumbers(blocks)
        assertArrayEquals(intArrayOf(0, 1, 2, 3, 0, 1, 0, 1, 2), numbers)
        assertArrayEquals(IntArray(0), computeOrderedListNumbers(emptyList()))
    }
}
