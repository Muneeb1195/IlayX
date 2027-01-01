package com.bennybar.luli_for_reddit.feature.post

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.settings.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min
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

private data class ResolvedMediaBitmap(
    val attachment: MediaAttachment,
    val bitmap: Bitmap?,
)

private data class ShareCardAssets(
    val authorAvatar: Bitmap?,
    val media: List<ResolvedMediaBitmap>,
    val quotedAvatar: Bitmap?,
    val quotedMedia: ResolvedMediaBitmap?,
)

private data class ShareCardPalette(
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

/**
 * Renders any [Tweet] or reply into a crisp, high-DPI Material 3 card PNG (including cached
 * author avatar, up to 4 attached photos/video thumbnails, and quoted post) and launches
 * Android's share sheet via FileProvider.
 */
fun shareTweetAsImage(tweet: Tweet) {
    if (app.navigatorOrNull == null) return
    val ctx = app.context
    app.scope.launch {
        com.bennybar.luli_for_reddit.core.net.runCatchingCancellable {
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
): Bitmap? = com.bennybar.luli_for_reddit.core.net.runCatchingCancellable {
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

private fun buildShareCardPalette(dark: Boolean, amoled: Boolean, seedColor: Int): ShareCardPalette {
    val accent = if (seedColor != 0) {
        if (dark) lightenArgb(seedColor, 0.35f) else seedColor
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

private fun renderTweetCardPng(
    cacheDir: File,
    tweet: Tweet,
    assets: ShareCardAssets,
    palette: ShareCardPalette,
    showViewCounts: Boolean,
): File {
    val width = 1080
    val outerPad = 48
    val innerPad = 52
    val cardWidth = width - outerPad * 2
    val contentWidth = cardWidth - innerPad * 2

    val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.primaryText
        textSize = 40f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val handlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.secondaryText
        textSize = 30f
    }
    val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.primaryText
        textSize = 38f
    }
    val quoteNamePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.primaryText
        textSize = 31f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val quoteHandlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.secondaryText
        textSize = 27f
    }
    val quoteBodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.primaryText
        textSize = 32f
    }
    val quoteMutedPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.secondaryText
        textSize = 30f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
    }
    val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.secondaryText
        textSize = 28f
    }
    val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.accent
        textSize = 28f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    val headerH = 96f
    val bodyText = tweet.text.trim()
    val bodyLayout = if (bodyText.isNotEmpty()) {
        StaticLayout.Builder
            .obtain(bodyText, 0, bodyText.length, bodyPaint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(10f, 1.15f)
            .setIncludePad(false)
            .build()
    } else null

    val mediaGrid = if (assets.media.isNotEmpty()) {
        computeMediaGridLayout(
            count = assets.media.size,
            width = contentWidth.toFloat(),
            firstAspect = assets.media.first().attachment.aspectRatio,
            gap = 10f,
        )
    } else null

    val quoted = tweet.quotedTweet
    val quotePad = 28f
    val quoteContentWidth = (contentWidth - (quotePad * 2f).toInt()).coerceAtLeast(200)
    val quoteBodyLayout = if (quoted != null) {
        if (quoted.isUnavailable) {
            val msg = quoted.unavailableReason.ifBlank { "This post is unavailable." }
            StaticLayout.Builder
                .obtain(msg, 0, msg.length, quoteMutedPaint, quoteContentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .build()
        } else if (quoted.text.isNotBlank()) {
            val qText = quoted.text.trim()
            StaticLayout.Builder
                .obtain(qText, 0, qText.length, quoteBodyPaint, quoteContentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(6f, 1.12f)
                .setMaxLines(6)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setIncludePad(false)
                .build()
        } else null
    } else null

    val quotedMediaHeight = if (quoted != null && !quoted.isUnavailable && assets.quotedMedia != null) {
        val aspect = assets.quotedMedia.attachment.aspectRatio.coerceIn(1.1f, 2.1f)
        (quoteContentWidth / aspect).coerceIn(200f, 340f)
    } else 0f

    val quotedCardHeight = if (quoted != null) {
        if (quoted.isUnavailable) {
            quotePad * 2f + (quoteBodyLayout?.height ?: 38)
        } else {
            var qh = quotePad + 48f // mini avatar + name row
            if (quoteBodyLayout != null) qh += 16f + quoteBodyLayout.height
            if (quotedMediaHeight > 0f) qh += 18f + quotedMediaHeight
            qh + quotePad
        }
    } else 0f

    val metricsH = 74f
    var contentH = headerH
    if (bodyLayout != null) contentH += 26f + bodyLayout.height
    if (mediaGrid != null && mediaGrid.totalHeight > 0f) contentH += 26f + mediaGrid.totalHeight
    if (quotedCardHeight > 0f) contentH += 26f + quotedCardHeight
    contentH += 34f + metricsH

    val cardHeight = (innerPad * 2 + contentH).roundToInt()
    val height = outerPad * 2 + cardHeight

    val outBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(outBmp)
    canvas.drawColor(palette.bgColor)

    val cardRect = RectF(
        outerPad.toFloat(),
        outerPad.toFloat(),
        (width - outerPad).toFloat(),
        (height - outerPad).toFloat(),
    )
    canvas.drawRoundRect(cardRect, 44f, 44f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.cardColor })
    canvas.drawRoundRect(
        cardRect,
        44f,
        44f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.cardBorder
            style = Paint.Style.STROKE
            strokeWidth = 2f
        },
    )

    val x = (outerPad + innerPad).toFloat()
    var y = (outerPad + innerPad).toFloat()

    // 1. Author Avatar + Display Name + Verified Badge + @handle · time
    val avatarR = 44f
    drawCircularAvatar(
        canvas = canvas,
        bitmap = assets.authorAvatar,
        cx = x + avatarR,
        cy = y + avatarR,
        radius = avatarR,
        fallbackLabel = tweet.author.displayName.ifBlank { tweet.author.handle },
        accentColor = palette.accent,
        onAccentColor = palette.onAccent,
        ringColor = palette.cardBorder,
    )

    val nameX = x + avatarR * 2f + 22f
    val hasBadge = tweet.author.verifiedType != VerifiedType.NONE
    val maxNameW = (x + contentWidth - nameX - (if (hasBadge) 42f else 0f)).coerceAtLeast(120f)
    val displayName = TextUtils.ellipsize(
        tweet.author.displayName.ifBlank { tweet.author.handle },
        namePaint,
        maxNameW,
        TextUtils.TruncateAt.END,
    ).toString()
    canvas.drawText(displayName, nameX, y + 40f, namePaint)
    if (hasBadge) {
        val badgeCx = nameX + namePaint.measureText(displayName) + 20f
        drawVerifiedBadge(canvas, badgeCx, y + 27f, 14f, tweet.author.verifiedType)
    }

    val handleLine = buildString {
        append("@").append(tweet.author.handle)
        if (tweet.createdAtEpochMs > 0L) {
            append(" · ").append(relativeTime(tweet.createdAtEpochMs / 1000.0))
        }
    }
    val clippedHandle = TextUtils.ellipsize(handleLine, handlePaint, x + contentWidth - nameX, TextUtils.TruncateAt.END).toString()
    canvas.drawText(clippedHandle, nameX, y + 80f, handlePaint)

    y += headerH

    // 2. Post Body Text
    if (bodyLayout != null) {
        y += 26f
        canvas.save()
        canvas.translate(x, y)
        bodyLayout.draw(canvas)
        canvas.restore()
        y += bodyLayout.height
    }

    // 3. Attached Media Grid (up to 4 photos / video previews)
    if (mediaGrid != null && mediaGrid.totalHeight > 0f) {
        y += 26f
        val containerRect = RectF(x, y, x + contentWidth, y + mediaGrid.totalHeight)
        val clipPath = Path().apply { addRoundRect(containerRect, 24f, 24f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(clipPath)
        mediaGrid.tiles.forEachIndexed { idx, tile ->
            val item = assets.media.getOrNull(idx) ?: return@forEachIndexed
            val dst = RectF(x + tile.left, y + tile.top, x + tile.right, y + tile.bottom)
            drawMediaTile(
                canvas = canvas,
                dst = dst,
                bitmap = item.bitmap,
                mediaType = item.attachment.type,
                placeholderColor = palette.mediaPlaceholder,
            )
        }
        canvas.restore()
        canvas.drawRoundRect(
            containerRect,
            24f,
            24f,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.cardBorder
                style = Paint.Style.STROKE
                strokeWidth = 2f
            },
        )
        y += mediaGrid.totalHeight
    }

    // 4. Quoted Tweet Sub-Card
    if (quoted != null && quotedCardHeight > 0f) {
        y += 26f
        drawQuotedTweetCard(
            canvas = canvas,
            left = x,
            top = y,
            width = contentWidth.toFloat(),
            height = quotedCardHeight,
            pad = quotePad,
            quoted = quoted,
            quotedAvatar = assets.quotedAvatar,
            quotedMedia = assets.quotedMedia,
            quotedMediaHeight = quotedMediaHeight,
            bodyLayout = quoteBodyLayout,
            namePaint = quoteNamePaint,
            handlePaint = quoteHandlePaint,
            palette = palette,
        )
        y += quotedCardHeight
    }

    // 5. Divider + Metrics + Brand Mark
    y += 34f
    canvas.drawLine(
        x,
        y,
        x + contentWidth,
        y,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.divider
            strokeWidth = 2f
        },
    )

    val stats = buildList {
        if (tweet.metrics.replies > 0) add("${formatCount(tweet.metrics.replies.toInt())} replies")
        if (tweet.metrics.reposts > 0) add("${formatCount(tweet.metrics.reposts.toInt())} reposts")
        if (tweet.metrics.likes > 0) add("${formatCount(tweet.metrics.likes.toInt())} likes")
        if (showViewCounts && tweet.metrics.views > 0) add("${formatCount(tweet.metrics.views.toInt())} views")
    }.joinToString("  ·  ").ifBlank { "Shared from Ilay for X" }
    val brandText = "Ilay for X"
    val brandW = brandPaint.measureText(brandText)
    val maxStatsW = (contentWidth - brandW - 24f).coerceAtLeast(160f)
    val clippedStats = TextUtils.ellipsize(stats, metaPaint, maxStatsW, TextUtils.TruncateAt.END).toString()
    canvas.drawText(clippedStats, x, y + 50f, metaPaint)
    canvas.drawText(brandText, x + contentWidth - brandW, y + 50f, brandPaint)

    val shareDir = File(cacheDir, "share_images").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 30L * 60L * 1000L
    shareDir.listFiles()?.forEach { stale ->
        if (stale.isFile && stale.lastModified() < cutoff) stale.delete()
    }
    val outFile = com.bennybar.luli_for_reddit.core.SafeFiles.childFile(
        parent = shareDir,
        segment = "share_tweet_${tweet.id}",
        extension = ".png",
        fallback = "share_tweet",
    )
    try {
        FileOutputStream(outFile).use { outBmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
    } finally {
        outBmp.recycle()
    }
    return outFile
}

private fun drawCircularAvatar(
    canvas: Canvas,
    bitmap: Bitmap?,
    cx: Float,
    cy: Float,
    radius: Float,
    fallbackLabel: String,
    accentColor: Int,
    onAccentColor: Int,
    ringColor: Int,
) {
    if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
        val dst = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        val path = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(path)
        drawCenterCroppedBitmap(canvas, bitmap, dst)
        canvas.restore()
        canvas.drawCircle(
            cx,
            cy,
            radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = ringColor
                style = Paint.Style.STROKE
                strokeWidth = 2f
            },
        )
    } else {
        canvas.drawCircle(cx, cy, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor })
        val initialPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onAccentColor
            textSize = radius * 0.92f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val initial = fallbackLabel.trim().take(1).uppercase().ifBlank { "X" }
        val textOffset = (initialPaint.descent() + initialPaint.ascent()) / 2f
        canvas.drawText(initial, cx, cy - textOffset, initialPaint)
    }
}

