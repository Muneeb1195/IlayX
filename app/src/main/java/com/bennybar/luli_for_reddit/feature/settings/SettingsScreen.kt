package com.bennybar.luli_for_reddit.feature.settings

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.media.clearVideoCache
import kotlinx.coroutines.Dispatchers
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
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberPageHeader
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
import com.bennybar.luli_for_reddit.ui.AppIconPreview
import com.bennybar.luli_for_reddit.ui.groupRowClip
import kotlinx.coroutines.launch

private enum class SettingsCategory(val title: String, val subtitle: String, val icon: ImageVector) {
    APPEARANCE("Appearance", "Live preview, Calm / Cards / Compact, colors & fonts", Icons.Rounded.Palette),
    FEED_MEDIA("Feed & Media", "Gallery carousel, autoplay, Data Saver & timelines", Icons.Rounded.DynamicFeed),
    GESTURES("Gestures & Controls", "Swipe actions & floating action button", Icons.Rounded.TouchApp),
    MIX_FILTERS("Ilay Mix & Filters", "On-device For You ranking & muted words/tags", Icons.Rounded.Tune),
    NOTIF_AI("Notifications & AI", "Background alerts, AI summaries & translation", Icons.Rounded.AutoAwesome),
    DATA_HEALTH("Data, Backup & X Health", "Endpoint diagnostics, backup & cache", Icons.Rounded.HealthAndSafety),
    PRIVACY_ABOUT("Privacy & About", "App lock, updates & version info", Icons.Rounded.Info),
}

/**
 * Organized Bloom Settings Hub modeled on original Ilay for Reddit:
 * a clean category list with tinted circular icons opening focused sub-pages.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val diagnostics by app.endpointRegistry.diagnostics.collectAsStateWithLifecycle()
    val rateLimit by app.rateLimit.collectAsStateWithLifecycle()

    var activeCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val activeCategory = activeCategoryName?.let { n -> SettingsCategory.entries.firstOrNull { it.name == n } }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showAiDialog by remember { mutableStateOf(false) }
    var refreshingEndpoints by remember { mutableStateOf(false) }

    BackHandler(enabled = activeCategory != null) { activeCategoryName = null }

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

    val hubListState = rememberLazyListState()
    val hubCollapsing = rememberPageHeader(hubListState)
    val subListState = rememberLazyListState()

    Scaffold(
        topBar = {
            if (activeCategory == null) {
                BloomTopBar("Settings", collapsing = hubCollapsing)
            } else {
                BloomTopBar(
                    title = activeCategory.title,
                    navigation = {
                        IconButton(onClick = { activeCategoryName = null }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Settings")
                        }
                    },
                )
            }
        },
        modifier = if (activeCategory == null) Modifier.collapsingHeader(hubCollapsing) else Modifier,
    ) { pad ->
        if (activeCategory == null) {
            val cs = MaterialTheme.colorScheme
            val iconTints = listOf(
                cs.primaryContainer to cs.onPrimaryContainer,
                cs.secondaryContainer to cs.onSecondaryContainer,
                cs.tertiaryContainer to cs.onTertiaryContainer,
                cs.primaryContainer to cs.onPrimaryContainer,
                cs.secondaryContainer to cs.onSecondaryContainer,
                cs.tertiaryContainer to cs.onTertiaryContainer,
                cs.surfaceContainerHighest to cs.onSurfaceVariant,
            )
            LazyColumn(
                state = hubListState,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxSize().padding(pad),
            ) {
                item(key = "settings_search") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search settings") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    )
                }
                item(key = "categories") {
                    val q = searchQuery.trim().lowercase()
                    val filtered = SettingsCategory.entries.filter {
                        q.isBlank() || it.title.lowercase().contains(q) || it.subtitle.lowercase().contains(q)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        filtered.forEachIndexed { idx, cat ->
                            val (bg, fg) = iconTints[SettingsCategory.entries.indexOf(cat) % iconTints.size]
                            val first = idx == 0
                            val last = idx == filtered.lastIndex
                            val subtitle = if (cat == SettingsCategory.PRIVACY_ABOUT) {
                                "App lock, updates & v${XConstants.APP_VERSION}"
                            } else {
                                cat.subtitle
                            }
                            CategoryRow(
                                title = cat.title,
                                subtitle = subtitle,
                                icon = cat.icon,
                                badgeBg = bg,
                                badgeFg = fg,
                                first = first,
                                last = last,
                                tag = "settings_cat_${cat.name.lowercase()}",
                                onClick = { activeCategoryName = cat.name },
                            )
                        }
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(pad)) {
                if (activeCategory == SettingsCategory.APPEARANCE) {
                    Box(Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 6.dp)) {
                        AppearancePreview()
                    }
                }
                LazyColumn(
                    state = subListState,
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    when (activeCategory) {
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
                                    SettingsSwitchRow(
                                        title = "Separate dark mode colors",
                                        subtitle = "Choose a distinct palette and seed color in dark mode",
                                        checked = settings.separateDarkColors,
                                    ) { v -> app.settings.setSeparateDarkColors(v) }
                                    PickerDialogRow(
                                        title = "App icon",
                                        valueLabel = AppIcon.parse(settings.appIcon).label,
                                        options = AppIcon.entries.map { it.label to "" },
                                        selectedIndex = AppIcon.entries.indexOf(AppIcon.parse(settings.appIcon)),
                                    ) { idx ->
                                        val chosen = AppIcon.entries[idx]
                                        app.settings.setAppIcon(chosen.key)
                                        AppIcon.apply(app.context, chosen)
                                    }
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
                            val updateState by app.updater.state.collectAsStateWithLifecycle()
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

    if (showAiDialog) {
        AiConfigDialog(onDismiss = { showAiDialog = false })
    }
}

@Composable
private fun CategoryRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    badgeBg: Color,
    badgeFg: Color,
    first: Boolean,
    last: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                Modifier.size(40.dp).clip(CircleShape).background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, tint = badgeFg, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SegmentedSetting(
    title: String,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            options.forEachIndexed { idx, label ->
                SegmentedButton(
                    selected = idx == selectedIndex,
                    onClick = { onSelect(idx) },
                    shape = SegmentedButtonDefaults.itemShape(index = idx, count = options.size),
                    label = { Text(label, maxLines = 1) },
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text("${(value * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    var open by remember { mutableStateOf(false) }
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(valueLabel) },
        trailingContent = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(title) },
            text = {
                Column {
                    options.forEachIndexed { idx, (label, desc) ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelect(idx)
                                    open = false
                                }
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = idx == selectedIndex, onClick = {
                                onSelect(idx)
                                open = false
                            })
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                if (desc.isNotBlank()) {
                                    Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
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
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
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

