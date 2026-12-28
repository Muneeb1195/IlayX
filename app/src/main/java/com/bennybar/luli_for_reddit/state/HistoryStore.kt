package com.bennybar.luli_for_reddit.state

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.isTrue
import com.bennybar.luli_for_reddit.core.long
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.core.str
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Local reading history record for a viewed X post. */
@Immutable
data class HistoryEntry(
    val id: String,
    val authorHandle: String,
    val authorName: String,
    val textSnippet: String,
    val permalink: String,
    val viewedAt: Long = 0,
    val sensitive: Boolean = false,
    val avatarUrl: String? = null,
)

class HistoryStore(private val prefs: Prefs, private val saveScope: CoroutineScope? = null) : UserScoped {
    private var key = BASE
    private var readKey = READ_BASE
    private var read = LinkedHashMap<String, Long>()
    private val _state = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val state: StateFlow<List<HistoryEntry>> = _state

    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids

    override fun onUserChanged(username: String) {
        key = userScopedKey(prefs, username, BASE)
        val list = (prefs.getStringList(key) ?: emptyList()).mapNotNull { s ->
            runCatching {
                val j = AppJson.parseToJsonElement(s)
                HistoryEntry(
                    id = j["id"].str() ?: "",
                    authorHandle = j["handle"].str() ?: "",
                    authorName = j["name"].str() ?: "",
                    textSnippet = j["text"].str() ?: "",
                    permalink = j["permalink"].str() ?: "",
                    viewedAt = j["ts"].long() ?: 0,
                    sensitive = j["sensitive"].isTrue(),
                    avatarUrl = j["avatar"].str(),
                )
            }.getOrNull()
        }
        readKey = userScopedKey(prefs, username, READ_BASE)
        read = LinkedHashMap()
        val stored = prefs.getString(readKey)
        if (stored != null) {
            for (pair in stored.split(',').asReversed()) {
                val i = pair.indexOf(':')
                if (i > 0) read[pair.substring(0, i)] = pair.substring(i + 1).toLongOrNull() ?: 0
            }
        } else {
            for (e in list.asReversed()) read[e.id] = e.viewedAt / 1000
        }
        publish(list)
    }

    fun contains(id: String): Boolean = id in _ids.value

    fun record(t: Tweet) = markViewed(t)

    fun markViewed(t: Tweet) {
        val snippet = t.article?.title?.takeIf { it.isNotBlank() } ?: t.text.take(180)
        val entry = HistoryEntry(
            id = t.id,
            authorHandle = t.author.handle,
            authorName = t.author.displayName,
            textSnippet = snippet,
            permalink = t.permalink,
            viewedAt = System.currentTimeMillis(),
            sensitive = t.isSensitive,
            avatarUrl = t.author.avatarUrl.takeIf { it.isNotBlank() },
        )
        read.remove(t.id)
        read[t.id] = entry.viewedAt / 1000
        if (read.size > READ_CAP) read.remove(read.keys.first())
        val list = (listOf(entry) + _state.value.filter { it.id != t.id }).take(CAP)
        publish(list)
        persistSoon()
    }

    private var pendingSave: Job? = null

    private fun persistSoon() {
        val scope = saveScope ?: return persist()
        if (pendingSave?.isActive == true) return
        pendingSave = scope.launch {
            delay(3_000)
            persist()
        }
    }

    fun flush() {
        if (pendingSave?.isActive != true) return
        pendingSave?.cancel()
        persist()
    }

    fun removeViewed(id: String) {
        read.remove(id)
        publish(_state.value.filter { it.id != id })
        persist()
    }

    fun clear() {
        read.clear()
        publish(emptyList())
        persist()
    }

    private fun publish(list: List<HistoryEntry>) {
        _state.value = list
        _ids.value = HashSet(read.keys).apply { list.mapTo(this) { it.id } }
    }

    private fun persist() {
        pendingSave?.cancel()
        prefs.setString(readKey, read.entries.toList().asReversed().joinToString(",") { "${it.key}:${it.value}" })
        prefs.setStringList(
            key,
            _state.value.map { e ->
                buildJsonObject {
                    put("id", e.id)
                    put("handle", e.authorHandle)
                    put("name", e.authorName)
                    put("text", e.textSnippet)
                    put("permalink", e.permalink)
                    put("ts", e.viewedAt)
                    if (e.sensitive) put("sensitive", true)
                    if (e.avatarUrl != null) put("avatar", e.avatarUrl)
                }.toString()
            },
        )
    }

    companion object {
        private const val BASE = "x_history"
        private const val CAP = 500
        private const val READ_BASE = "x_read_ids"
        internal const val READ_CAP = 20_000
    }
}
