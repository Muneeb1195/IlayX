package com.bennybar.luli_for_reddit.core.net

import android.os.Build
import com.bennybar.luli_for_reddit.core.AppJson
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.long
import com.bennybar.luli_for_reddit.core.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import java.util.Locale

data class ReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val htmlUrl: String,
    val apkDownloadUrl: String?,
    val releaseNotes: String = "",
    val publishedAt: String? = null,
    val apkSizeBytes: Long? = null,
    val apkFileName: String? = null,
    val matchedAbi: String? = null,
    val sha256SumsUrl: String? = null,
)

/**
 * Checks GitHub Releases for `Muneeb1195/IlayX` (read-only HTTPS API call) so users can preview
 * release notes, matched ABI APK size, and install newer signed APKs seamlessly in-app.
 */
object GitHubReleaseChecker {
    const val REPO_OWNER = "Muneeb1195"
    const val REPO_NAME = "IlayX"
    const val REPO_URL = "https://github.com/$REPO_OWNER/$REPO_NAME"
    const val RELEASES_URL = "$REPO_URL/releases"
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/releases/latest"

    private data class ApkAssetInfo(
        val name: String,
        val downloadUrl: String,
        val sizeBytes: Long?,
    )

    suspend fun fetchLatestRelease(): ReleaseInfo? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(LATEST_RELEASE_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "Ilay-for-X/${XConstants.APP_VERSION}")
            .build()
        Http.client.await(req).use { resp ->
            if (resp.code == 404) return@withContext null
            if (!resp.isSuccessful) error("GitHub Releases returned HTTP ${resp.code}")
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
        val notes = obj["body"].str()?.trim().orEmpty()
        val publishedAt = obj["published_at"].str()?.trim()?.takeIf { it.isNotBlank() }
        val htmlUrl = obj["html_url"].str()?.trim().orEmpty()
            .takeIf { it.startsWith("$REPO_URL/") }
            ?: RELEASES_URL
        val allAssets = (obj["assets"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        val sha256SumsUrl = allAssets.firstOrNull { asset ->
            asset["name"].str()?.trim().equals("SHA256SUMS.txt", ignoreCase = true)
        }?.get("browser_download_url")?.str()?.takeIf { it.startsWith("$REPO_URL/") }
        val apkAssets = allAssets
            .mapNotNull { asset ->
                val rawName = asset["name"].str()?.trim().orEmpty()
                val lowerName = rawName.lowercase()
                val downloadUrl = asset["browser_download_url"].str()
                    ?.takeIf { it.startsWith("$REPO_URL/") }
                    ?: return@mapNotNull null
                if (!lowerName.endsWith(".apk") || lowerName.contains("debug")) return@mapNotNull null
                val sizeBytes = asset["size"].long()?.takeIf { it > 0L }
                ApkAssetInfo(name = rawName, downloadUrl = downloadUrl, sizeBytes = sizeBytes)
            }

        val (bestAsset, abiLabel) = selectBestApkAsset(apkAssets, supportedAbis)
        return ReleaseInfo(
            tagName = tag,
            releaseName = name,
            htmlUrl = htmlUrl,
            apkDownloadUrl = bestAsset?.downloadUrl,
            releaseNotes = notes,
            publishedAt = publishedAt,
            apkSizeBytes = bestAsset?.sizeBytes,
            apkFileName = bestAsset?.name,
            matchedAbi = abiLabel,
            sha256SumsUrl = sha256SumsUrl,
        )
    }

    private fun selectBestApkAsset(
        apkAssets: List<ApkAssetInfo>,
        supportedAbis: List<String>,
    ): Pair<ApkAssetInfo?, String?> {
        if (apkAssets.isEmpty()) return null to null
        for (abi in supportedAbis) {
            val token = abi.trim().lowercase()
            if (token.isBlank()) continue
            apkAssets.firstOrNull { it.name.lowercase().contains(token) }?.let { return it to abi.trim() }
        }
        apkAssets.firstOrNull { it.name.lowercase().contains("universal") }?.let { return it to "universal" }
        return apkAssets.first() to "APK"
    }

    /** Formats a byte count cleanly for update UI (e.g., `18.4 MB`). */
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1.0) return String.format(Locale.US, "%.1f MB", mb)
        val kb = bytes / 1024.0
        if (kb >= 1.0) return String.format(Locale.US, "%.0f KB", kb)
        return "$bytes B"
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
