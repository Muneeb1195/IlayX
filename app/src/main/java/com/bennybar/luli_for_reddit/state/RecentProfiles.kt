package com.bennybar.luli_for_reddit.state

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.model.XUser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

@Immutable
@Serializable
data class RecentProfile(
    val handle: String,
    val displayName: String = "",
    val avatarUrl: String = "",
    val lastVisitedMs: Long = 0L,
    val visits: Int = 1,
)

@Immutable
@Serializable
data class PinnedFeedSource(
    val id: String,
    val name: String,
    val kind: String, // "list" | "community"
)

/**
 * Tracks recently visited X profiles, favorite X handles, and pinned X Lists/Communities
 * per account for Home feed chips, Explore, Digest sources, and Android launcher shortcuts.
 */
typealias RecentProfiles = RecentProfilesStore

class RecentProfilesStore(private val prefs: Prefs) : UserScoped {
    private var recentKey = BASE_RECENT
    private var favKey = BASE_FAVS
    private var pinnedKey = BASE_PINNED

    private val _recent = MutableStateFlow<List<RecentProfile>>(emptyList())
    val recent: StateFlow<List<RecentProfile>> = _recent
    val recents: StateFlow<List<RecentProfile>> get() = _recent

    private val _favorites = MutableStateFlow<List<RecentProfile>>(emptyList())
    val favorites: StateFlow<List<RecentProfile>> = _favorites

    private val _pinnedFeeds = MutableStateFlow<List<PinnedFeedSource>>(emptyList())
    val pinnedFeeds: StateFlow<List<PinnedFeedSource>> = _pinnedFeeds

    override fun onUserChanged(username: String) {
        recentKey = userScopedKey(prefs, username, BASE_RECENT)
        favKey = userScopedKey(prefs, username, BASE_FAVS)
        pinnedKey = userScopedKey(prefs, username, BASE_PINNED)
        _recent.value = decodeProfiles(prefs.getString(recentKey))
        _favorites.value = decodeProfiles(prefs.getString(favKey))
        _pinnedFeeds.value = decodePinned(prefs.getString(pinnedKey))
    }

    fun recordVisit(user: XUser) {
        if (user.handle.isBlank()) return
        val existing = _recent.value.firstOrNull { it.handle.equals(user.handle, ignoreCase = true) }
        val entry = RecentProfile(
            handle = user.handle,
            displayName = user.displayName.ifBlank { existing?.displayName.orEmpty() },
            avatarUrl = user.avatarUrl.ifBlank { existing?.avatarUrl.orEmpty() },
            lastVisitedMs = System.currentTimeMillis(),
            visits = (existing?.visits ?: 0) + 1,
        )
        val next = (listOf(entry) + _recent.value.filterNot { it.handle.equals(user.handle, ignoreCase = true) }).take(30)
        _recent.value = next
        prefs.setString(recentKey, AppJson.encodeToString(ListSerializer(RecentProfile.serializer()), next))
    }

    fun isFavorite(handle: String): Boolean = _favorites.value.any { it.handle.equals(handle, ignoreCase = true) }

    fun toggleFavorite(user: XUser) {
        val next = if (isFavorite(user.handle)) {
            _favorites.value.filterNot { it.handle.equals(user.handle, ignoreCase = true) }
        } else {
            listOf(RecentProfile(user.handle, user.displayName, user.avatarUrl, System.currentTimeMillis())) + _favorites.value
        }
        _favorites.value = next
        prefs.setString(favKey, AppJson.encodeToString(ListSerializer(RecentProfile.serializer()), next))
    }

    fun isPinnedFeed(id: String, kind: String): Boolean =
        _pinnedFeeds.value.any { it.id == id && it.kind == kind }

    fun togglePinnedFeed(source: PinnedFeedSource) {
        val next = if (isPinnedFeed(source.id, source.kind)) {
            _pinnedFeeds.value.filterNot { it.id == source.id && it.kind == source.kind }
        } else {
            _pinnedFeeds.value + source
        }
        _pinnedFeeds.value = next
        prefs.setString(pinnedKey, AppJson.encodeToString(ListSerializer(PinnedFeedSource.serializer()), next))
    }

    fun removeRecent(handle: String) {
        val next = removeHandleFromList(_recent.value, handle)
        if (next.size == _recent.value.size) return
        _recent.value = next
        if (next.isEmpty()) {
            prefs.remove(recentKey)
        } else {
            prefs.setString(recentKey, AppJson.encodeToString(ListSerializer(RecentProfile.serializer()), next))
        }
    }

    fun clearRecent() {
        _recent.value = emptyList()
        prefs.remove(recentKey)
    }

    private fun decodeProfiles(raw: String?): List<RecentProfile> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { AppJson.decodeFromString(ListSerializer(RecentProfile.serializer()), raw) }.getOrDefault(emptyList())

    private fun decodePinned(raw: String?): List<PinnedFeedSource> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { AppJson.decodeFromString(ListSerializer(PinnedFeedSource.serializer()), raw) }.getOrDefault(emptyList())

    companion object {
        private const val BASE_RECENT = "x_recent_profiles"
        private const val BASE_FAVS = "x_favorite_profiles"
        private const val BASE_PINNED = "x_pinned_feeds"

        internal fun removeHandleFromList(list: List<RecentProfile>, handle: String): List<RecentProfile> {
            val clean = handle.trim().removePrefix("@")
            if (clean.isBlank()) return list
            return list.filterNot { it.handle.trim().removePrefix("@").equals(clean, ignoreCase = true) }
        }
    }
}
