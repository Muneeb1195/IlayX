package com.bennybar.luli_for_reddit.feature.settings

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.ui.AppIconPreview
import com.bennybar.luli_for_reddit.feature.media.clearVideoCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import com.bennybar.luli_for_reddit.core.AppIcon
import com.bennybar.luli_for_reddit.core.Backup
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.GitHubReleaseChecker
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.about.UpdateUiState
import com.bennybar.luli_for_reddit.feature.about.showWhatsNewSheet
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.ExpressiveEmptyState
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberPageHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.feature.inbox.InboxNotifications
import com.bennybar.luli_for_reddit.feature.media.MediaFolderSettingRow
import com.bennybar.luli_for_reddit.feature.post.validateAiBaseUrl
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.AppFont
import com.bennybar.luli_for_reddit.settings.AutoplayMode
import com.bennybar.luli_for_reddit.settings.BrowseMediaKind
import com.bennybar.luli_for_reddit.settings.CommentStyle
import com.bennybar.luli_for_reddit.settings.CornerRoundness
import com.bennybar.luli_for_reddit.settings.HeaderHeight
import com.bennybar.luli_for_reddit.settings.HomeFab
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.settings.ReadDim
import com.bennybar.luli_for_reddit.settings.SwipeAction
import com.bennybar.luli_for_reddit.settings.ThemeMode
import com.bennybar.luli_for_reddit.settings.ThreadFabPosition
import com.bennybar.luli_for_reddit.settings.autoplayMode
import com.bennybar.luli_for_reddit.settings.readDim
import com.bennybar.luli_for_reddit.ui.groupRowClip
import com.bennybar.luli_for_reddit.ui.switchThumb
import kotlinx.coroutines.launch

