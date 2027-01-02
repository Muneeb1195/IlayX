package com.bennybar.luli_for_reddit.feature.post

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.settings.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import kotlin.math.roundToInt

/** Pure bounding rectangle (in pixels) for one tile inside the Share-as-Image media grid. */
internal data class MediaTileRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

/** Pure layout geometry for 0..4 media tiles inside a card of width [width]. */
internal data class MediaGridLayout(
    val totalHeight: Float,
    val tiles: List<MediaTileRect>,
)

/**
 * Computes crisp multi-photo grid geometry matching X / Material 3 post cards:
 * - 1 item: full card width with natural aspect clamped to `[0.65, 1.85]`.
 * - 2 items: 2-column side-by-side split.
 * - 3 items: tall left feature + 2 stacked right tiles.
 * - 4+ items (clamped to 4): balanced 2×2 grid.
 */
internal fun computeMediaGridLayout(
    count: Int,
    width: Float,
    firstAspect: Float = 16f / 9f,
    gap: Float = 10f,
): MediaGridLayout {
    if (count <= 0 || width <= 0f) return MediaGridLayout(0f, emptyList())
    return when (count.coerceAtMost(4)) {
        1 -> {
            val safeAspect = firstAspect.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.65f, 1.85f) ?: (16f / 9f)
            val h = (width / safeAspect).coerceIn(320f, 880f)
            MediaGridLayout(h, listOf(MediaTileRect(0f, 0f, width, h)))
        }
        2 -> {
            val tileW = (width - gap) / 2f
            val h = (width * 0.56f).coerceIn(340f, 520f)
            MediaGridLayout(
                h,
                listOf(
                    MediaTileRect(0f, 0f, tileW, h),
                    MediaTileRect(tileW + gap, 0f, width, h),
                ),
            )
        }
        3 -> {
            val tileW = (width - gap) / 2f
            val h = (width * 0.62f).coerceIn(420f, 580f)
            val halfH = (h - gap) / 2f
            MediaGridLayout(
                h,
                listOf(
                    MediaTileRect(0f, 0f, tileW, h),
                    MediaTileRect(tileW + gap, 0f, width, halfH),
                    MediaTileRect(tileW + gap, halfH + gap, width, h),
                ),
            )
        }
        else -> {
            val tileW = (width - gap) / 2f
            val tileH = (tileW * 0.72f).coerceIn(240f, 340f)
            val totalH = tileH * 2f + gap
            MediaGridLayout(
                totalH,
                listOf(
                    MediaTileRect(0f, 0f, tileW, tileH),
                    MediaTileRect(tileW + gap, 0f, width, tileH),
                    MediaTileRect(0f, tileH + gap, tileW, totalH),
                    MediaTileRect(tileW + gap, tileH + gap, width, totalH),
                ),
            )
        }
    }
}

/** Guards quoted media aspect ratio against NaN, Infinity, or non-positive values before division. */
internal fun clampQuotedMediaAspect(raw: Float): Float =
    raw.takeIf { it.isFinite() && it > 0f }?.coerceIn(1.1f, 2.1f) ?: (16f / 9f)

internal data class ResolvedMediaBitmap(
    val attachment: MediaAttachment,
    val bitmap: Bitmap?,
)

internal data class ShareCardAssets(
    val authorAvatar: Bitmap?,
    val media: List<ResolvedMediaBitmap>,
    val quotedAvatar: Bitmap?,
    val quotedMedia: ResolvedMediaBitmap?,
)

internal data class ShareCardPalette(
    val bgColor: Int,
    val cardColor: Int,
    val cardBorder: Int,
    val quotedCardColor: Int,
    val quotedBorder: Int,
    val mediaPlaceholder: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val accent: Int,
    val onAccent: Int,
    val divider: Int,
)

private val activeShareIds: MutableSet<String> = Collections.synchronizedSet(HashSet())

/**
 * Renders any [Tweet] or reply into a crisp, high-DPI Material 3 card PNG (including cached
 * author avatar, up to 4 attached photos/video thumbnails, and quoted post) and launches
 * Android's share sheet via FileProvider.
 */
