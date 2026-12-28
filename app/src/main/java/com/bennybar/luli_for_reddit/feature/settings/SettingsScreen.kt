package com.bennybar.luli_for_reddit.feature.settings

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.Backup
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberPageHeader
import com.bennybar.luli_for_reddit.feature.post.validateAiBaseUrl
import com.bennybar.luli_for_reddit.feature.inbox.InboxNotifications
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.AppFont
import com.bennybar.luli_for_reddit.settings.AutoplayMode
import com.bennybar.luli_for_reddit.settings.CornerRoundness
import com.bennybar.luli_for_reddit.settings.HeaderHeight
import com.bennybar.luli_for_reddit.settings.HomeFab
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.settings.ReadDim
import com.bennybar.luli_for_reddit.settings.SwipeAction
import com.bennybar.luli_for_reddit.settings.ThemeMode
import com.bennybar.luli_for_reddit.settings.autoplayMode
import com.bennybar.luli_for_reddit.settings.readDim
import kotlinx.coroutines.launch

/**
 * Ilay for X Settings screen including the live X Connection & Endpoint Health diagnostics panel,
 * Bloom Material 3 appearance controls, media/autoplay settings, AI & Translation keys,
 * notifications, content filters, and security.
 */
@Composable
fun SettingsScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val collapsing = rememberPageHeader(listState)
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val diagnostics by app.endpointRegistry.diagnostics.collectAsStateWithLifecycle()
    val rateLimit by app.rateLimit.collectAsStateWithLifecycle()

    var refreshingEndpoints by remember { mutableStateOf(false) }
    var showAiDialog by remember { mutableStateOf(false) }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val json = Backup.export(app.prefs)
            app.context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
        }.onSuccess { nav.showSnackbar("Settings backup exported") }
            .onFailure { nav.showSnackbar("Export failed: ${it.message}") }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val json = app.context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
                ?: error("Could not read file")
            val count = Backup.import(app.prefs, json)
            app.settings.reload()
            count
        }.onSuccess { count -> nav.showSnackbar("Imported $count settings") }
            .onFailure { nav.showSnackbar("Import failed: ${it.message}") }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            app.settings.update { copy(notifyInbox = true) }
            InboxNotifications.syncSchedule(app.context, app.settings.value)
            nav.showSnackbar("Background X notifications enabled")
        } else {
            nav.showSnackbar("Notification permission denied")
        }
    }

    Scaffold(
        topBar = { BloomTopBar("Settings", collapsing = collapsing) },
        modifier = Modifier.collapsingHeader(collapsing),
    ) { pad ->
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            // 1. X Connection & Endpoint Health
            item(key = "x_health") {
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
                                append("\nTransaction ID: ${if (app.txIdProvider.isReady()) "Ready" else "Auto-initializing"}")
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
                                        refreshingEndpoints = true
                                        val synced = runCatching {
                                            app.endpointRegistry.refreshFromWebBundles(force = true)
                                        }.getOrDefault(0)
                                        refreshingEndpoints = false
                                        nav.showSnackbar(
                                            if (synced > 0) "Synced $synced latest X GraphQL endpoints"
                                            else "Using cached/built-in X endpoints",
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f).testTag("refresh_x_endpoints_button"),
                            ) {
                                if (refreshingEndpoints) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Refresh Endpoints")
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

            // 2. Appearance & Bloom Theme
            item(key = "appearance") {
                SettingsGroup("Appearance") {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        AppearancePreview()
                    }
                    SettingsActionRow(
                        title = "Theme & Bloom Colors",
                        subtitle = if (settings.amoled) "AMOLED True Black enabled" else "Dynamic Material 3 & Bloom palettes",
                        icon = Icons.Rounded.ColorLens,
                        tag = "settings_theme_colors",
                    ) { nav.push(Route.ThemeColors) }

                    SettingsSwitchRow(
                        title = "Dark theme",
                        subtitle = "Currently: ${settings.themeMode.label}",
                        checked = settings.themeMode == ThemeMode.DARK,
                    ) { dark ->
                        app.settings.update { copy(themeMode = if (dark) ThemeMode.DARK else ThemeMode.SYSTEM) }
                    }

                    SettingsSwitchRow(
                        title = "AMOLED pure black",
                        subtitle = "Pure black surfaces in dark mode",
                        checked = settings.amoled,
                    ) { v -> app.settings.update { copy(amoled = v) } }

                    // Post display style selector (Calm / Cards / Compact)
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text("Post style", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PostDisplay.entries.forEach { mode ->
                                val selected = settings.postDisplay == mode
                                if (selected) {
                                    FilledTonalButton(
                                        onClick = {},
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("settings_post_display_${mode.name.lowercase()}"),
                                    ) { Text(mode.label) }
                                } else {
                                    OutlinedButton(
                                        onClick = { app.settings.setPostDisplay(mode) },
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        modifier = Modifier.testTag("settings_post_display_${mode.name.lowercase()}"),
                                    ) { Text(mode.label) }
                                }
                            }
                        }
                    }

                    // Corner roundness
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text("Corner roundness", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            CornerRoundness.entries.forEach { c ->
                                val selected = settings.cornerRoundness == c
                                if (selected) {
                                    FilledTonalButton(
                                        onClick = {},
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) { Text(c.label) }
                                } else {
                                    OutlinedButton(
                                        onClick = { app.settings.setCornerRoundness(c) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) { Text(c.label) }
                                }
                            }
                        }
                    }

                    // Navigation style
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text("Navigation style", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        val navOptions = listOf(0 to "Bottom bar", 1 to "Side drawer", 2 to "Both")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            navOptions.forEach { (value, label) ->
                                if (settings.navStyle == value) {
                                    FilledTonalButton(
                                        onClick = {},
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) { Text(label) }
                                } else {
                                    OutlinedButton(
                                        onClick = { app.settings.setNavStyle(value) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) { Text(label) }
                                }
                            }
                        }
                    }

                    // Header height
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text("Header height", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            HeaderHeight.entries.forEach { h ->
                                if (settings.headerHeight == h) {
                                    FilledTonalButton(
                                        onClick = {},
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    ) { Text(h.label) }
                                } else {
                                    OutlinedButton(
                                        onClick = { app.settings.setHeaderHeight(h) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    ) { Text(h.label) }
                                }
                            }
                        }
                    }

                    // Dim read posts
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text("Dim read posts", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        val dimOptions = listOf(ReadDim.OFF to "Off", ReadDim.TEXT to "Text only", ReadDim.CARD to "Whole card")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            dimOptions.forEach { (mode, label) ->
                                if (settings.readDim == mode) {
                                    FilledTonalButton(
                                        onClick = {},
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) { Text(label) }
                                } else {
                                    OutlinedButton(
                                        onClick = { app.settings.setReadDim(mode) },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) { Text(label) }
                                }
                            }
                        }
                    }

                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(
                            "Post text size (${(settings.postTextScale * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Slider(
                            value = settings.postTextScale.toFloat(),
                            onValueChange = { v -> app.settings.setPostTextScale(v.toDouble()) },
                            valueRange = 0.85f..1.35f,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "UI text size (${(settings.textScale * 100).toInt()}%)",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                        Slider(
                            value = settings.textScale.toFloat(),
                            onValueChange = { v -> app.settings.setTextScale(v.toDouble()) },
                            valueRange = 0.85f..1.25f,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text("Font", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AppFont.entries.forEach { font ->
                                if (settings.appFont == font) {
                                    FilledTonalButton(onClick = {}, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                        Text(font.label.substringBefore(' '))
                                    }
                                } else {
                                    OutlinedButton(onClick = { app.settings.setAppFont(font) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                                        Text(font.label.substringBefore(' '))
                                    }
                                }
                            }
                        }
                    }

                    SettingsSwitchRow(
                        title = "Show navigation bar labels",
                        subtitle = "Show the active tab label inside the pill bar",
                        checked = settings.navLabels,
                    ) { v -> app.settings.setNavLabels(v) }
                    SettingsSwitchRow(
                        title = "Navigation bar outline",
                        subtitle = "Subtle border around the floating pill bar",
                        checked = settings.navOutline,
                    ) { v -> app.settings.setNavOutline(v) }
                }
            }

            // 3. Feed & Media
            item(key = "feed_media") {
                SettingsGroup("Feed & Media") {
                    SettingsSwitchRow(
                        title = "Default Home tab: Following",
                        subtitle = if (settings.defaultHomeFollowing) "Opens on chronological Following" else "Opens on algorithmic For You",
                        checked = settings.defaultHomeFollowing,
                    ) { following ->
                        app.settings.update { copy(defaultHomeFollowing = following) }
                    }
                    SettingsSwitchRow(
                        title = "Blur sensitive media",
                        subtitle = "Cover sensitive photos & videos until tapped",
                        checked = settings.blurSensitive,
                    ) { v -> app.settings.update { copy(blurSensitive = v) } }
                    SettingsSwitchRow(
                        title = "Gallery carousel in feeds",
                        subtitle = "Swipeable Material 3 carousel for multi-photo posts",
                        checked = settings.feedGalleryCarousel,
                    ) { v -> app.settings.setFeedGalleryCarousel(v) }

                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        val currentAutoplay = autoplayMode(settings.autoplayMedia, settings.autoplayWifiOnly)
                        Text("Video autoplay", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AutoplayMode.entries.forEach { m ->
                                if (currentAutoplay == m) {
                                    FilledTonalButton(onClick = {}, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text(m.label) }
                                } else {
                                    OutlinedButton(onClick = { app.settings.setAutoplayMode(m) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text(m.label) }
                                }
                            }
                        }
                    }

                    SettingsSwitchRow(
                        title = "Loop videos",
                        subtitle = "Continuously replay short videos",
                        checked = settings.loopVideos,
                    ) { v -> app.settings.setLoopVideos(v) }

                    SettingsSwitchRow(
                        title = "Data saver",
                        subtitle = "Prefer lower-bitrate media on cellular connections",
                        checked = settings.dataSaver,
                    ) { v -> app.settings.setDataSaver(v) }

                    SettingsSwitchRow(
                        title = "New posts pill",
                        subtitle = "Show floating indicator when newer posts arrive",
                        checked = settings.newPostsPill,
                    ) { v -> app.settings.setNewPostsPill(v) }

                    SettingsSwitchRow(
                        title = "Re-tap tab scrolls to top",
                        subtitle = "Jump to the top when tapping the active tab",
                        checked = settings.backScrollsToTop,
                    ) { v -> app.settings.setBackScrollsToTop(v) }

                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        Text("Home floating button", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(HomeFab.NEW_POST, HomeFab.SEARCH, HomeFab.SCROLL_TOP, HomeFab.REFRESH, HomeFab.OFF).forEach { f ->
                                if (settings.homeFab == f) {
                                    FilledTonalButton(onClick = {}, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text(f.label.substringBefore(' ')) }
                                } else {
                                    OutlinedButton(onClick = { app.settings.setHomeFab(f) }, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) { Text(f.label.substringBefore(' ')) }
                                }
                            }
                        }
                    }

                    SettingsSwitchRow(
                        title = "Show view counts",
                        subtitle = "Display post impression counts on feed cards",
                        checked = settings.showViewCounts,
                    ) { v -> app.settings.update { copy(showViewCounts = v) } }
                    SettingsSwitchRow(
                        title = "Swipe actions on posts",
                        subtitle = "Start: ${settings.swipePostStart.label} · End: ${settings.swipePostEnd.label}",
                        checked = settings.swipeActions,
                    ) { v -> app.settings.update { copy(swipeActions = v) } }

                    if (settings.swipeActions) {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                            Text("Swipe right action", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(SwipeAction.LIKE, SwipeAction.REPOST, SwipeAction.BOOKMARK, SwipeAction.REPLY).forEach { act ->
                                    if (settings.swipePostStart == act) {
                                        FilledTonalButton(onClick = {}, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text(act.label) }
                                    } else {
                                        OutlinedButton(onClick = { app.settings.setSwipeAction("x_swipePostStart", act) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text(act.label) }
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text("Swipe left action", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(SwipeAction.BOOKMARK, SwipeAction.LIKE, SwipeAction.TRANSLATE, SwipeAction.NONE).forEach { act ->
                                    if (settings.swipePostEnd == act) {
                                        FilledTonalButton(onClick = {}, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text(act.label) }
                                    } else {
                                        OutlinedButton(onClick = { app.settings.setSwipeAction("x_swipePostEnd", act) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) { Text(act.label) }
                                    }
                                }
                            }
                        }
                    }

                    SettingsSwitchRow(
                        title = "Hide floating button on scroll",
                        subtitle = "Hide completely instead of folding to icon",
                        checked = settings.fabHideOnScroll,
                    ) { v -> app.settings.setFabHideOnScroll(v) }

                    SettingsActionRow(
                        title = "Manage Ilay Mix (For You)",
                        subtitle = "On-device learned authors, keywords & reset controls",
                        icon = Icons.Rounded.AutoAwesome,
                        tag = "settings_manage_for_you",
                    ) { nav.push(Route.ManageForYou) }
                    SettingsSwitchRow(
                        title = "Open links in in-app Custom Tabs",
                        subtitle = "Keep external articles inside Ilay for X",
                        checked = settings.inAppBrowser,
                    ) { v -> app.settings.update { copy(inAppBrowser = v) } }
                }
            }

            // 4. Content Filters & Notifications
            item(key = "filters_notif") {
                SettingsGroup("Filters & Notifications") {
                    SettingsActionRow(
                        title = "Content Filters",
                        subtitle = "Muted words, @accounts, #hashtags & promoted posts",
                        icon = Icons.Rounded.FilterAlt,
                        tag = "settings_content_filters",
                    ) { nav.push(Route.ContentFilters) }

                    SettingsSwitchRow(
                        title = "Background X notifications",
                        subtitle = "Periodically check for new mentions & replies",
                        checked = settings.notifyInbox,
                    ) { enabled ->
                        if (enabled && Build.VERSION.SDK_INT >= 33) {
                            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            app.settings.update { copy(notifyInbox = enabled) }
                            InboxNotifications.syncSchedule(app.context, app.settings.value)
                        }
                    }
                }
            }

            // 5. AI & Translation
            item(key = "ai_translate") {
                SettingsGroup("AI Summaries & Translation") {
                    var hasKey by remember { mutableStateOf(false) }
                    LaunchedEffect(showAiDialog) {
                        hasKey = !app.secureStore.getOpenAiApiKey().isNullOrBlank()
                    }
                    SettingsActionRow(
                        title = "AI Provider & API Key",
                        subtitle = if (hasKey) "${settings.aiModel} · Key configured" else "Bring your own OpenAI-compatible API key",
                        icon = Icons.Rounded.AutoAwesome,
                        tag = "settings_ai_config",
                    ) { showAiDialog = true }

                    SettingsSwitchRow(
                        title = "Prefer X native translation",
                        subtitle = "Use X's built-in translation first, falling back to on-device / AI",
                        checked = settings.preferXNativeTranslate,
                    ) { v -> app.settings.update { copy(preferXNativeTranslate = v) } }
                }
            }

            // 6. Privacy, Security & About
            item(key = "privacy_about") {
                var checkingUpdates by remember { mutableStateOf(false) }
                SettingsGroup("Privacy & About") {
                    SettingsSwitchRow(
                        title = "App lock",
                        subtitle = "Require device biometrics / PIN when reopening Ilay for X",
                        checked = settings.appLock,
                    ) { v -> app.settings.update { copy(appLock = v) } }

                    SettingsActionRow(
                        title = if (checkingUpdates) "Checking GitHub Releases…" else "Check for Updates",
                        subtitle = "Compare v${XConstants.APP_VERSION} against ${GitHubReleaseChecker.REPO_OWNER}/${GitHubReleaseChecker.REPO_NAME}",
                        icon = Icons.Rounded.SystemUpdate,
                        tag = "settings_check_updates",
                    ) {
                        if (checkingUpdates) return@SettingsActionRow
                        checkingUpdates = true
                        scope.launch {
                            try {
                                val release = GitHubReleaseChecker.fetchLatestRelease()
                                if (release == null) {
                                    nav.showSnackbar("No GitHub release published yet — opening releases page.")
                                    nav.openInBrowser(Uri.parse(GitHubReleaseChecker.RELEASES_URL))
                                } else if (GitHubReleaseChecker.isNewerVersion(XConstants.APP_VERSION, release.tagName)) {
                                    nav.showSnackbar("Update available: ${release.tagName}")
                                    nav.openInBrowser(Uri.parse(release.htmlUrl))
                                } else {
                                    nav.showSnackbar("You are on the latest version (${release.tagName}).")
                                }
                            } catch (e: Exception) {
                                nav.showSnackbar("Update check failed: ${e.message ?: "network error"}")
                            } finally {
                                checkingUpdates = false
                            }
                        }
                    }

                    SettingsActionRow(
                        title = "Export settings backup",
                        subtitle = "Save preferences & filters to JSON (excludes secrets)",
                        icon = Icons.Rounded.Upload,
                        tag = "settings_export_backup",
                    ) { exportBackupLauncher.launch("ilay-for-x-backup.json") }

                    SettingsActionRow(
                        title = "Import settings backup",
                        subtitle = "Restore preferences from a previously exported JSON file",
                        icon = Icons.Rounded.Download,
                        tag = "settings_import_backup",
                    ) { importBackupLauncher.launch(arrayOf("application/json")) }

                    SettingsActionRow(
                        title = "Clear feed cache",
                        subtitle = "Clear cached timelines, threads, and profiles",
                        icon = Icons.Rounded.DeleteSweep,
                        tag = "settings_clear_cache",
                    ) {
                        app.repository.clearCaches()
                        nav.showSnackbar("Feed cache cleared")
                    }

                    SettingsActionRow(
                        title = "GitHub Repository",
                        subtitle = GitHubReleaseChecker.REPO_URL.removePrefix("https://"),
                        icon = Icons.Rounded.Code,
                        tag = "settings_github_repo",
                    ) { nav.openInBrowser(Uri.parse(GitHubReleaseChecker.REPO_URL)) }

                    ListItem(
                        headlineContent = { Text("Ilay for X") },
                        supportingContent = { Text("Version ${XConstants.APP_VERSION} · 100% Direct First-Party X Engine · Zero Telemetry") },
                        leadingContent = { Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.primary) },
                    )
                }
            }
        }
    }

    if (showAiDialog) {
        AiConfigDialog(onDismiss = { showAiDialog = false })
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            content()
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(subtitle) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.clickable(onClick = onClick).testTag(tag),
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(subtitle) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onCheckedChange) },
        modifier = Modifier.clickable { onCheckedChange(!checked) },
    )
}

