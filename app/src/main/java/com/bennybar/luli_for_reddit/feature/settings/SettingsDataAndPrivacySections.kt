package com.bennybar.luli_for_reddit.feature.settings

import android.app.Activity
import android.net.Uri
import android.os.CancellationSignal
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.askToUnlock
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
import com.bennybar.luli_for_reddit.core.net.RateLimit
import com.bennybar.luli_for_reddit.core.net.XEndpointDiagnostics
import com.bennybar.luli_for_reddit.core.net.XPacerDiagnostics
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.about.UpdateUiState
import com.bennybar.luli_for_reddit.feature.about.showWhatsNewSheet
import com.bennybar.luli_for_reddit.feature.media.clearVideoCache
import com.bennybar.luli_for_reddit.nav.AppNavigator
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** Fail-closed decision policy when toggling App Lock in Settings. */
internal enum class AppLockToggleAction {
    REQUIRE_DEVICE_LOCK,
    UNAVAILABLE_ACTIVITY,
    PROMPT_ENABLE,
    PROMPT_DISABLE,
    DISABLE_WITHOUT_DEVICE_LOCK,
}

/** Pure fail-closed resolver for App Lock toggles: never enables or disables silently without verification when a device lock is set. */
internal fun resolveAppLockToggleAction(
    desiredEnabled: Boolean,
    deviceSecure: Boolean,
    hasActivity: Boolean,
): AppLockToggleAction = when {
    desiredEnabled && !deviceSecure -> AppLockToggleAction.REQUIRE_DEVICE_LOCK
    desiredEnabled && !hasActivity -> AppLockToggleAction.UNAVAILABLE_ACTIVITY
    desiredEnabled -> AppLockToggleAction.PROMPT_ENABLE
    !deviceSecure -> AppLockToggleAction.DISABLE_WITHOUT_DEVICE_LOCK
    !hasActivity -> AppLockToggleAction.UNAVAILABLE_ACTIVITY
    else -> AppLockToggleAction.PROMPT_DISABLE
}

