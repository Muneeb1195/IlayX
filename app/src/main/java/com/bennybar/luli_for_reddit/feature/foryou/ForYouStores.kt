package com.bennybar.luli_for_reddit.feature.foryou

import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.state.userScopedKey
import org.json.JSONArray
import org.json.JSONObject

private val STOP_WORDS = setOf(
    "the", "and", "for", "that", "this", "with", "you", "your", "are", "was", "were", "have", "has",
    "had", "not", "but", "what", "all", "can", "when", "who", "will", "more", "about", "from", "just",
    "like", "into", "out", "now", "how", "one", "new", "get", "got", "they", "their", "them", "been",
    "would", "could", "should", "there", "here", "than", "then", "also", "very", "too", "its", "it's",
    "don't", "can't", "won't", "https", "http", "com", "www", "amp", "via", "rt", "twitter", "x",
)

/** Extracts normalized content keywords and hashtags from a tweet for on-device ranking. */
object XKeywords {
    private val TOKEN_REGEX = Regex("""[#]?[a-zA-Z][a-zA-Z0-9_]{2,24}""")

    fun extract(text: String, limit: Int = 10): List<String> {
        if (text.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (m in TOKEN_REGEX.findAll(text)) {
            val raw = m.value.lowercase().removePrefix("#")
            if (raw in STOP_WORDS) continue
            if (raw.length < 3) continue
            seen.add(raw)
            if (seen.size >= limit) break
        }
        return seen.toList()
    }

    fun mediaTypeKey(tweet: Tweet): String = when {
        tweet.article != null -> "article"
        tweet.media.any { it.type == MediaType.VIDEO } -> "video"
        tweet.media.any { it.type == MediaType.GIF } -> "gif"
        tweet.media.isNotEmpty() -> "photo"
        tweet.linkPreview != null -> "link"
        else -> "text"
    }
}

/** Explicit user tuning preferences ("More like this" / "Less like this"). */
data class ExplicitPrefs(
    val authors: Map<String, Int> = emptyMap(), // handle -> +1 (more) or -1 (less)
    val keywords: Map<String, Int> = emptyMap(), // keyword -> +1 or -1
)

/** On-device per-account affinity score map (e.g., author `@handle` or keyword). Thread-safe. */
class WeightedMapStore(
    private val prefs: Prefs,
    private val baseKey: String,
    private val track: () -> Boolean,
    private val maxEntries: Int = 250,
) {
    private val lock = Any()
    private var key = baseKey
    private val data = LinkedHashMap<String, Double>()

    fun snapshot(): Map<String, Double> = synchronized(lock) { data.toMap() }

    fun load(username: String) {
        val nextKey = userScopedKey(prefs, username, baseKey)
        val raw = prefs.getString(nextKey)
        val parsed = LinkedHashMap<String, Double>()
        if (raw != null) {
            runCatching {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val k = rawKey.trim().lowercase().removePrefix("@")
                    val v = obj.optDouble(rawKey, 0.0)
                    if (k.isNotBlank() && v.isFinite() && v != 0.0) {
                        parsed[k] = v.coerceIn(-6.0, 12.0)
                    }
                }
            }
        }
        val bounded = if (parsed.size > maxEntries) {
            parsed.entries
                .sortedByDescending { kotlin.math.abs(it.value) }
                .take(maxEntries)
                .associateTo(LinkedHashMap()) { it.key to it.value }
        } else {
            parsed
        }
        synchronized(lock) {
            key = nextKey
            data.clear()
            data.putAll(bounded)
        }
    }

    fun bump(item: String, delta: Double) {
        if (!track()) return
        val k = item.trim().lowercase().removePrefix("@")
        if (k.isBlank()) return
        synchronized(lock) {
            val next = ((data[k] ?: 0.0) + delta).coerceIn(-6.0, 12.0)
            if (next == 0.0) data.remove(k) else data[k] = next
            if (data.size > maxEntries) {
                val weakest = data.entries.minByOrNull { kotlin.math.abs(it.value) }?.key
                if (weakest != null) data.remove(weakest)
            }
        }
    }

    fun flush() {
        val (targetKey, serialized) = synchronized(lock) {
            val obj = JSONObject()
            data.forEach { (k, v) -> obj.put(k, v) }
            key to obj.toString()
        }
        prefs.setString(targetKey, serialized)
    }

    fun clear() {
        val targetKey = synchronized(lock) {
            data.clear()
            key
        }
        prefs.remove(targetKey)
    }
}

/** Tracks impression count vs. engagement count per key (e.g., media type). Thread-safe. */
class TypeStatsStore(
    private val prefs: Prefs,
    private val track: () -> Boolean,
) {
    private val lock = Any()
    private var key = "x_fy_typestats"
    private val data = LinkedHashMap<String, Pair<Double, Double>>() // type -> (seen, engaged)

    fun snapshot(): Map<String, Pair<Double, Double>> = synchronized(lock) { data.toMap() }

    fun load(username: String) {
        val nextKey = userScopedKey(prefs, username, "x_fy_typestats")
        val raw = prefs.getString(nextKey)
        val parsed = LinkedHashMap<String, Pair<Double, Double>>()
        if (raw != null) {
            runCatching {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val arr = obj.optJSONArray(k) ?: continue
                    if (arr.length() >= 2) {
                        val seen = arr.optDouble(0, -1.0)
                        val engaged = arr.optDouble(1, -1.0)
                        if (k.isNotBlank() && seen.isFinite() && engaged.isFinite() && seen >= 0.0 && engaged >= 0.0) {
                            parsed[k] = seen to engaged
                        }
                    }
                }
            }
        }
        synchronized(lock) {
            key = nextKey
            data.clear()
            data.putAll(parsed)
        }
    }

    fun recordSeen(type: String) {
        if (!track()) return
        synchronized(lock) {
            val cur = data[type] ?: (0.0 to 0.0)
            data[type] = (cur.first + 1.0) to cur.second
        }
    }

    fun recordEngaged(type: String) {
        if (!track()) return
        synchronized(lock) {
            val cur = data[type] ?: (0.0 to 0.0)
            data[type] = cur.first to (cur.second + 1.0)
        }
    }

    fun flush() {
        val (targetKey, serialized) = synchronized(lock) {
            val obj = JSONObject()
            data.forEach { (k, v) -> obj.put(k, JSONArray().put(v.first).put(v.second)) }
            key to obj.toString()
        }
        prefs.setString(targetKey, serialized)
    }

    fun clear() {
        val targetKey = synchronized(lock) {
            data.clear()
            key
        }
        prefs.remove(targetKey)
    }
}