private fun drawVerifiedBadge(canvas: Canvas, cx: Float, cy: Float, radius: Float, type: VerifiedType) {
    val bg = when (type) {
        VerifiedType.BLUE -> 0xFF1D9BF0.toInt()
        VerifiedType.GOLD -> 0xFFE2B719.toInt()
        VerifiedType.GREY -> 0xFF829AAB.toInt()
        VerifiedType.NONE -> return
    }
    canvas.drawCircle(cx, cy, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bg })
    val checkPath = Path().apply {
        moveTo(cx - radius * 0.42f, cy + radius * 0.02f)
        lineTo(cx - radius * 0.10f, cy + radius * 0.34f)
        lineTo(cx + radius * 0.46f, cy - radius * 0.32f)
    }
    canvas.drawPath(
        checkPath,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = radius * 0.24f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        },
    )
}

private fun drawMediaTile(
    canvas: Canvas,
    dst: RectF,
    bitmap: Bitmap?,
    mediaType: MediaType,
    placeholderColor: Int,
) {
    canvas.drawRect(dst, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = placeholderColor })
    if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
        drawCenterCroppedBitmap(canvas, bitmap, dst)
    }
    when (mediaType) {
        MediaType.VIDEO -> {
            val cx = dst.centerX()
            val cy = dst.centerY()
            val r = min(dst.width(), dst.height()).coerceAtLeast(120f) * 0.14f
            val clampedR = r.coerceIn(32f, 52f)
            canvas.drawCircle(cx, cy, clampedR, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xA6000000.toInt() })
            canvas.drawCircle(
                cx,
                cy,
                clampedR,
                Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x80FFFFFF.toInt()
                    style = Paint.Style.STROKE
                    strokeWidth = 2.5f
                },
            )
            val tri = Path().apply {
                val s = clampedR * 0.44f
                moveTo(cx - s * 0.55f, cy - s)
                lineTo(cx + s * 1.05f, cy)
                lineTo(cx - s * 0.55f, cy + s)
                close()
            }
            canvas.drawPath(tri, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() })
        }
        MediaType.GIF -> {
            val badgeRect = RectF(dst.left + 16f, dst.bottom - 52f, dst.left + 92f, dst.bottom - 16f)
            canvas.drawRoundRect(badgeRect, 10f, 10f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8000000.toInt() })
            val gifPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                textSize = 22f
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val off = (gifPaint.descent() + gifPaint.ascent()) / 2f
            canvas.drawText("GIF", badgeRect.centerX(), badgeRect.centerY() - off, gifPaint)
        }
        MediaType.PHOTO -> Unit
    }
}

