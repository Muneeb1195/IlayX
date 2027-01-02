package com.bennybar.luli_for_reddit.core.net

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * First-party chunked media uploader targeting `https://upload.x.com/i/media/upload.json`.
 * Supports images (`tweet_image`), animated GIFs (`tweet_gif`), videos (`tweet_video`),
 * and DM photos (`dm_image`) via X's INIT -> 2MB streaming APPEND -> FINALIZE -> STATUS flow.
 */
class XMediaUploader(
    private val httpClient: OkHttpClient,
    private val txIdProvider: XClientTransactionIdProvider,
) {
    enum class MediaCategory(val wireValue: String) {
        TWEET_IMAGE("tweet_image"),
        TWEET_GIF("tweet_gif"),
        TWEET_VIDEO("tweet_video"),
        DM_IMAGE("dm_image"),
    }

    suspend fun uploadUri(
        resolver: ContentResolver,
        uri: Uri,
        account: XAccountSession,
        forDm: Boolean = false,
        onProgress: ((Float) -> Unit)? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            val mimeType = resolver.getType(uri)?.takeIf { it.isNotBlank() } ?: "image/jpeg"
            val category = when {
                forDm -> MediaCategory.DM_IMAGE
                mimeType.startsWith("video/") -> MediaCategory.TWEET_VIDEO
                mimeType.equals("image/gif", ignoreCase = true) -> MediaCategory.TWEET_GIF
                else -> MediaCategory.TWEET_IMAGE
            }
            val totalBytes = resolveContentSize(resolver, uri, maxBytesForCategory(category))
            uploadStream(
                totalBytes = totalBytes,
                mimeType = mimeType,
                category = category,
                account = account,
                onProgress = onProgress,
                openStream = { resolver.openInputStream(uri) ?: error("Unable to read selected media file") },
            ).getOrThrow()
        }
    }

    suspend fun uploadBytes(
        bytes: ByteArray,
        mimeType: String,
        category: MediaCategory,
        account: XAccountSession,
        onProgress: ((Float) -> Unit)? = null,
    ): Result<String> = uploadStream(
        totalBytes = bytes.size.toLong(),
        mimeType = mimeType,
        category = category,
        account = account,
        onProgress = onProgress,
        openStream = { ByteArrayInputStream(bytes) },
    )

    private suspend fun uploadStream(
        totalBytes: Long,
        mimeType: String,
        category: MediaCategory,
        account: XAccountSession,
        onProgress: ((Float) -> Unit)?,
        openStream: () -> InputStream,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatchingCancellable {
            validateUploadSize(totalBytes, category)
            onProgress?.invoke(0.05f)

            // 1. INIT
            val initBody = FormBody.Builder()
                .add("command", "INIT")
                .add("total_bytes", totalBytes.toString())
                .add("media_type", mimeType)
                .add("media_category", category.wireValue)
                .build()
            val initReq = baseRequest(account, "POST").post(initBody).build()
            val mediaId = httpClient.await(initReq).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("Media INIT failed (HTTP ${resp.code}): ${body.take(180)}")
                JSONObject(body).optString("media_id_string")
            }
            if (mediaId.isBlank()) error("X did not return a media_id")

            // 2. Streaming chunked APPEND (bounded 2 MB segments)
            val totalChunks = ((totalBytes + CHUNK_SIZE_BYTES - 1L) / CHUNK_SIZE_BYTES).coerceAtLeast(1L)
            val ext = when {
                mimeType.contains("png") -> "png"
                mimeType.contains("gif") -> "gif"
                mimeType.contains("mp4") -> "mp4"
                mimeType.contains("webp") -> "webp"
                else -> "jpg"
            }
            val chunkBuffer = ByteArray(CHUNK_SIZE_BYTES)
            var segmentIndex = 0
            var uploadedBytes = 0L
            openStream().use { input ->
                while (true) {
                    val readCount = readUpTo(input, chunkBuffer)
                    if (readCount <= 0) break
                    uploadedBytes += readCount
                    if (uploadedBytes > maxBytesForCategory(category)) {
                        error("Selected media exceeds the maximum upload size")
                    }
                    val appendBody = MultipartBody.Builder()
                        .setType(MultipartBody.FORM)
                        .addFormDataPart("command", "APPEND")
                        .addFormDataPart("media_id", mediaId)
                        .addFormDataPart("segment_index", segmentIndex.toString())
                        .addFormDataPart(
                            "media",
                            "upload_$segmentIndex.$ext",
                            chunkBuffer.toRequestBody(mimeType.toMediaType(), offset = 0, byteCount = readCount),
                        )
                        .build()
                    val appendReq = baseRequest(account, "POST").post(appendBody).build()
                    httpClient.await(appendReq).use { resp ->
                        if (!resp.isSuccessful) error("Media APPEND chunk $segmentIndex failed (HTTP ${resp.code})")
                    }
                    segmentIndex++
                    onProgress?.invoke(0.1f + 0.7f * (segmentIndex.toFloat() / totalChunks.toFloat()).coerceIn(0f, 1f))
                }
            }
            if (uploadedBytes <= 0L) error("Media payload is empty")

            // 3. FINALIZE
            val finalizeBody = FormBody.Builder()
                .add("command", "FINALIZE")
                .add("media_id", mediaId)
                .build()
            val finalizeReq = baseRequest(account, "POST").post(finalizeBody).build()
            val finalizeJson = httpClient.await(finalizeReq).use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) error("Media FINALIZE failed (HTTP ${resp.code}): ${body.take(180)}")
                runCatching { JSONObject(body) }.getOrNull()
            }
            onProgress?.invoke(0.85f)

            // 4. STATUS polling for async transcoding (videos / GIFs)
            var processing = finalizeJson?.optJSONObject("processing_info")
            var attempts = 0
            while (processing != null && attempts < 25) {
                val state = processing.optString("state")
                if (state == "succeeded") break
                if (state == "failed") {
                    val errMsg = processing.optJSONObject("error")?.optString("message").orEmpty()
                    error(errMsg.ifBlank { "X media processing failed" })
                }
                val waitSec = processing.optInt("check_after_secs", 2).coerceIn(1, 10)
                delay(waitSec * 1000L)
                val statusUrl = XConstants.UPLOAD_URL.toHttpUrl().newBuilder()
                    .addQueryParameter("command", "STATUS")
                    .addQueryParameter("media_id", mediaId)
                    .build()
                    .toString()
                val statusReq = baseRequest(account, "GET", statusUrl).get().build()
                processing = httpClient.await(statusReq).use { resp ->
                    if (!resp.isSuccessful) error("Media STATUS check failed (HTTP ${resp.code})")
                    runCatching { JSONObject(resp.body.string()).optJSONObject("processing_info") }.getOrNull()
                }
                attempts++
            }
            if (processing != null) {
                val finalState = processing.optString("state")
                if (finalState == "failed") {
                    val errMsg = processing.optJSONObject("error")?.optString("message").orEmpty()
                    error(errMsg.ifBlank { "X media processing failed" })
                }
                if (finalState != "succeeded") {
                    error("X media processing timed out (state=${finalState.ifBlank { "unknown" }})")
                }
            }
            onProgress?.invoke(1f)
            mediaId
        }
    }

    private fun resolveContentSize(resolver: ContentResolver, uri: Uri, maxAllowedBytes: Long): Long {
        val afdLen = runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()
        if (afdLen != null && afdLen > 0L) return afdLen

        val cursorLen = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) c.getLong(idx) else null
            }
        }.getOrNull()
        if (cursorLen != null && cursorLen > 0L) return cursorLen

        // Fallback for virtual streams without declared size: count bytes safely up to limit + 1.
        var total = 0L
        val scratch = ByteArray(64 * 1024)
        resolver.openInputStream(uri)?.use { input ->
            while (true) {
                val n = input.read(scratch)
                if (n < 0) break
                total += n
                if (total > maxAllowedBytes) {
                    error("Selected media exceeds the maximum upload size")
                }
            }
        } ?: error("Unable to read selected media file")
        return total
    }

    private fun readUpTo(input: InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val n = input.read(buffer, total, buffer.size - total)
            if (n < 0) break
            total += n
        }
        return total
    }

    private suspend fun baseRequest(
        account: XAccountSession,
        method: String,
        url: String = XConstants.UPLOAD_URL,
    ): Request.Builder {
        val txId = txIdProvider.generate(method, "/i/media/upload.json", account.cookieHeader)
        return Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
            .header("Cookie", account.cookieHeader)
            .header("x-csrf-token", account.ct0)
            .header("x-twitter-auth-type", "OAuth2Session")
            .header("x-twitter-active-user", "yes")
            .header("x-client-transaction-id", txId)
            .header("User-Agent", XConstants.WEB_USER_AGENT)
            .header("Origin", XConstants.BASE_URL)
            .header("Referer", "${XConstants.BASE_URL}/compose/post")
    }

    companion object {
        private const val CHUNK_SIZE_BYTES = 2 * 1024 * 1024 // 2 MB
        internal const val MAX_IMAGE_OR_GIF_BYTES = 15L * 1024L * 1024L
        internal const val MAX_VIDEO_BYTES = 512L * 1024L * 1024L

        internal fun maxBytesForCategory(category: MediaCategory): Long = when (category) {
            MediaCategory.TWEET_VIDEO -> MAX_VIDEO_BYTES
            MediaCategory.TWEET_IMAGE,
            MediaCategory.TWEET_GIF,
            MediaCategory.DM_IMAGE,
            -> MAX_IMAGE_OR_GIF_BYTES
        }

        internal fun validateUploadSize(totalBytes: Long, category: MediaCategory) {
            require(totalBytes > 0L) { "Media payload is empty" }
            val max = maxBytesForCategory(category)
            require(totalBytes <= max) {
                "Media file is too large (limit ${max / (1024L * 1024L)} MB)"
            }
        }
    }
}
