package com.bennybar.luli_for_reddit.state

import android.content.Context
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.SafeFiles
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

class SummaryStore(private val context: Context) : UserScoped {
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var file = fileFor("")
    private val _items = MutableStateFlow<List<SavedSummary>>(emptyList())
    val items: StateFlow<List<SavedSummary>> = _items
    val entries: StateFlow<List<SavedSummary>> get() = _items
    @Volatile private var loaded = false
    private val early = mutableListOf<SavedSummary>()
    private val earlyRemoved = mutableSetOf<String>()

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
        _items.value = (listOf(s) + _items.value.filter { it.postId != s.postId }).take(MAX)
        synchronized(early) {
            if (!loaded) {
                earlyRemoved.remove(s.postId)
                early.add(s)
                return
            }
        }
        save()
    }

    fun delete(postId: String) = remove(postId)
    fun remove(postId: String) = removeAll(setOf(postId))

    fun removeAll(postIds: Set<String>) {
        _items.value = _items.value.filter { it.postId !in postIds }
        synchronized(early) {
            if (!loaded) {
                early.removeAll { it.postId in postIds }
                earlyRemoved.addAll(postIds)
                return
            }
        }
        save()
    }

    private fun save() {
        val f = file
        val list = _items.value
        io.launch {
            runCatching {
                val tmp = File(f.parentFile, f.name + ".tmp")
                tmp.writeText(AppJson.encodeToString(ListSerializer(SavedSummary.serializer()), list))
                if (!tmp.renameTo(f)) {
                    f.delete()
                    tmp.renameTo(f)
                }
            }
        }
    }

    override fun onUserChanged(username: String) {
        file = fileFor(username)
        _items.value = emptyList()
        synchronized(early) {
            loaded = false
            early.clear()
            earlyRemoved.clear()
        }
        val f = file
        io.launch {
            val list = runCatching {
                if (f.exists()) AppJson.decodeFromString(ListSerializer(SavedSummary.serializer()), f.readText()) else emptyList()
            }.getOrDefault(emptyList())
            if (file != f) return@launch
            val (pendingAdds, pendingDels) = synchronized(early) {
                loaded = true
                val adds = early.toList()
                val dels = earlyRemoved.toSet()
                early.clear()
                earlyRemoved.clear()
                adds to dels
            }
            var merged = if (pendingDels.isEmpty()) list else list.filter { it.postId !in pendingDels }
            for (s in pendingAdds) merged = (listOf(s) + merged.filter { it.postId != s.postId }).take(MAX)
            _items.value = merged
            if (pendingAdds.isNotEmpty() || pendingDels.isNotEmpty()) save()
        }
    }

    private fun fileFor(username: String): File {
        val seg = if (username.isEmpty()) {
            "x_summaries"
        } else {
            "x_summaries_" + SafeFiles.safePathSegment(username.lowercase(), fallback = "user")
        }
        return SafeFiles.childFile(context.filesDir, seg, ".json", fallback = "x_summaries")
    }

    private companion object {
        const val MAX = 200
    }
}
