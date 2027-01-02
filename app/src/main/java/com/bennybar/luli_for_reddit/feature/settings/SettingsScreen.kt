package com.bennybar.luli_for_reddit.feature.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.Backup
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.about.UpdateUiState
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.ExpressiveEmptyState
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberPageHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.feature.inbox.InboxNotifications
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.settings.autoplayMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Organized Bloom Settings Hub:
 * expressive stacked category cards with live summary pills, instant deep search across
 * every individual setting, spring directional transitions, adaptive 720dp tablet width,
 * and a live Appearance preview stage.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val diagnostics by app.endpointRegistry.diagnostics.collectAsStateWithLifecycle()
    val rateLimit by app.rateLimit.collectAsStateWithLifecycle()
    val pacerDiag by app.requestPacer.diagnostics.collectAsStateWithLifecycle()
    val updateState by app.updater.state.collectAsStateWithLifecycle()
    val view = rememberView()

    var activeCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val activeCategory = activeCategoryName?.let { n -> SettingsCategory.entries.firstOrNull { it.name == n } }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var highlightedSettingTitle by remember { mutableStateOf<String?>(null) }
    var pendingScrollSection by remember { mutableIntStateOf(-1) }
    var showAiDialog by remember { mutableStateOf(false) }
    var refreshingEndpoints by remember { mutableStateOf(false) }

    BackHandler(enabled = activeCategory != null) {
        Haptics.selection(view)
        activeCategoryName = null
    }

    val activity = LocalActivity.current
    val exportBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatchingCancellable {
                withContext(Dispatchers.IO) {
                    val json = Backup.export(app.prefs)
                    val out = app.context.contentResolver.openOutputStream(uri)
                        ?: error("Could not open export destination")
                    out.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
            }.onSuccess { nav.showSnackbar("Settings backup exported") }
                .onFailure { nav.showSnackbar("Export failed: ${it.message}") }
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatchingCancellable {
                val count = withContext(Dispatchers.IO) {
                    val input = app.context.contentResolver.openInputStream(uri)
                        ?: error("Could not read file")
                    val json = input.use { Backup.readBoundedUtf8(it) }
                    Backup.import(app.prefs, json)
                }
                app.reloadAfterBackupRestore()
                count
            }.onSuccess { count -> nav.showSnackbar("Imported $count settings") }
                .onFailure { nav.showSnackbar("Import failed: ${it.message}") }
        }
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            app.settings.setNotifyInbox(true)
            InboxNotifications.syncSchedule(app.context, app.settings.value)
            nav.showSnackbar("Background X notifications enabled")
        } else {
            nav.showSnackbar("Notification permission denied")
        }
    }

    val hubListState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState("settings:hub")
    val hubCollapsing = rememberPageHeader(hubListState)

    val hasUpdateBadge = updateState is UpdateUiState.Available ||
        updateState is UpdateUiState.Downloading ||
        updateState is UpdateUiState.ReadyToInstall

    Scaffold(
        topBar = {
            if (activeCategory == null) {
                BloomTopBar("Settings", collapsing = hubCollapsing)
            } else {
                BloomTopBar(
                    title = activeCategory.title,
                    navigation = {
                        IconButton(
                            onClick = {
                                Haptics.selection(view)
                                activeCategoryName = null
                            },
                            modifier = Modifier.testTag("settings_subpage_back"),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Settings")
                        }
                    },
                )
            }
        },
        modifier = if (activeCategory == null) Modifier.collapsingHeader(hubCollapsing) else Modifier,
    ) { pad ->
        AnimatedContent(
            targetState = activeCategory,
            transitionSpec = {
                val springSlide = spring<androidx.compose.ui.unit.IntOffset>(
                    stiffness = Spring.StiffnessMediumLow,
                    dampingRatio = Spring.DampingRatioNoBouncy,
                )
                val enteringSub = targetState != null && initialState == null
                if (enteringSub) {
                    (slideInHorizontally(springSlide) { it / 4 } + fadeIn()) togetherWith
                        (slideOutHorizontally(springSlide) { -it / 6 } + fadeOut())
                } else {
                    (slideInHorizontally(springSlide) { -it / 5 } + fadeIn()) togetherWith
                        (slideOutHorizontally(springSlide) { it / 4 } + fadeOut())
                }
            },
            label = "settings_hub_nav",
            modifier = Modifier.fillMaxSize().padding(pad),
        ) { targetCategory ->
            if (targetCategory == null) {
                val cs = MaterialTheme.colorScheme
                val borderAlpha = if (cs.surface.luminance() < 0.5f) 0.24f else 0.14f
                val iconTints = listOf(
                    cs.primaryContainer to cs.onPrimaryContainer,
                    cs.secondaryContainer to cs.onSecondaryContainer,
                    cs.tertiaryContainer to cs.onTertiaryContainer,
                    cs.primaryContainer to cs.onPrimaryContainer,
                    cs.secondaryContainer to cs.onSecondaryContainer,
                    cs.tertiaryContainer to cs.onTertiaryContainer,
                    cs.surfaceContainerHighest to cs.onSurfaceVariant,
                )
                val searchMatches = remember(searchQuery) { SettingsSearchIndex.search(searchQuery) }
                val isSearching = searchQuery.trim().isNotEmpty()

                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        state = hubListState,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 720.dp)
                            .testTag("settings_hub_list"),
                    ) {
                        item(key = "settings_search") {
                            SettingsBloomSearchBar(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it },
                                borderAlpha = borderAlpha,
                            )
                        }

                        if (isSearching) {
                            if (searchMatches.isEmpty()) {
                                item(key = "search_empty") {
                                    ExpressiveEmptyState(
                                        icon = Icons.Rounded.Search,
                                        title = "No settings match \"$searchQuery\"",
                                        subtitle = "Try searching for theme, AMOLED, autoplay, swipe, cache, or updates.",
                                        actionLabel = "Clear search",
                                        onAction = { searchQuery = "" },
                                        actionTestTag = "settings_search_clear_empty",
                                    )
                                }
                            } else {
                                item(key = "search_results_header") {
                                    Text(
                                        text = "${searchMatches.size} matching ${if (searchMatches.size == 1) "setting" else "settings"}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = cs.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 6.dp),
                                    )
                                }
                                item(key = "search_results_list") {
                                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        searchMatches.forEachIndexed { idx, entry ->
                                            val (bg, fg) = iconTints[SettingsCategory.entries.indexOf(entry.category) % iconTints.size]
                                            SettingsSearchResultRow(
                                                entry = entry,
                                                badgeBg = bg,
                                                badgeFg = fg,
                                                borderAlpha = borderAlpha,
                                                first = idx == 0,
                                                last = idx == searchMatches.lastIndex,
                                                onClick = {
                                                    Haptics.selection(view)
                                                    highlightedSettingTitle = entry.title
                                                    pendingScrollSection = entry.sectionIndex
                                                    activeCategoryName = entry.category.name
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            item(key = "categories") {
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    SettingsCategory.entries.forEachIndexed { idx, cat ->
                                        val (bg, fg) = iconTints[idx % iconTints.size]
                                        val first = idx == 0
                                        val last = idx == SettingsCategory.entries.lastIndex
                                        val summaryPill = when (cat) {
                                            SettingsCategory.APPEARANCE ->
                                                "${settings.postDisplay.label} · ${if (settings.amoled) "AMOLED" else settings.themeMode.label}"
                                            SettingsCategory.FEED_MEDIA ->
                                                if (settings.dataSaver) "Data Saver" else autoplayMode(settings.autoplayMedia, settings.autoplayWifiOnly).label
                                            SettingsCategory.GESTURES ->
                                                if (settings.swipeActions) "Swipes On" else "Swipes Off"
                                            SettingsCategory.MIX_FILTERS -> "On-device"
                                            SettingsCategory.NOTIF_AI ->
                                                if (settings.notifyInbox) "Alerts On" else "Alerts Off"
                                            SettingsCategory.DATA_HEALTH ->
                                                "${diagnostics.syncedEndpointCount} ops"
                                            SettingsCategory.PRIVACY_ABOUT ->
                                                if (hasUpdateBadge) "Update" else "v${XConstants.APP_VERSION}"
                                        }
                                        val highlightPill = cat == SettingsCategory.PRIVACY_ABOUT && hasUpdateBadge
                                        CategoryRow(
                                            title = cat.title,
                                            subtitle = cat.subtitle,
                                            summaryPill = summaryPill,
                                            highlightPill = highlightPill,
                                            icon = cat.icon,
                                            badgeBg = bg,
                                            badgeFg = fg,
                                            borderAlpha = borderAlpha,
                                            first = first,
                                            last = last,
                                            tag = "settings_cat_${cat.name.lowercase()}",
                                            onClick = {
                                                Haptics.selection(view)
                                                highlightedSettingTitle = null
                                                pendingScrollSection = -1
                                                activeCategoryName = cat.name
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                val subListState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState("settings:cat:${targetCategory.name}")
                LaunchedEffect(targetCategory, pendingScrollSection) {
                    if (pendingScrollSection >= 0) {
                        runCatchingCancellable { subListState.animateScrollToItem(pendingScrollSection) }
                        pendingScrollSection = -1
                    }
                }
                LaunchedEffect(highlightedSettingTitle) {
                    if (highlightedSettingTitle != null) {
                        delay(2_600L)
                        highlightedSettingTitle = null
                    }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    Column(Modifier.fillMaxWidth().widthIn(max = 720.dp)) {
                        AnimatedVisibility(visible = highlightedSettingTitle != null) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier
                                    .padding(horizontal = 16.dp, vertical = 6.dp)
                                    .fillMaxWidth()
                                    .testTag("settings_deep_link_banner"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.AutoAwesome,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = "Jumped to ${highlightedSettingTitle.orEmpty()}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (targetCategory == SettingsCategory.APPEARANCE) {
                            Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 4.dp)) {
                                AppearancePreview()
                            }
                        }
                        LazyColumn(
                            state = subListState,
                            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        ) {
                            when (targetCategory) {
                                SettingsCategory.APPEARANCE -> appearanceSettingsSection(settings, nav)
                                SettingsCategory.FEED_MEDIA -> feedAndMediaSettingsSection(settings)
                                SettingsCategory.GESTURES -> gesturesSettingsSection(settings)
                                SettingsCategory.MIX_FILTERS -> mixAndFiltersSettingsSection(nav)
                                SettingsCategory.NOTIF_AI -> notificationsAndAiSettingsSection(
                                    settings = settings,
                                    showAiDialog = showAiDialog,
                                    onOpenAiDialog = { showAiDialog = true },
                                    onRequestNotificationPermission = { perm -> notifPermLauncher.launch(perm) },
                                )
                                SettingsCategory.DATA_HEALTH -> dataAndHealthSettingsSection(
                                    settings = settings,
                                    diagnostics = diagnostics,
                                    rateLimit = rateLimit,
                                    pacerDiag = pacerDiag,
                                    refreshingEndpoints = refreshingEndpoints,
                                    onSetRefreshingEndpoints = { refreshingEndpoints = it },
                                    onExportBackup = { exportBackupLauncher.launch("ilay-for-x-backup.json") },
                                    onImportBackup = { importBackupLauncher.launch(arrayOf("application/json")) },
                                    nav = nav,
                                    scope = scope,
                                )
                                SettingsCategory.PRIVACY_ABOUT -> privacyAndAboutSettingsSection(
                                    settings = settings,
                                    updateState = updateState,
                                    activity = activity,
                                    nav = nav,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAiDialog) {
        AiConfigDialog(onDismiss = { showAiDialog = false })
    }
}