@Composable
private fun AiConfigDialog(onDismiss: () -> Unit) {
    val s = app.settings.value
    val scope = rememberCoroutineScope()
    var baseUrl by remember { mutableStateOf(s.aiBaseUrl) }
    var model by remember { mutableStateOf(s.aiModel) }
    var apiKey by remember { mutableStateOf("") }
    var showApiKey by remember { mutableStateOf(false) }
    var urlError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { apiKey = app.secureStore.getOpenAiApiKey().orEmpty() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI Provider Configuration") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it; urlError = null },
                    label = { Text("Base URL (HTTPS or localhost)") },
                    isError = urlError != null,
                    supportingText = urlError?.let { msg -> { Text(msg) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("ai_base_url_field"),
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("ai_model_field"),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key (stored encrypted)") },
                    singleLine = true,
                    visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(
                            onClick = { showApiKey = !showApiKey },
                            modifier = Modifier.testTag("ai_api_key_visibility_toggle"),
                        ) {
                            Icon(
                                imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("ai_api_key_field"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val candidate = baseUrl.trim().ifBlank { "https://api.openai.com" }
                    val validated = runCatching { validateAiBaseUrl(candidate) }
                    if (validated.isFailure) {
                        urlError = validated.exceptionOrNull()?.message ?: "Invalid endpoint URL"
                        return@Button
                    }
                    app.settings.update {
                        copy(
                            aiBaseUrl = validated.getOrThrow(),
                            aiModel = model.trim().ifBlank { "gpt-4o-mini" },
                        )
                    }
                    scope.launch {
                        app.secureStore.saveOpenAiApiKey(apiKey.trim())
                        onDismiss()
                    }
                },
                modifier = Modifier.testTag("ai_config_save_button"),
            ) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
