package com.bennybar.luli_for_reddit.feature.media

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.carousel.CarouselDefaults
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Dimension
import coil3.size.Size
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.AppNavigator
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.MediaViewer
import com.bennybar.luli_for_reddit.nav.ViewerStack
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.ui.theme.corner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Lightweight image item used by the gallery carousel and full-screen gallery viewer. */
@Immutable
data class GalleryImage(
    val url: String,
    val caption: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val fullUrl: String = url,
)

/** Concrete downloadable media entry resolved from a tweet attachment (photos or progressive MP4/GIF). */
@Immutable
internal data class MediaDownloadItem(
    val url: String,
    val isVideo: Boolean,
)

/**
 * Resolves all directly downloadable attachments on [tweet], choosing full-resolution URLs for
 * photos and non-HLS progressive MP4 URLs for videos/GIFs (falling back to [MediaAttachment.dataSaverVideoUrl]
 * when [MediaAttachment.videoUrl] is blank or an `.m3u8` manifest).
 */
internal fun resolveDownloadableMedia(tweet: Tweet): List<MediaDownloadItem> =
    tweet.media.mapNotNull { m ->
        when (m.type) {
            MediaType.PHOTO -> m.url.takeIf { it.isNotBlank() }?.let { raw ->
                MediaDownloadItem(
                    url = AdaptiveImageQualitySelector.imageUrlFor(raw, fullScreen = true),
                    isVideo = false,
                )
            }
            MediaType.VIDEO, MediaType.GIF -> {
                val progressive = listOf(m.videoUrl, m.dataSaverVideoUrl)
                    .firstOrNull { it.isNotBlank() && !it.contains(".m3u8", ignoreCase = true) }
                progressive?.let { MediaDownloadItem(url = it, isVideo = true) }
            }
        }
    }

fun MediaAttachment.toGalleryImage(fullScreen: Boolean = true, dataSaver: Boolean = false): GalleryImage =
    GalleryImage(
        url = AdaptiveImageQualitySelector.imageUrlFor(url, fullScreen = fullScreen, dataSaver = dataSaver),
        caption = altText,
        width = width.takeIf { it > 0 },
        height = height.takeIf { it > 0 },
        fullUrl = AdaptiveImageQualitySelector.imageUrlFor(url, fullScreen = true, dataSaver = dataSaver),
    )

fun MediaAttachment.playableVideoUrl(dataSaver: Boolean = false): String? {
    val primary = if (dataSaver && dataSaverVideoUrl.isNotBlank()) {
        dataSaverVideoUrl
    } else {
        videoUrl.ifBlank { dataSaverVideoUrl.ifBlank { hlsUrl.orEmpty() } }
    }.takeIf { it.isNotBlank() } ?: return null
    val fallbacks = listOfNotNull(videoUrl.takeIf { it.isNotBlank() }, dataSaverVideoUrl.takeIf { it.isNotBlank() }, hlsUrl)
        .filter { it != primary }
        .distinct()
    if (fallbacks.isNotEmpty()) VideoFallbacks.remember(primary, fallbacks)
    return primary
}

/** Opens a tweet's video or GIF attachment in the full-screen Media3 viewer. */
fun openTweetVideo(nav: AppNavigator, tweet: Tweet, attachment: MediaAttachment, thumb: String? = null) {
    val dataSaver = app.settings.value.dataSaver
    val src = attachment.playableVideoUrl(dataSaver) ?: return
    val download = attachment.videoUrl.ifBlank { src }
    nav.openVideo(
        url = src,
        title = "@${tweet.author.handle}",
        downloadUrl = download,
        externalUrl = tweet.permalink,
        gif = attachment.type == MediaType.GIF,
        source = "${tweet.id}:${attachment.id}",
        aspect = attachment.aspectRatio,
        thumb = thumb ?: attachment.previewUrl ?: attachment.url,
    )
}

/** Downloads all media attached to a tweet (photos, GIFs, progressive MP4 videos) to the gallery. */
suspend fun downloadTweetMedia(tweet: Tweet) {
    val media = tweet.media
    if (media.isEmpty()) return
    val items = resolveDownloadableMedia(tweet)
    if (items.isEmpty()) {
        app.navigatorOrNull?.showSnackbar("This video stream can't be saved directly")
        return
    }
    val label = "${tweet.author.handle}_${tweet.id}"
    if (items.size == 1) {
        val item = items.first()
        saveMediaToGallery(item.url, isVideo = item.isVideo, title = label)
    } else {
        saveAllMediaItems(items, label)
    }
}

