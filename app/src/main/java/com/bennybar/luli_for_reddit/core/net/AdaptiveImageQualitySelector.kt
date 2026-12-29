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

    /** Rewrites `pbs.twimg.com/media/...` URLs with optimal `name=` query parameter. */
    fun selectImageUrl(rawUrl: String, usage: Usage, dataSaver: Boolean): String {
        if (rawUrl.isBlank() || !rawUrl.contains("pbs.twimg.com/media/")) return rawUrl
        val targetName = when {
            usage == Usage.FULLSCREEN && dataSaver -> "large"
            usage == Usage.FULLSCREEN -> "orig"
            usage == Usage.THUMBNAIL && dataSaver -> "thumb"
            usage == Usage.THUMBNAIL -> "small"
            dataSaver -> "small"
            else -> "medium"
        }
        val base = rawUrl.substringBefore('?')
        val ext = base.substringAfterLast('.', "jpg").lowercase()
            .takeIf { it in setOf("jpg", "jpeg", "png", "webp") } ?: "jpg"
        return when {
            rawUrl.contains("name=") -> rawUrl.replace(Regex("""name=[^&]+"""), "name=$targetName")
            rawUrl.contains("format=") -> "$rawUrl&name=$targetName"
            else -> "$base?format=$ext&name=$targetName"
        }
    }

    /** Returns the highest original-resolution URL for a Twitter media image, or [rawUrl] if unchanged. */
    fun fullResolutionUrl(rawUrl: String): String {
        if (rawUrl.isBlank()) return rawUrl
        if (rawUrl.contains("pbs.twimg.com/media/")) {
            return selectImageUrl(rawUrl, Usage.FULLSCREEN, dataSaver = false)
        }
        return rawUrl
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
