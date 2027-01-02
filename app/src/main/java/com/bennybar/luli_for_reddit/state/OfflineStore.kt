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
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
class OfflineStore internal constructor(
    private val filesDir: File,
    private val prefs: Prefs,
    private val threadLoader: suspend (String) -> ThreadConversation?,
    private val imagePrefetcher: ((Tweet) -> Unit)? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : UserScoped {
    constructor(
        context: Context,
        prefs: Prefs,
        repo: XRepository,
    ) : this(
        filesDir = context.filesDir,
        prefs = prefs,
        threadLoader = { tweetId -> repo.loadThread(tweetId).getOrNull() },
        imagePrefetcher = { tweet ->
            runCatching {
                val loader = SingletonImageLoader.get(context)
                val urls = buildSet {
                    tweet.media.forEach { if (it.url.isNotBlank()) add(it.url) }
                    tweet.article?.coverImageUrl?.takeIf { it.isNotBlank() }?.let { add(it) }
                    if (tweet.author.avatarUrl.isNotBlank()) add(tweet.author.avatarUrl)
                }
                urls.forEach { loader.enqueue(ImageRequest.Builder(context).data(it).build()) }
            }
        },
    )

    private val accountLock = Any()
    private val indexMutex = Mutex()
    private val storeScope = CoroutineScope(SupervisorJob() + ioDispatcher)

    private var key = BASE
    private var user = ""
    private val _state = MutableStateFlow<List<OfflineThread>>(emptyList())
    val state: StateFlow<List<OfflineThread>> = _state

    private fun root(): File = File(filesDir, "x_offline_threads").apply { if (!exists()) mkdirs() }

    private fun ownerDir(owner: String): File {
        val ownerSegment = "u_" + SafeFiles.safePathSegment(owner.lowercase(), fallback = "_")
        return SafeFiles.childFile(root(), ownerSegment, fallback = "u_").apply { if (!exists()) mkdirs() }
    }

    private fun threadFile(owner: String, tweetId: String): File =
        SafeFiles.childFile(ownerDir(owner), tweetId, ".json", fallback = "tweet")

    override fun onUserChanged(username: String) {
        val nextKey = userScopedKey(prefs, username, BASE)
        val loaded = readIndex(nextKey)
        synchronized(accountLock) {
            user = username
            key = nextKey
            _state.value = loaded
        }
    }

    private fun activeAccount(): Pair<String, String> = synchronized(accountLock) { user to key }

    private fun readIndex(indexKey: String): List<OfflineThread> =
        parseOfflineIndex(prefs.getString(indexKey))

    fun contains(tweetId: String): Boolean = _state.value.any { it.id == tweetId }

    suspend fun read(tweetId: String): ThreadConversation? {
        if (!contains(tweetId)) return null
        val (owner, _) = activeAccount()
        return withContext(ioDispatcher) {
            runCatching {
                val f = threadFile(owner, tweetId)
                if (!f.exists()) null
                else AppJson.decodeFromString(ThreadConversation.serializer(), f.readText())
            }.getOrNull()
        }
    }

    private fun persistLocked(indexKey: String, next: List<OfflineThread>) {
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
        synchronized(accountLock) {
            if (indexKey == key) _state.value = next
        }
    }

    suspend fun save(tweet: Tweet) {
        val cleanId = tweet.id.trim()
        if (cleanId.isEmpty()) return
        val (owner, indexKey) = activeAccount()
        val conv = threadLoader(cleanId) ?: ThreadConversation(focalTweet = tweet)
        withContext(ioDispatcher) {
            writeFileAtomically(threadFile(owner, cleanId), AppJson.encodeToString(conv))
        }
        imagePrefetcher?.invoke(tweet)
        val snippet = tweet.article?.title?.takeIf { it.isNotBlank() } ?: tweet.text.take(140)
        val entry = OfflineThread(cleanId, tweet.author.handle, snippet, System.currentTimeMillis())
        indexMutex.withLock {
            val current = synchronized(accountLock) {
                if (indexKey == key) _state.value else null
            } ?: readIndex(indexKey)
            persistLocked(indexKey, listOf(entry) + current.filter { it.id != cleanId })
        }
    }

    suspend fun saveTweet(tweet: Tweet) = save(tweet)

    suspend fun getThread(tweetId: String): ThreadConversation? = read(tweetId)

    suspend fun remove(tweetId: String) {
        val (owner, indexKey) = indexMutex.withLock {
            val (o, k) = activeAccount()
            val current = synchronized(accountLock) {
                if (k == key) _state.value else null
            } ?: readIndex(k)
            persistLocked(k, current.filter { it.id != tweetId })
            o to k
        }
        @Suppress("UNUSED_VARIABLE")
        val unusedKey = indexKey
        withContext(ioDispatcher) {
            runCatching { threadFile(owner, tweetId).delete() }
        }
    }

    /** Fires a deletion on the store's own scope so navigating away cannot cancel cleanup. */
    fun removeAsync(tweetId: String) {
        storeScope.launch { remove(tweetId) }
    }

    suspend fun clearAll() {
        val (owner, ids) = indexMutex.withLock {
            val (o, k) = activeAccount()
            val current = synchronized(accountLock) {
                if (k == key) _state.value else null
            } ?: readIndex(k)
            persistLocked(k, emptyList())
            o to current.map { it.id }
        }
        withContext(ioDispatcher) {
            ids.forEach { id -> runCatching { threadFile(owner, id).delete() } }
            runCatching {
                ownerDir(owner).listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".json") || f.name.endsWith(".tmp"))) {
                        f.delete()
                    }
                }
            }
        }
    }

    /** Fires a full cache clear on the store's own scope so leaving the screen cannot abort it. */
    fun clearAllAsync() {
        storeScope.launch { clearAll() }
    }

    companion object {
        private const val BASE = "x_offline_threads"

        /**
         * Fault-tolerant offline index decoder: skips individual malformed or blank-ID records
         * instead of wiping the user's entire saved offline library.
         */
        internal fun parseOfflineIndex(raw: String?): List<OfflineThread> {
            if (raw.isNullOrBlank()) return emptyList()
            val array = runCatching { AppJson.parseToJsonElement(raw).arr() }.getOrNull() ?: return emptyList()
            return array.mapNotNull { el ->
                runCatching {
                    val id = el["id"].str()?.trim().orEmpty()
                    if (id.isEmpty()) return@mapNotNull null
                    OfflineThread(
                        id = id,
                        authorHandle = el["handle"].str() ?: "",
                        title = el["title"].str() ?: "",
                        savedAt = el["at"].long() ?: 0L,
                    )
                }.getOrNull()
            }
        }

        /** Writes [text] to [target] via a sibling temp file + atomic rename, cleaning up on failure. */
        internal fun writeFileAtomically(target: File, text: String) {
            target.parentFile?.let { if (!it.exists()) it.mkdirs() }
            val tmp = File(target.parentFile, "${target.name}.${System.nanoTime()}.tmp")
            try {
                tmp.writeText(text)
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) {
                        target.writeText(text)
                        tmp.delete()
                    }
                }
            } catch (t: Throwable) {
                runCatching { tmp.delete() }
                throw t
            }
        }
    }
}