/** Settings › Data, Storage & Health subpage sections. */
internal fun LazyListScope.dataAndHealthSettingsSection(
    settings: Settings,
    diagnostics: XEndpointDiagnostics,
    rateLimit: RateLimit?,
    pacerDiag: XPacerDiagnostics,
    refreshingEndpoints: Boolean,
    onSetRefreshingEndpoints: (Boolean) -> Unit,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    nav: AppNavigator,
    scope: CoroutineScope,
) {
    item(key = "data_x_health") {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().testTag("settings_x_health_card"),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.HealthAndSafety, null, tint = MaterialTheme.colorScheme.primary)
                    Text("X Connection & Endpoint Health", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                Text(
                    buildString {
                        append("Direct X Protocol · ${diagnostics.syncedEndpointCount} GraphQL IDs active")
                        append("\nSource: ${diagnostics.lastSyncSource}")
                        if (diagnostics.lastSyncTimestampMs > 0L) {
                            append(" (${relativeTime(diagnostics.lastSyncTimestampMs / 1000.0)})")
                        }
                        append("\nTransaction ID: ${app.txIdProvider.statusLabel()}")
                        append("\nDirect GraphQL: ${diagnostics.directSuccessCount} · Fallbacks: ${diagnostics.fallbackCount}")
                        if (diagnostics.degradedOperations.isNotEmpty()) {
                            append("\nDegraded ops: ${diagnostics.degradedOperations.joinToString()}")
                        }
                        append("\nBrowser identity: Chrome ${app.browserIdentity.chromiumVersion} (matched)")
                        append("\nRequest pacer: ${pacerDiag.statusLabel}")
                        rateLimit?.let { rl ->
                            append("\nRate limit: ${rl.remaining} remaining (resets in ${rl.secondsLeft()}s)")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        enabled = !refreshingEndpoints,
                        onClick = {
                            scope.launch {
                                onSetRefreshingEndpoints(true)
                                val cookie = app.session.account?.cookieHeader
                                val txOk = runCatchingCancellable {
                                    app.txIdProvider.forceRefresh(cookieHeader = cookie, allowBrowserFallback = true)
                                }.getOrDefault(false)
                                val synced = runCatchingCancellable {
                                    app.endpointRegistry.refreshFromWebBundles(cookieHeader = cookie, force = true)
                                }.getOrDefault(0)
                                onSetRefreshingEndpoints(false)
                                nav.showSnackbar(
                                    when {
                                        synced > 0 && txOk -> "Synced $synced X GraphQL endpoints & txId"
                                        synced > 0 -> "Synced $synced latest X GraphQL endpoints"
                                        txOk -> "Refreshed transaction ID; using cached endpoints"
                                        else -> "Using cached/built-in X endpoints"
                                    },
                                )
                            }
                        },
                        modifier = Modifier.weight(1f).testTag("refresh_x_endpoints_button"),
                    ) {
                        if (refreshingEndpoints) {
                            Loading(Modifier.size(18.dp), color = LocalContentColor.current)
                        } else {
                            Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh")
                        }
                    }
                    OutlinedButton(
                        onClick = { nav.openXWeb(XConstants.ACCOUNT_SETTINGS_URL, "X Web") },
                        modifier = Modifier.testTag("open_x_web_button"),
                    ) {
                        Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("X Web")
                    }
                }
            }
        }
    }
    item(key = "data_storage") {
        val ctx = LocalContext.current
        var photoUsedMb by remember { mutableStateOf<Double?>(null) }
        var videoUsedMb by remember { mutableStateOf<Double?>(null) }
        var cacheTick by remember { mutableIntStateOf(0) }
        LaunchedEffect(cacheTick) {
            val (imgBytes, vidBytes) = withContext(Dispatchers.IO) {
                dirSizeBytes(File(ctx.cacheDir, "image_cache")) to dirSizeBytes(File(ctx.cacheDir, "video"))
            }
            photoUsedMb = imgBytes / (1024.0 * 1024.0)
            videoUsedMb = vidBytes / (1024.0 * 1024.0)
        }
        val photoOptions = listOf(128, 256, 512, 1024)
        val videoOptions = listOf(100, 200, 500, 1024)
        val photoIdx = photoOptions.indexOf(settings.imageCacheMb).let { if (it >= 0) it else 2 }
        val videoIdx = videoOptions.indexOf(settings.videoCacheMb).let { if (it >= 0) it else 1 }

        SettingsGroup("Storage & Cache") {
            PickerDialogRow(
                title = "Photo cache limit",
                valueLabel = buildString {
                    photoUsedMb?.let { append("Using %.1f MB of ".format(Locale.US, it)) }
                    append(formatCacheCapMb(settings.imageCacheMb))
                    append(" (applies on restart)")
                },
                options = photoOptions.map { mb -> formatCacheCapMb(mb) to "" },
                selectedIndex = photoIdx,
            ) { idx ->
                app.settings.setImageCacheMb(photoOptions[idx])
                nav.showSnackbar("Photo cache limit set to ${formatCacheCapMb(photoOptions[idx])} (applies on restart)")
            }
            PickerDialogRow(
                title = "Video cache limit",
                valueLabel = buildString {
                    videoUsedMb?.let { append("Using %.1f MB of ".format(Locale.US, it)) }
                    append(formatCacheCapMb(settings.videoCacheMb))
                    append(" (applies on restart)")
                },
                options = videoOptions.map { mb -> formatCacheCapMb(mb) to "" },
                selectedIndex = videoIdx,
            ) { idx ->
                app.settings.setVideoCacheMb(videoOptions[idx])
                nav.showSnackbar("Video cache limit set to ${formatCacheCapMb(videoOptions[idx])} (applies on restart)")
            }
            SettingsActionRow(
                title = "Clear photo & video cache",
                subtitle = "Free cached images, avatars, and video clips from storage",
                icon = Icons.Rounded.DeleteSweep,
                tag = "settings_clear_media_cache",
            ) {
                scope.launch {
                    withContext(Dispatchers.IO) {
                        val loader = SingletonImageLoader.get(ctx)
                        loader.memoryCache?.clear()
                        runCatchingCancellable { loader.diskCache?.clear() }
                        runCatchingCancellable { clearVideoCache(ctx) }
                    }
                    cacheTick++
                    nav.showSnackbar("Photo & video cache cleared")
                }
            }
            SettingsActionRow(
                title = "Clear feed & bookmarks cache",
                subtitle = "Clear cached timelines, bookmarks, threads, and profiles",
                icon = Icons.Rounded.DeleteSweep,
                tag = "settings_clear_cache",
            ) {
                scope.launch {
                    app.repository.clearAllDiskCaches()
                    nav.showSnackbar("Feed & bookmarks cache cleared")
                }
            }
        }
    }
    item(key = "data_backup") {
        SettingsGroup("Backup") {
            SettingsActionRow(
                title = "Export settings backup",
                subtitle = "Save preferences & filters to JSON (excludes secrets & app lock)",
                icon = Icons.Rounded.Upload,
                tag = "settings_export_backup",
            ) { onExportBackup() }
            SettingsActionRow(
                title = "Import settings backup",
                subtitle = "Restore preferences from a previously exported JSON file",
                icon = Icons.Rounded.Download,
                tag = "settings_import_backup",
            ) { onImportBackup() }
        }
    }
}

