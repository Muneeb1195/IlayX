package com.bennybar.luli_for_reddit.feature.media

import android.content.Intent
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.FileProvider
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.ui.Overlays
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val KEEP_MS = 30 * 60_000L

/** Whether this tweet has downloadable image/GIF/MP4 media for "Share as media". */
fun canShareAsMedia(tweet: Tweet): Boolean =
    tweet.media.any { m ->
        when (m.type) {
            MediaType.PHOTO -> m.url.isNotBlank()
            MediaType.VIDEO, MediaType.GIF -> !m.videoUrl.isNullOrBlank()
        }
    }

/** Downloads the tweet's media attachments into cache and shares them via Android's share sheet. */
fun shareAsMedia(tweet: Tweet) {
    val nav = app.navigatorOrNull ?: return
    val progress = MutableStateFlow(0L to 0L)
    val finished = MutableStateFlow(false)
    val root = File(app.context.cacheDir, "share_media")
    val dir = File(root, System.currentTimeMillis().toString())

    val job = app.scope.launch(Dispatchers.IO) {
        try {
            root.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > KEEP_MS) it.deleteRecursively() }
            dir.mkdirs()
            val files = downloadTweetFiles(tweet, dir) { got, total -> progress.value = got to total }
            if (files.isEmpty()) throw IllegalStateException("No downloadable media")
            val ctx = app.context
            val uris = files.map { FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", it) }
            val mimes = files.map { mimeFor(it.extension, it.extension == "mp4") }
            val send = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]).setType(mimes[0])
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE)
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                    .setType(if (mimes.all { it.startsWith("image/") }) "image/*" else "*/*")
            }
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            finished.value = true
            withContext(Dispatchers.Main) {
                ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            app.scope.launch(Dispatchers.IO) {
                delay(KEEP_MS)
                dir.deleteRecursively()
            }
        } catch (e: CancellationException) {
            dir.deleteRecursively()
            throw e
        } catch (_: Exception) {
            dir.deleteRecursively()
            finished.value = true
            nav.showSnackbar("Couldn't download media to share")
        }
    }
    job.invokeOnCompletion { cause ->
        if (cause is CancellationException) {
            dir.deleteRecursively()
            nav.showSnackbar("Share cancelled")
        }
        finished.value = true
    }
    app.scope.launch {
        Overlays.show<Unit> { done ->
            LaunchedEffect(Unit) {
                finished.first { it }
                done(null)
            }
            SavingDialog(progress, onCancel = { job.cancel() }, verb = "Downloading")
        }
    }
}

private suspend fun downloadTweetFiles(
    tweet: Tweet,
    dir: File,
    onProgress: (Long, Long) -> Unit,
): List<File> {
    val out = ArrayList<File>(tweet.media.size)
    tweet.media.forEachIndexed { i, m ->
        val suffix = if (i > 0) "_$i" else ""
        when (m.type) {
            MediaType.PHOTO -> {
                val url = AdaptiveImageQualitySelector.imageUrlFor(m.url, fullScreen = true)
                val file = File(dir, "ilay_x_${tweet.id}$suffix.jpg")
                downloadTo(url, file, onProgress)
                out += file
            }
            MediaType.VIDEO, MediaType.GIF -> {
                val url = m.videoUrl ?: return@forEachIndexed
                val file = File(dir, "ilay_x_${tweet.id}$suffix.mp4")
                downloadTo(url, file, onProgress)
                out += file
            }
        }
    }
    return out
}
