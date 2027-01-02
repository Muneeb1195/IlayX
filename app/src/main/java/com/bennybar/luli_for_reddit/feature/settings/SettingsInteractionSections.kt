package com.bennybar.luli_for_reddit.feature.settings

import android.Manifest
import android.os.Build
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.inbox.InboxNotifications
import com.bennybar.luli_for_reddit.nav.AppNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.HomeFab
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.SwipeAction
import com.bennybar.luli_for_reddit.settings.ThreadFabPosition

/** Settings › Gestures & Controls subpage sections. */
internal fun LazyListScope.gesturesSettingsSection(settings: Settings) {
    item(key = "gestures_swipes") {
        SettingsGroup("Swipe Actions") {
            SettingsSwitchRow(
                title = "Swipe actions on posts",
                subtitle = "Swipe left or right on any card to act quickly",
                checked = settings.swipeActions,
                tag = "settings_swipe_actions_switch",
            ) { v -> app.settings.setSwipeActions(v) }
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
    item(key = "gestures_fab") {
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
                tag = "settings_fab_hide_on_scroll_switch",
            ) { v -> app.settings.setFabHideOnScroll(v) }
        }
    }
    item(key = "gestures_threads") {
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
                tag = "settings_tap_to_collapse_switch",
            ) { v -> app.settings.setTapToCollapse(v) }
            SettingsSwitchRow(
                title = "Collapse top-level branches",
                subtitle = "Open threads with reply branches folded by default",
                checked = settings.collapseTopLevel,
                tag = "settings_collapse_top_level_switch",
            ) { v -> app.settings.setCollapseTopLevel(v) }
            SettingsSwitchRow(
                title = "Volume key navigation",
                subtitle = "Use Volume Up / Down to jump between reply branches",
                checked = settings.volumeKeyNavigation,
                tag = "settings_volume_key_nav_switch",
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
                tag = "settings_thread_buttons_hide_switch",
            ) { v -> app.settings.setThreadButtonsHideOnScroll(v) }
        }
    }
    item(key = "gestures_navigation") {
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

/** Settings › Ilay Mix & Filters subpage sections. */
internal fun LazyListScope.mixAndFiltersSettingsSection(nav: AppNavigator) {
    item(key = "mix_filters") {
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

/** Settings › Notifications & AI subpage sections. */
internal fun LazyListScope.notificationsAndAiSettingsSection(
    settings: Settings,
    showAiDialog: Boolean,
    onOpenAiDialog: () -> Unit,
    onRequestNotificationPermission: (String) -> Unit,
) {
    item(key = "notif_inbox") {
        SettingsGroup("Notifications") {
            SettingsSwitchRow(
                title = "Background X notifications",
                subtitle = "Periodically check for new mentions & replies",
                checked = settings.notifyInbox,
                tag = "settings_notify_inbox_switch",
            ) { enabled ->
                if (enabled && Build.VERSION.SDK_INT >= 33) {
                    onRequestNotificationPermission(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    app.settings.setNotifyInbox(enabled)
                    InboxNotifications.syncSchedule(app.context, app.settings.value)
                }
            }
        }
    }
    item(key = "notif_ai") {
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
            ) { onOpenAiDialog() }
            SettingsSwitchRow(
                title = "Prefer X native translation",
                subtitle = "Use X's built-in translation first, falling back to on-device / AI",
                checked = settings.preferXNativeTranslate,
                tag = "settings_prefer_x_translate_switch",
            ) { v -> app.settings.update { copy(preferXNativeTranslate = v) } }
        }
    }
    item(key = "notif_digest") {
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
                tag = "settings_digest_show_read_switch",
            ) { v -> app.settings.setDigestShowRead(v) }
            SettingsSwitchRow(
                title = "Swipe actions in Digest",
                subtitle = "Allow swiping cards inside Daily Digest",
                checked = settings.digestSwipe,
                tag = "settings_digest_swipe_switch",
            ) { v -> app.settings.setDigestSwipe(v) }
        }
    }
}