/** Settings › Privacy & About subpage sections. */
internal fun LazyListScope.privacyAndAboutSettingsSection(
    settings: Settings,
    updateState: UpdateUiState,
    activity: Activity?,
    nav: AppNavigator,
) {
    item(key = "privacy_about") {
        var lockPromptSignal by remember { mutableStateOf<CancellationSignal?>(null) }
        DisposableEffect(Unit) {
            onDispose {
                lockPromptSignal?.cancel()
                lockPromptSignal = null
            }
        }

        val updateTitle = when (val u = updateState) {
            is UpdateUiState.Checking -> "Checking GitHub Releases…"
            is UpdateUiState.Available -> "Update Available (${u.release.tagName})"
            is UpdateUiState.Downloading -> "Downloading ${u.release.tagName}…"
            is UpdateUiState.Verifying -> "Verifying APK…"
            is UpdateUiState.NeedsInstallPermission -> "Install Permission Needed"
            is UpdateUiState.ReadyToInstall -> "Ready to Install ${u.release.tagName}"
            else -> "Check for Updates"
        }
        val updateSubtitle = when (val u = updateState) {
            is UpdateUiState.Available -> "Tap to view changelog and install · currently v${XConstants.APP_VERSION}"
            is UpdateUiState.Downloading -> {
                val done = GitHubReleaseChecker.formatBytes(u.downloadedBytes)
                val total = u.totalBytes.takeIf { it > 0L }?.let { " / ${GitHubReleaseChecker.formatBytes(it)}" }.orEmpty()
                "Downloading in background ($done$total) — tap to view progress"
            }
            is UpdateUiState.ReadyToInstall -> "Verified APK ready — tap to open Android installer"
            is UpdateUiState.NeedsInstallPermission -> "Allow unknown app installs for Ilay for X to finish updating"
            is UpdateUiState.UpToDate -> "Up to date on v${u.currentVersion}"
            else -> "Compare v${XConstants.APP_VERSION} against ${GitHubReleaseChecker.REPO_OWNER}/${GitHubReleaseChecker.REPO_NAME}"
        }
        SettingsGroup("Privacy & About") {
            SettingsSwitchRow(
                title = "App lock",
                subtitle = "Require device biometrics / PIN when reopening Ilay for X",
                checked = settings.appLock,
                tag = "settings_app_lock_switch",
            ) { desired ->
                val action = resolveAppLockToggleAction(
                    desiredEnabled = desired,
                    deviceSecure = AppLock.available,
                    hasActivity = activity != null,
                )
                when (action) {
                    AppLockToggleAction.REQUIRE_DEVICE_LOCK -> {
                        nav.showSnackbar("Set a screen lock in Android Settings first")
                    }
                    AppLockToggleAction.UNAVAILABLE_ACTIVITY -> {
                        nav.showSnackbar("Unable to verify device biometrics right now")
                    }
                    AppLockToggleAction.DISABLE_WITHOUT_DEVICE_LOCK -> {
                        app.settings.setAppLock(false)
                    }
                    AppLockToggleAction.PROMPT_ENABLE -> {
                        lockPromptSignal?.cancel()
                        val signal = CancellationSignal()
                        lockPromptSignal = signal
                        activity?.askToUnlock(
                            title = "Enable App Lock",
                            signal = signal,
                            onErrorMessage = { msg -> if (!msg.isNullOrBlank()) nav.showSnackbar(msg) },
                        ) { ok ->
                            if (lockPromptSignal === signal) lockPromptSignal = null
                            if (ok) {
                                AppLock.unlock()
                                app.settings.setAppLock(true)
                            }
                        }
                    }
                    AppLockToggleAction.PROMPT_DISABLE -> {
                        lockPromptSignal?.cancel()
                        val signal = CancellationSignal()
                        lockPromptSignal = signal
                        activity?.askToUnlock(
                            title = "Disable App Lock",
                            signal = signal,
                            onErrorMessage = { msg -> if (!msg.isNullOrBlank()) nav.showSnackbar(msg) },
                        ) { ok ->
                            if (lockPromptSignal === signal) lockPromptSignal = null
                            if (ok) {
                                app.settings.setAppLock(false)
                            }
                        }
                    }
                }
            }
            SettingsSwitchRow(
                title = "Install updates in app",
                subtitle = "Download APK directly and launch Android's installer",
                checked = settings.installUpdatesInApp,
                tag = "settings_install_updates_in_app_switch",
            ) { v -> app.settings.setInstallUpdatesInApp(v) }
            SettingsActionRow(
                title = updateTitle,
                subtitle = updateSubtitle,
                icon = Icons.Rounded.SystemUpdate,
                tag = "settings_check_updates",
            ) {
                when (updateState) {
                    is UpdateUiState.Available,
                    is UpdateUiState.Downloading,
                    is UpdateUiState.Verifying,
                    is UpdateUiState.NeedsInstallPermission,
                    is UpdateUiState.ReadyToInstall,
                    -> app.updater.openSheet()
                    else -> app.updater.checkManually()
                }
            }
            SettingsActionRow(
                title = "What's new",
                subtitle = "Changelog for Ilay for X v${XConstants.APP_VERSION}",
                icon = Icons.Rounded.AutoAwesome,
                tag = "settings_whats_new",
            ) { showWhatsNewSheet() }
            SettingsActionRow(
                title = "GitHub Repository",
                subtitle = GitHubReleaseChecker.REPO_URL.removePrefix("https://"),
                icon = Icons.Rounded.Code,
                tag = "settings_github_repo",
            ) { nav.openInBrowser(Uri.parse(GitHubReleaseChecker.REPO_URL)) }
            ListItem(
                supportingContent = { Text("Version ${XConstants.APP_VERSION} · 100% Direct First-Party X Engine · Zero Telemetry") },
                leadingContent = { Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.primary) },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            ) {
                Text("Ilay for X")
            }
        }
    }
}
