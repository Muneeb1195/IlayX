package com.bennybar.luli_for_reddit.core.net

import android.os.Build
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
            val abis = runCatching { Build.SUPPORTED_ABIS?.toList() }.getOrNull().orEmpty()
            parseLatestReleaseJson(body, abis)
        }
    }

    internal fun parseLatestReleaseJson(
        body: String,
        supportedAbis: List<String> = emptyList(),
    ): ReleaseInfo? {
        val obj = runCatching { AppJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val tag = obj["tag_name"].str()?.trim().orEmpty()
        if (tag.isBlank()) return null
        val name = obj["name"].str()?.trim().orEmpty().ifBlank { tag }
        val htmlUrl = obj["html_url"].str()?.trim().orEmpty()
            .takeIf { it.startsWith("$REPO_URL/") }
            ?: RELEASES_URL
        val apkAssets = (obj["assets"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { asset ->
                val assetName = asset["name"].str().orEmpty().lowercase()
                val downloadUrl = asset["browser_download_url"].str()
                    ?.takeIf { it.startsWith("$REPO_URL/") }
                    ?: return@mapNotNull null
                if (!assetName.endsWith(".apk") || assetName.contains("debug")) return@mapNotNull null
                assetName to downloadUrl
            }
            .orEmpty()

        val apkUrl = selectBestApkUrl(apkAssets, supportedAbis)
        return ReleaseInfo(
            tagName = tag,
            releaseName = name,
            htmlUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
        )
    }

    private fun selectBestApkUrl(
        apkAssets: List<Pair<String, String>>,
        supportedAbis: List<String>,
    ): String? {
        if (apkAssets.isEmpty()) return null
        for (abi in supportedAbis) {
            val token = abi.trim().lowercase()
            if (token.isBlank()) continue
            apkAssets.firstOrNull { (name, _) -> name.contains(token) }?.let { return it.second }
        }
        apkAssets.firstOrNull { (name, _) -> name.contains("universal") }?.let { return it.second }
        return apkAssets.firstOrNull()?.second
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
