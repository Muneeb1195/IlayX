package com.bennybar.luli_for_reddit.core

import android.content.Context
import android.content.Intent
import android.icu.util.ULocale
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import android.view.translation.TranslationCapability
import android.view.translation.TranslationContext
import android.view.translation.TranslationManager
import android.view.translation.TranslationRequest
import android.view.translation.TranslationRequestValue
import android.view.translation.TranslationResponse
import android.view.translation.TranslationSpec
import android.view.translation.Translator
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.Http
import com.bennybar.luli_for_reddit.core.net.await
import com.bennybar.luli_for_reddit.feature.post.AiService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume

/**
 * X-aware translation engine:
 * 1. Primary for single tweets: X's native Strato `translateTweet` endpoint (fast, zero API key).
 * 2. Secondary: Android on-device system TranslationManager (offline & private).
 * 3. Optional user-configured fallbacks: OpenAI-compatible AI key, Azure Translator, or DeepL.
 * Preserves `@handles`, `#hashtags`, `$cashtags`, and URLs intact across fallbacks.
 */
object Translate {
    fun norm(code: String): String = when (code) {
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        else -> code
    }

    val primary: String get() = norm(Locale.getDefault().language)

    fun languageName(code: String): String = displayName(code, Locale.getDefault())
    fun englishName(code: String): String = displayName(code, Locale.ENGLISH)

