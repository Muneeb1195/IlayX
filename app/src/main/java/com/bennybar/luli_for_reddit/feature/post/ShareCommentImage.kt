package com.bennybar.luli_for_reddit.feature.post

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Renders any [Tweet] or reply into a crisp, high-DPI Material 3 card PNG and launches
 * Android's share sheet via FileProvider (ported from Ilay's `ShareCommentImage.kt`).
 */
fun shareTweetAsImage(tweet: Tweet) {
    val nav = app.navigatorOrNull ?: return
    val ctx = app.context
    app.scope.launch {
        runCatching {
            val file = withContext(Dispatchers.Default) {
                renderTweetCardPng(ctx.cacheDir, tweet)
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(intent, "Share post as image").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            nav.showActionError("share as image", it)
        }
    }
}

private fun renderTweetCardPng(cacheDir: File, tweet: Tweet): File {
    val width = 1080
    val outerPad = 56
    val innerPad = 56
    val cardWidth = width - outerPad * 2
    val textWidth = cardWidth - innerPad * 2

    val dark = app.settings.value.themeMode == com.bennybar.luli_for_reddit.settings.ThemeMode.DARK || app.settings.value.amoled
    val bgColor = if (app.settings.value.amoled) 0xFF000000.toInt() else if (dark) 0xFF141218.toInt() else 0xFFF3EDF7.toInt()
    val cardColor = if (app.settings.value.amoled) 0xFF121212.toInt() else if (dark) 0xFF211F26.toInt() else 0xFFFFFFFF.toInt()
    val primaryText = if (dark) 0xFFE6E0E9.toInt() else 0xFF1D1B20.toInt()
    val secondaryText = if (dark) 0xFFCAC4D0.toInt() else 0xFF49454F.toInt()
    val accent = if (dark) 0xFFD0BCFF.toInt() else 0xFF6750A4.toInt()

    val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryText
        textSize = 42f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val handlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = secondaryText
        textSize = 32f
    }
    val bodyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = primaryText
        textSize = 40f
    }
    val metaPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = secondaryText
        textSize = 30f
    }
    val brandPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        textSize = 28f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    val bodyText = tweet.text.ifBlank { "(media post)" }
    val bodyLayout = StaticLayout.Builder
        .obtain(bodyText, 0, bodyText.length, bodyPaint, textWidth)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
        .setLineSpacing(10f, 1.15f)
        .setIncludePad(false)
        .build()

    val headerH = 104
    val metricsH = 72
    val cardHeight = innerPad + headerH + 28 + bodyLayout.height + 36 + metricsH + innerPad
    val height = outerPad * 2 + cardHeight

    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    canvas.drawColor(bgColor)

    val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cardColor }
    val cardRect = RectF(outerPad.toFloat(), outerPad.toFloat(), (width - outerPad).toFloat(), (height - outerPad).toFloat())
    canvas.drawRoundRect(cardRect, 48f, 48f, cardPaint)

    val x = (outerPad + innerPad).toFloat()
    var y = (outerPad + innerPad).toFloat()

    // Author avatar initial circle
    val avatarR = 44f
    val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    canvas.drawCircle(x + avatarR, y + avatarR, avatarR, avatarPaint)
    val initialPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) 0xFF381E72.toInt() else 0xFFFFFFFF.toInt()
        textSize = 42f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val initial = tweet.author.displayName.ifBlank { tweet.author.handle }.take(1).uppercase()
    canvas.drawText(initial, x + avatarR, y + avatarR + 15f, initialPaint)

    val nameX = x + avatarR * 2 + 24f
    canvas.drawText(tweet.author.displayName.ifBlank { tweet.author.handle }, nameX, y + 42f, namePaint)
    canvas.drawText("@${tweet.author.handle} · ${relativeTime(tweet.createdAtMs / 1000.0)}", nameX, y + 82f, handlePaint)

    y += headerH + 28f
    canvas.save()
    canvas.translate(x, y)
    bodyLayout.draw(canvas)
    canvas.restore()

    y += bodyLayout.height + 36f
    val divPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (dark) 0x33FFFFFF else 0x1F000000
        strokeWidth = 2f
    }
    canvas.drawLine(x, y, x + textWidth, y, divPaint)

    val stats = buildList {
        if (tweet.metrics.replies > 0) add("${formatCount(tweet.metrics.replies.toInt())} replies")
        if (tweet.metrics.reposts > 0) add("${formatCount(tweet.metrics.reposts.toInt())} reposts")
        if (tweet.metrics.likes > 0) add("${formatCount(tweet.metrics.likes.toInt())} likes")
    }.joinToString("  ·  ").ifBlank { "Ilay for X" }
    canvas.drawText(stats, x, y + 48f, metaPaint)

    val brandW = brandPaint.measureText("Ilay for X")
    canvas.drawText("Ilay for X", x + textWidth - brandW, y + 48f, brandPaint)

    val outFile = File(cacheDir, "share_tweet_${tweet.id}.png")
    FileOutputStream(outFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
    bmp.recycle()
    return outFile
}
