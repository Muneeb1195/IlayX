package com.bennybar.luli_for_reddit.feature.post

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
import com.bennybar.luli_for_reddit.core.SafeFiles
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.QuotedTweet
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.VerifiedType
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

internal const val MAX_SHARE_BODY_LINES = 48
internal const val MAX_SHARE_BITMAP_HEIGHT = 4096

/**
 * Computes the final PNG canvas height bounded to [MAX_SHARE_BITMAP_HEIGHT] so very long
 * Note Tweets or tall media combinations cannot trigger an OutOfMemoryError.
 */
internal fun computeBoundedCardHeight(
    outerPad: Int,
    innerPad: Int,
    contentHeight: Float,
): Int {
    val safeContent = if (contentHeight.isFinite()) contentHeight.coerceAtLeast(1f) else 1f
    val minHeight = outerPad * 2 + innerPad * 2 + 1
    val rawHeight = outerPad * 2 + (innerPad * 2 + safeContent).roundToInt()
    return rawHeight.coerceIn(minHeight, MAX_SHARE_BITMAP_HEIGHT)
}

internal fun renderTweetCardPng(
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
            .setMaxLines(MAX_SHARE_BODY_LINES)
            .setEllipsize(TextUtils.TruncateAt.END)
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
                .setMaxLines(4)
                .setEllipsize(TextUtils.TruncateAt.END)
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
        val aspect = clampQuotedMediaAspect(assets.quotedMedia.attachment.aspectRatio)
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

    val height = computeBoundedCardHeight(outerPad, innerPad, contentH)

    val outBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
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
        val footerTopY = (height - outerPad - innerPad - metricsH).coerceAtLeast(y + headerH + 34f)
        val contentClipBottom = (footerTopY - 16f).coerceAtLeast(y + headerH)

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

        // Clip body, media, and quote above the footer area so clamped cards never bleed into metrics.
        canvas.save()
        canvas.clipRect(x, y, x + contentWidth, contentClipBottom)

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
        if (mediaGrid != null && mediaGrid.totalHeight > 0f && y < contentClipBottom) {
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
        if (quoted != null && quotedCardHeight > 0f && y < contentClipBottom) {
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
        }

        canvas.restore()

        // 5. Divider + Metrics + Brand Mark (pinned cleanly at footerTopY)
        canvas.drawLine(
            x,
            footerTopY,
            x + contentWidth,
            footerTopY,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = palette.divider
                strokeWidth = 2f
            },
        )

        val stats = buildList {
            if (tweet.metrics.replies > 0L) add("${formatCount(tweet.metrics.replies)} replies")
            if (tweet.metrics.reposts > 0L) add("${formatCount(tweet.metrics.reposts)} reposts")
            if (tweet.metrics.likes > 0L) add("${formatCount(tweet.metrics.likes)} likes")
            if (showViewCounts && tweet.metrics.views > 0L) add("${formatCount(tweet.metrics.views)} views")
        }.joinToString("  ·  ").ifBlank { "Shared from Ilay for X" }
        val brandText = "Ilay for X"
        val brandW = brandPaint.measureText(brandText)
        val maxStatsW = (contentWidth - brandW - 24f).coerceAtLeast(160f)
        val clippedStats = TextUtils.ellipsize(stats, metaPaint, maxStatsW, TextUtils.TruncateAt.END).toString()
        canvas.drawText(clippedStats, x, footerTopY + 50f, metaPaint)
        canvas.drawText(brandText, x + contentWidth - brandW, footerTopY + 50f, brandPaint)

        val shareDir = File(cacheDir, "share_images").apply { mkdirs() }
        val cutoff = System.currentTimeMillis() - 30L * 60L * 1000L
        shareDir.listFiles()?.forEach { stale ->
            if (stale.isFile && stale.lastModified() < cutoff) stale.delete()
        }
        val outFile = SafeFiles.childFile(
            parent = shareDir,
            segment = "share_tweet_${tweet.id}",
            extension = ".png",
            fallback = "share_tweet",
        )
        val tmpFile = File(shareDir, "${outFile.name}.${System.nanoTime()}.tmp")
        try {
            FileOutputStream(tmpFile).use { fos ->
                if (!outBmp.compress(Bitmap.CompressFormat.PNG, 95, fos)) {
                    throw IllegalStateException("Failed to encode share image PNG")
                }
                fos.flush()
            }
            if (!tmpFile.renameTo(outFile)) {
                outFile.delete()
                if (!tmpFile.renameTo(outFile)) {
                    tmpFile.copyTo(outFile, overwrite = true)
                    tmpFile.delete()
                }
            }
        } catch (t: Throwable) {
            tmpFile.delete()
            throw t
        }
        return outFile
    } finally {
        outBmp.recycle()
    }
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
        val initial = fallbackLabel.trim().take(1).uppercase(Locale.US).ifBlank { "X" }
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