/**
 * Organized Bloom Settings Hub modeled on Ilay for Reddit:
 * expressive stacked category cards with live summary pills, instant deep search across
 * every individual setting, spring directional transitions, and a live Appearance preview stage.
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

                LazyColumn(
                    state = hubListState,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize().testTag("settings_hub_list"),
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
            } else {
                val subListState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState("settings:cat:${targetCategory.name}")
                LaunchedEffect(targetCategory, pendingScrollSection) {
                    if (pendingScrollSection >= 0) {
                        runCatching { subListState.animateScrollToItem(pendingScrollSection) }
                        pendingScrollSection = -1
                    }
                }
                LaunchedEffect(highlightedSettingTitle) {
                    if (highlightedSettingTitle != null) {
                        delay(2_600L)
                        highlightedSettingTitle = null
                    }
                }
                Column(Modifier.fillMaxSize()) {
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
                            SettingsCategory.APPEARANCE -> {
                                item {
                                    SettingsGroup("Layout & Typography") {
                                    InlineChoice(
                                        title = "Post layout (7 styles)",
                                        icon = Icons.Rounded.Palette,
                                        choices = PostDisplay.entries.map { Choice(it, it.label, it.icon) },
                                        selected = settings.postDisplay,
                                        onSelect = app.settings::setPostDisplay,
                                    )
                                    if (settings.postDisplay == PostDisplay.MINI) {
                                        SettingsSwitchRow(
                                            title = "Thumbnail on the left",
                                            subtitle = "Mini cards: place square thumbnail on the left edge",
                                            checked = settings.miniThumbLeft,
                                        ) { v -> app.settings.setMiniThumbLeft(v) }
                                    }
                                    SettingsSwitchRow(
                                        title = "Like & repost corner glow",
                                        subtitle = "Soft tinted glow in the top corner on engaged posts",
                                        checked = settings.voteGlow,
                                    ) { v -> app.settings.setVoteGlow(v) }
                                    SegmentedSetting(
                                        title = "Post text lines in feed",
                                        options = listOf("Auto", "2", "3", "5", "10"),
                                        selectedIndex = when (settings.postTextLines) {
                                            2 -> 1; 3 -> 2; 5 -> 3; 10 -> 4; else -> 0
                                        },
                                    ) { idx ->
                                        app.settings.setPostTextLines(
                                            when (idx) { 1 -> 2; 2 -> 3; 3 -> 5; 4 -> 10; else -> 0 },
                                        )
                                    }
                                    SegmentedSetting(
                                        title = "Author / title weight",
                                        options = listOf("Default", "Bold", "Regular"),
                                        selectedIndex = settings.postTitleWeight.coerceIn(0, 2),
                                    ) { idx -> app.settings.setPostTitleWeight(idx) }

                                    PickerDialogRow(
                                        title = "Corner roundness",
                                        valueLabel = settings.cornerRoundness.label,
                                        options = CornerRoundness.entries.map { it.label to it.description },
                                        selectedIndex = CornerRoundness.entries.indexOf(settings.cornerRoundness),
                                    ) { idx -> app.settings.setCornerRoundness(CornerRoundness.entries[idx]) }

                                    PickerDialogRow(
                                        title = "Font",
                                        valueLabel = settings.appFont.label,
                                        options = AppFont.entries.map { it.label to it.description },
                                        selectedIndex = AppFont.entries.indexOf(settings.appFont),
                                    ) { idx -> app.settings.setAppFont(AppFont.entries[idx]) }

                                    SliderSetting(
                                        title = "Post text size",
                                        value = settings.postTextScale.toFloat(),
                                        range = 0.85f..1.35f,
                                    ) { v -> app.settings.setPostTextScale(v.toDouble()) }

                                    SliderSetting(
                                        title = "UI text size",
                                        value = settings.textScale.toFloat(),
                                        range = 0.85f..1.25f,
                                    ) { v -> app.settings.setTextScale(v.toDouble()) }
                                }
                            }
                            item {
                                SettingsGroup("Colors & Theme") {
                                    SettingsActionRow(
                                        title = "Theme & Bloom Colors",
                                        subtitle = if (settings.amoled) "AMOLED True Black enabled" else "Dynamic Material 3 & Bloom palettes",
                                        icon = Icons.Rounded.ColorLens,
                                        tag = "settings_theme_colors",
                                    ) { nav.push(Route.ThemeColors) }
                                    SegmentedSetting(
                                        title = "Theme mode",
                                        options = ThemeMode.entries.map { it.label },
                                        selectedIndex = ThemeMode.entries.indexOf(settings.themeMode).coerceAtLeast(0),
                                    ) { idx ->
                                        app.settings.setThemeMode(ThemeMode.entries[idx])
                                    }
                                    SettingsSwitchRow(
                                        title = "AMOLED pure black",
                                        subtitle = "Pure black surfaces in dark mode",
                                        checked = settings.amoled,
                                    ) { v -> app.settings.update { copy(amoled = v) } }
                                    SettingsSwitchRow(
                                        title = "Separate dark mode colors",
                                        subtitle = "Choose a distinct palette and seed color in dark mode",
                                        checked = settings.separateDarkColors,
                                    ) { v -> app.settings.setSeparateDarkColors(v) }
                                    AppIconPickerRow(
                                        selected = AppIcon.parse(settings.appIcon),
                                        onSelect = { chosen ->
                                            app.settings.setAppIcon(chosen.key)
                                            val applied = AppIcon.apply(app.context, chosen)
                                            nav.showSnackbar(
                                                if (applied) {
                                                    "Launcher icon updated to ${chosen.label}"
                                                } else {
                                                    "Saved ${chosen.label} icon preference"
                                                },
                                            )
                                        },
                                    )
                                }
                            }
                        item {
                            SettingsGroup("Replies") {
                                SegmentedSetting(
                                    title = "Reply style",
                                    options = CommentStyle.entries.map { it.label },
                                    selectedIndex = CommentStyle.entries.indexOf(settings.commentStyle),
                                ) { idx -> app.settings.setCommentStyle(CommentStyle.entries[idx]) }
                                PickerDialogRow(
                                    title = "Reply corner roundness",
                                    valueLabel = settings.commentCornerRoundness.label,
                                    options = CornerRoundness.entries.map { it.label to it.description },
                                    selectedIndex = CornerRoundness.entries.indexOf(settings.commentCornerRoundness),
                                ) { idx -> app.settings.setCommentCornerRoundness(CornerRoundness.entries[idx]) }
                                SliderSetting(
                                    title = "Reply text size",
                                    value = settings.commentTextScale.toFloat(),
                                    range = 0.85f..1.35f,
                                ) { v -> app.settings.setCommentTextScale(v.toDouble()) }
                                SettingsSwitchRow(
                                    title = "Show avatars in replies",
                                    subtitle = "Display profile pictures along the reply rail",
                                    checked = settings.commentAvatars,
                                ) { v -> app.settings.setCommentAvatars(v) }
                            }
                        }
                        item {
                            SettingsGroup("Bars & Navigation") {
                                SegmentedSetting(
                                    title = "Header height",
                                    options = HeaderHeight.entries.map { it.label },
                                    selectedIndex = HeaderHeight.entries.indexOf(settings.headerHeight),
                                ) { idx -> app.settings.setHeaderHeight(HeaderHeight.entries[idx]) }

                                SegmentedSetting(
                                    title = "Navigation style",
                                    options = listOf("Bottom", "Drawer", "Both"),
                                    selectedIndex = settings.navStyle.coerceIn(0, 2),
                                ) { idx -> app.settings.setNavStyle(idx) }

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
                    }

                    SettingsCategory.FEED_MEDIA -> {
                        item {
                            SettingsGroup("Feeds") {
                                SettingsSwitchRow(
                                    title = "Default Home tab: Following",
                                    subtitle = if (settings.defaultHomeFollowing) "Opens on chronological Following" else "Opens on on-device Ilay Mix",
                                    checked = settings.defaultHomeFollowing,
                                ) { following ->
                                    app.settings.update { copy(defaultHomeFollowing = following) }
                                }
                                SettingsSwitchRow(
                                    title = "Show view counts",
                                    subtitle = "Display impression counts on feed cards",
                                    checked = settings.showViewCounts,
                                ) { v -> app.settings.update { copy(showViewCounts = v) } }
                                SegmentedSetting(
                                    title = "Dim read posts",
                                    options = listOf("Off", "Text only", "Whole card"),
                                    selectedIndex = when (settings.readDim) {
                                        ReadDim.OFF -> 0
                                        ReadDim.TEXT -> 1
                                        ReadDim.CARD -> 2
                                    },
                                ) { idx ->
                                    app.settings.setReadDim(
                                        when (idx) {
                                            1 -> ReadDim.TEXT
                                            2 -> ReadDim.CARD
                                            else -> ReadDim.OFF
                                        },
                                    )
                                }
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
                                SettingsSwitchRow(
                                    title = "Open links in in-app Custom Tabs",
                                    subtitle = "Keep external articles inside Ilay for X",
                                    checked = settings.inAppBrowser,
                                ) { v -> app.settings.update { copy(inAppBrowser = v) } }
                            }
                        }
                        item {
                            SettingsGroup("Media & Data Saver") {
                                SettingsSwitchRow(
                                    title = "Gallery carousel in feeds",
                                    subtitle = "Swipeable Material 3 carousel for multi-photo posts",
                                    checked = settings.feedGalleryCarousel,
                                ) { v -> app.settings.setFeedGalleryCarousel(v) }
                                SettingsSwitchRow(
                                    title = "Blur sensitive media",
                                    subtitle = "Cover sensitive photos & videos until tapped",
                                    checked = settings.blurSensitive,
                                ) { v -> app.settings.update { copy(blurSensitive = v) } }
                                SegmentedSetting(
                                    title = "Video autoplay",
                                    options = AutoplayMode.entries.map { it.label },
                                    selectedIndex = AutoplayMode.entries.indexOf(autoplayMode(settings.autoplayMedia, settings.autoplayWifiOnly)),
                                ) { idx -> app.settings.setAutoplayMode(AutoplayMode.entries[idx]) }
                                SettingsSwitchRow(
                                    title = "Loop videos",
                                    subtitle = "Continuously replay regular videos (GIFs always loop)",
                                    checked = settings.loopVideos,
                                ) { v -> app.settings.setLoopVideos(v) }
                                SettingsSwitchRow(
                                    title = "Data saver",
                                    subtitle = "Lower image, thumbnail, avatar & video resolutions",
                                    checked = settings.dataSaver,
                                ) { v -> app.settings.setDataSaver(v) }
                                SettingsSwitchRow(
                                    title = "Mark read on scroll",
                                    subtitle = "Record posts as read once you scroll past them",
                                    checked = settings.markReadOnScroll,
                                ) { v -> app.settings.setMarkReadOnScroll(v) }
                                SettingsSwitchRow(
                                    title = "Hide read posts",
                                    subtitle = "Skip already-viewed posts in feeds",
                                    checked = settings.hideReadPosts,
                                ) { v -> app.settings.setHideReadPosts(v) }
                                SegmentedSetting(
                                    title = "Browse media filter",
                                    options = BrowseMediaKind.entries.map { it.label },
                                    selectedIndex = BrowseMediaKind.entries.indexOf(settings.browseMediaKind),
                                ) { idx -> app.settings.setBrowseMediaKind(BrowseMediaKind.entries[idx]) }
                                MediaFolderSettingRow()
                            }
                        }
                    }

                    SettingsCategory.GESTURES -> {
                        item {
                            SettingsGroup("Swipe Actions") {
                                SettingsSwitchRow(
                                    title = "Swipe actions on posts",
                                    subtitle = "Swipe left or right on any card to act quickly",
                                    checked = settings.swipeActions,
                                ) { v -> app.settings.update { copy(swipeActions = v) } }
                                if (settings.swipeActions) {
                                    PickerDialogRow(
                                        title = "Swipe right action",
                                        valueLabel = settings.swipePostStart.label,
                                        options = SwipeAction.entries.map { it.label to "" },
                                        selectedIndex = SwipeAction.entries.indexOf(settings.swipePostStart),
                                    ) { idx -> app.settings.setSwipeAction("x_swipePostStart", SwipeAction.entries[idx]) }

                                    PickerDialogRow(
                                        title = "Swipe left action",
                                        valueLabel = settings.swipePostEnd.label,
                                        options = SwipeAction.entries.map { it.label to "" },
                                        selectedIndex = SwipeAction.entries.indexOf(settings.swipePostEnd),
                                    ) { idx -> app.settings.setSwipeAction("x_swipePostEnd", SwipeAction.entries[idx]) }
                                }
                            }
                        }
                        item {
                            SettingsGroup("Floating Action Button") {
                                PickerDialogRow(
                                    title = "Home floating button",
                                    valueLabel = settings.homeFab.label,
                                    options = HomeFab.entries.map { it.label to "" },
                                    selectedIndex = HomeFab.entries.indexOf(settings.homeFab),
                                ) { idx -> app.settings.setHomeFab(HomeFab.entries[idx]) }
                                SettingsSwitchRow(
                                    title = "Hide floating button on scroll",
                                    subtitle = "Hide completely instead of folding to an icon",
                                    checked = settings.fabHideOnScroll,
                                ) { v -> app.settings.setFabHideOnScroll(v) }
                            }
                        }
                        item {
                            SettingsGroup("Thread & Reply Controls") {
                                PickerDialogRow(
                                    title = "Reply swipe right",
                                    valueLabel = settings.swipeCommentStart.label,
                                    options = SwipeAction.entries.map { it.label to "" },
                                    selectedIndex = SwipeAction.entries.indexOf(settings.swipeCommentStart),
                                ) { idx -> app.settings.setSwipeAction("x_swipeCommentStart", SwipeAction.entries[idx]) }
                                PickerDialogRow(
                                    title = "Reply swipe left",
                                    valueLabel = settings.swipeCommentEnd.label,
                                    options = SwipeAction.entries.map { it.label to "" },
                                    selectedIndex = SwipeAction.entries.indexOf(settings.swipeCommentEnd),
                                ) { idx -> app.settings.setSwipeAction("x_swipeCommentEnd", SwipeAction.entries[idx]) }
                                SettingsSwitchRow(
                                    title = "Tap reply to collapse",
                                    subtitle = "Tap any reply row to fold or expand its branch",
                                    checked = settings.tapToCollapse,
                                ) { v -> app.settings.setTapToCollapse(v) }
                                SettingsSwitchRow(
                                    title = "Collapse top-level branches",
                                    subtitle = "Open threads with reply branches folded by default",
                                    checked = settings.collapseTopLevel,
                                ) { v -> app.settings.setCollapseTopLevel(v) }
                                SettingsSwitchRow(
                                    title = "Volume key navigation",
                                    subtitle = "Use Volume Up / Down to jump between reply branches",
                                    checked = settings.volumeKeyNavigation,
                                ) { v -> app.settings.setVolumeKeyNavigation(v) }
                                SegmentedSetting(
                                    title = "Thread jump bar position",
                                    options = ThreadFabPosition.entries.map { it.label },
                                    selectedIndex = ThreadFabPosition.entries.indexOf(settings.threadFabPosition),
                                ) { idx -> app.settings.setThreadFabPosition(ThreadFabPosition.entries[idx]) }
                                SettingsSwitchRow(
                                    title = "Hide thread jump bar on scroll",
                                    subtitle = "Fade out while scrolling replies",
                                    checked = settings.threadButtonsHideOnScroll,
                                ) { v -> app.settings.setThreadButtonsHideOnScroll(v) }
                            }
                        }
                        item {
                            SettingsGroup("Customize Navigation") {
                                SettingsActionRow(
                                    title = "Side bar entries",
                                    subtitle = "Reorder or hide items in the side drawer",
                                    icon = Icons.Rounded.Tune,
                                    tag = "settings_sidebar_items",
                                ) { showSideBarItems() }
                                SettingsActionRow(
                                    title = "Explore sections",
                                    subtitle = "Reorder or hide sections on the Explore tab",
                                    icon = Icons.Rounded.DynamicFeed,
                                    tag = "settings_explore_sections",
                                ) { showExploreSections() }
                            }
                        }
                    }

                    SettingsCategory.MIX_FILTERS -> {
                        item {
                            SettingsGroup("Ranking & Filters") {
                                SettingsActionRow(
                                    title = "Manage Ilay Mix (For You)",
                                    subtitle = "On-device learned authors, keywords & reset controls",
                                    icon = Icons.Rounded.AutoAwesome,
                                    tag = "settings_manage_for_you",
                                ) { nav.push(Route.ManageForYou) }
                                SettingsActionRow(
                                    title = "Content Filters",
                                    subtitle = "Muted words, @accounts, #hashtags & promoted posts",
                                    icon = Icons.Rounded.FilterAlt,
                                    tag = "settings_content_filters",
                                ) { nav.push(Route.ContentFilters) }
                            }
                        }
                    }

                    SettingsCategory.NOTIF_AI -> {
                        item {
                            SettingsGroup("Notifications") {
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
                        item {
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
                        item {
                            SettingsGroup("Daily Digest") {
                                SegmentedSetting(
                                    title = "Digest order",
                                    options = listOf("Default", "Newest", "Popular"),
                                    selectedIndex = settings.digestOrder.coerceIn(0, 2),
                                ) { idx -> app.settings.setDigestOrder(idx) }
                                SettingsSwitchRow(
                                    title = "Show read posts in Digest",
                                    subtitle = "Include already-viewed posts inside Daily Digest",
                                    checked = settings.digestShowRead,
                                ) { v -> app.settings.setDigestShowRead(v) }
                                SettingsSwitchRow(
                                    title = "Swipe actions in Digest",
                                    subtitle = "Allow swiping cards inside Daily Digest",
                                    checked = settings.digestSwipe,
                                ) { v -> app.settings.setDigestSwipe(v) }
                            }
                        }
                    }

                    SettingsCategory.DATA_HEALTH -> {
                        item {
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
                        item {
                            val ctx = LocalContext.current
                            var photoUsedMb by remember { mutableStateOf<Double?>(null) }
                            var videoUsedMb by remember { mutableStateOf<Double?>(null) }
                            var cacheTick by remember { mutableStateOf(0) }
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
                                        photoUsedMb?.let { append("Using %.1f MB of ".format(it)) }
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
                                        videoUsedMb?.let { append("Using %.1f MB of ".format(it)) }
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
                                            runCatching { loader.diskCache?.clear() }
                                            runCatching { clearVideoCache(ctx) }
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
                        item {
                            SettingsGroup("Backup") {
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
                            }
                        }
                    }

                    SettingsCategory.PRIVACY_ABOUT -> {
                        item {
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
                                ) { v -> app.settings.update { copy(appLock = v) } }
                                SettingsSwitchRow(
                                    title = "Install updates in app",
                                    subtitle = "Download APK directly and launch Android's installer",
                                    checked = settings.installUpdatesInApp,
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
                                    headlineContent = { Text("Ilay for X") },
                                    supportingContent = { Text("Version ${XConstants.APP_VERSION} · 100% Direct First-Party X Engine · Zero Telemetry") },
                                    leadingContent = { Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.primary) },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                )
                            }
                        }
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

@Composable
private fun SettingsBloomSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    borderAlpha: Float,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = cs.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .testTag("settings_search_field"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = "Search any setting (AMOLED, swipe, cache…)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = cs.onSurface),
                    cursorBrush = SolidColor(cs.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.testTag("settings_search_clear"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear search",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsSearchResultRow(
    entry: SettingSearchEntry,
    badgeBg: Color,
    badgeFg: Color,
    borderAlpha: Float,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = Modifier
            .fillMaxWidth()
            .groupRowClip(first = first, last = last)
            .clickable(onClick = onClick)
            .testTag("settings_search_result_${entry.id}"),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(entry.category.icon, null, tint = badgeFg, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = CircleShape,
                color = cs.surfaceContainerHighest,
            ) {
                Text(
                    text = entry.category.title.substringBefore(" "),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun CategoryRow(
    title: String,
    subtitle: String,
    summaryPill: String,
    highlightPill: Boolean,
    icon: ImageVector,
    badgeBg: Color,
    badgeFg: Color,
    borderAlpha: Float,
    first: Boolean,
    last: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = Modifier
            .fillMaxWidth()
            .groupRowClip(first = first, last = last)
            .clickable(onClick = onClick)
            .testTag(tag),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = badgeFg, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (summaryPill.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = CircleShape,
                    color = if (highlightPill) cs.primaryContainer else cs.surfaceContainerHigh,
                ) {
                    Text(
                        text = summaryPill,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (highlightPill) FontWeight.Bold else FontWeight.Medium,
                        color = if (highlightPill) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                null,
                tint = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val borderAlpha = if (cs.surface.luminance() < 0.5f) 0.24f else 0.14f
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(width = 4.dp, height = 14.dp)
                        .clip(CircleShape)
                        .background(cs.primary),
                )
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SegmentedSetting(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val view = rememberView()
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { idx, label ->
                SegmentedButton(
                    selected = idx == selectedIndex,
                    onClick = {
                        Haptics.selection(view)
                        onSelect(idx)
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = options.size),
                    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
        }
    }
}

@Composable
private fun SliderSetting(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Surface(shape = CircleShape, color = cs.secondaryContainer) {
                Text(
                    text = "${(value * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
        Slider(value = value, onValueChange = onValueChange, valueRange = range)
    }
}

@Composable
private fun PickerDialogRow(
    title: String,
    valueLabel: String,
    options: List<Pair<String, String>>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val view = rememberView()
    var open by remember { mutableStateOf(false) }
    val showAsPill = valueLabel.length <= 22
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = if (!showAsPill) {
            { Text(valueLabel, color = cs.onSurfaceVariant) }
        } else {
            null
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showAsPill) {
                    Surface(shape = CircleShape, color = cs.secondaryContainer) {
                        Text(
                            text = valueLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable {
            Haptics.selection(view)
            open = true
        },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text(title, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    options.forEachIndexed { idx, (label, desc) ->
                        val selected = idx == selectedIndex
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) cs.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                                .selectable(selected = selected, role = Role.RadioButton) {
                                    Haptics.selection(view)
                                    onSelect(idx)
                                    open = false
                                }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                                if (desc.isNotBlank()) {
                                    Text(desc, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) { Text("Close") }
            },
        )
    }
}

@Composable
private fun AppIconPickerRow(
    selected: AppIcon,
    onSelect: (AppIcon) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val view = rememberView()
    var open by remember { mutableStateOf(false) }

    ListItem(
        headlineContent = { Text("App icon", fontWeight = FontWeight.Medium) },
        supportingContent = { Text("${selected.label} launcher icon", color = cs.onSurfaceVariant) },
        leadingContent = { AppIconPreview(selected, 38.dp) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(shape = CircleShape, color = cs.secondaryContainer) {
                    Text(
                        text = selected.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSecondaryContainer,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .clickable {
                Haptics.selection(view)
                open = true
            }
            .testTag("settings_app_icon_row"),
    )

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Choose app icon", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "Updates the launcher icon on your home screen. Some launchers take a moment to refresh.",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    AppIcon.entries.chunked(3).forEach { row ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { option ->
                                val isCurrent = option == selected
                                Surface(
                                    shape = RoundedCornerShape(20.dp),
                                    color = if (isCurrent) cs.primaryContainer else cs.surfaceContainerHigh,
                                    border = BorderStroke(
                                        width = if (isCurrent) 1.5.dp else 0.75.dp,
                                        color = if (isCurrent) cs.primary else cs.outlineVariant.copy(alpha = 0.35f),
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(20.dp))
                                        .selectable(selected = isCurrent, role = Role.RadioButton) {
                                            Haptics.selection(view)
                                            if (option != selected) onSelect(option)
                                            open = false
                                        }
                                        .testTag("app_icon_option_${option.key}"),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.BottomEnd) {
                                            AppIconPreview(option, 52.dp)
                                            if (isCurrent) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = "Selected",
                                                    tint = cs.primary,
                                                    modifier = Modifier
                                                        .size(18.dp)
                                                        .clip(CircleShape)
                                                        .background(cs.surface),
                                                )
                                            }
                                        }
                                        Text(
                                            text = option.label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isCurrent) cs.onPrimaryContainer else cs.onSurface,
                                            maxLines = 1,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) { Text("Close") }
            },
        )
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
    val cs = MaterialTheme.colorScheme
    val view = rememberView()
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(subtitle, color = cs.onSurfaceVariant) },
        leadingContent = {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = cs.primary, modifier = Modifier.size(19.dp))
            }
        },
        trailingContent = {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier
            .clickable {
                Haptics.selection(view)
                onClick()
            }
            .testTag(tag),
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val view = rememberView()
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(subtitle, color = cs.onSurfaceVariant) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                thumbContent = switchThumb(checked),
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.toggleable(
            value = checked,
            role = Role.Switch,
            onValueChange = {
                Haptics.selection(view)
                onCheckedChange(it)
            },
        ),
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

private fun dirSizeBytes(dir: File): Long {
    if (!dir.exists()) return 0L
    var total = 0L
    dir.walkTopDown().forEach { f ->
        if (f.isFile) total += f.length()
    }
    return total
}

internal fun formatCacheCapMb(mb: Int): String =
    if (mb >= 1024 && mb % 1024 == 0) "${mb / 1024} GB" else "$mb MB"

