package com.bennybar.luli_for_reddit.feature.about

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
import com.bennybar.luli_for_reddit.core.net.Http
import com.bennybar.luli_for_reddit.core.net.ReleaseInfo
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.storage.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

sealed interface UpdateUiState {
    data object Idle : UpdateUiState
    data object Checking : UpdateUiState
    data class UpToDate(val currentVersion: String) : UpdateUiState
    data class Available(val release: ReleaseInfo, val bannerDismissed: Boolean = false) : UpdateUiState
    data class Downloading(val release: ReleaseInfo, val downloadedBytes: Long, val totalBytes: Long) : UpdateUiState
    data class Verifying(val release: ReleaseInfo) : UpdateUiState
    data class NeedsInstallPermission(val release: ReleaseInfo, val apkFile: File) : UpdateUiState
    data class ReadyToInstall(val release: ReleaseInfo, val apkFile: File) : UpdateUiState
    data class Error(val message: String, val release: ReleaseInfo? = null) : UpdateUiState
}

internal data class ReleaseNoteSection(
    val heading: String?,
    val items: List<String>,
)

/**
 * Ilay-grade stateful in-app updater:
 * - Silent 12h-throttled startup check respecting "Skip this version" (throttled only after a successful check)
 * - Generation-guarded manual check and download jobs so superseded/cancelled work never clobbers live state
 * - Cancellable streaming download with atomic `.part` staging and live MB/percent progress
 * - ZIP header + PackageManager archive package + signing cert + SHA-256 verification
 * - Android 8+ `canRequestPackageInstalls()` permission guidance with automatic resume
 */