suspend fun saveMediaToGallery(url: String, isVideo: Boolean, title: String? = null) = saveMedia(url, isVideo, title)

@Composable
fun feedDecodeWidth(): Int {
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    val fallbackPx = with(density) { 360.dp.roundToPx() }
    val minPx = with(density) { 320.dp.roundToPx() }
    return (if (containerWidthPx > 0) containerWidthPx else fallbackPx).coerceIn(minPx, 1440)
}

@Composable
fun rememberSizedRequest(url: String, decodeWidthPx: Int, placeholderKey: String? = null): ImageRequest {
    val ctx = LocalContext.current
    return remember(url, decodeWidthPx, placeholderKey) {
        ImageRequest.Builder(ctx)
            .data(url)
            .size(Size(Dimension.Pixels(decodeWidthPx), Dimension.Undefined))
            .apply { if (placeholderKey != null) placeholderMemoryCacheKey(placeholderKey) }
            .build()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryM3Carousel(
    images: List<GalleryImage>,
    modifier: Modifier = Modifier,
    title: String? = null,
    height: Dp = 280.dp,
    cover: String? = null,
    standIn: String? = null,
    revealKey: String? = null,
) {
    if (images.isEmpty()) return
    var shown by remember(revealKey) { mutableStateOf(false) }
    val covered = cover != null && !shown && (revealKey == null || revealKey !in RevealedMedia.ids)
    val nav = LocalNavigator.current
    val cs = MaterialTheme.colorScheme
    val decodeWidth = feedDecodeWidth()
    val state = rememberCarouselState { images.size }
    if (revealKey != null) LaunchedEffect(revealKey) {
        snapshotFlow { MediaSources.galleryAt }.collect { at ->
            if (at != null && at.first == revealKey && at.second in images.indices) state.animateScrollToItem(at.second)
        }
    }
    Column(modifier.fillMaxWidth()) {
        HorizontalMultiBrowseCarousel(
            state = state,
            preferredItemWidth = 280.dp,
            itemSpacing = 8.dp,
            flingBehavior = CarouselDefaults.multiBrowseFlingBehavior(state),
            modifier = Modifier.fillMaxWidth().height(height).mediaSource(revealKey, RoundedCornerShape(corner(24.dp))),
        ) { i ->
            Box(
                Modifier
                    .fillMaxSize()
                    .mediaSource(revealKey?.let { "$it#$i" }, RoundedCornerShape(corner(24.dp)), inner = { carouselItemDrawInfo.maskRect })
                    .maskClip(RoundedCornerShape(corner(24.dp)))
                    .background(cs.surfaceContainerHighest)
                    .clickable(role = Role.Button, onClickLabel = "Open image ${i + 1} of ${images.size}") {
                        nav.openGallery(images.map { it.copy(url = it.fullUrl) }, title, i, source = revealKey)
                    },
                contentAlignment = Alignment.Center,
            ) {
                ReliableThumbnail(
                    primaryUrl = images[i].url,
                    fallbackUrl = images[i].fullUrl,
                    usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
                    contentDescription = images[i].caption ?: "Image ${i + 1} of ${images.size}",
                    contentScale = ContentScale.Crop,
                    decodeWidthPx = decodeWidth,
                    standInKey = if (i == 0) standIn else null,
                    modifier = Modifier.fillMaxSize().then(if (covered) Modifier.blur(24.dp) else Modifier),
                )
                if (covered) MediaCover(
                    cover!!,
                    Modifier.graphicsLayer {
                        val info = carouselItemDrawInfo
                        alpha = if (info.maxSize <= 0f) 1f else ((info.size / info.maxSize - 0.75f) * 4f).coerceIn(0f, 1f)
                    },
                ) { if (revealKey != null) RevealedMedia.ids.add(revealKey) else shown = true }
            }
        }
    }
}

@Composable
fun GalleryCarousel(
    images: List<GalleryImage>,
    modifier: Modifier = Modifier,
    title: String? = null,
    height: Dp? = null,
    shape: Shape = RoundedCornerShape(corner(16.dp)),
    cover: String? = null,
    standIn: String? = null,
    revealKey: String? = null,
) {
    if (images.isEmpty()) return
    var shown by remember(revealKey) { mutableStateOf(false) }
    val covered = cover != null && !shown && (revealKey == null || revealKey !in RevealedMedia.ids)
    val nav = LocalNavigator.current
    val cs = MaterialTheme.colorScheme
    val first = images.first()
    val aspect = if (first.width != null && first.height != null && first.height > 0) {
        (first.width.toFloat() / first.height).coerceIn(0.6f, 2f)
    } else 16f / 9f
    val pager = rememberPagerState { images.size }
    if (revealKey != null) LaunchedEffect(revealKey) {
        snapshotFlow { MediaSources.galleryAt }.collect { at ->
            if (at != null && at.first == revealKey && at.second in images.indices) pager.scrollToPage(at.second)
        }
    }
    val decodeWidth = feedDecodeWidth()
    val sized = if (height != null) modifier.fillMaxWidth().height(height) else modifier.fillMaxWidth().aspectRatio(aspect)
    Box(sized.mediaSource(revealKey, shape).clip(shape)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }) { i ->
            Box(
                Modifier
                    .fillMaxSize()
                    .background(cs.surfaceContainerHighest)
                    .clickable(role = Role.Button, onClickLabel = "Open image ${i + 1} of ${images.size}") {
                        nav.openGallery(images.map { it.copy(url = it.fullUrl) }, title, i, source = revealKey)
                    },
                contentAlignment = Alignment.Center,
            ) {
                ReliableThumbnail(
                    primaryUrl = images[i].url,
                    fallbackUrl = images[i].fullUrl,
                    usage = AdaptiveImageQualitySelector.Usage.FEED_CARD,
                    contentDescription = images[i].caption ?: "Image ${i + 1} of ${images.size}",
                    contentScale = ContentScale.Crop,
                    decodeWidthPx = decodeWidth,
                    standInKey = if (i == 0) standIn else null,
                    modifier = Modifier.fillMaxSize().then(if (covered) Modifier.blur(24.dp) else Modifier),
                )
                if (covered) MediaCover(cover!!) { if (revealKey != null) RevealedMedia.ids.add(revealKey) else shown = true }
            }
        }
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.54f), RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Collections, null, Modifier.size(14.dp), tint = Color.White)
            Spacer(Modifier.width(4.dp))
            Text("${pager.currentPage + 1}/${images.size}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        if (images.size > 1) {
            PagerDots(pager, images.size, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), dot = 6.dp, inactive = Color.White.copy(alpha = 0.54f))
        }
    }
}