/** Tracks tweet IDs shown without engagement so they naturally decay in future rankings. Thread-safe. */
class ImpressionStore(
    private val prefs: Prefs,
    private val track: () -> Boolean,
    private val maxEntries: Int = 500,
) {
    private val lock = Any()
    private var key = "x_fy_impressions"
    private val counts = LinkedHashMap<String, Int>()

    fun snapshot(): Map<String, Int> = synchronized(lock) { counts.toMap() }

    fun load(username: String) {
        val nextKey = userScopedKey(prefs, username, "x_fy_impressions")
        val raw = prefs.getString(nextKey)
        val parsed = LinkedHashMap<String, Int>()
        if (raw != null) {
            runCatching {
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val count = obj.optInt(k, 0)
                    if (k.isNotBlank() && count > 0) {
                        parsed[k] = count
                    }
                }
            }
        }
        while (parsed.size > maxEntries) {
            val first = parsed.keys.firstOrNull() ?: break
            parsed.remove(first)
        }
        synchronized(lock) {
            key = nextKey
            counts.clear()
            counts.putAll(parsed)
        }
    }

    fun record(tweetId: String) {
        if (!track() || tweetId.isBlank()) return
        synchronized(lock) {
            counts[tweetId] = (counts[tweetId] ?: 0) + 1
            while (counts.size > maxEntries) {
                val first = counts.keys.firstOrNull() ?: break
                counts.remove(first)
            }
        }
    }

    fun flush() {
        val (targetKey, serialized) = synchronized(lock) {
            val obj = JSONObject()
            counts.forEach { (k, v) -> obj.put(k, v) }
            key to obj.toString()
        }
        prefs.setString(targetKey, serialized)
    }

    fun clear() {
        val targetKey = synchronized(lock) {
            counts.clear()
            key
        }
        prefs.remove(targetKey)
    }
}

/** Stores explicit user "More / Less" tuning choices (always honored even if history tracking is off). Thread-safe. */
class ExplicitPrefsStore(private val prefs: Prefs) {
    private val lock = Any()
    private var key = "x_fy_explicit"
    @Volatile
    var value: ExplicitPrefs = ExplicitPrefs()
        private set

    fun load(username: String) {
        val nextKey = userScopedKey(prefs, username, "x_fy_explicit")
        val raw = prefs.getString(nextKey)
        val loaded = if (raw == null) {
            ExplicitPrefs()
        } else {
            runCatching {
                val obj = JSONObject(raw)
                val authors = readIntMap(obj.optJSONObject("authors"), prefixToStrip = "@")
                val keywords = readIntMap(obj.optJSONObject("keywords"), prefixToStrip = "#")
                ExplicitPrefs(authors, keywords)
            }.getOrDefault(ExplicitPrefs())
        }
        synchronized(lock) {
            key = nextKey
            value = loaded
        }
    }

    fun setAuthor(handle: String, pref: Int) {
        val k = handle.trim().lowercase().removePrefix("@")
        if (k.isBlank()) return
        val (targetKey, snapshot) = synchronized(lock) {
            val next = value.authors.toMutableMap().apply {
                if (pref == 0) remove(k) else put(k, pref.coerceIn(-1, 1))
            }
            val updated = value.copy(authors = next)
            value = updated
            key to updated
        }
        persist(targetKey, snapshot)
    }

    fun setKeyword(keyword: String, pref: Int) {
        val k = keyword.trim().lowercase().removePrefix("#")
        if (k.isBlank()) return
        val (targetKey, snapshot) = synchronized(lock) {
            val next = value.keywords.toMutableMap().apply {
                if (pref == 0) remove(k) else put(k, pref.coerceIn(-1, 1))
            }
            val updated = value.copy(keywords = next)
            value = updated
            key to updated
        }
        persist(targetKey, snapshot)
    }

    fun clear() {
        val targetKey = synchronized(lock) {
            value = ExplicitPrefs()
            key
        }
        prefs.remove(targetKey)
    }

    private fun persist(targetKey: String, snapshot: ExplicitPrefs) {
        val obj = JSONObject()
            .put("authors", JSONObject().apply { snapshot.authors.forEach { (k, v) -> put(k, v) } })
            .put("keywords", JSONObject().apply { snapshot.keywords.forEach { (k, v) -> put(k, v) } })
        prefs.setString(targetKey, obj.toString())
    }

    private fun readIntMap(obj: JSONObject?, prefixToStrip: String): Map<String, Int> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val rawKey = keys.next()
            val k = rawKey.trim().lowercase().removePrefix(prefixToStrip)
            val v = obj.optInt(rawKey, 0)
            if (k.isNotBlank() && v != 0) out[k] = v.coerceIn(-1, 1)
        }
        return out
    }
}
