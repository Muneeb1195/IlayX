package com.bennybar.luli_for_reddit.feature.post

import com.bennybar.luli_for_reddit.core.Analytics
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.Translate
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.net.Http
import com.bennybar.luli_for_reddit.core.net.await
import com.bennybar.luli_for_reddit.core.str
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

enum class SummaryStyle(val label: String, val instruction: String) {
    TLDR("TL;DR", "Give a tight 2-4 sentence TL;DR of the post and discussion."),
    POINTS(
        "Key points",
        "Summarize as concise markdown bullet points: the main post in one line, " +
            "then the key takeaways, notable replies, and any useful facts or links.",
    ),
    DEBATE(
        "Consensus & disagreements",
        "Summarize what replies broadly agree on, then the main points of disagreement or debate, as short markdown sections.",
    ),
    ELI5(
        "Explain like I'm 5",
        "Explain the post and what people are saying in simple, plain language anyone could understand.",
    ),
}

data class AiMessage(val fromUser: Boolean, val text: String)

/**
 * Client for any OpenAI-compatible `/v1/chat/completions` endpoint (OpenAI, Gemini OpenAI
 * compat, Groq, OpenRouter, LiteLLM, local Ollama).
 */
object AiService {
    const val TWEET_LINK = "ilay-tweet:"
    private val CITATION = Regex("""\[(r\d+)]""")

