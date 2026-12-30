package com.bennybar.luli_for_reddit.feature.about

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
import com.bennybar.luli_for_reddit.core.net.Http
import com.bennybar.luli_for_reddit.core.net.ReleaseInfo
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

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

/**
 * Ilay-grade stateful in-app updater:
 * - Silent 12h-throttled startup check respecting "Skip this version"
 * - Rich release notes, ABI & APK size preview
 * - Cancellable streaming download with atomic `.part` staging and live MB/percent progress
 * - ZIP header + PackageManager archive package verification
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

    @Volatile private var downloadJob: Job? = null
    @Volatile private var activeCall: Call? = null
    @Volatile private var startupChecked = false

    fun checkOnStartup() {
        if (startupChecked) return
        startupChecked = true
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(PREF_LAST_UPDATE_CHECK_MS) ?: 0L
        if (!shouldRunAutoCheck(lastCheck, now, AUTO_CHECK_THROTTLE_MS)) return

        scope.launch(Dispatchers.IO) {
            runCatching {
                prefs.setLong(PREF_LAST_UPDATE_CHECK_MS, now)
                val release = GitHubReleaseChecker.fetchLatestRelease() ?: return@launch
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
    }

    fun checkManually() {
        _sheetVisible.value = true
        if (_state.value is UpdateUiState.Downloading || _state.value is UpdateUiState.Verifying) return
        _state.value = UpdateUiState.Checking
        scope.launch {
            runCatching {
                val release = GitHubReleaseChecker.fetchLatestRelease()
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
            }.onFailure { err ->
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
        cancelDownloadInternal()
        _sheetVisible.value = true
        val initialTotal = release.apkSizeBytes ?: -1L
        _state.value = UpdateUiState.Downloading(release, 0L, initialTotal)

        downloadJob = scope.launch {
            val outDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeTag = SAFE_TAG_REGEX.replace(release.tagName, "_")
            val finalFile = File(outDir, "ilay-for-x-$safeTag.apk")
            val partFile = File(outDir, "ilay-for-x-$safeTag.apk.part")

            try {
                withContext(Dispatchers.IO) {
                    cleanupOldApks(outDir, keepNames = setOf(finalFile.name, partFile.name))
                    if (partFile.exists()) partFile.delete()
                    val call = Http.client.newCall(
                        Request.Builder()
                            .url(apkUrl)
                            .header("User-Agent", "Ilay-for-X/${XConstants.APP_VERSION}")
                            .build(),
                    )
                    activeCall = call
                    call.execute().use { resp ->
                        if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                        val body = resp.body
                        val contentLen = body.contentLength().takeIf { it > 0L } ?: (release.apkSizeBytes ?: -1L)
                        var downloaded = 0L
                        var lastEmitMs = 0L
                        val buffer = ByteArray(16 * 1024)
                        body.byteStream().use { input ->
                            FileOutputStream(partFile).use { output ->
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read <= 0) break
                                    output.write(buffer, 0, read)
                                    downloaded += read
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS) {
                                        lastEmitMs = now
                                        _state.value = UpdateUiState.Downloading(release, downloaded, contentLen)
                                    }
                                }
                                output.flush()
                            }
                        }
                        _state.value = UpdateUiState.Downloading(release, downloaded, contentLen.coerceAtLeast(downloaded))
                    }
                    activeCall = null

                    if (finalFile.exists()) finalFile.delete()
                    if (!partFile.renameTo(finalFile)) {
                        partFile.copyTo(finalFile, overwrite = true)
                        partFile.delete()
                    }
                }

                _state.value = UpdateUiState.Verifying(release)
                val verificationError = withContext(Dispatchers.IO) { verifyDownloadedApk(finalFile, release) }
                if (verificationError != null) {
                    runCatching { finalFile.delete() }
                    _state.value = UpdateUiState.Error(verificationError, release)
                    return@launch
                }

                if (canInstallPackages()) {
                    _state.value = UpdateUiState.ReadyToInstall(release, finalFile)
                    launchInstaller(finalFile)
                } else {
                    _state.value = UpdateUiState.NeedsInstallPermission(release, finalFile)
                }
            } catch (_: CancellationException) {
                runCatching { partFile.delete() }
                _state.value = UpdateUiState.Available(release = release, bannerDismissed = false)
            } catch (t: Throwable) {
                runCatching { partFile.delete() }
                _state.value = UpdateUiState.Error(
                    message = t.message ?: "Download failed.",
                    release = release,
                )
            } finally {
                activeCall = null
            }
        }
    }

    fun cancelDownload() {
        val current = _state.value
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
        if (current is UpdateUiState.NeedsInstallPermission && current.apkFile.exists() && canInstallPackages()) {
            _state.value = UpdateUiState.ReadyToInstall(current.release, current.apkFile)
            launchInstaller(current.apkFile)
        }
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

    private fun verifyDownloadedApk(apkFile: File, release: ReleaseInfo): String? {
        if (!apkFile.exists() || apkFile.length() < 1024L) {
            return "Downloaded APK file is incomplete."
        }
        val header = ByteArray(4)
        val read = runCatching { FileInputStream(apkFile).use { it.read(header) } }.getOrDefault(0)
        if (read < 4 || !hasValidApkZipHeader(header)) {
            return "Downloaded file is not a valid APK package."
        }
        val archiveInfo = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(apkFile.absolutePath, 0)
        }.getOrNull() ?: return "Android could not verify the downloaded APK."
        if (!archiveInfo.packageName.isNullOrBlank() && archiveInfo.packageName != context.packageName) {
            return "APK package ID mismatch (${archiveInfo.packageName})."
        }
        val installedCode = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
        }.getOrNull()
        if (installedCode != null && !isAllowedUpdateVersionCode(installedCode, archiveInfo.longVersionCode)) {
            return "Downloaded APK version (${archiveInfo.longVersionCode}) is older than the installed build."
        }
        // Optional SHA-256 verification when the release publishes SHA256SUMS.txt
        val sumsUrl = release.sha256SumsUrl?.takeIf(::isTrustedUpdateDownloadUrl)
        val assetName = release.apkFileName?.takeIf { it.isNotBlank() }
        if (sumsUrl != null && assetName != null) {
            val sumsText = runCatching {
                val req = Request.Builder()
                    .url(sumsUrl)
                    .header("User-Agent", "Ilay-for-X/${XConstants.APP_VERSION}")
                    .build()
                Http.client.newCall(req).execute().use { r ->
                    if (r.isSuccessful) r.body.string() else null
                }
            }.getOrNull()
            val expectedHash = sumsText?.let { parseExpectedSha256(it, assetName) }
            if (expectedHash != null) {
                val actualHash = runCatching { computeFileSha256Hex(apkFile) }.getOrNull()
                if (actualHash == null || !actualHash.equals(expectedHash, ignoreCase = true)) {
                    return "Downloaded APK failed SHA-256 integrity verification."
                }
            }
        }
        return null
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

        internal fun isTrustedUpdateDownloadUrl(url: String?): Boolean {
            val raw = url?.trim().orEmpty()
            if (!raw.startsWith("https://", ignoreCase = true)) return false
            val host = runCatching { java.net.URI(raw).host?.lowercase() }.getOrNull() ?: return false
            return host in TRUSTED_UPDATE_HOSTS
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
            val digest = java.security.MessageDigest.getInstance("SHA-256")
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
            // Remove trailing commit links like "([`abc1234`](https://github.com/.../commit/abc1234))" or "(`abc1234`)"
            s = COMMIT_LINK_REGEX.replace(s, "")
            s = COMMIT_HASH_REGEX.replace(s, "")
            // Convert remaining Markdown links [label](url) -> label
            s = MARKDOWN_LINK_REGEX.replace(s, "$1")
            // Strip emphasis and inline code delimiters
            s = s.replace("**", "").replace("__", "").replace("`", "")
            return s.trim()
        }
    }
}

internal data class ReleaseNoteSection(
    val heading: String?,
    val items: List<String>,
)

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

/**
 * Dismissible floating M3 Expressive update banner shown quietly on Home when a newer release
 * is discovered during startup check.
 */
