package com.bennybar.luli_for_reddit.feature.about

import android.content.Intent
import androidx.core.content.FileProvider
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * Downloads a release APK from GitHub Releases into cacheDir and launches Android's
 * package installer via FileProvider (ported from Ilay's `InAppUpdate.kt`).
 */
fun startInAppUpdate(apkUrl: String, tagName: String) {
    val nav = app.navigatorOrNull ?: return
    val ctx = app.context
    nav.showSnackbar("Downloading $tagName…")
    app.scope.launch {
        runCatching {
            val file = withContext(Dispatchers.IO) {
                val outDir = File(ctx.cacheDir, "updates").apply { mkdirs() }
                val outFile = File(outDir, "ilay-for-x-${tagName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}.apk")
                val req = Request.Builder().url(apkUrl).build()
                Http.client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                    resp.body.byteStream().use { input ->
                        FileOutputStream(outFile).use { output -> input.copyTo(output) }
                    }
                }
                outFile
            }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }.onFailure {
            nav.showActionError("download update", it)
        }
    }
}