    private val client by lazy {
        Http.client.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS)
            .build()
    }

    suspend fun summarize(
        baseUrl: String,
        apiKey: String,
        model: String,
        style: SummaryPrompt,
        threadText: String,
        language: String = "",
    ): String {
        val lang = if (language.isEmpty()) "Write the summary in the same language as the thread."
        else "Write the summary in $language, whatever language the thread is in."
        val system = "You summarize X (Twitter) threads accurately and neutrally. Do not invent details. ${style.instruction} $lang"
        return chat(baseUrl, apiKey, model, listOf("system" to system, "user" to threadText), "summary")
    }

    suspend fun ask(
        baseUrl: String,
        apiKey: String,
        model: String,
        threadText: String,
        history: List<AiMessage>,
        question: String,
    ): String {
        val system = "You answer questions about one X (Twitter) thread: the post and its replies, " +
            "given in the first user message. Use only what the thread says. If it doesn't answer " +
            "the question, say so plainly instead of guessing. When a point comes from a specific " +
            "reply, cite it with that reply's tag right after the point, like [r3]. Be concise and use markdown."
        val messages = buildList {
            add("system" to system)
            add("user" to "THE X THREAD:\n$threadText")
            add("assistant" to "Got it. Ask me anything about this X thread.")
            history.forEach { add((if (it.fromUser) "user" else "assistant") to it.text) }
            add("user" to question)
        }
        return chat(baseUrl, apiKey, model, messages, "ask")
    }

    suspend fun translate(
        baseUrl: String,
        apiKey: String,
        model: String,
        texts: List<String>,
        language: String,
        onBatch: suspend (batch: List<String>, translated: List<String>) -> Unit = { _, _ -> },
    ): List<String> {
        val system = "Translate each string in the JSON array the user sends into $language. Keep links, " +
            "line breaks, @handles, and #hashtags as they are. Reply with only a JSON array of the " +
            "translations: the same number of strings, in the same order."
        return translateBatches(texts, onBatch) { batch ->
            chat(baseUrl, apiKey, model, listOf("system" to system, "user" to JsonArray(batch.map(::JsonPrimitive)).toString()), "translate")
        }
    }

    internal suspend fun translateBatches(
        texts: List<String>,
        onBatch: suspend (batch: List<String>, translated: List<String>) -> Unit = { _, _ -> },
        ask: suspend (List<String>) -> String,
    ): List<String> {
        suspend fun one(batch: List<String>): List<String> {
            parseTranslations(ask(batch), batch.size)?.let { return it }
            if (batch.size == 1) return batch
            val half = batch.size / 2
            return one(batch.subList(0, half)) + one(batch.subList(half, batch.size))
        }
        val out = ArrayList<String>(texts.size)
        for (batch in Translate.batches(texts, 6_000, 60)) {
            val done = one(batch)
            onBatch(batch, done)
            out += done
        }
        return out
    }

    internal fun parseTranslations(reply: String, n: Int): List<String>? {
        val text = reply.trim()
        val ends = text.indices.filter { text[it] == ']' }.reversed().take(8)
        var start = text.indexOf('[')
        while (start >= 0) {
            for (end in ends) {
                if (end <= start) break
                val arr = runCatching { AppJson.parseToJsonElement(text.substring(start, end + 1)) as? JsonArray }.getOrNull() ?: continue
                if (arr.size == n && arr.all { it is JsonPrimitive && it.isString }) return arr.map { (it as JsonPrimitive).content }
            }
            start = text.indexOf('[', start + 1)
        }
        if (n == 1 && '[' !in text) return listOf(text.removePrefix("```").removeSuffix("```").trim()).filter { it.isNotEmpty() }.ifEmpty { null }
        return null
    }

    internal fun retryWait(retryAfter: String?): Long? {
        val secs = retryAfter?.trim()?.removeSuffix("s")?.toDoubleOrNull() ?: 5.0
        return if (secs > 20) null else (secs.coerceAtLeast(0.5) * 1000).toLong()
    }

    suspend fun digest(baseUrl: String, apiKey: String, model: String, system: String, user: String): String =
        chat(baseUrl, apiKey, model, listOf("system" to system, "user" to user), "digest")

    private suspend fun chat(baseUrl: String, apiKey: String, model: String, messages: List<Pair<String, String>>, feature: String): String {
        val url = chatUrl(validateAiBaseUrl(baseUrl))
        val body = buildJsonObject {
            put("model", model)
            put("messages", JsonArray(messages.map { (role, content) -> buildJsonObject { put("role", role); put("content", content) } }))
        }.toString()
        val cleanKey = apiKey.trim()
        val req = try {
            Request.Builder().url(url)
                .header("Authorization", "Bearer $cleanKey")
                .header("Content-Type", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
        } catch (e: IllegalArgumentException) {
            throw Exception("Could not reach the AI endpoint: ${e.message}")
        }
        var retries = 0
        var code: Int
        var text: String
        while (true) {
            val retryAfter: String?
            try {
                client.await(req).use { r ->
                    code = r.code
                    text = withContext(Dispatchers.IO) { r.body.string() }
                    retryAfter = r.header("retry-after")
                }
            } catch (_: InterruptedIOException) {
                Analytics.aiError(baseUrl, 0, feature)
                throw Exception("The AI didn't answer in time. Try again in a moment.")
            } catch (e: IOException) {
                Analytics.aiError(baseUrl, 0, feature)
                throw Exception("Could not reach the AI endpoint: ${e.message}")
            }
            val wait = if (code == 429 && retries < 2) retryWait(retryAfter) else null
            if (wait == null) break
            retries++
            delay(wait)
        }
        val data: JsonElement? = runCatching { AppJson.parseToJsonElement(text) }.getOrNull()
        if (code != 200) {
            Analytics.aiError(baseUrl, code, feature)
            throw Exception(failureMessage(code, text))
        }
        val out = replyText(data)
        if (out.isEmpty()) throw Exception("The AI returned an empty answer.")
        return out
    }

    internal fun replyText(data: JsonElement?): String {
        val content = data["choices"][0]["message"]["content"] ?: return ""
        content.str()?.let { return it.trim() }
        if (content is JsonArray) {
            return content.mapNotNull { part ->
                when (part) {
                    is JsonPrimitive -> part.content.takeIf { it.isNotBlank() }
                    is JsonObject -> part["text"].str()?.takeIf { it.isNotBlank() }
                    else -> null
                }
            }.joinToString("\n").trim()
        }
        return ""
    }

    fun failureMessage(code: Int, body: String): String {
        val data = runCatching { AppJson.parseToJsonElement(body) }.getOrNull()
        val obj = (data as? JsonArray)?.firstOrNull() ?: data
        val msg = if (obj is JsonObject) {
            val err = obj["error"]
            err["message"].str() ?: err?.let { if (it is JsonPrimitive) it.content else it.toString() } ?: obj.toString()
        } else {
            body.trim().take(300)
        }
        val busy = when (code) {
            429 -> "The AI service is rate-limiting requests: try again in a moment. "
            503 -> "The AI service is busy: try again in a moment. "
            else -> ""
        }
        return "${busy}AI request failed ($code): $msg"
    }

    class CitedThread(val text: String, val refs: Map<String, Tweet>, val included: Int, val loaded: Int)

    fun buildCitedThread(tweet: Tweet, thread: ThreadConversation?, maxChars: Int): CitedThread {
        val sb = StringBuilder()
        if (thread != null && thread.ancestors.isNotEmpty()) {
            sb.append("ANCESTOR CONTEXT:\n")
            thread.ancestors.forEach { a ->
                sb.append("@${a.author.handle}: ${a.text.replace('\n', ' ').trim()}\n")
            }
            sb.append("\n")
        }
        sb.append("POST by @${tweet.author.handle} (${tweet.metrics.likes} likes, ${tweet.metrics.reposts} reposts, ${tweet.metrics.replies} replies):\n")
        sb.append(tweet.text.trim()).append("\n")
        tweet.quotedTweet?.let { q ->
            sb.append("QUOTED @${q.author?.handle ?: "unknown"}: ${q.text.trim()}\n")
        }
        tweet.communityNote?.let { n ->
            sb.append("COMMUNITY NOTE: ${n.summary.trim()}\n")
        }
        sb.append("\nTOP REPLIES (most liked first), each with its tag:\n")
        val replies = (thread?.replyBranches?.flatMap { it.tweets } ?: emptyList())
            .filter { it.text.isNotBlank() }
            .sortedByDescending { it.metrics.likes }
        val refs = LinkedHashMap<String, Tweet>()
        for (r in replies) {
            val tag = "r${refs.size + 1}"
            val line = "\n[$tag] [${r.metrics.likes} likes] @${r.author.handle}: ${r.text.replace('\n', ' ').trim()}"
            if (sb.length + line.length > maxChars) break
            sb.append(line)
            refs[tag] = r
        }
        sb.append("\n\n(Included ${refs.size} of ${replies.size} replies.)")
        return CitedThread(sb.toString(), refs, refs.size, replies.size)
    }

    fun linkCitations(answer: String, refs: Map<String, Tweet>): String =
        CITATION.replace(answer) { m ->
            val t = refs[m.groupValues[1]] ?: return@replace ""
            "[@${t.author.handle}]($TWEET_LINK${t.id})"
        }

    fun buildThreadText(tweet: Tweet, thread: ThreadConversation?, maxChars: Int): String =
        buildCitedThread(tweet, thread, maxChars).text
}

internal fun validateAiBaseUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim()
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
        ?: throw IllegalArgumentException("Invalid AI endpoint URL.")
    val scheme = uri.scheme?.lowercase().orEmpty()
    val host = uri.host?.lowercase()?.removePrefix("[")?.removeSuffix("]").orEmpty()
    if (host.isBlank()) throw IllegalArgumentException("AI endpoint URL must include a host.")
    val isLocalHost = host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "10.0.2.2" || host == "10.0.3.2"
    if (scheme == "https" || (scheme == "http" && isLocalHost)) {
        return trimmed
    }
    throw IllegalArgumentException("Remote AI endpoints must use HTTPS (HTTP is only allowed for local Ollama hosts).")
}

internal fun chatUrl(baseUrl: String): String {
    val base = baseUrl.trim().replace(Regex("/+$"), "")
    return if (Regex("/v\\d+[a-z]*(/openai)?$").containsMatchIn(base)) "$base/chat/completions" else "$base/v1/chat/completions"
}
