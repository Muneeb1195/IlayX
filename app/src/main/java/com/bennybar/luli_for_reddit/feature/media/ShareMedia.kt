package com.bennybar.luli_for_reddit.feature.media

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.runtime.LaunchedEffect
import androidx.core.content.FileProvider
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.SafeFiles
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
import java.util.UUID

private const val KEEP_MS = 30 * 60_000L
private val activeShareMediaGuard = ActiveExportGuard()

/** Whether this tweet has downloadable image/GIF/MP4 media for "Share as media". */
fun canShareAsMedia(tweet: Tweet): Boolean = resolveDownloadableMedia(tweet).isNotEmpty()

/** Downloads the tweet's media attachments into cache and shares them via Android's share sheet. */
fun shareAsMedia(tweet: Tweet) {
    val items = resolveDownloadableMedia(tweet)
    if (items.isEmpty()) {
        app.navigatorOrNull?.showSnackbar("This media can't be shared directly")
        return
    }
    val dedupKey = tweet.id.ifBlank { items.joinToString("|") { it.url } }
    if (!activeShareMediaGuard.tryAcquire(dedupKey)) return

    val progress = MutableStateFlow(0L to 0L)
    val finished = MutableStateFlow(false)
    val root = File(app.context.cacheDir, "share_media")
    val dir = File(root, "${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}")

    val job = app.scope.launch(Dispatchers.IO) {
        try {
            root.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > KEEP_MS) it.deleteRecursively() }
            dir.mkdirs()
            val files = downloadTweetFiles(tweet.id, items, dir) { got, total -> progress.value = got to total }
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
        } catch (_: ActivityNotFoundException) {
            dir.deleteRecursively()
            finished.value = true
            app.navigatorOrNull?.showSnackbar("No app available to share media")
        } catch (_: Exception) {
            dir.deleteRecursively()
            finished.value = true
            app.navigatorOrNull?.showSnackbar("Couldn't download media to share")
        }
    }
    job.invokeOnCompletion { cause ->
        if (cause is CancellationException) {
            dir.deleteRecursively()
            app.navigatorOrNull?.showSnackbar("Share cancelled")
        }
        finished.value = true
        activeShareMediaGuard.release(dedupKey)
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
    tweetId: String,
    items: List<MediaDownloadItem>,
    dir: File,
    onProgress: (Long, Long) -> Unit,
): List<File> {
    val out = ArrayList<File>(items.size)
    items.forEachIndexed { i, item ->
        val suffix = if (i > 0) "_$i" else ""
        val ext = inferExtension(item.url, item.isVideo)
        val file = SafeFiles.childFile(dir, "ilay_x_${tweetId}$suffix", ".$ext", fallback = "ilay_x$suffix")
        downloadTo(item.url, file, onProgress)
        out += file
    }
    return out
}