class InAppUpdateManager(
    private val context: Context,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<UpdateUiState>(UpdateUiState.Idle)
    val state: StateFlow<UpdateUiState> = _state

    private val _sheetVisible = MutableStateFlow(false)
    val sheetVisible: StateFlow<Boolean> = _sheetVisible

    private val checkGeneration = AtomicInteger(0)
    private val downloadGeneration = AtomicInteger(0)

    @Volatile private var checkJob: Job? = null
    @Volatile private var downloadJob: Job? = null
    @Volatile private var activeCall: Call? = null
    @Volatile private var startupChecked = false

    private val updateHttpClient by lazy {
        Http.client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun checkOnStartup() {
        if (startupChecked) return
        startupChecked = true
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(PREF_LAST_UPDATE_CHECK_MS) ?: 0L
        if (!shouldRunAutoCheck(lastCheck, now, AUTO_CHECK_THROTTLE_MS)) return

        scope.launch(Dispatchers.IO) {
            val result = runCatchingCancellable { GitHubReleaseChecker.fetchLatestRelease() }
            if (shouldRecordAutoCheckTimestamp(result.isSuccess)) {
                prefs.setLong(PREF_LAST_UPDATE_CHECK_MS, System.currentTimeMillis())
            }
            val release = result.getOrNull() ?: return@launch
            val skipped = prefs.getString(PREF_SKIPPED_UPDATE_TAG)
            if (GitHubReleaseChecker.isNewerVersion(XConstants.APP_VERSION, release.tagName) &&
                !isVersionSkipped(release.tagName, skipped)
            ) {
                if (_state.value is UpdateUiState.Idle || _state.value is UpdateUiState.UpToDate) {
                    _state.value = UpdateUiState.Available(release = release, bannerDismissed = false)
                }
            }
        }
    }

    fun checkManually() {
        _sheetVisible.value = true
        if (_state.value is UpdateUiState.Downloading || _state.value is UpdateUiState.Verifying) return
        val gen = checkGeneration.incrementAndGet()
        checkJob?.cancel()
        _state.value = UpdateUiState.Checking
        checkJob = scope.launch {
            val result = runCatchingCancellable { GitHubReleaseChecker.fetchLatestRelease() }
            if (!shouldApplyGeneration(checkGeneration.get(), gen)) return@launch
            if (_state.value is UpdateUiState.Downloading || _state.value is UpdateUiState.Verifying) return@launch
            result
                .onSuccess { release ->
                    prefs.setLong(PREF_LAST_UPDATE_CHECK_MS, System.currentTimeMillis())
                    when {
                        release == null -> _state.value = UpdateUiState.Error(
                            message = "No GitHub release published yet.",
                            release = null,
                        )
                        GitHubReleaseChecker.isNewerVersion(XConstants.APP_VERSION, release.tagName) -> {
                            _state.value = UpdateUiState.Available(release = release, bannerDismissed = false)
                        }
                        else -> _state.value = UpdateUiState.UpToDate(XConstants.APP_VERSION)
                    }
                }
                .onFailure { err ->
                    _state.value = UpdateUiState.Error(
                        message = err.message ?: "Could not reach GitHub Releases.",
                        release = null,
                    )
                }
        }
    }

    fun openSheet() {
        _sheetVisible.value = true
    }

    fun closeSheet() {
        _sheetVisible.value = false
    }

    fun dismissBanner() {
        val current = _state.value
        if (current is UpdateUiState.Available) {
            _state.value = current.copy(bannerDismissed = true)
        }
    }

    fun skipVersion(tagName: String) {
        prefs.setString(PREF_SKIPPED_UPDATE_TAG, tagName.trim())
        _sheetVisible.value = false
        _state.value = UpdateUiState.Idle
    }

    fun startDownload(release: ReleaseInfo) {
        val apkUrl = release.apkDownloadUrl
        if (apkUrl.isNullOrBlank()) {
            _state.value = UpdateUiState.Error("No release APK asset attached to ${release.tagName}.", release)
            return
        }
        if (!isTrustedUpdateDownloadUrl(apkUrl)) {
            _state.value = UpdateUiState.Error("Blocked untrusted update download host.", release)
            return
        }
        val gen = downloadGeneration.incrementAndGet()
        checkGeneration.incrementAndGet()
        checkJob?.cancel()
        cancelDownloadInternal()
        _sheetVisible.value = true
        val initialTotal = release.apkSizeBytes ?: -1L
        _state.value = UpdateUiState.Downloading(release, 0L, initialTotal)

        downloadJob = scope.launch {
            val outDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeTag = SAFE_TAG_REGEX.replace(release.tagName, "_")
            val finalFile = File(outDir, "ilay-for-x-$safeTag.apk")
            val partFile = File(outDir, "ilay-for-x-$safeTag.$gen.apk.part")

            try {
                withContext(Dispatchers.IO) {
                    cleanupOldApks(outDir, keepNames = setOf(finalFile.name, partFile.name))
                    if (partFile.exists()) partFile.delete()
                    executeTrustedUpdateRequest(apkUrl, trackActiveCall = true).use { resp ->
                        if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                        val body = resp.body
                        val contentLen = body.contentLength().takeIf { it > 0L } ?: (release.apkSizeBytes ?: -1L)
                        if (contentLen > MAX_APK_DOWNLOAD_BYTES) {
                            error("Update package exceeds the maximum allowed size.")
                        }
                        var downloaded = 0L
                        var lastEmitMs = 0L
                        val buffer = ByteArray(16 * 1024)
                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { output ->
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    downloaded += read
                                    if (downloaded > MAX_APK_DOWNLOAD_BYTES) {
                                        error("Update package exceeds the maximum allowed size.")
                                    }
                                    output.write(buffer, 0, read)
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS &&
                                        shouldApplyGeneration(downloadGeneration.get(), gen)
                                    ) {
                                        lastEmitMs = now
                                        _state.value = UpdateUiState.Downloading(release, downloaded, contentLen)
                                    }
                                }
                                output.flush()
                            }
                        }
                        if (shouldApplyGeneration(downloadGeneration.get(), gen)) {
                            _state.value = UpdateUiState.Downloading(release, downloaded, contentLen.coerceAtLeast(downloaded))
                        }
                    }
                    if (shouldApplyGeneration(downloadGeneration.get(), gen)) {
                        activeCall = null
                    }

                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }
                }

                if (!shouldApplyGeneration(downloadGeneration.get(), gen)) return@launch
                _state.value = UpdateUiState.Verifying(release)
                val verificationError = withContext(Dispatchers.IO) { verifyDownloadedApk(finalFile, release) }
                if (!shouldApplyGeneration(downloadGeneration.get(), gen)) return@launch
                if (verificationError != null) {
                    runCatching { finalFile.delete() }
                    _state.value = UpdateUiState.Error(verificationError, release)
                    return@launch
                }

                if (canInstallPackages()) {
                    installVerifiedApk(release, finalFile)
                } else {
                    _state.value = UpdateUiState.NeedsInstallPermission(release, finalFile)
                }
            } catch (ce: CancellationException) {
                runCatching { partFile.delete() }
                if (shouldApplyGeneration(downloadGeneration.get(), gen)) {
                    _state.value = UpdateUiState.Available(release = release, bannerDismissed = false)
                }
                throw ce
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                if (shouldApplyGeneration(downloadGeneration.get(), gen)) {
                    _state.value = UpdateUiState.Error(
                        message = t.message ?: "Download failed.",
                        release = release,
                    )
                }
            } finally {
                if (shouldApplyGeneration(downloadGeneration.get(), gen)) {
                    activeCall = null
                }
            }
        }
    }

    fun cancelDownload() {
        val current = _state.value
        downloadGeneration.incrementAndGet()
        cancelDownloadInternal()
        if (current is UpdateUiState.Downloading) {
            _state.value = UpdateUiState.Available(current.release, bannerDismissed = false)
        }
    }

    private fun cancelDownloadInternal() {
        runCatching { activeCall?.cancel() }
        activeCall = null
        downloadJob?.cancel()
        downloadJob = null
    }

    fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(intent) }
        }
    }

    /** Called from Activity.onResume() to continue install right after the user grants unknown-sources permission. */
    fun onResumeRecheckPermission() {
        val current = _state.value
        if (current is UpdateUiState.NeedsInstallPermission && canInstallPackages()) {
            if (current.apkFile.exists()) {
                installVerifiedApk(current.release, current.apkFile)
            } else {
                _state.value = UpdateUiState.Available(release = current.release, bannerDismissed = false)
            }
        }
    }

    fun installVerifiedApk(release: ReleaseInfo, apkFile: File): Boolean {
        _state.value = UpdateUiState.ReadyToInstall(release, apkFile)
        val launched = launchInstaller(apkFile)
        if (!launched) {
            _state.value = UpdateUiState.Error(
                message = "Could not open Android's package installer for ${release.tagName}.",
                release = release,
            )
        }
        return launched
    }

    fun launchInstaller(apkFile: File): Boolean {
        if (!apkFile.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun executeTrustedUpdateRequest(initialUrl: String, trackActiveCall: Boolean = false): Response {
        var currentUrl = initialUrl
        repeat(MAX_UPDATE_REDIRECTS + 1) {
            if (!isTrustedUpdateDownloadUrl(currentUrl)) {
                error("Blocked untrusted update host.")
            }
            val call = updateHttpClient.newCall(
                Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "Ilay-for-X/${XConstants.APP_VERSION}")
                    .build(),
            )
            if (trackActiveCall) activeCall = call
            val resp = call.execute()
            if (resp.isRedirect) {
                val location = resp.header("Location")
                resp.close()
                val next = resolveTrustedRedirect(currentUrl, location)
                    ?: error("Blocked untrusted update redirect.")
                currentUrl = next
            } else {
                return resp
            }
        }
        error("Too many update redirects.")
    }

    private fun verifyDownloadedApk(apkFile: File, release: ReleaseInfo): String? {
        if (!apkFile.exists() || !isAllowedApkSize(apkFile.length())) {
            return "Downloaded APK file size is invalid."
        }
        val header = ByteArray(4)
        val read = runCatching { FileInputStream(apkFile).use { it.read(header) } }.getOrDefault(0)
        if (read < 4 || !hasValidApkZipHeader(header)) {
            return "Downloaded file is not a valid APK package."
        }
        val archiveInfo = getArchiveInfoWithSignatures(apkFile)
            ?: return "Android could not verify the downloaded APK."
        if (!archiveInfo.packageName.isNullOrBlank() && archiveInfo.packageName != context.packageName) {
            return "APK package ID mismatch (${archiveInfo.packageName})."
        }
        val installedInfo = getInstalledInfoWithSignatures()
        val installedCode = installedInfo?.longVersionCode
        if (installedCode != null && !isAllowedUpdateVersionCode(installedCode, archiveInfo.longVersionCode)) {
            return "Downloaded APK version (${archiveInfo.longVersionCode}) is older than the installed build."
        }
        val installedSigners = extractSigningCertDigests(installedInfo)
        val candidateSigners = extractSigningCertDigests(archiveInfo)
        if (installedSigners.isNotEmpty() && !signingDigestsMatch(installedSigners, candidateSigners)) {
            return "Downloaded APK signing certificate does not match this app."
        }
        // Fail-closed SHA-256 verification whenever the release publishes SHA256SUMS.txt
        val rawSumsUrl = release.sha256SumsUrl?.trim()?.takeIf { it.isNotBlank() }
        val assetName = release.apkFileName?.takeIf { it.isNotBlank() }
        if (rawSumsUrl != null && assetName != null) {
            if (!isTrustedUpdateDownloadUrl(rawSumsUrl)) {
                return "Blocked untrusted checksum file host."
            }
            val sumsText = runCatching {
                executeTrustedUpdateRequest(rawSumsUrl).use { r ->
                    if (!r.isSuccessful) return@use null
                    val bodyLen = r.body.contentLength()
                    if (bodyLen > MAX_SHA256SUMS_BYTES) return@use null
                    r.body.source().let { src ->
                        src.request(MAX_SHA256SUMS_BYTES.toLong() + 1L)
                        if (src.buffer.size > MAX_SHA256SUMS_BYTES) null
                        else src.buffer.clone().readUtf8()
                    }
                }
            }.getOrNull() ?: return "Could not download release checksum file to verify integrity."
            val expectedHash = parseExpectedSha256(sumsText, assetName)
                ?: return "Release checksum file did not contain an entry for $assetName."
            val actualHash = runCatching { computeFileSha256Hex(apkFile) }.getOrNull()
            if (actualHash == null || !actualHash.equals(expectedHash, ignoreCase = true)) {
                return "Downloaded APK failed SHA-256 integrity verification."
            }
        }
        return null
    }

    private fun getArchiveInfoWithSignatures(apkFile: File): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(
                apkFile.absolutePath,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        }
    }.getOrNull()

    private fun getInstalledInfoWithSignatures(): PackageInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.GET_SIGNING_CERTIFICATES,
            )
        }
    }.getOrNull()

    private fun extractSigningCertDigests(info: PackageInfo?): Set<String> {
        val signingInfo = info?.signingInfo ?: return emptySet()
        val signatures = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory ?: signingInfo.apkContentsSigners
        } ?: return emptySet()
        val md = MessageDigest.getInstance("SHA-256")
        return signatures.mapNotNull { sig ->
            runCatching {
                md.reset()
                md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }.getOrNull()
        }.toSet()
    }

    private fun cleanupOldApks(dir: File, keepNames: Set<String>) {
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name !in keepNames) {
                runCatching { f.delete() }
            }
        }
    }

    companion object {
        internal const val AUTO_CHECK_THROTTLE_MS = 12L * 60 * 60 * 1000L
        private const val PROGRESS_EMIT_INTERVAL_MS = 60L
        private const val PREF_LAST_UPDATE_CHECK_MS = "in_app_update_last_check_ms"
        private const val PREF_SKIPPED_UPDATE_TAG = "in_app_update_skipped_tag"

        internal fun shouldRunAutoCheck(
            lastCheckMs: Long,
            nowMs: Long,
            throttleMs: Long = AUTO_CHECK_THROTTLE_MS,
        ): Boolean = lastCheckMs <= 0L || (nowMs - lastCheckMs) >= throttleMs

        /** Only persist the startup throttle timestamp when the network check succeeded. */
        internal fun shouldRecordAutoCheckTimestamp(fetchSucceeded: Boolean): Boolean = fetchSucceeded

        /** Guards asynchronous state updates against stale/cancelled check or download generations. */
        internal fun shouldApplyGeneration(currentGeneration: Int, requestGeneration: Int): Boolean =
            currentGeneration == requestGeneration

        internal fun isVersionSkipped(tagName: String, skippedTag: String?): Boolean {
            val cleanSkipped = skippedTag?.trim().orEmpty()
            if (cleanSkipped.isBlank()) return false
            return tagName.trim().equals(cleanSkipped, ignoreCase = true)
        }

        internal fun computeDownloadFraction(downloadedBytes: Long, totalBytes: Long): Float? {
            if (totalBytes <= 0L) return null
            return (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        }

        /** Verifies standard PKZIP local file header (`PK\u0003\u0004`) required by all Android APKs. */
        internal fun hasValidApkZipHeader(headerBytes: ByteArray): Boolean =
            headerBytes.size >= 4 &&
                headerBytes[0] == 0x50.toByte() &&
                headerBytes[1] == 0x4B.toByte() &&
                headerBytes[2] == 0x03.toByte() &&
                headerBytes[3] == 0x04.toByte()

        private val SAFE_TAG_REGEX = Regex("[^a-zA-Z0-9._-]")
        private val DOWNLOADS_HEADING_REGEX = Regex("^#{1,6}\\s+downloads\\b.*", RegexOption.IGNORE_CASE)
        private val HEADING_REGEX = Regex("^#{1,6}\\s+(.+)$")
        private val COMMIT_LINK_REGEX = Regex("\\s*\\(\\[`?[0-9a-fA-F]{7,40}`?]\\([^)]+\\)\\)\\s*$")
        private val COMMIT_HASH_REGEX = Regex("\\s*\\(`?[0-9a-fA-F]{7,40}`?\\)\\s*$")
        private val MARKDOWN_LINK_REGEX = Regex("\\[([^\\]]+)]\\([^)]+\\)")
        private val SHA256_LINE_REGEX = Regex("^([0-9a-fA-F]{64})\\s+\\*?(.+)$")
        private val TRUSTED_UPDATE_HOSTS = setOf(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com",
        )

        internal const val MAX_APK_DOWNLOAD_BYTES = 250L * 1024L * 1024L
        internal const val MAX_UPDATE_REDIRECTS = 5
        private const val MAX_SHA256SUMS_BYTES = 256 * 1024

        internal fun isTrustedUpdateDownloadUrl(url: String?): Boolean {
            val raw = url?.trim().orEmpty()
            if (!raw.startsWith("https://", ignoreCase = true)) return false
            val host = runCatching { java.net.URI(raw).host?.lowercase() }.getOrNull() ?: return false
            return host in TRUSTED_UPDATE_HOSTS
        }

        internal fun resolveTrustedRedirect(currentUrl: String, locationHeader: String?): String? {
            val loc = locationHeader?.trim().orEmpty()
            if (loc.isEmpty()) return null
            val resolved = runCatching { java.net.URI(currentUrl).resolve(loc).toString() }.getOrNull() ?: return null
            return resolved.takeIf(::isTrustedUpdateDownloadUrl)
        }

        internal fun isAllowedApkSize(sizeBytes: Long): Boolean =
            sizeBytes in 1024L..MAX_APK_DOWNLOAD_BYTES

        internal fun signingDigestsMatch(installedDigests: Set<String>, candidateDigests: Set<String>): Boolean {
            if (installedDigests.isEmpty() || candidateDigests.isEmpty()) return false
            return installedDigests.any { installed ->
                candidateDigests.any { candidate -> candidate.equals(installed, ignoreCase = true) }
            }
        }

        internal fun isAllowedUpdateVersionCode(installedVersionCode: Long, candidateVersionCode: Long): Boolean =
            candidateVersionCode >= installedVersionCode

        internal fun parseExpectedSha256(sumsText: String, apkFileName: String): String? {
            val targetName = apkFileName.trim().substringAfterLast('/')
            if (targetName.isBlank()) return null
            for (rawLine in sumsText.lineSequence()) {
                val match = SHA256_LINE_REGEX.matchEntire(rawLine.trim()) ?: continue
                val hash = match.groupValues[1].lowercase()
                val file = match.groupValues[2].trim().substringAfterLast('/')
                if (file.equals(targetName, ignoreCase = true)) return hash
            }
            return null
        }

        internal fun computeFileSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun formatPublishDate(isoDate: String?): String? {
            val raw = isoDate?.trim().orEmpty()
            if (raw.length < 10) return null
            return raw.substring(0, 10)
        }

        /**
         * Parses GitHub Release Markdown into clean structured sections for the in-app updater:
         * - Trims GitHub-only footer blocks (`<!-- ilay-downloads -->`, `### Downloads`, SHA-256, Full Changelog)
         * - Groups `##` / `###` headings and cleans bullet lines, bold/code markers, and trailing commit links
         */
        internal fun parseReleaseNotes(rawMarkdown: String): List<ReleaseNoteSection> {
            val trimmed = rawMarkdown.trim()
            if (trimmed.isBlank()) return emptyList()

            val sections = mutableListOf<ReleaseNoteSection>()
            var currentHeading: String? = null
            val currentItems = mutableListOf<String>()

            fun flush() {
                if (currentItems.isNotEmpty()) {
                    sections += ReleaseNoteSection(heading = currentHeading, items = currentItems.toList())
                    currentItems.clear()
                }
            }

            for (rawLine in trimmed.lines()) {
                val line = rawLine.trim()
                if (line.equals("<!-- ilay-downloads -->", ignoreCase = true) ||
                    DOWNLOADS_HEADING_REGEX.matches(line) ||
                    line.startsWith("**Full Changelog**", ignoreCase = true) ||
                    line.startsWith("<details", ignoreCase = true)
                ) {
                    break
                }
                if (line.isBlank() || line == "---" || line == "***") continue

                val headingMatch = HEADING_REGEX.matchEntire(line)
                if (headingMatch != null) {
                    flush()
                    currentHeading = cleanInlineMarkdown(headingMatch.groupValues[1])
                    continue
                }

                val bulletText = when {
                    line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") -> line.substring(2)
                    else -> line
                }
                val cleaned = cleanInlineMarkdown(bulletText)
                if (cleaned.isNotBlank()) {
                    currentItems += cleaned
                }
            }
            flush()
            return sections
        }

        internal fun cleanInlineMarkdown(text: String): String {
            var s = text.trim()
            s = COMMIT_LINK_REGEX.replace(s, "")
            s = COMMIT_HASH_REGEX.replace(s, "")
            s = MARKDOWN_LINK_REGEX.replace(s, "$1")
            s = s.replace("**", "").replace("__", "").replace("`", "")
            return s.trim()
        }
    }
}

/** Backwards-compatible helper launching the full reactive in-app update sheet. */
fun startInAppUpdate(apkUrl: String, tagName: String) {
    app.updater.startDownload(
        ReleaseInfo(
            tagName = tagName,
            releaseName = tagName,
            htmlUrl = GitHubReleaseChecker.RELEASES_URL,
            apkDownloadUrl = apkUrl,
        ),
    )
}
