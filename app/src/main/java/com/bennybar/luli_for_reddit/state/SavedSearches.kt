package com.bennybar.luli_for_reddit.state

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.arr
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Immutable
data class SavedSearch(
    val query: String,
    val tab: String = "Top",
) {
    val key: String get() = "${query.lowercase()}|$tab"
}

class SavedSearches(private val prefs: Prefs, private val username: () -> String) : UserScoped {
    private fun prefKey() = userScopedKey(prefs, username(), "x_saved_searches")

    private val _items = MutableStateFlow<List<SavedSearch>>(emptyList())
    val items: StateFlow<List<SavedSearch>> = _items

    init {
        refresh()
    }

    override fun onUserChanged(username: String) {
        _items.value = runCatching {
            AppJson.parseToJsonElement(
                prefs.getString(userScopedKey(prefs, username, "x_saved_searches")) ?: return@runCatching emptyList(),
            ).arr().orEmpty().mapNotNull { j ->
                SavedSearch(j["q"].str() ?: return@mapNotNull null, j["tab"].str() ?: "Top")
            }
        }.getOrDefault(emptyList())
    }

    fun refresh() {
        _items.value = runCatching {
            AppJson.parseToJsonElement(prefs.getString(prefKey()) ?: return@runCatching emptyList()).arr().orEmpty().mapNotNull { j ->
                SavedSearch(j["q"].str() ?: return@mapNotNull null, j["tab"].str() ?: "Top")
            }
        }.getOrDefault(emptyList())
    }

    fun contains(s: SavedSearch) = _items.value.any { it.key == s.key }
    fun save(query: String, tab: String = "Top") {
        val clean = query.trim()
        if (clean.isNotEmpty()) add(SavedSearch(clean, tab))
    }
    fun add(s: SavedSearch) = persist(listOf(s) + _items.value.filter { it.key != s.key })
    fun remove(s: SavedSearch) = persist(_items.value.filter { it.key != s.key })

    private fun persist(next: List<SavedSearch>) {
        _items.value = next
        prefs.setString(
            prefKey(),
            JsonArray(next.map { s ->
                buildJsonObject { put("q", s.query); put("tab", s.tab) }
            }).toString(),
        )
    }
}
