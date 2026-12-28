package com.bennybar.luli_for_reddit.core

import com.bennybar.luli_for_reddit.auth.SessionManager
import com.bennybar.luli_for_reddit.core.storage.Prefs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Exports / imports local Ilay for X settings, filters, pinned lists, and history.
 * Session cookies and API keys live in Android Keystore-backed SecureStore and are never exported.
 */
object Backup {
    private fun skip(key: String) =
        key.startsWith("draft_") || key.startsWith("__") || key == "backupFolderUri" ||
            key == SessionManager.HAS_ACCOUNT || key.startsWith("x_endpoint_")

    fun export(p: Prefs): String {
        val data = buildJsonObject {
            for ((k, v) in p.all()) {
                if (skip(k)) continue
                when (v) {
                    is Boolean -> put(k, buildJsonObject { put("t", "b"); put("v", v) })
                    is Long -> put(k, buildJsonObject { put("t", "i"); put("v", v) })
                    is Double -> put(k, buildJsonObject { put("t", "d"); put("v", v) })
                    is String -> put(k, buildJsonObject { put("t", "s"); put("v", v) })
                    is List<*> -> put(k, buildJsonObject {
                        put("t", "l"); put("v", JsonArray(v.map { JsonPrimitive(it.toString()) }))
                    })
                }
            }
        }
        val root = buildJsonObject {
            put("app", "ilay_for_x")
            put("version", 1)
            put("data", data)
        }
        return PrettyJson.encodeToString(JsonElement.serializer(), root)
    }

    fun import(p: Prefs, json: String): Int {
        val decoded = runCatching { AppJson.parseToJsonElement(json).jsonObject }.getOrNull()
        val data = decoded?.get("data") as? JsonObject
            ?: throw IllegalArgumentException("Not a valid Ilay for X backup file.")
        var n = 0
        for ((key, m) in data) {
            if (skip(key)) continue
            val o = m as? JsonObject ?: continue
            val v = o["v"] ?: continue
            when ((o["t"] as? JsonPrimitive)?.content) {
                "b" -> v.bool()?.let { p.setBool(key, it); n++ }
                "i" -> v.long()?.let { p.setLong(key, it); n++ }
                "d" -> v.double()?.let { p.setDouble(key, it); n++ }
                "s" -> v.str()?.let { p.setString(key, it); n++ }
                "l" -> (v as? JsonArray)?.takeIf { list -> list.all { it is JsonPrimitive } }
                    ?.let { list -> p.setStringList(key, list.map { it.jsonPrimitive.content }); n++ }
            }
        }
        return n
    }

    private val PrettyJson = kotlinx.serialization.json.Json { prettyPrint = true; prettyPrintIndent = "  " }
}
