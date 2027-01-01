package com.bennybar.luli_for_reddit.state

import android.content.Context
import androidx.compose.runtime.Immutable
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.SafeFiles
import com.bennybar.luli_for_reddit.core.arr
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.long
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.core.str
import com.bennybar.luli_for_reddit.data.XRepository
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

@Immutable
data class OfflineThread(
    val id: String,
    val authorHandle: String,
    val title: String,
    val savedAt: Long,
)

/**
 * Local "Read later" offline storage for X threads & X Articles, per account.
 */
class OfflineStore(
    private val context: Context,
    private val prefs: Prefs,
    private val repo: XRepository,
) : UserScoped {
    private var key = BASE
    private var user = ""
    private val _state = MutableStateFlow<List<OfflineThread>>(emptyList())
    val state: StateFlow<List<OfflineThread>> = _state

    private fun root(): File = File(context.filesDir, "x_offline_threads").apply { if (!exists()) mkdirs() }
    private fun threadFile(owner: String, tweetId: String): File {
        val ownerSegment = "u_" + SafeFiles.safePathSegment(owner.lowercase(), fallback = "_")
        val ownerDir = SafeFiles.childFile(root(), ownerSegment, fallback = "u_").apply { if (!exists()) mkdirs() }
        return SafeFiles.childFile(ownerDir, tweetId, ".json", fallback = "tweet")
    }

    override fun onUserChanged(username: String) {
        user = username
        key = userScopedKey(prefs, username, BASE)
        _state.value = readIndex(key)
    }

    private fun readIndex(indexKey: String): List<OfflineThread> {
        val raw = prefs.getString(indexKey) ?: return emptyList()
        return runCatching {
            AppJson.parseToJsonElement(raw).arr()!!.map {
                OfflineThread(
                    id = it["id"].str()!!,
                    authorHandle = it["handle"].str() ?: "",
                    title = it["title"].str() ?: "",
                    savedAt = it["at"].long() ?: 0,
                )
            }
        }.getOrDefault(emptyList())
    }

    fun contains(tweetId: String): Boolean = _state.value.any { it.id == tweetId }

    suspend fun read(tweetId: String): ThreadConversation? {
        if (!contains(tweetId)) return null
        val owner = user
        return withContext(Dispatchers.IO) {
            runCatching {
                val f = threadFile(owner, tweetId)
                if (!f.exists()) null
                else AppJson.decodeFromString(ThreadConversation.serializer(), f.readText())
            }.getOrNull()
        }
    }

    private fun persist(indexKey: String, next: List<OfflineThread>) {
        if (indexKey == key) _state.value = next
        prefs.setString(
            indexKey,
            JsonArray(next.map { t ->
                buildJsonObject {
                    put("id", t.id)
                    put("handle", t.authorHandle)
                    put("title", t.title)
                    put("at", t.savedAt)
                }
            }).toString(),
        )
    }

    suspend fun save(tweet: Tweet) {
        val owner = user
        val indexKey = key
        val conv = repo.loadThread(tweet.id).getOrNull() ?: ThreadConversation(focalTweet = tweet)
        withContext(Dispatchers.IO) {
            threadFile(owner, tweet.id).writeText(AppJson.encodeToString(conv))
        }
        val loader = SingletonImageLoader.get(context)
        val urls = buildSet {
            tweet.media.forEach { if (it.url.isNotBlank()) add(it.url) }
            tweet.article?.coverImageUrl?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (tweet.author.avatarUrl.isNotBlank()) add(tweet.author.avatarUrl)
        }
        urls.forEach { loader.enqueue(ImageRequest.Builder(context).data(it).build()) }
        val snippet = tweet.article?.title?.takeIf { it.isNotBlank() } ?: tweet.text.take(140)
        val current = if (indexKey == key) _state.value else readIndex(indexKey)
        persist(
            indexKey,
            listOf(OfflineThread(tweet.id, tweet.author.handle, snippet, System.currentTimeMillis())) +
                current.filter { it.id != tweet.id },
        )
    }

    suspend fun saveTweet(tweet: Tweet) = save(tweet)

    suspend fun getThread(tweetId: String): ThreadConversation? = read(tweetId)

    suspend fun remove(tweetId: String) {
        val owner = user
        persist(key, _state.value.filter { it.id != tweetId })
        withContext(Dispatchers.IO) {
            runCatching { threadFile(owner, tweetId).delete() }
        }
    }

    suspend fun clearAll() {
        val owner = user
        val ids = _state.value.map { it.id }
        persist(key, emptyList())
        withContext(Dispatchers.IO) {
            ids.forEach { id -> runCatching { threadFile(owner, id).delete() } }
        }
    }

    companion object {
        private const val BASE = "x_offline_threads"
    }
}
