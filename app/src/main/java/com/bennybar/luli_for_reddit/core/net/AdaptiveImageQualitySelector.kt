package com.bennybar.luli_for_reddit.core.net

import org.json.JSONArray

/**
 * Selects optimal `pbs.twimg.com` image sizes and MP4/HLS video variants based on usage slot
 * and user Data Saver settings.
 */
object AdaptiveImageQualitySelector {

    enum class Usage { THUMBNAIL, FEED_CARD, FULLSCREEN }

    fun avatarUrl(rawUrl: String, highRes: Boolean = false, dataSaver: Boolean = false): String {
        if (rawUrl.isBlank()) return ""
        val target = when {
            dataSaver -> "_bigger."
            highRes -> "_400x400."
            else -> "_200x200."
        }
        return rawUrl
            .replace("_normal.", target)
            .replace("_400x400.", target)
            .replace("_200x200.", target)
    }

    fun imageUrlFor(rawUrl: String, fullScreen: Boolean = false, dataSaver: Boolean = false): String =
        selectImageUrl(
            rawUrl = rawUrl,
            usage = if (fullScreen) Usage.FULLSCREEN else Usage.FEED_CARD,
            dataSaver = dataSaver,
        )

    /** Upgrades legacy http:// twimg URLs to https:// and trims whitespace. */
    fun normalizeMediaUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) &&
            (trimmed.contains("twimg.com", ignoreCase = true) || trimmed.contains("twitter.com", ignoreCase = true))
        ) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
    }

    /**
     * Rewrites `pbs.twimg.com/media/...` URLs into X's canonical CDN format:
     * `https://pbs.twimg.com/media/<id>?format=<ext>&name=<size>`.
     *
     * Strips any file extension (`.jpg`, `.png`, `.webp`) and legacy `:size` suffix from the path
     * before appending `?format=...&name=...`, preventing HTTP 400/404 rejections from combining
     * `.ext` and `?format=`. Non-`/media/` paths (such as video thumbnails) are normalized cleanly
     * without rewriting their path.
     */
    fun selectImageUrl(rawUrl: String, usage: Usage, dataSaver: Boolean): String {
        val normalized = normalizeMediaUrl(rawUrl)
        if (normalized.isBlank() || !normalized.contains("pbs.twimg.com/media/")) return normalized
        val targetName = when {
            usage == Usage.FULLSCREEN && dataSaver -> "large"
            usage == Usage.FULLSCREEN -> "orig"
            usage == Usage.THUMBNAIL && dataSaver -> "thumb"
            usage == Usage.THUMBNAIL -> "small"
            dataSaver -> "small"
            else -> "medium"
        }
        return when {
            normalized.contains("name=") -> normalized.replace(Regex("""name=[^&]+"""), "name=$targetName")
            normalized.contains("format=") -> "$normalized&name=$targetName"
            else -> {
                val baseNoQuery = normalized.substringBefore('?')
                // Strip optional legacy Twitter suffix like `.jpg:large`
                val baseNoColon = Regex(""":(orig|large|medium|small|thumb)$""", RegexOption.IGNORE_CASE)
                    .replace(baseNoQuery, "")
                val dotIdx = baseNoColon.lastIndexOf('.')
                val slashIdx = baseNoColon.lastIndexOf('/')
                val rawExt = if (dotIdx > slashIdx) baseNoColon.substring(dotIdx + 1).lowercase() else ""
                val canonicalExt = when (rawExt) {
                    "jpg", "jpeg" -> "jpg"
                    "png" -> "png"
                    "webp" -> "webp"
                    else -> null
                }
                if (canonicalExt != null) {
                    val pathWithoutExt = baseNoColon.substring(0, dotIdx)
                    "$pathWithoutExt?format=$canonicalExt&name=$targetName"
                } else {
                    "$baseNoColon?format=jpg&name=$targetName"
                }
            }
        }
    }

    /**
     * Builds an ordered, deduplicated list of image URL candidates for a feed thumbnail:
     * 1. Canonical resized CDN URL for [usage] / [dataSaver]
     * 2. Safer `small` fallback when Data Saver `thumb` crop fails on certain assets
     * 3. Original unmodified [primaryRawUrl] from X
     * 4. Secondary [fallbackRawUrl] if distinct
     */
    fun thumbnailCandidates(
        primaryRawUrl: String,
        fallbackRawUrl: String = "",
        usage: Usage = Usage.FEED_CARD,
        dataSaver: Boolean = false,
    ): List<String> {
        val primary = normalizeMediaUrl(primaryRawUrl)
        val fallback = normalizeMediaUrl(fallbackRawUrl)
        val out = LinkedHashSet<String>()
        if (primary.isNotBlank()) {
            out += selectImageUrl(primary, usage, dataSaver)
            if (usage == Usage.THUMBNAIL && dataSaver && primary.contains("pbs.twimg.com/media/")) {
                out += selectImageUrl(primary, Usage.THUMBNAIL, dataSaver = false)
            }
            out += primary
        }
        if (fallback.isNotBlank()) {
            out += selectImageUrl(fallback, usage, dataSaver)
            out += fallback
        }
        return out.toList()
    }

    /** Returns the highest original-resolution URL for a Twitter media image, or [rawUrl] if unchanged. */
    fun fullResolutionUrl(rawUrl: String): String {
        val normalized = normalizeMediaUrl(rawUrl)
        if (normalized.isBlank()) return normalized
        if (normalized.contains("pbs.twimg.com/media/")) {
            return selectImageUrl(normalized, Usage.FULLSCREEN, dataSaver = false)
        }
        return normalized
    }

    /** True when [url] is a Twitter media photo served below original (`name=orig`) resolution. */
    fun canUpgradeToFullRes(url: String): Boolean {
        if (url.isBlank() || !url.contains("pbs.twimg.com/media/")) return false
        return fullResolutionUrl(url) != url
    }

    /** True when a higher-resolution progressive MP4 variant is available for an active video stream. */
    fun canUpgradeVideo(currentUrl: String, fullResUrl: String?): Boolean {
        val target = fullResUrl?.trim().orEmpty()
        if (target.isBlank() || target == currentUrl.trim()) return false
        if (".m3u8" in target) return false
        return true
    }

    /**
     * Picks `(bestPlayableUrl, dataSaverUrl)` from X's `video_info.variants` array.
     * Prefers highest-bitrate MP4 (<= 2.2 Mbps for fast startup, or highest overall) and falls
     * back cleanly to HLS `.m3u8` when X serves HLS-only video streams.
     */
    fun pickVideoVariants(variants: JSONArray?): Pair<String, String> {
        if (variants == null || variants.length() == 0) return "" to ""
        val mp4s = mutableListOf<Pair<Long, String>>()
        var hlsUrl = ""
        for (i in 0 until variants.length()) {
            val v = variants.optJSONObject(i) ?: continue
            val contentType = v.optString("content_type")
            val url = v.optString("url")
            if (url.isBlank()) continue
            when {
                contentType.contains("mp4", ignoreCase = true) -> {
                    mp4s.add(v.optLong("bitrate", 0L) to url)
                }
                contentType.contains("mpegurl", ignoreCase = true) || url.contains(".m3u8") -> {
                    if (hlsUrl.isBlank()) hlsUrl = url
                }
            }
        }
        if (mp4s.isEmpty()) return hlsUrl to hlsUrl
        val sorted = mp4s.sortedBy { it.first }
        val best = sorted.last().second
        val saver = sorted.firstOrNull { it.first >= 256_000L }?.second ?: sorted.first().second
        return best to saver
    }
}
