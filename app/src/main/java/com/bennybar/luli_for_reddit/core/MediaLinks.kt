package com.bennybar.luli_for_reddit.core

import android.net.Uri

private fun Uri.lowerPath(): String = (path ?: "").lowercase()

fun isImageUrl(u: Uri): Boolean {
    val p = u.lowerPath()
    if (p.endsWith(".jpg") || p.endsWith(".jpeg") || p.endsWith(".png") ||
        p.endsWith(".webp") || p.endsWith(".gif")
    ) return true
    val host = u.host?.lowercase()
    return host == "pbs.twimg.com" || host == "i.imgur.com"
}

fun isVideoUrl(u: Uri): Boolean {
    val p = u.lowerPath()
    if (p.endsWith(".mp4") || p.endsWith(".m3u8") || p.endsWith(".gifv")) return true
    val host = u.host?.lowercase()
    return host == "video.twimg.com"
}

fun isMediaUrl(u: Uri): Boolean = isVideoUrl(u) || isImageUrl(u)

fun isGifUrl(u: Uri): Boolean = u.lowerPath().endsWith(".gif")

fun resolveVideoUrl(url: String): String =
    if (url.lowercase().substringBefore('?').endsWith(".gifv")) {
        url.replace(Regex("""\.gifv""", RegexOption.IGNORE_CASE), ".mp4")
    } else {
        url
    }

private val urlRe = Regex("""https?://[^\s<>)\]"]+""")

fun extractMediaLinks(text: String): List<Uri> {
    val out = mutableListOf<Uri>()
    val seen = mutableSetOf<String>()
    for (m in urlRe.findAll(text)) {
        val raw = m.value.trimEnd { it in ".,;:!*_" }
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: continue
        if (uri.scheme == null || !isMediaUrl(uri)) continue
        if (seen.add(uri.toString())) out.add(uri)
    }
    return out
}
