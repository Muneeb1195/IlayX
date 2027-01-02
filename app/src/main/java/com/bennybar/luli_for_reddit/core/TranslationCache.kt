package com.bennybar.luli_for_reddit.core

import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * Translations already made, so reopening a thread shows them at once and
 * DeepL, Azure or the AI key aren't asked (and paid) again. Keyed by the
 * service that made it, the target language and the source text (hashed).
 * A small in-memory LRU over a disk LRU of one file per text, capped at
 * [maxBytes] (the least recently used go first). Settings › Translation ›
 * Clear translation cache empties it.
 */
class TranslationCache(
    private val dir: File,
    private val maxBytes: Long = 10L shl 20,
    private val memoryEntries: Int = 500,
) {
    private val memory = object : LinkedHashMap<String, String>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > memoryEntries
    }
    private var diskBytes = -1L // read from disk on first use

    @Synchronized
    fun get(service: String, to: String, text: String): String? {
        val k = key(service, to, text)
        memory[k]?.let { return it }
        val file = File(dir, k)
        if (!file.isFile) return null
        val value = runCatching { file.readText() }.getOrNull() ?: return null
        // The modification date is the last use: what the size cap evicts by.
        file.setLastModified(System.currentTimeMillis())
        memory[k] = value
        return value
    }

    @Synchronized
    fun put(service: String, to: String, text: String, translation: String) {
        val k = key(service, to, text)
        memory[k] = translation
        if (!dir.isDirectory && !dir.mkdirs()) return
        val file = File(dir, k)
        val current = bytes() // counted before this write, so it isn't counted twice
        val before = if (file.isFile) file.length() else 0L
        if (!writeAtomically(file, translation)) return
        diskBytes = (current - before + file.length()).coerceAtLeast(0L)
        if (diskBytes > maxBytes) trim(keepKey = k)
    }

    /** The disk cache's size in bytes. */
    @Synchronized
    fun bytes(): Long {
        if (diskBytes < 0) {
            diskBytes = dir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(TEMP_SUFFIX) }
                ?.sumOf { it.length() }
                ?: 0L
        }
        return diskBytes
    }

    @Synchronized
    fun clear() {
        memory.clear()
        dir.listFiles()?.forEach { if (it.isFile) it.delete() }
        diskBytes = 0L
    }

    private fun writeAtomically(target: File, content: String): Boolean {
        val tmp = File(dir, "${target.name}$TEMP_SUFFIX")
        return runCatching {
            tmp.writeText(content)
            if (!tmp.renameTo(target)) {
                target.writeText(content)
                tmp.delete()
            }
            true
        }.getOrElse {
            runCatching { tmp.delete() }
            false
        }
    }

    // Down to 80% of the cap, least recently used first, so it isn't redone on every put.
    private fun trim(keepKey: String? = null) {
        val files = dir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(TEMP_SUFFIX) }
            ?.sortedWith(compareBy<File> { it.name == keepKey }.thenBy { it.lastModified() })
            ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes * 8 / 10) break
            val len = f.length()
            if (f.delete()) {
                total = (total - len).coerceAtLeast(0L)
                memory.remove(f.name)
            }
        }
        diskBytes = total.coerceAtLeast(0L)
    }

    companion object {
        private const val TEMP_SUFFIX = ".tmp"

        fun key(service: String, to: String, text: String): String =
            MessageDigest.getInstance("SHA-256").digest("$service\u0000$to\u0000$text".toByteArray())
                .joinToString("") { "%02x".format(Locale.US, it) }
    }
}