    private fun displayName(code: String, inLocale: Locale): String {
        val locale = Locale.forLanguageTag(code)
        val name = if ('-' in code) locale.getDisplayName(inLocale) else locale.getDisplayLanguage(inLocale)
        return name.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) } ?: code
    }

    fun normalizeLanguageCode(input: String): String? {
        val parts = input.trim().replace('_', '-').split('-')
        if (parts.isEmpty() || parts.size > 3) return null
        val language = parts[0].takeIf { it.length in 2..3 && it.all { c -> c in 'a'..'z' || c in 'A'..'Z' } }?.lowercase(Locale.US) ?: return null
        var script: String? = null
        var region: String? = null
        for (p in parts.drop(1)) when {
            p.length == 4 && p.all { c -> c in 'a'..'z' || c in 'A'..'Z' } && script == null && region == null ->
                script = p.lowercase(Locale.US).replaceFirstChar { it.uppercase(Locale.US) }
            ((p.length == 2 && p.all { c -> c in 'a'..'z' || c in 'A'..'Z' }) || (p.length == 3 && p.all(Char::isDigit))) && region == null ->
                region = p.uppercase(Locale.US)
            else -> return null
        }
        return listOfNotNull(norm(language), script, region).joinToString("-")
    }

    internal fun formatCachedSourceLabel(sourceLangHint: String): String {
        val clean = sourceLangHint.trim()
        if (clean.isEmpty() || clean.equals("und", ignoreCase = true) || clean.equals("zxx", ignoreCase = true)) {
            return "Detected"
        }
        return languageName(clean)
    }

    internal fun deeplTargetLang(to: String): String = when (to.lowercase(Locale.US)) {
        "en" -> "EN-US"
        "pt" -> "PT-BR"
        "zh" -> "ZH-HANS"
        else -> to.uppercase(Locale.US)
    }

    internal fun mergeBatchTranslations(
        originals: List<String>,
        cached: List<String?>,
        missingIndices: List<Int>,
        fresh: List<String>,
    ): List<String> {
        val out = cached.toMutableList()
        missingIndices.forEachIndexed { j, idx ->
            if (idx in out.indices) {
                out[idx] = fresh.getOrNull(j) ?: originals.getOrNull(idx).orEmpty()
            }
        }
        return originals.indices.map { idx -> out.getOrNull(idx) ?: originals[idx] }
    }

    fun sameLanguage(code: String, language: String): Boolean =
        code == language || (code.substringBefore('-') == language && code.split('-').getOrNull(1)?.length != 4)

    /**
     * Translates a single tweet using X's native translation endpoint first, falling back to
     * on-device / user-configured services when needed. Returns `(translatedText, sourceLabel)`.
     */
    suspend fun translateTweet(
        context: Context,
        tweetId: String,
        text: String,
        sourceLangHint: String = "",
        targetLang: String = primary,
    ): Result<Pair<String, String>> {
        if (text.isBlank()) return Result.failure(IllegalArgumentException("Nothing to translate"))

        // Check cache first
        val cached = withContext(Dispatchers.IO) { cache.get("x_native", targetLang, text) }
        if (cached != null) return Result.success(cached to formatCachedSourceLabel(sourceLangHint))

        // 1. Try X's native Strato translation endpoint
        val native = app.repository.translateTweetNative(tweetId, targetLang).getOrNull()
        if (native != null && native.first.isNotBlank() && native.first != text) {
            withContext(Dispatchers.IO) { cache.put("x_native", targetLang, text, native.first) }
            return Result.success(native)
        }

        // 2. Fallback to Android on-device or BYOK translation service (preserving @/#/$ tokens)
        val from = sourceLangHint.takeIf { it.isNotBlank() && it != "und" && it != "zxx" }
            ?: detect(context, text)
            ?: "auto"
        val translated = runCatching {
            translate(context, listOf(text), from, targetLang)?.firstOrNull()
        }.getOrNull()

        return if (!translated.isNullOrBlank()) {
            Result.success(translated to languageName(from))
        } else {
            Result.failure(IllegalStateException("Could not translate post. Configure a translation service in Settings if needed."))
        }
    }

    suspend fun serviceReady(): Boolean = fallbackReady()

    private suspend fun fallbackReady(): Boolean = when (app.settings.value.translateService) {
        "azure" -> !app.secureStore.azureTranslatorKey().isNullOrEmpty()
        "deepl" -> !app.secureStore.deeplKey().isNullOrEmpty()
        else -> !app.secureStore.openaiKey().isNullOrEmpty()
    }

    private fun manager(context: Context) = context.getSystemService(TranslationManager::class.java)

    private suspend fun deviceState(context: Context, from: String, to: String): Int? = withContext(Dispatchers.IO) {
        if (from == "auto") return@withContext null
        val caps = runCatching {
            manager(context)?.getOnDeviceTranslationCapabilities(TranslationSpec.DATA_FORMAT_TEXT, TranslationSpec.DATA_FORMAT_TEXT)
        }.getOrNull() ?: return@withContext null
        caps.firstOrNull {
            norm(it.sourceSpec.locale.language) == from && sameLanguage(to, norm(it.targetSpec.locale.language)) &&
                it.state != TranslationCapability.STATE_NOT_AVAILABLE
        }?.state
    }

    fun downloadSettings(context: Context): Intent? =
        Intent("com.android.settings.action.live_translate").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .takeIf { it.resolveActivity(context.packageManager) != null }

    suspend fun detect(context: Context, text: String): String? = withContext(Dispatchers.Default) {
        if (text.isBlank()) return@withContext null
        val classifier = context.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return@withContext null
        val result = runCatching { classifier.detectLanguage(TextLanguage.Request.Builder(text.take(2000)).build()) }.getOrNull()
        if (result == null || result.localeHypothesisCount == 0) return@withContext null
        val best = result.getLocale(0)
        val next = if (result.localeHypothesisCount > 1) result.getConfidenceScore(result.getLocale(1)) else 0f
        norm(best.language).takeIf { result.getConfidenceScore(best) >= 0.25f && result.getConfidenceScore(best) > next + 0.05f }
    }

    suspend fun translate(context: Context, texts: List<String>, from: String, to: String): List<String>? {
        if (texts.isEmpty()) return emptyList()
        val onDevice = deviceState(context, from, to) != null
        val configured = app.settings.value.translateService
        val cached = withContext(Dispatchers.IO) {
            texts.map {
                if (onDevice) cache.get(DEVICE, to, it) ?: cache.get(configured, to, it) else cache.get(configured, to, it)
            }
        }
        val missing = texts.indices.filter { cached[it] == null }
        if (missing.isEmpty()) return texts.indices.map { cached[it] ?: texts[it] }
        val fresh = translateNow(context, missing.map { texts[it] }, from, to, onDevice) ?: return null
        return mergeBatchTranslations(texts, cached, missing, fresh)
    }

    private suspend fun translateNow(context: Context, texts: List<String>, from: String, to: String, onDevice: Boolean): List<String>? {
        if (onDevice) {
            withTimeoutOrNull(45_000) { onPhone(context, texts, from, to) }?.let {
                keep(DEVICE, to, texts, it)
                return it
            }
        }
        val s = app.settings.value
        return when (s.translateService) {
            "azure" -> {
                val key = app.secureStore.azureTranslatorKey()?.takeIf { it.isNotBlank() } ?: return null
                azure(texts, from, to, key, s.azureRegion)
            }
            "deepl" -> {
                val key = app.secureStore.deeplKey()?.takeIf { it.isNotBlank() } ?: return null
                deepl(texts, to, key)
            }
            else -> {
                val key = app.secureStore.openaiKey()?.takeIf { it.isNotBlank() } ?: return null
                val base = if (s.aiUseCustomUrl) s.aiBaseUrl else "https://api.openai.com"
                AiService.translate(base, key, s.aiModel, texts, englishName(to)) { batch, done ->
                    keep(s.translateService, to, batch, done)
                }
            }
        }
    }

    private suspend fun keep(service: String, to: String, texts: List<String>, translated: List<String>) = withContext(Dispatchers.IO) {
        texts.forEachIndexed { i, text ->
            val t = translated.getOrNull(i) ?: return@forEachIndexed
            if (t.isNotBlank() && t != text) cache.put(service, to, text, t)
        }
    }

    private const val DEVICE = "device"
    val cache by lazy { TranslationCache(java.io.File(app.context.cacheDir, "translations")) }

    private suspend fun onPhone(context: Context, texts: List<String>, from: String, to: String): List<String>? {
        val tm = manager(context) ?: return null
        val spec = TranslationContext.Builder(
            TranslationSpec(ULocale.forLanguageTag(from), TranslationSpec.DATA_FORMAT_TEXT),
            TranslationSpec(ULocale.forLanguageTag(to), TranslationSpec.DATA_FORMAT_TEXT),
        ).build()
        val translator = suspendCancellableCoroutine<Translator?> { cont ->
            runCatching { tm.createOnDeviceTranslator(spec, Runnable::run) { cont.resume(it) } }
                .onFailure { cont.resume(null) }
        } ?: return null
        try {
            val request = TranslationRequest.Builder()
                .setTranslationRequestValues(texts.map { TranslationRequestValue.forText(it) })
                .build()
            val response = suspendCancellableCoroutine<TranslationResponse?> { cont ->
                runCatching { translator.translate(request, null, Runnable::run) { cont.resume(it) } }
                    .onFailure { cont.resume(null) }
            } ?: return null
            if (response.translationStatus != TranslationResponse.TRANSLATION_STATUS_SUCCESS) return null
            val values = response.translationResponseValues
            return texts.indices.map { i -> values.get(i)?.text?.toString() ?: texts[i] }
        } finally {
            translator.destroy()
        }
    }

    private const val AZURE_URL = "https://api.cognitive.microsofttranslator.com/translate"

    private suspend fun azure(texts: List<String>, from: String, to: String, key: String, region: String): List<String> {
        val out = ArrayList<String>(texts.size)
        for (batch in batches(texts, 40_000, 900)) {
            val urlBuilder = AZURE_URL.toHttpUrl().newBuilder()
                .addQueryParameter("api-version", "3.0")
                .addQueryParameter("to", to)
            if (from != "auto") urlBuilder.addQueryParameter("from", from)
            val body = JsonArray(batch.map { buildJsonObject { put("Text", it) } }).toString()
            val req = Request.Builder().url(urlBuilder.build())
                .header("Ocp-Apim-Subscription-Key", key)
                .apply { if (region.isNotEmpty()) header("Ocp-Apim-Subscription-Region", region) }
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val (code, text) = try {
                Http.client.await(req).use { r -> r.code to withContext(Dispatchers.IO) { r.body.string() } }
            } catch (e: IOException) {
                throw Exception("Couldn't reach Azure Translator: ${e.message}")
            }
            val json = runCatching { AppJson.parseToJsonElement(text) }.getOrNull()
            if (code != 200) throw Exception("Azure Translator error ($code): ${json["error"]["message"].str() ?: text}")
            val done = batch.indices.map { i -> json[i]["translations"][0]["text"].str() ?: batch[i] }
            keep("azure", to, batch, done)
            out += done
        }
        return out
    }

    private suspend fun deepl(texts: List<String>, to: String, key: String): List<String> {
        val host = if (key.endsWith(":fx")) "https://api-free.deepl.com" else "https://api.deepl.com"
        val target = deeplTargetLang(to)
        val out = ArrayList<String>(texts.size)
        for (batch in batches(texts, 100_000, 50)) {
            val body = buildJsonObject {
                put("text", JsonArray(batch.map { JsonPrimitive(it) }))
                put("target_lang", target)
            }.toString()
            val req = Request.Builder().url("$host/v2/translate")
                .header("Authorization", "DeepL-Auth-Key $key")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            val (code, text) = try {
                Http.client.await(req).use { r -> r.code to withContext(Dispatchers.IO) { r.body.string() } }
            } catch (e: IOException) {
                throw Exception("Couldn't reach DeepL: ${e.message}")
            }
            val json = runCatching { AppJson.parseToJsonElement(text) }.getOrNull()
            if (code != 200) throw Exception("DeepL error ($code): ${json["message"].str() ?: text}")
            val done = batch.indices.map { i -> json["translations"][i]["text"].str() ?: batch[i] }
            keep("deepl", to, batch, done)
            out += done
        }
        return out
    }

    fun batches(texts: List<String>, maxChars: Int, maxCount: Int): List<List<String>> {
        val safeCount = maxCount.coerceAtLeast(1)
        val out = mutableListOf<MutableList<String>>()
        var chars = 0
        for (t in texts) {
            val last = out.lastOrNull()
            if (last == null || last.size >= safeCount || chars + t.length > maxChars) {
                out += mutableListOf(t)
                chars = t.length
            } else {
                last += t
                chars += t.length
            }
        }
        return out
    }
}
