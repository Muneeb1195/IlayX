package com.bennybar.luli_for_reddit.core.net

import android.content.ContentResolver
import android.net.Uri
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

/**
 * First-party chunked media uploader targeting `https://upload.x.com/i/media/upload.json`.
 * Supports images (`tweet_image`), animated GIFs (`tweet_gif`), videos (`tweet_video`),
 * and DM photos (`dm_image`) via X's INIT -> 2MB chunked APPEND -> FINALIZE -> STATUS flow.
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
        runCatching {
            val mimeType = resolver.getType(uri)?.takeIf { it.isNotBlank() } ?: "image/jpeg"
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected media file")
            val category = when {
                forDm -> MediaCategory.DM_IMAGE
                mimeType.startsWith("video/") -> MediaCategory.TWEET_VIDEO
                mimeType.equals("image/gif", ignoreCase = true) -> MediaCategory.TWEET_GIF
                else -> MediaCategory.TWEET_IMAGE
            }
            uploadBytes(bytes, mimeType, category, account, onProgress).getOrThrow()
        }
    }

    suspend fun uploadBytes(
        bytes: ByteArray,
        mimeType: String,
        category: MediaCategory,
        account: XAccountSession,
        onProgress: ((Float) -> Unit)? = null,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(bytes.isNotEmpty()) { "Media payload is empty" }
            onProgress?.invoke(0.05f)

            // 1. INIT
            val initBody = FormBody.Builder()
                .add("command", "INIT")
                .add("total_bytes", bytes.size.toString())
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

            // 2. Chunked APPEND (2 MB segments)
            val totalChunks = ((bytes.size + CHUNK_SIZE_BYTES - 1) / CHUNK_SIZE_BYTES).coerceAtLeast(1)
            for (segmentIndex in 0 until totalChunks) {
                val start = segmentIndex * CHUNK_SIZE_BYTES
                val end = minOf(bytes.size, start + CHUNK_SIZE_BYTES)
                val slice = bytes.copyOfRange(start, end)
                val ext = when {
                    mimeType.contains("png") -> "png"
                    mimeType.contains("gif") -> "gif"
                    mimeType.contains("mp4") -> "mp4"
                    mimeType.contains("webp") -> "webp"
                    else -> "jpg"
                }
                val appendBody = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart("command", "APPEND")
                    .addFormDataPart("media_id", mediaId)
                    .addFormDataPart("segment_index", segmentIndex.toString())
                    .addFormDataPart(
                        "media",
                        "upload_$segmentIndex.$ext",
                        slice.toRequestBody(mimeType.toMediaType()),
                    )
                    .build()
                val appendReq = baseRequest(account, "POST").post(appendBody).build()
                httpClient.await(appendReq).use { resp ->
                    if (!resp.isSuccessful) error("Media APPEND chunk $segmentIndex failed (HTTP ${resp.code})")
                }
                onProgress?.invoke(0.1f + 0.7f * ((segmentIndex + 1).toFloat() / totalChunks.toFloat()))
            }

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
            onProgress?.invoke(1f)
            mediaId
        }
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
    }
}
