package com.bennybar.luli_for_reddit.state

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.isTrue
import com.bennybar.luli_for_reddit.core.long
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.core.str
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

class HistoryStore(
    private val prefs: Prefs,
    private val saveScope: CoroutineScope? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val debounceMs: Long = 3_000L,
    private val readCap: Int = READ_CAP,
) : UserScoped {
    private data class Snapshot(
        val targetKey: String,
        val targetReadKey: String,
        val readSnapshot: List<Pair<String, Long>>,
        val listSnapshot: List<HistoryEntry>,
    )

    private val lock = Any()
    private var key = BASE
    private var readKey = READ_BASE
    private var read = LinkedHashMap<String, Long>()
    private var dirty = false
    private var debounceJob: Job? = null
    private var writeRunning = false

    private val _state = MutableStateFlow<List<HistoryEntry>>(emptyList())
    val state: StateFlow<List<HistoryEntry>> = _state

    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids

    override fun onUserChanged(username: String) {
        flushPendingAndLoad(username, flushOutgoing = true)
    }

    /** Re-reads persisted history after a backup restore without flushing stale pre-restore state over it. */
    fun reloadFromPrefs(username: String) {
        flushPendingAndLoad(username, flushOutgoing = false)
    }

    private fun flushPendingAndLoad(username: String, flushOutgoing: Boolean) {
        val outgoing = synchronized(lock) {
            debounceJob?.cancel()
            debounceJob = null
            if (flushOutgoing && dirty) {
                dirty = false
                captureSnapshotLocked()
            } else {
                dirty = false
                null
            }
        }
        if (outgoing != null) {
            writeSnapshot(outgoing)
        }

        val nextKey = userScopedKey(prefs, username, BASE)
        val nextReadKey = userScopedKey(prefs, username, READ_BASE)
        val list = (prefs.getStringList(nextKey) ?: emptyList()).mapNotNull { s ->
            runCatching {
                val j = AppJson.parseToJsonElement(s)
                val id = j["id"].str()?.trim().orEmpty()
                if (id.isEmpty()) return@mapNotNull null
                HistoryEntry(
                    id = id,
                    authorHandle = j["handle"].str() ?: "",
                    authorName = j["name"].str() ?: "",
                    textSnippet = j["text"].str() ?: "",
                    permalink = j["permalink"].str() ?: "",
                    viewedAt = j["ts"].long() ?: 0,
                    sensitive = j["sensitive"].isTrue(),
                    avatarUrl = j["avatar"].str(),
                )
            }.getOrNull()
        }.take(CAP)
        val nextRead = LinkedHashMap<String, Long>()
        val stored = prefs.getString(nextReadKey)
        if (stored != null) {
            for (pair in stored.split(',').asReversed()) {
                val i = pair.indexOf(':')
                if (i <= 0) continue
                val id = pair.substring(0, i).trim()
                if (id.isEmpty()) continue
                nextRead.remove(id)
                nextRead[id] = pair.substring(i + 1).toLongOrNull() ?: 0
                if (nextRead.size > readCap) nextRead.remove(nextRead.keys.first())
            }
        } else {
            for (e in list.asReversed()) {
                nextRead.remove(e.id)
                nextRead[e.id] = e.viewedAt / 1000
                if (nextRead.size > readCap) nextRead.remove(nextRead.keys.first())
            }
        }
        val idSet = synchronized(lock) {
            key = nextKey
            readKey = nextReadKey
            read = nextRead
            dirty = false
            _state.value = list
            buildIdSetLocked(list)
        }
        _ids.value = idSet
    }

    fun contains(id: String): Boolean = id in _ids.value

    fun record(t: Tweet) = markViewed(t)

    fun markViewed(t: Tweet) {
        val cleanId = t.id.trim()
        if (cleanId.isEmpty()) return
        val snippet = t.article?.title?.takeIf { it.isNotBlank() } ?: t.text.take(180)
        val entry = HistoryEntry(
            id = cleanId,
            authorHandle = t.author.handle,
            authorName = t.author.displayName,
            textSnippet = snippet,
            permalink = t.permalink,
            viewedAt = System.currentTimeMillis(),
            sensitive = t.isSensitive,
            avatarUrl = t.author.avatarUrl.takeIf { it.isNotBlank() },
        )
        val idSet = synchronized(lock) {
            read.remove(cleanId)
            read[cleanId] = entry.viewedAt / 1000
            if (read.size > readCap) read.remove(read.keys.first())
            val nextList = (listOf(entry) + _state.value.filter { it.id != cleanId }).take(CAP)
            _state.value = nextList
            dirty = true
            buildIdSetLocked(nextList)
        }
        _ids.value = idSet
        scheduleDebouncedSave()
    }

    private fun scheduleDebouncedSave() {
        val scope = saveScope
        if (scope == null) {
            flush()
            return
        }
        synchronized(lock) {
            if (debounceJob?.isActive == true) return
            debounceJob = scope.launch {
                delay(debounceMs)
                synchronized(lock) { debounceJob = null }
                drainDirtyAsync(scope)
            }
        }
    }

    /** Non-blocking flush safe to call from `Activity.onStop()` / `ProcessLifecycleOwner.ON_STOP`. */
    fun flush() {
        val scope = saveScope
        if (scope == null) {
            val snap = synchronized(lock) {
                if (!dirty) return
                dirty = false
                captureSnapshotLocked()
            }
            writeSnapshot(snap)
            return
        }
        synchronized(lock) {
            debounceJob?.cancel()
            debounceJob = null
        }
        drainDirtyAsync(scope)
    }

    fun removeViewed(id: String) {
        val idSet = synchronized(lock) {
            read.remove(id)
            val nextList = _state.value.filter { it.id != id }
            _state.value = nextList
            dirty = true
            buildIdSetLocked(nextList)
        }
        _ids.value = idSet
        flush()
    }

    fun clear() {
        synchronized(lock) {
            read.clear()
            _state.value = emptyList()
            dirty = true
        }
        _ids.value = emptySet()
        flush()
    }

    private fun drainDirtyAsync(scope: CoroutineScope) {
        synchronized(lock) {
            if (!dirty || writeRunning) return
            writeRunning = true
        }
        scope.launch(ioDispatcher) {
            try {
                while (true) {
                    val snap = synchronized(lock) {
                        if (!dirty) {
                            writeRunning = false
                            return@launch
                        }
                        dirty = false
                        captureSnapshotLocked()
                    }
                    writeSnapshot(snap)
                }
            } catch (t: Throwable) {
                synchronized(lock) { writeRunning = false }
                throw t
            }
        }
    }

    private fun dispatchSnapshot(snap: Snapshot) {
        val scope = saveScope
        if (scope == null) {
            writeSnapshot(snap)
        } else {
            scope.launch(ioDispatcher) { writeSnapshot(snap) }
        }
    }

    private fun captureSnapshotLocked(): Snapshot = Snapshot(
        targetKey = key,
        targetReadKey = readKey,
        readSnapshot = read.entries.map { it.key to it.value },
        listSnapshot = _state.value,
    )

    private fun buildIdSetLocked(list: List<HistoryEntry>): Set<String> =
        HashSet<String>(read.size + list.size).apply {
            addAll(read.keys)
            list.mapTo(this) { it.id }
        }

    private fun writeSnapshot(snap: Snapshot) {
        prefs.setString(snap.targetReadKey, snap.readSnapshot.asReversed().joinToString(",") { "${it.first}:${it.second}" })
        prefs.setStringList(
            snap.targetKey,
            snap.listSnapshot.map { e ->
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
