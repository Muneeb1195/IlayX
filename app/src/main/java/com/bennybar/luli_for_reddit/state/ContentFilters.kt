package com.bennybar.luli_for_reddit.state

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.arr
import com.bennybar.luli_for_reddit.core.bool
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.isTrue
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.model.Tweet
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Local per-account X content filters: mute keywords, external link domains, `@handles`,
 * blocked accounts, and sensitive media.
 */
@Immutable
data class ContentFilters(
    val keywords: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    val mutedHandles: List<String> = emptyList(),
    val blockedHandles: List<String> = emptyList(),
    val hideSensitive: Boolean = false,
    val hideSensitiveInSearch: Boolean = true,
    val hideRepostsInHome: Boolean = false,
) {
    val mutedWords: List<String> get() = keywords
    val mutedAccounts: List<String> get() = mutedHandles
    val mutedHashtags: List<String> get() = domains

    val isEmpty: Boolean
        get() = keywords.isEmpty() && domains.isEmpty() && mutedHandles.isEmpty() &&
            blockedHandles.isEmpty() && !hideSensitive && !hideRepostsInHome

    fun hides(t: Tweet, viewingHandle: String? = null, inSearch: Boolean = false): Boolean =
        rule(t, viewingHandle, inSearch) != null

    fun rule(t: Tweet, viewingHandle: String? = null, inSearch: Boolean = false): Pair<String, String>? {
        if (t.isSensitive && (if (inSearch) (hideSensitive && hideSensitiveInSearch) else hideSensitive)) {
            return "sensitive" to ""
        }
        val handle = t.author.handle.lowercase()
        if (blockedHandles.isNotEmpty() && handle in blockedHandles) return "blocked" to "@$handle"
        if (mutedHandles.isNotEmpty() && handle in mutedHandles && viewingHandle?.lowercase() != handle) {
            return "handle" to "@$handle"
        }
        if (hideRepostsInHome && !t.repostedByHandle.isNullOrBlank() && viewingHandle == null && !inSearch) {
            return "repost" to ""
        }
        keywordRegex?.find(t.text)?.let { m ->
            return "keyword" to (keywords.firstOrNull { it.equals(m.value, ignoreCase = true) } ?: m.value.lowercase())
        }
        val domain = t.linkPreview?.domain?.lowercase().orEmpty()
        if (domain.isNotEmpty()) {
            domains.firstOrNull { it.isNotEmpty() && domain.contains(it) }?.let { return "domain" to it }
        }
        hashtagRegex?.find(t.text)?.let { m ->
            return "hashtag" to m.value.lowercase()
        }
        return null
    }

    private val hashtagRegex: Regex? by lazy {
        val tags = domains.map { it.trim().removePrefix("#") }.filter { it.isNotEmpty() && !it.contains('.') }
        if (tags.isEmpty()) null
        else Regex(
            "#(?:${tags.joinToString("|") { Regex.escape(it) }})(?![\\p{L}\\p{N}_])",
            RegexOption.IGNORE_CASE,
        )
    }

    private val keywordRegex: Regex? by lazy {
        val words = keywords.filter { it.isNotEmpty() }
        if (words.isEmpty()) null
        else Regex(
            "(?<![\\p{L}\\p{N}])(?:${words.joinToString("|") { Regex.escape(it) }})(?![\\p{L}\\p{N}])",
            RegexOption.IGNORE_CASE,
        )
    }
}

class ContentFiltersStore(private val prefs: Prefs) : UserScoped {
    private var key = BASE
    private val _state = MutableStateFlow(ContentFilters())
    val state: StateFlow<ContentFilters> = _state
    val value: ContentFilters get() = _state.value

    override fun onUserChanged(username: String) {
        key = userScopedKey(prefs, username, BASE)
        val raw = prefs.getString(key)
        _state.value = if (raw == null) ContentFilters() else runCatching {
            val m = AppJson.parseToJsonElement(raw)
            fun g(k: String) = m[k].arr()?.map { it.jsonPrimitive.content } ?: emptyList()
            ContentFilters(
                keywords = g("keywords"),
                domains = g("domains"),
                mutedHandles = g("mutedHandles"),
                blockedHandles = g("blockedHandles"),
                hideSensitive = m["hideSensitive"].isTrue(),
                hideSensitiveInSearch = m["hideSensitiveInSearch"].bool() ?: true,
                hideRepostsInHome = m["hideRepostsInHome"].isTrue(),
            )
        }.getOrDefault(ContentFilters())
    }

    private fun set(next: ContentFilters) {
        _state.value = next
        fun arr(l: List<String>) = JsonArray(l.map { JsonPrimitive(it) })
        prefs.setString(
            key,
            buildJsonObject {
                put("keywords", arr(next.keywords))
                put("domains", arr(next.domains))
                put("mutedHandles", arr(next.mutedHandles))
                put("blockedHandles", arr(next.blockedHandles))
                put("hideSensitive", next.hideSensitive)
                put("hideSensitiveInSearch", next.hideSensitiveInSearch)
                put("hideRepostsInHome", next.hideRepostsInHome)
            }.toString(),
        )
    }

    private fun list(type: String) = when (type) {
        "keyword" -> value.keywords
        "domain" -> value.domains
        "blocked" -> value.blockedHandles
        else -> value.mutedHandles
    }

    private fun withList(type: String, v: List<String>) = when (type) {
        "keyword" -> value.copy(keywords = v)
        "domain" -> value.copy(domains = v)
        "blocked" -> value.copy(blockedHandles = v)
        else -> value.copy(mutedHandles = v)
    }

    fun add(type: String, raw: String) {
        var v = raw.trim().lowercase()
        if (type == "handle" || type == "blocked") v = v.removePrefix("@")
        if (v.isEmpty() || v in list(type)) return
        set(withList(type, list(type) + v))
    }

    fun remove(type: String, v: String) = set(withList(type, list(type) - v))
    fun muteWord(raw: String) = add("keyword", raw)
    fun unmuteWord(v: String) = remove("keyword", v)
    fun muteAccount(raw: String) = add("handle", raw)
    fun unmuteAccount(v: String) = remove("handle", v)
    fun muteHashtag(raw: String) = add("domain", raw.trim().removePrefix("#"))
    fun unmuteHashtag(v: String) = remove("domain", v.trim().removePrefix("#"))
    fun setHideSensitive(v: Boolean) = set(value.copy(hideSensitive = v))
    fun setHideSensitiveInSearch(v: Boolean) = set(value.copy(hideSensitiveInSearch = v))
    fun setHideRepostsInHome(v: Boolean) = set(value.copy(hideRepostsInHome = v))

    companion object {
        private const val BASE = "x_content_filters"
    }
}
