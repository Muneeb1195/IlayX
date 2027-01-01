package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.core.AppJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger

/**
 * Atomic, size-bounded on-disk JSON cache for GET responses: painted instantly on open and
 * used as a fallback when the network is unavailable. Uses temp-file + atomic rename writes
 * so concurrent reads or process kills never encounter partial JSON, and prunes least-recently
 * used entries automatically to prevent unbounded disk growth.
 */
class ResponseCache(
    private val cacheDir: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    private val writesSincePrune = AtomicInteger(0)

    private val dir: File
        get() = File(cacheDir, "luli_cache").apply { if (!exists()) mkdirs() }

    private fun file(key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$digest.json")
    }

    suspend fun write(key: String, json: String) = withContext(Dispatchers.IO) {
        try {
            val target = file(key)
            val tmp = File(target.parentFile, "${target.name}.${Thread.currentThread().id}.${System.nanoTime()}.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            if (writesSincePrune.incrementAndGet() >= PRUNE_INTERVAL_WRITES || maxEntries <= PRUNE_INTERVAL_WRITES) {
                writesSincePrune.set(0)
                pruneIfNeeded()
            }
        } catch (_: Exception) { /* best-effort */ }
    }

    /** [maxAgeMillis]: null when the saved copy is older than that. */
    suspend fun read(key: String, maxAgeMillis: Long? = null): JsonElement? = withContext(Dispatchers.IO) {
        try {
            val f = file(key)
            if (!f.exists()) null
            else if (maxAgeMillis != null && System.currentTimeMillis() - f.lastModified() > maxAgeMillis) null
            else {
                AppJson.parseToJsonElement(f.readText()).also {
                    // Refresh timestamp for LRU eviction ordering (best-effort).
                    runCatching { f.setLastModified(System.currentTimeMillis()) }
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    suspend fun remove(key: String) = withContext(Dispatchers.IO) {
        try {
            file(key).delete()
        } catch (_: Exception) {}
        Unit
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        try {
            dir.deleteRecursively()
        } catch (_: Exception) {}
        Unit
    }

    /** Evicts stale temp files and oldest cache entries when exceeding [maxEntries] or [maxBytes]. */
    internal fun pruneIfNeeded() {
        val cacheFolder = File(cacheDir, "luli_cache")
        if (!cacheFolder.exists()) return
        val allFiles = cacheFolder.listFiles() ?: return
        val now = System.currentTimeMillis()
        val entries = ArrayList<File>(allFiles.size)
        var totalBytes = 0L
        for (f in allFiles) {
            if (!f.isFile) continue
            if (f.name.endsWith(".tmp")) {
                if (now - f.lastModified() > 60_000L) runCatching { f.delete() }
                continue
            }
            if (!f.name.endsWith(".json")) continue
            entries += f
            totalBytes += f.length()
        }
        if (entries.size <= maxEntries && totalBytes <= maxBytes) return

        // Oldest lastModified first
        entries.sortBy { it.lastModified() }
        var remainingCount = entries.size
        for (f in entries) {
            if (remainingCount <= maxEntries && totalBytes <= maxBytes) break
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) {
                remainingCount--
                totalBytes = (totalBytes - len).coerceAtLeast(0L)
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 240
        const val DEFAULT_MAX_BYTES = 24L * 1024L * 1024L
        private const val PRUNE_INTERVAL_WRITES = 16
    }
}
