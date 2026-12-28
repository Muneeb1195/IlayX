package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.Request

data class ReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
)

/**
 * Checks GitHub Releases for `Muneeb1195/IlayX` (read-only HTTPS API call) so users can see
 * when a newer signed APK is published.
 */
object GitHubReleaseChecker {
    const val REPO_OWNER = "Muneeb1195"
    const val REPO_NAME = "IlayX"
    const val REPO_URL = "https://github.com/$REPO_OWNER/$REPO_NAME"
    const val RELEASES_URL = "$REPO_URL/releases"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    suspend fun fetchLatestRelease(): ReleaseInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Ilay-for-X/${XConstants.APP_VERSION}")
            .build()
        Http.client.await(req).use { resp ->
            if (!resp.isSuccessful) return@withContext null
            val body = resp.body.string()
            parseLatestReleaseJson(body)
        }
    }

    internal fun parseLatestReleaseJson(body: String): ReleaseInfo? {
        val obj = runCatching { AppJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val tag = obj["tag_name"].str()?.trim().orEmpty()
        if (tag.isBlank()) return null
        val name = obj["name"].str()?.trim().orEmpty().ifBlank { tag }
        val htmlUrl = obj["html_url"].str()?.trim().orEmpty()
            .takeIf { it.startsWith("$REPO_URL/") }
            ?: RELEASES_URL
        val assets = obj["assets"] as? JsonArray
        val apkUrl = assets
            ?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { asset ->
                val assetName = asset["name"].str().orEmpty().lowercase()
                assetName.endsWith(".apk") && !assetName.contains("debug")
            }
            ?.get("browser_download_url")
            .str()
            ?.takeIf { it.startsWith("$REPO_URL/") }
        return ReleaseInfo(
            tagName = tag,
            releaseName = name,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
        )
    }

    /**
     * Compares semantic version strings such as `3.0.0` vs `v3.1.0` or `2.0.208` vs `v2.1.0`.
     * Returns true strictly when [latestTag] represents a higher version than [currentVersion].
     */
    fun isNewerVersion(currentVersion: String, latestTag: String): Boolean {
        val cur = parseVersionParts(currentVersion)
        val lat = parseVersionParts(latestTag)
        if (cur.isEmpty() || lat.isEmpty()) return false
        val len = maxOf(cur.size, lat.size)
        for (i in 0 until len) {
            val c = cur.getOrElse(i) { 0 }
            val l = lat.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V").substringBefore('-')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').mapNotNull { it.toIntOrNull() }
    }
}