private fun drawCenterCroppedBitmap(canvas: Canvas, bitmap: Bitmap, dst: RectF) {
    val bw = bitmap.width.toFloat()
    val bh = bitmap.height.toFloat()
    val dw = dst.width()
    val dh = dst.height()
    if (bw <= 0f || bh <= 0f || dw <= 0f || dh <= 0f) return
    val srcAspect = bw / bh
    val dstAspect = dw / dh
    val srcRect = if (srcAspect > dstAspect) {
        val cropW = (bh * dstAspect).roundToInt().coerceIn(1, bitmap.width)
        val left = ((bitmap.width - cropW) / 2).coerceAtLeast(0)
        Rect(left, 0, left + cropW, bitmap.height)
    } else {
        val cropH = (bw / dstAspect).roundToInt().coerceIn(1, bitmap.height)
        val top = ((bitmap.height - cropH) / 2).coerceAtLeast(0)
        Rect(0, top, bitmap.width, top + cropH)
    }
    canvas.drawBitmap(bitmap, srcRect, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
}

private fun drawQuotedTweetCard(
    canvas: Canvas,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    pad: Float,
    quoted: QuotedTweet,
    quotedAvatar: Bitmap?,
    quotedMedia: ResolvedMediaBitmap?,
    quotedMediaHeight: Float,
    bodyLayout: StaticLayout?,
    namePaint: TextPaint,
    handlePaint: TextPaint,
    palette: ShareCardPalette,
) {
    val rect = RectF(left, top, left + width, top + height)
    canvas.drawRoundRect(rect, 28f, 28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.quotedCardColor })
    canvas.drawRoundRect(
        rect,
        28f,
        28f,
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.quotedBorder
            style = Paint.Style.STROKE
            strokeWidth = 2f
        },
    )

    val qx = left + pad
    var qy = top + pad
    if (quoted.isUnavailable) {
        if (bodyLayout != null) {
            canvas.save()
            canvas.translate(qx, qy)
            bodyLayout.draw(canvas)
            canvas.restore()
        }
        return
    }

    val qAuthor = quoted.author
    val miniR = 22f
    drawCircularAvatar(
        canvas = canvas,
        bitmap = quotedAvatar,
        cx = qx + miniR,
        cy = qy + miniR,
        radius = miniR,
        fallbackLabel = qAuthor?.displayName?.ifBlank { qAuthor.handle } ?: "X",
        accentColor = palette.accent,
        onAccentColor = palette.onAccent,
        ringColor = palette.quotedBorder,
    )

    val textStartX = qx + miniR * 2f + 14f
    val rightEdge = left + width - pad
    val qNameRaw = qAuthor?.displayName?.ifBlank { qAuthor.handle } ?: "Quoted post"
    val qHandleRaw = qAuthor?.handle?.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty()
    val hasBadge = (qAuthor?.verifiedType ?: VerifiedType.NONE) != VerifiedType.NONE
    val maxNameW = ((rightEdge - textStartX) * 0.56f).coerceAtLeast(100f)
    val clippedName = TextUtils.ellipsize(qNameRaw, namePaint, maxNameW, TextUtils.TruncateAt.END).toString()
    val baselineY = qy + 32f
    canvas.drawText(clippedName, textStartX, baselineY, namePaint)
    var cursorX = textStartX + namePaint.measureText(clippedName) + 10f
    if (hasBadge && qAuthor != null) {
        drawVerifiedBadge(canvas, cursorX + 10f, baselineY - 10f, 11f, qAuthor.verifiedType)
        cursorX += 28f
    }
    if (qHandleRaw.isNotBlank() && cursorX + 40f < rightEdge) {
        val clippedHandle = TextUtils.ellipsize(qHandleRaw, handlePaint, rightEdge - cursorX, TextUtils.TruncateAt.END).toString()
        canvas.drawText(clippedHandle, cursorX, baselineY, handlePaint)
    }

    qy += 48f
    if (bodyLayout != null) {
        qy += 16f
        canvas.save()
        canvas.translate(qx, qy)
        bodyLayout.draw(canvas)
        canvas.restore()
        qy += bodyLayout.height
    }

    if (quotedMedia != null && quotedMediaHeight > 0f) {
        qy += 18f
        val qMediaRect = RectF(qx, qy, rightEdge, qy + quotedMediaHeight)
        val path = Path().apply { addRoundRect(qMediaRect, 18f, 18f, Path.Direction.CW) }
        canvas.save()
        canvas.clipPath(path)
        drawMediaTile(
            canvas = canvas,
            dst = qMediaRect,
            bitmap = quotedMedia.bitmap,
            mediaType = quotedMedia.attachment.type,
            placeholderColor = palette.mediaPlaceholder,
        )
        canvas.restore()
    }
}
