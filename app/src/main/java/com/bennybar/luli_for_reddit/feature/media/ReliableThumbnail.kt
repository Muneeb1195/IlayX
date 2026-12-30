package com.bennybar.luli_for_reddit.feature.media

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.Extras
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Scale
import coil3.size.Size
import coil3.video.VideoFrameDecoder
import coil3.video.videoFrameMillis
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import kotlinx.coroutines.delay

/** Single ordered candidate in a thumbnail's automatic recovery chain. */
data class ThumbnailCandidate(
    val url: String,
    val isVideoFrame: Boolean = false,
)

private val RetryAttemptExtraKey = Extras.Key(default = 0)

/**
 * Pure-JVM builder for ordered, deduplicated thumbnail candidates:
 * 1. Canonical resized X CDN URL (`?format=<ext>&name=<size>`)
 * 2. Safer `small` CDN fallback if Data Saver `thumb` crop fails
 * 3. Unmodified original `media_url_https` from X
 * 4. Optional secondary image fallback URL
 * 5. Optional MP4 first-frame decode via [VideoFrameDecoder] when static video posters fail
 *    (skipped under Data Saver or for HLS-only `.m3u8` streams)
 */
fun buildThumbnailCandidates(
    primaryUrl: String?,
    fallbackUrl: String? = null,
    videoFallbackUrl: String? = null,
    usage: AdaptiveImageQualitySelector.Usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
    dataSaver: Boolean = false,
): List<ThumbnailCandidate> {
    val imageUrls = AdaptiveImageQualitySelector.thumbnailCandidates(
        primaryRawUrl = primaryUrl.orEmpty(),
        fallbackRawUrl = fallbackUrl.orEmpty(),
        usage = usage,
        dataSaver = dataSaver,
    )
    val out = ArrayList<ThumbnailCandidate>(imageUrls.size + 1)
    for (u in imageUrls) {
        out += ThumbnailCandidate(url = u, isVideoFrame = false)
    }
    val mp4 = AdaptiveImageQualitySelector.normalizeMediaUrl(videoFallbackUrl.orEmpty())
    if (!dataSaver && mp4.isNotBlank() && !mp4.contains(".m3u8", ignoreCase = true) && !mp4.contains(".mpd", ignoreCase = true)) {
        if (out.none { it.url == mp4 }) {
            out += ThumbnailCandidate(url = mp4, isVideoFrame = true)
        }
    }
    return out
}

/**
 * Self-healing feed & preview thumbnail loader with:
 * - Subtle Material 3 shimmer sweep while loading (immediately disposed once rendered)
 * - Automatic multi-step fallback (optimized CDN URL -> raw original URL -> MP4 first frame)
 * - One silent delayed retry (450 ms) on transient CDN/network failures
 * - Bounded decode sizing matching lookahead prefetch cache keys
 */
@Composable
fun ReliableThumbnail(
    primaryUrl: String?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    fallbackUrl: String? = null,
    videoFallbackUrl: String? = null,
    usage: AdaptiveImageQualitySelector.Usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
    dataSaver: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
    decodeWidthPx: Int = 0,
    decodeHeightPx: Int = 0,
    standInKey: String? = null,
    isVideo: Boolean = false,
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val candidates = remember(primaryUrl, fallbackUrl, videoFallbackUrl, usage, dataSaver) {
        buildThumbnailCandidates(
            primaryUrl = primaryUrl,
            fallbackUrl = fallbackUrl,
            videoFallbackUrl = videoFallbackUrl,
            usage = usage,
            dataSaver = dataSaver,
        )
    }
    ReliableThumbnail(
        candidates = candidates,
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = contentScale,
        decodeWidthPx = decodeWidthPx,
        decodeHeightPx = decodeHeightPx,
        standInKey = standInKey,
        isVideo = isVideo,
        baseColor = baseColor,
    )
}

@Composable
fun ReliableThumbnail(
    candidates: List<ThumbnailCandidate>,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    decodeWidthPx: Int = 0,
    decodeHeightPx: Int = 0,
    standInKey: String? = null,
    isVideo: Boolean = false,
    baseColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme

    var candidateIndex by remember(candidates) { mutableIntStateOf(0) }
    var retryAttempt by remember(candidates) { mutableIntStateOf(0) }
    var pendingRetry by remember(candidates) { mutableStateOf(false) }
    var exhausted by remember(candidates) { mutableStateOf(candidates.isEmpty()) }
    var renderedSuccess by remember(candidates) { mutableStateOf(false) }

    LaunchedEffect(pendingRetry, candidates) {
        if (!pendingRetry || candidates.isEmpty()) return@LaunchedEffect
        delay(450L)
        candidateIndex = 0
        retryAttempt += 1
        pendingRetry = false
    }

    val current = candidates.getOrNull(candidateIndex)
    val request = remember(current, decodeWidthPx, decodeHeightPx, standInKey, retryAttempt) {
        current?.let { cand ->
            ImageRequest.Builder(context)
                .data(cand.url)
                .apply {
                    when {
                        decodeWidthPx > 0 && decodeHeightPx > 0 -> {
                            size(decodeWidthPx, decodeHeightPx)
                            scale(Scale.FILL)
                        }
                        decodeWidthPx > 0 -> {
                            size(Size(Dimension(decodeWidthPx), Dimension.Undefined))
                            precision(Precision.INEXACT)
                        }
                    }
                    if (!cand.isVideoFrame && !standInKey.isNullOrBlank() && standInKey != cand.url) {
                        placeholderMemoryCacheKey(MemoryCache.Key(standInKey))
                    }
                    if (cand.isVideoFrame) {
                        decoderFactory(VideoFrameDecoder.Factory())
                        videoFrameMillis(0L)
                    }
                    if (retryAttempt > 0) {
                        extras[RetryAttemptExtraKey] = retryAttempt
                    }
                }
                .build()
        }
    }

    Box(
        modifier = modifier.background(baseColor),
        contentAlignment = Alignment.Center,
    ) {
        // Subtle M3 shimmer while loading or silently stepping through fallback URLs;
        // unmounted as soon as the bitmap renders so settled feeds have zero animation overhead.
        if (!renderedSuccess && !exhausted) {
            ThumbnailShimmerOverlay(
                baseColor = baseColor,
                highlightColor = cs.surfaceContainerHigh,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (request != null && !pendingRetry) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = contentScale,
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Success -> {
                            renderedSuccess = true
                            exhausted = false
                        }
                        is AsyncImagePainter.State.Error -> {
                            renderedSuccess = false
                            if (candidateIndex < candidates.lastIndex) {
                                candidateIndex += 1
                            } else if (retryAttempt < 1) {
                                pendingRetry = true
                            } else {
                                exhausted = true
                            }
                        }
                        else -> Unit
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (exhausted && !renderedSuccess) {
            Icon(
                imageVector = if (isVideo) Icons.Rounded.Movie else Icons.Rounded.Image,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.38f),
                modifier = Modifier.size(28.dp),
            )
        }
    }
}

@Composable
private fun ThumbnailShimmerOverlay(
    baseColor: Color,
    highlightColor: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "thumb_shimmer")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "thumb_shimmer_progress",
    )
    Box(
        modifier = modifier.drawBehind {
            val w = size.width.coerceAtLeast(1f)
            val band = w * 0.55f
            val startX = -band + (w + band * 2f) * progress
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(baseColor, highlightColor, baseColor),
                    start = Offset(startX, 0f),
                    end = Offset(startX + band, size.height),
                ),
            )
        },
    )
}
