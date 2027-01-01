package com.bennybar.luli_for_reddit.core

import java.io.File

/**
 * Pure-JVM path-safety helpers that keep dynamic IDs (tweet IDs, handles, filenames)
 * strictly confined within their intended parent directory.
 */
object SafeFiles {
    private val INVALID_SEGMENT_CHARS = Regex("[^A-Za-z0-9._-]")

    /**
     * Converts an untrusted identifier into a single safe filename segment containing only
     * `[A-Za-z0-9._-]`, stripping leading dots and disallowing `.` or `..` traversal segments.
     */
    fun safePathSegment(raw: String?, fallback: String = "item", maxLen: Int = 96): String {
        val cleaned = raw.orEmpty()
            .replace(INVALID_SEGMENT_CHARS, "_")
            .trimStart('.')
            .take(maxLen)
            .trimEnd('.', ' ')
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            return fallback
        }
        return cleaned
    }

    /**
     * Resolves a direct child file under [parent] using a sanitized [segment] and optional
     * [extension] (e.g. `".json"` or `".png"`), verifying that the canonical path cannot escape
     * [parent].
     */
    fun childFile(parent: File, segment: String?, extension: String = "", fallback: String = "item"): File {
        val cleanSegment = safePathSegment(segment, fallback = fallback)
        val cleanExt = if (extension.isBlank()) {
            ""
        } else {
            val normalized = extension.trimStart('.').replace(Regex("[^A-Za-z0-9]"), "")
            if (normalized.isEmpty()) "" else ".$normalized"
        }
        val candidate = File(parent, cleanSegment + cleanExt)
        val parentCanonical = parent.canonicalFile
        val candidateCanonical = candidate.canonicalFile
        val parentPath = parentCanonical.path.let { if (it.endsWith(File.separator)) it else it + File.separator }
        require(candidateCanonical.path.startsWith(parentPath)) {
            "Resolved path escapes target directory"
        }
        return candidate
    }
}