@Composable
fun NsfwBlur(
    blur: Boolean,
    modifier: Modifier = Modifier,
    blurredImageUrl: String? = null,
    label: String = "Sensitive media",
    shape: Shape = RoundedCornerShape(16.dp),
    revealKey: String? = null,
    content: @Composable () -> Unit,
) {
    var shown by remember(revealKey) { mutableStateOf(false) }
    val revealed = shown || (revealKey != null && revealKey in RevealedMedia.ids)
    if (!blur || revealed) {
        Box(modifier) { content() }
        return
    }
    Box(modifier) {
        CompositionLocalProvider(LocalMediaCovered provides true) {
            Box(Modifier.blur(24.dp, BlurredEdgeTreatment(shape))) { content() }
        }
        Box(Modifier.matchParentSize().clip(shape)) {
            MediaCover(label) { if (revealKey != null) RevealedMedia.ids.add(revealKey) else shown = true }
        }
    }
}

@Composable
private fun MediaCover(label: String, labelModifier: Modifier = Modifier, onReveal: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.35f))
            .clickable(role = Role.Button, onClickLabel = "Reveal $label", onClick = onReveal)
            .padding(horizontal = 8.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Rounded.VisibilityOff, null, Modifier.size(32.dp), tint = Color.White)
        Spacer(Modifier.height(8.dp))
        Text("$label · tap to view", labelModifier, color = Color.White, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
fun InlineVideo(
    url: String,
    height: Dp,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    poster: String? = null,
    page: String? = null,
    silent: Boolean = false,
) = InlineVideoImpl(url, height, onTap, modifier, poster, page, silent)

fun playsInline(m: MediaAttachment): Boolean =
    (m.type == MediaType.VIDEO || m.type == MediaType.GIF) && m.playableVideoUrl() != null

fun blursSensitive(tweet: Tweet, settings: Settings): Boolean =
    tweet.isSensitive && settings.blurSensitiveMedia

@Composable
fun MediaViewerHost(stack: ViewerStack) {
    val nav = LocalNavigator.current
    val top = stack.entries.lastOrNull { !it.closing }
    val scope = rememberCoroutineScope()
    key(top?.id) {
        PredictiveBackHandler(enabled = top != null) { events ->
            val entry = top
            try {
                events.collect { entry?.back = it.progress }
                nav.closeViewer()
            } catch (e: CancellationException) {
                if (entry != null) scope.launch { animate(entry.back, 0f) { v, _ -> entry.back = v } }
                throw e
            }
        }
    }
    val covered = stack.entries.isNotEmpty()
    LaunchedEffect(covered) { app.media.inlinePlayer.setCovered(covered) }
    for (entry in stack.entries) {
        key(entry.id) {
            val growth = remember(entry.id) { Growth(entry.viewer) }
            val grows = remember(entry.id) { growth.spot() != null }
            val closing = entry.closing
            val growsBack = remember(closing) {
                if (closing) (!growth.zoomed && growth.spot() != null && (grows || entry.back == 0f)) else grows
            }
            val backShrinks = { grows && !growth.zoomed }
            val back = { FastOutSlowInEasing.transform(entry.back) }
            val moving = if (closing) growsBack else grows
            LaunchedEffect(moving) {
                if (!moving) MediaSources.away = null
                else snapshotFlow { growth.page }.collect { MediaSources.away = growth.spotKey() }
            }
            DisposableEffect(entry.id) {
                onDispose {
                    if (stack.entries.none { it.id != entry.id && !it.closing }) {
                        MediaSources.away = null
                        MediaSources.awayProgress = { 1f }
                    }
                }
            }
            AnimatedVisibility(
                visibleState = entry.visibility,
                enter = if (grows) EnterTransition.None else fadeIn(tween(220)),
                exit = if (growsBack) ExitTransition.None else fadeOut(tween(180)),
            ) {
                val growing = transition.animateFloat(
                    transitionSpec = { tween(if (targetState == EnterExitState.Visible) 320 else 260, easing = FastOutSlowInEasing) },
                    label = "grow",
                ) { if (it == EnterExitState.Visible) 1f else 0f }
                val progress = {
                    if (if (entry.closing) growsBack else grows) {
                        growing.value * (if (backShrinks()) 1f - BackShrink * back() else 1f)
                    } else 1f
                }
                SideEffect { MediaSources.awayProgress = { growing.value } }
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val b = back()
                            if (b > 0f && !backShrinks()) {
                                scaleX = 1f - BackScale * b
                                scaleY = 1f - BackScale * b
                            }
                        }
                        .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
                ) {
                    when (val v = entry.viewer) {
                        is MediaViewer.Image -> ImageViewer(v, progress, growth)
                        is MediaViewer.Gallery -> GalleryViewer(v, progress, growth)
                        is MediaViewer.Video -> VideoViewer(v, progress, growth)
                    }
                }
            }
            if (entry.closing && entry.visibility.isIdle) {
                LaunchedEffect(Unit) { stack.entries.remove(entry) }
            }
        }
    }
}