fun shareTweetAsImage(tweet: Tweet) {
    if (app.navigatorOrNull == null) return
    val dedupKey = tweet.id.ifBlank { tweet.hashCode().toString() }
    if (!activeShareIds.add(dedupKey)) return
    val ctx = app.context
    app.scope.launch {
        try {
            runCatchingCancellable {
                val settings = app.settings.value
                val isDark = when (settings.themeMode) {
                    ThemeMode.DARK -> true
                    ThemeMode.LIGHT -> false
                    ThemeMode.SYSTEM -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                } || settings.amoled
                val assets = withContext(Dispatchers.IO) {
                    loadShareCardAssets(ctx, tweet, settings.dataSaver)
                }
                val palette = buildShareCardPalette(
                    dark = isDark,
                    amoled = settings.amoled,
                    seedColor = settings.seedColor.toInt(),
                )
                val file = withContext(Dispatchers.Default) {
                    renderTweetCardPng(ctx.cacheDir, tweet, assets, palette, settings.showViewCounts)
                }
                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                withContext(Dispatchers.Main) {
                    ctx.startActivity(Intent.createChooser(intent, "Share post as image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }.onFailure { err ->
                val msg = if (err is android.content.ActivityNotFoundException) {
                    "No app available to share image."
                } else {
                    null
                }
                if (msg != null) app.navigatorOrNull?.showSnackbar(msg)
                else app.navigatorOrNull?.showActionError("share as image", err)
            }
        } finally {
            activeShareIds.remove(dedupKey)
        }
    }
}

private suspend fun loadShareCardAssets(ctx: Context, tweet: Tweet, dataSaver: Boolean): ShareCardAssets = coroutineScope {
    val avatarCandidates = avatarUrlCandidates(tweet.author.avatarUrl, dataSaver)
    val authorAvatarDef = async { loadCachedOrNetworkBitmap(ctx, avatarCandidates) }

    val mediaList = tweet.media.take(4)
    val mediaDefs = mediaList.map { attachment ->
        async {
            val urls = mediaUrlCandidates(attachment, dataSaver)
            ResolvedMediaBitmap(attachment, loadCachedOrNetworkBitmap(ctx, urls))
        }
    }

    val quoted = tweet.quotedTweet?.takeUnless { it.isUnavailable }
    val quotedAvatarDef = async {
        val raw = quoted?.author?.avatarUrl.orEmpty()
        if (raw.isBlank()) null else loadCachedOrNetworkBitmap(ctx, avatarUrlCandidates(raw, dataSaver))
    }
    val quotedMediaDef = async {
        val first = quoted?.media?.firstOrNull() ?: return@async null
        ResolvedMediaBitmap(first, loadCachedOrNetworkBitmap(ctx, mediaUrlCandidates(first, dataSaver)))
    }

    ShareCardAssets(
        authorAvatar = authorAvatarDef.await(),
        media = mediaDefs.awaitAll(),
        quotedAvatar = quotedAvatarDef.await(),
        quotedMedia = quotedMediaDef.await(),
    )
}

private fun avatarUrlCandidates(rawUrl: String, dataSaver: Boolean): List<String> {
    if (rawUrl.isBlank()) return emptyList()
    return listOf(
        AdaptiveImageQualitySelector.avatarUrl(rawUrl, highRes = false, dataSaver = dataSaver),
        AdaptiveImageQualitySelector.avatarUrl(rawUrl, highRes = true, dataSaver = false),
        AdaptiveImageQualitySelector.avatarUrl(rawUrl, highRes = false, dataSaver = !dataSaver),
        rawUrl,
    ).filter { it.isNotBlank() }.distinct()
}

private fun mediaUrlCandidates(attachment: MediaAttachment, dataSaver: Boolean): List<String> {
    val raw = attachment.previewUrl.ifBlank { attachment.url }
    if (raw.isBlank()) return emptyList()
    return listOf(
        AdaptiveImageQualitySelector.imageUrlFor(raw, fullScreen = false, dataSaver = dataSaver),
        AdaptiveImageQualitySelector.imageUrlFor(raw, fullScreen = true, dataSaver = dataSaver),
        AdaptiveImageQualitySelector.imageUrlFor(raw, fullScreen = false, dataSaver = false),
        AdaptiveImageQualitySelector.imageUrlFor(raw, fullScreen = true, dataSaver = false),
        raw,
    ).filter { it.isNotBlank() }.distinct()
}

/**
 * Resolves a software-backed [Bitmap] using Coil's shared [SingletonImageLoader].
 * Checks on-device memory/disk cache across all candidate URLs first (zero redundant network calls),
 * then falls back to network fetch if not cached. Never recycles Coil-owned bitmaps.
 */
private suspend fun loadCachedOrNetworkBitmap(ctx: Context, candidates: List<String>): Bitmap? {
    if (candidates.isEmpty()) return null
    val loader = SingletonImageLoader.get(ctx)
    // Pass 1: instant hit from Coil memory or disk cache without hitting network.
    for (url in candidates) {
        val cached = executeSoftwareBitmap(loader, ctx, url, cacheOnly = true)
        if (cached != null) return cached
    }
    // Pass 2: fetch the preferred URL over network if not yet cached.
    for (url in candidates.take(2)) {
        val fetched = executeSoftwareBitmap(loader, ctx, url, cacheOnly = false)
        if (fetched != null) return fetched
    }
    return null
}

private suspend fun executeSoftwareBitmap(
    loader: coil3.ImageLoader,
    ctx: Context,
    url: String,
    cacheOnly: Boolean,
): Bitmap? = runCatchingCancellable {
    val req = ImageRequest.Builder(ctx)
        .data(url)
        .allowHardware(false)
        .apply {
            if (cacheOnly) networkCachePolicy(CachePolicy.DISABLED)
        }
        .build()
    val result = loader.execute(req) as? SuccessResult ?: return@runCatchingCancellable null
    val bmp = result.image.toBitmap()
    if (bmp.width <= 0 || bmp.height <= 0) return@runCatchingCancellable null
    if (bmp.config == Bitmap.Config.HARDWARE) bmp.copy(Bitmap.Config.ARGB_8888, false) else bmp
}.getOrNull()

internal fun buildShareCardPalette(dark: Boolean, amoled: Boolean, seedColor: Int): ShareCardPalette {
    val accent = if (seedColor != 0) {
        val opaqueSeed = seedColor or 0xFF000000.toInt()
        if (dark) lightenArgb(opaqueSeed, 0.35f) else opaqueSeed
    } else {
        if (dark) 0xFFD0BCFF.toInt() else 0xFF6750A4.toInt()
    }
    return if (amoled) {
        ShareCardPalette(
            bgColor = 0xFF000000.toInt(),
            cardColor = 0xFF101014.toInt(),
            cardBorder = 0x29FFFFFF,
            quotedCardColor = 0xFF18181E.toInt(),
            quotedBorder = 0x33FFFFFF,
            mediaPlaceholder = 0xFF1E1E26.toInt(),
            primaryText = 0xFFF2F0F5.toInt(),
            secondaryText = 0xFFA7A3B2.toInt(),
            accent = accent,
            onAccent = 0xFF141218.toInt(),
            divider = 0x29FFFFFF,
        )
    } else if (dark) {
        ShareCardPalette(
            bgColor = 0xFF121116.toInt(),
            cardColor = 0xFF1D1B22.toInt(),
            cardBorder = 0x24FFFFFF,
            quotedCardColor = 0xFF26242D.toInt(),
            quotedBorder = 0x30FFFFFF,
            mediaPlaceholder = 0xFF2B2834.toInt(),
            primaryText = 0xFFEAE5F0.toInt(),
            secondaryText = 0xFFB8B2C2.toInt(),
            accent = accent,
            onAccent = 0xFF1D1B20.toInt(),
            divider = 0x26FFFFFF,
        )
    } else {
        ShareCardPalette(
            bgColor = 0xFFF2EFF7.toInt(),
            cardColor = 0xFFFFFFFF.toInt(),
            cardBorder = 0x1A000000,
            quotedCardColor = 0xFFF7F5FB.toInt(),
            quotedBorder = 0x22000000,
            mediaPlaceholder = 0xFFE8E4F0.toInt(),
            primaryText = 0xFF1A181F.toInt(),
            secondaryText = 0xFF5A5563.toInt(),
            accent = accent,
            onAccent = 0xFFFFFFFF.toInt(),
            divider = 0x1A000000,
        )
    }
}

private fun lightenArgb(color: Int, factor: Float): Int {
    val r = ((color shr 16) and 0xFF)
    val g = ((color shr 8) and 0xFF)
    val b = (color and 0xFF)
    val nr = (r + (255 - r) * factor).roundToInt().coerceIn(0, 255)
    val ng = (g + (255 - g) * factor).roundToInt().coerceIn(0, 255)
    val nb = (b + (255 - b) * factor).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
}
