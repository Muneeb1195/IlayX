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
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Exports / imports local Ilay for X settings, filters, pinned lists, and history.
 * Session cookies, API keys, draft metadata, notification markers, and custom AI endpoints
 * are intentionally excluded so backups stay private and safe to import.
 */
object Backup {
    internal const val SUPPORTED_VERSION = 1
    internal const val MAX_IMPORT_BYTES = 5 * 1024 * 1024
    internal const val MAX_IMPORT_KEYS = 2_000
    internal const val MAX_STRING_VALUE_CHARS = 500_000
    internal const val MAX_LIST_ITEMS = 5_000
    internal const val MAX_LIST_ITEM_CHARS = 10_000

    internal fun isExcludedKey(key: String): Boolean =
        key.startsWith("draft_") ||
            key.startsWith("draftinfo_") ||
            key.startsWith("__") ||
            key == "appLock" ||
            key == "backupFolderUri" ||
            key == "mediaFolderUri" ||
            key == "mediaFolderName" ||
            key == "aiBaseUrl" ||
            key == "aiUseCustomUrl" ||
            key == SessionManager.HAS_ACCOUNT ||
            key.startsWith("x_endpoint_") ||
            key.startsWith("x_txid_material_") ||
            key.startsWith("x_inbox_last_seen_") ||
            key.startsWith("x_last_notified_") ||
            key.startsWith("in_app_update_")

    internal fun isSafeStringValue(value: String): Boolean =
        value.length <= MAX_STRING_VALUE_CHARS &&
            !value.startsWith(Prefs.DOUBLE_TAG) &&
            !value.startsWith(Prefs.LIST_TAG)

    private fun skip(key: String) = isExcludedKey(key)

    /** Reads at most [maxBytes] from [input] as UTF-8, rejecting oversized files before loading into memory. */
    fun readBoundedUtf8(input: InputStream, maxBytes: Int = MAX_IMPORT_BYTES): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("Backup file is too large (max ${maxBytes / (1024 * 1024)} MB).")
            }
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    fun export(p: Prefs): String {
        val data = buildJsonObject {
            for ((k, v) in p.all()) {
                if (skip(k)) continue
                when (v) {
                    is Boolean -> put(k, buildJsonObject { put("t", "b"); put("v", v) })
                    is Long -> put(k, buildJsonObject { put("t", "i"); put("v", v) })
                    is Double -> if (v.isFinite()) put(k, buildJsonObject { put("t", "d"); put("v", v) })
                    is String -> if (isSafeStringValue(v)) put(k, buildJsonObject { put("t", "s"); put("v", v) })
                    is List<*> -> put(k, buildJsonObject {
                        put("t", "l"); put("v", JsonArray(v.map { JsonPrimitive(it.toString()) }))
                    })
                }
            }
        }
        val root = buildJsonObject {
            put("app", "ilay_for_x")
            put("version", SUPPORTED_VERSION)
            put("data", data)
        }
        return PrettyJson.encodeToString(JsonElement.serializer(), root)
    }

    fun import(p: Prefs, json: String): Int {
        if (json.toByteArray(Charsets.UTF_8).size > MAX_IMPORT_BYTES) {
            throw IllegalArgumentException("Backup file is too large (max ${MAX_IMPORT_BYTES / (1024 * 1024)} MB).")
        }
        val decoded = runCatching { AppJson.parseToJsonElement(json).jsonObject }.getOrNull()
        val appId = decoded?.get("app")?.str()
        val version = (decoded?.get("version") as? JsonPrimitive)?.content?.toLongOrNull()
        val data = decoded?.get("data") as? JsonObject
        if (appId != "ilay_for_x" || data == null) {
            throw IllegalArgumentException("Not a valid Ilay for X backup file.")
        }
        if (version != SUPPORTED_VERSION.toLong()) {
            throw IllegalArgumentException("Unsupported backup version (${version ?: "missing"}).")
        }
        if (data.size > MAX_IMPORT_KEYS) {
            throw IllegalArgumentException("Backup file contains too many entries.")
        }
        var n = 0
        for ((key, m) in data) {
            if (key.isBlank() || key.length > 256 || skip(key)) continue
            val o = m as? JsonObject ?: continue
            val v = o["v"] ?: continue
            when ((o["t"] as? JsonPrimitive)?.content) {
                "b" -> v.bool()?.let { p.setBool(key, it); n++ }
                "i" -> (v as? JsonPrimitive)?.content?.toLongOrNull()?.let { p.setLong(key, it); n++ }
                "d" -> v.double()?.takeIf { it.isFinite() }?.let { p.setDouble(key, it); n++ }
                "s" -> v.str()?.takeIf(::isSafeStringValue)?.let { p.setString(key, it); n++ }
                "l" -> (v as? JsonArray)
                    ?.takeIf { list ->
                        list.size <= MAX_LIST_ITEMS &&
                            list.all { it is JsonPrimitive && it.content.length <= MAX_LIST_ITEM_CHARS }
                    }
                    ?.let { list -> p.setStringList(key, list.map { it.jsonPrimitive.content }); n++ }
            }
        }
        return n
    }

    private val PrettyJson = kotlinx.serialization.json.Json { prettyPrint = true; prettyPrintIndent = "  " }
}