private const val BackShrink = 0.5f
private const val BackScale = 0.1f

object RevealedMedia {
    val ids = androidx.compose.runtime.mutableStateSetOf<String>()
}

@Composable
internal fun PagerDots(
    pager: PagerState,
    count: Int,
    modifier: Modifier = Modifier,
    dot: Dp = 5.dp,
    gap: Dp = 4.dp,
    active: Color = Color.White,
    inactive: Color = Color.White.copy(alpha = 0.45f),
) {
    androidx.compose.foundation.Canvas(modifier.size(width = dot * count + gap * (count - 1), height = dot)) {
        val d = dot.toPx()
        val step = d + gap.toPx()
        val r = androidx.compose.ui.geometry.CornerRadius(d / 2)
        for (i in 0 until count) drawCircle(inactive, d / 2, androidx.compose.ui.geometry.Offset(i * step + d / 2, d / 2))
        val p = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (count - 1).toFloat())
        val base = kotlin.math.floor(p)
        val f = p - base
        val start = base * step + (2 * f - 1).coerceAtLeast(0f) * step
        val end = base * step + (2 * f).coerceAtMost(1f) * step
        drawRoundRect(active, androidx.compose.ui.geometry.Offset(start, 0f), androidx.compose.ui.geometry.Size(end - start + d, d), r)
    }
}
