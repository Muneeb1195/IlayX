package com.bennybar.luli_for_reddit.state

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.str
import com.bennybar.luli_for_reddit.core.storage.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Collections
import java.util.Locale

/**
 * An unfinished post, reply, quote, or community post: its composer [key]
 * ("reply_<id>", "quote_<id>", "community_<id>", "compose_post"), its [text],
 * and [info] metadata describing its destination for the Drafts list.
 */
@Immutable
data class Draft(val key: String, val text: String, val info: JsonElement?, val savedAt: Long)

/**
 * Persists in-progress composer text so a long reply or post survives navigating away,
 * backgrounding, or process death. Keyed by the signed-in account (using [Locale.US])
 * and compose target so another account never sees or sends it. Cleared on successful submit.
 */
class Drafts(private val prefs: Prefs, private val username: () -> String) {
    private fun normUser(user: String = username()): String =
        user.trim().removePrefix("@").lowercase(Locale.US)

    private fun k(key: String, user: String = username()) = userScopedKey(prefs, normUser(user), "draft_$key")
    private fun infoKey(key: String, user: String = username()) = userScopedKey(prefs, normUser(user), "draftinfo_$key")

    // In-flight sends tracked by account-scoped key (thread-safe across coroutines).
    private val sending = Collections.synchronizedSet(HashSet<String>())

    fun isSending(key: String, user: String = username()): Boolean = k(key, user) in sending

    /** [user]: the account that started the send (another may be signed in when it ends). */
    fun setSending(key: String, user: String, on: Boolean) {
        val scoped = k(key, user)
        if (on) sending.add(scoped) else sending.remove(scoped)
    }

    /** Bumped on every save / clear, so the Drafts list refreshes. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes

    fun get(key: String): String? = prefs.getString(k(key))

    fun save(key: String, value: String, info: JsonObject? = null) {
        if (value.isBlank()) return clear(key)
        val user = normUser()
        prefs.setString(k(key, user), value)
        val stamped = buildJsonObject {
            info?.forEach { (name, v) -> put(name, v) }
            put("at", System.currentTimeMillis())
            // Owner tag disambiguates handles whose suffixes overlap (e.g. "bob" vs "big_bob").
            user.takeIf { it.isNotEmpty() }?.let { put("user", it) }
        }
        prefs.setString(infoKey(key, user), stamped.toString())
        _changes.value++
    }

    /** [user]: whose draft, when a send that began as one account ends as another. */
    fun clear(key: String, user: String = username()) {
        val normalized = normUser(user)
        prefs.remove(k(key, normalized))
        prefs.remove(infoKey(key, normalized))
        _changes.value++
    }

    /** This account's drafts, newest first. */
    fun list(): List<Draft> {
        val user = normUser().ifEmpty { return emptyList() }
        val suffix = "_$user"
        return prefs.keys()
            .filter { it.startsWith("draft_") && it.endsWith(suffix) }
            .mapNotNull { full ->
                val key = full.removePrefix("draft_").removeSuffix(suffix)
                if (key.isEmpty()) return@mapNotNull null
                val text = prefs.getString(full)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val info = prefs.getString("draftinfo_$key$suffix")?.let { runCatching { AppJson.parseToJsonElement(it) }.getOrNull() }
                // big_bob's keys end in "_bob" too: a draft that names its owner shows only
                // for them (one saved before owners were kept has none, and shows as before).
                info["user"].str()?.takeIf { it.isNotEmpty() }?.let { owner ->
                    if (owner.lowercase(Locale.US) != user) return@mapNotNull null
                }
                val at = (info as? JsonObject)?.get("at")?.toString()?.toLongOrNull() ?: 0L
                Draft(key, text, info, at)
            }
            .sortedByDescending { it.savedAt }
    }
}