@Composable
fun UpdateAvailablePill(modifier: Modifier = Modifier) {
    val state by app.updater.state.collectAsStateWithLifecycle()
    val view = rememberView()
    val available = state as? UpdateUiState.Available
    val visible = available != null && !available.bannerDismissed

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(spring(dampingRatio = 0.78f, stiffness = 420f)) { -it } + fadeIn(),
        exit = slideOutVertically { -it } + fadeOut(),
        modifier = modifier,
    ) {
        val release = available?.release ?: return@AnimatedVisibility
        val cs = MaterialTheme.colorScheme
        Surface(
            onClick = {
                Haptics.selection(view)
                app.updater.openSheet()
            },
            shape = CircleShape,
            color = cs.primaryContainer,
            contentColor = cs.onPrimaryContainer,
            border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.22f)),
            shadowElevation = 6.dp,
            modifier = Modifier.testTag("home_update_banner"),
        ) {
            Row(
                Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.NewReleases, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Update ${release.tagName} available",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(
                    onClick = {
                        Haptics.selection(view)
                        app.updater.dismissBanner()
                    },
                    modifier = Modifier.testTag("home_update_banner_dismiss"),
                ) {
                    Icon(Icons.Rounded.Close, "Dismiss update notice", Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Global M3 Expressive bottom sheet hosting changelog preview, download progress, and safe install. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InAppUpdateSheetHost() {
    val visible by app.updater.sheetVisible.collectAsStateWithLifecycle()
    if (!visible) return

    val state by app.updater.state.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val view = rememberView()
    val cs = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = { app.updater.closeSheet() },
        sheetState = sheetState,
        containerColor = cs.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when (val s = state) {
                is UpdateUiState.Idle, is UpdateUiState.Checking -> {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
                        Column {
                            Text(
                                "Checking GitHub Releases…",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                "Comparing v${XConstants.APP_VERSION} with ${GitHubReleaseChecker.REPO_OWNER}/${GitHubReleaseChecker.REPO_NAME}",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }

                is UpdateUiState.UpToDate -> {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).background(cs.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.CheckCircle, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(26.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text("You're up to date", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                "Ilay for X v${s.currentVersion} is the latest published release.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { nav.openInBrowser(Uri.parse(GitHubReleaseChecker.RELEASES_URL)) }) {
                            Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Releases")
                        }
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(onClick = { app.updater.closeSheet() }) {
                            Text("Done")
                        }
                    }
                }

                is UpdateUiState.Available -> {
                    val rel = s.release
                    UpdateHeader(rel)
                    ReleaseNotesCard(rel.releaseNotes)
                    val canDownloadInApp = settings.installUpdatesInApp && !rel.apkDownloadUrl.isNullOrBlank()
                    Button(
                        onClick = {
                            Haptics.medium(view)
                            if (canDownloadInApp) {
                                app.updater.startDownload(rel)
                            } else {
                                app.updater.closeSheet()
                                nav.openInBrowser(Uri.parse(rel.htmlUrl))
                            }
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("update_download_button"),
                    ) {
                        Icon(if (canDownloadInApp) Icons.Rounded.Download else Icons.Rounded.OpenInBrowser, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (canDownloadInApp) "Download & Install" else "Open Release in Browser",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = {
                                Haptics.selection(view)
                                app.updater.skipVersion(rel.tagName)
                            },
                            modifier = Modifier.testTag("update_skip_button"),
                        ) {
                            Text("Skip ${rel.tagName}")
                        }
                        TextButton(
                            onClick = {
                                app.updater.closeSheet()
                                nav.openInBrowser(Uri.parse(rel.htmlUrl))
                            },
                        ) {
                            Text("View on GitHub")
                        }
                    }
                }

                is UpdateUiState.Downloading -> {
                    val rel = s.release
                    val fraction = InAppUpdateManager.computeDownloadFraction(s.downloadedBytes, s.totalBytes)
                    UpdateHeader(rel)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = cs.surfaceContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(
                                    "Downloading APK…",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (fraction != null) "${(fraction * 100).toInt()}%" else GitHubReleaseChecker.formatBytes(s.downloadedBytes),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = cs.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            if (fraction != null) {
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                                )
                            }
                            Text(
                                text = if (s.totalBytes > 0L) {
                                    "${GitHubReleaseChecker.formatBytes(s.downloadedBytes)} / ${GitHubReleaseChecker.formatBytes(s.totalBytes)}"
                                } else {
                                    "${GitHubReleaseChecker.formatBytes(s.downloadedBytes)} downloaded"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            Haptics.selection(view)
                            app.updater.cancelDownload()
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("update_cancel_button"),
                    ) {
                        Text("Cancel download")
                    }
                }

                is UpdateUiState.Verifying -> {
                    UpdateHeader(s.release)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Text(
                            "Verifying APK package integrity…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                is UpdateUiState.NeedsInstallPermission -> {
                    UpdateHeader(s.release)
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = cs.secondaryContainer.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(16.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(Icons.Rounded.Security, null, tint = cs.onSecondaryContainer, modifier = Modifier.size(22.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "Allow app installs",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSecondaryContainer,
                                )
                                Text(
                                    "Android needs permission for Ilay for X to launch the verified APK installer. Return here after enabling to install automatically.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSecondaryContainer,
                                )
                            }
                        }
                    }
                    Button(
                        onClick = {
                            Haptics.medium(view)
                            app.updater.openInstallPermissionSettings()
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("update_grant_permission_button"),
                    ) {
                        Icon(Icons.Rounded.Security, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open Install Permission Settings", fontWeight = FontWeight.SemiBold)
                    }
                }

                is UpdateUiState.ReadyToInstall -> {
                    UpdateHeader(s.release)
                    Button(
                        onClick = {
                            Haptics.medium(view)
                            app.updater.launchInstaller(s.apkFile)
                        },
                        shape = RoundedCornerShape(18.dp),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("update_install_now_button"),
                    ) {
                        Icon(Icons.Rounded.InstallMobile, null, Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Install ${s.release.tagName}", fontWeight = FontWeight.SemiBold)
                    }
                }

                is UpdateUiState.Error -> {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(44.dp).clip(CircleShape).background(cs.errorContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.ErrorOutline, null, tint = cs.onErrorContainer, modifier = Modifier.size(24.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Update check failed", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(s.message, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = {
                                app.updater.closeSheet()
                                nav.openInBrowser(Uri.parse(s.release?.htmlUrl ?: GitHubReleaseChecker.RELEASES_URL))
                            },
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text("Open GitHub")
                        }
                        Button(
                            onClick = {
                                Haptics.selection(view)
                                if (s.release != null) app.updater.startDownload(s.release) else app.updater.checkManually()
                            },
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateHeader(release: ReleaseInfo) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(cs.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.SystemUpdate, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                release.releaseName.ifBlank { "Ilay for X ${release.tagName}" },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Surface(shape = CircleShape, color = cs.surfaceContainerHigh) {
                    Text(
                        "v${XConstants.APP_VERSION}",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(14.dp), tint = cs.primary)
                Surface(shape = CircleShape, color = cs.primaryContainer) {
                    Text(
                        release.tagName,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                val metaParts = buildList {
                    release.matchedAbi?.let { add(it) }
                    release.apkSizeBytes?.let { add(GitHubReleaseChecker.formatBytes(it)) }
                    InAppUpdateManager.formatPublishDate(release.publishedAt)?.let { add(it) }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        metaParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ReleaseNotesCard(notes: String) {
    val cs = MaterialTheme.colorScheme
    val sections = InAppUpdateManager.parseReleaseNotes(notes)
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainer,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "What's new",
                style = MaterialTheme.typography.labelLarge,
                color = cs.primary,
                fontWeight = FontWeight.SemiBold,
            )
            if (sections.isEmpty()) {
                Text(
                    "Bug fixes, stability improvements, and performance optimizations.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
            } else {
                sections.forEach { section ->
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (!section.heading.isNullOrBlank()) {
                            Text(
                                text = section.heading,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        section.items.forEach { item ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    Modifier
                                        .padding(top = 8.dp)
                                        .size(5.dp)
                                        .clip(CircleShape)
                                        .background(cs.primary.copy(alpha = 0.72f)),
                                )
                                Text(
                                    text = item,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
