package com.bennybar.luli_for_reddit.state

import android.content.Context
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.SafeFiles
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** Saved AI summary for an X thread or X Article. */
@Serializable
data class SavedSummary(
    val postId: String,
    val authorHandle: String,
    val title: String,
    val permalink: String,
    val style: String,
    val model: String,
    val text: String,
    val createdAt: Long,
) {
    val tweetId: String get() = postId
    val styleName: String get() = style
    val summary: String get() = text
    val savedAt: Long get() = createdAt
}

class SummaryStore internal constructor(
    private val filesDir: File,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
) : UserScoped {
    constructor(context: Context) : this(context.filesDir)

    private val io = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lock = Any()
    private var file = fileFor("")
    private var loaded = false
    private var earlyCleared = false
    private val early = mutableListOf<SavedSummary>()
    private val earlyRemoved = mutableSetOf<String>()

    private val _items = MutableStateFlow<List<SavedSummary>>(emptyList())
    val items: StateFlow<List<SavedSummary>> = _items
    val entries: StateFlow<List<SavedSummary>> get() = _items

    fun get(tweetId: String): SavedSummary? = _items.value.firstOrNull { it.postId == tweetId }

    fun save(tweet: com.bennybar.luli_for_reddit.model.Tweet, styleName: String, summaryText: String, model: String = "") {
        add(
            SavedSummary(
                postId = tweet.id,
                authorHandle = tweet.author.handle,
                title = tweet.text.take(80),
                permalink = tweet.permalink,
                style = styleName,
                model = model,
                text = summaryText,
                createdAt = System.currentTimeMillis(),
            ),
        )
    }

    fun add(s: SavedSummary) {
        val snap = synchronized(lock) {
            val next = (listOf(s) + _items.value.filter { it.postId != s.postId }).take(MAX)
            _items.value = next
            if (!loaded) {
                earlyRemoved.remove(s.postId)
                early.removeAll { it.postId == s.postId }
                early.add(s)
                null
            } else {
                file to next
            }
        }
        if (snap != null) saveSnapshot(snap.first, snap.second)
    }

    fun delete(postId: String) = remove(postId)
    fun remove(postId: String) = removeAll(setOf(postId))

    fun removeAll(postIds: Set<String>) {
        if (postIds.isEmpty()) return
        val snap = synchronized(lock) {
            val next = _items.value.filter { it.postId !in postIds }
            _items.value = next
            if (!loaded) {
                early.removeAll { it.postId in postIds }
                earlyRemoved.addAll(postIds)
                null
            } else {
                file to next
            }
        }
        if (snap != null) saveSnapshot(snap.first, snap.second)
    }

    fun clearAll() {
        val snap = synchronized(lock) {
            _items.value = emptyList()
            if (!loaded) {
                early.clear()
                earlyRemoved.clear()
                earlyCleared = true
                null
            } else {
                file to emptyList<SavedSummary>()
            }
        }
        if (snap != null) saveSnapshot(snap.first, snap.second)
    }

    private fun saveSnapshot(target: File, list: List<SavedSummary>) {
        io.launch {
            runCatching {
                val encoded = AppJson.encodeToString(ListSerializer(SavedSummary.serializer()), list)
                OfflineStore.writeFileAtomically(target, encoded)
            }
        }
    }

    override fun onUserChanged(username: String) {
        val targetFile = synchronized(lock) {
            val nextFile = fileFor(username)
            file = nextFile
            loaded = false
            earlyCleared = false
            early.clear()
            earlyRemoved.clear()
            _items.value = emptyList()
            nextFile
        }
        io.launch {
            val diskList = runCatching {
                if (targetFile.exists()) {
                    AppJson.decodeFromString(ListSerializer(SavedSummary.serializer()), targetFile.readText())
                } else {
                    emptyList()
                }
            }.getOrDefault(emptyList())

            val toPersist = synchronized(lock) {
                if (file != targetFile) return@launch
                loaded = true
                val hadPending = earlyCleared || early.isNotEmpty() || earlyRemoved.isNotEmpty()
                var merged = if (earlyCleared) emptyList() else diskList
                if (earlyRemoved.isNotEmpty()) {
                    merged = merged.filter { it.postId !in earlyRemoved }
                }
                for (s in early) {
                    merged = (listOf(s) + merged.filter { it.postId != s.postId }).take(MAX)
                }
                earlyCleared = false
                early.clear()
                earlyRemoved.clear()
                _items.value = merged
                if (hadPending) targetFile to merged else null
            }
            if (toPersist != null) {
                runCatching {
                    val encoded = AppJson.encodeToString(ListSerializer(SavedSummary.serializer()), toPersist.second)
                    OfflineStore.writeFileAtomically(toPersist.first, encoded)
                }
            }
        }
    }

    private fun fileFor(username: String): File {
        val seg = if (username.isEmpty()) {
            "x_summaries"
        } else {
            "x_summaries_" + SafeFiles.safePathSegment(username.lowercase(), fallback = "user")
        }
        return SafeFiles.childFile(filesDir, seg, ".json", fallback = "x_summaries")
    }

    private companion object {
        const val MAX = 200
    }
}
