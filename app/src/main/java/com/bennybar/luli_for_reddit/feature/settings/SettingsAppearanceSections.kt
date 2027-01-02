package com.bennybar.luli_for_reddit.feature.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Palette
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.AppIcon
import com.bennybar.luli_for_reddit.feature.media.MediaFolderSettingRow
import com.bennybar.luli_for_reddit.nav.AppNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.AppFont
import com.bennybar.luli_for_reddit.settings.AutoplayMode
import com.bennybar.luli_for_reddit.settings.BrowseMediaKind
import com.bennybar.luli_for_reddit.settings.CommentStyle
import com.bennybar.luli_for_reddit.settings.CornerRoundness
import com.bennybar.luli_for_reddit.settings.HeaderHeight
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.settings.ReadDim
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.ThemeMode
import com.bennybar.luli_for_reddit.settings.autoplayMode
import com.bennybar.luli_for_reddit.settings.readDim

/** Settings › Appearance subpage sections. */
internal fun LazyListScope.appearanceSettingsSection(
    settings: Settings,
    nav: AppNavigator,
) {
    item(key = "appearance_layout") {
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
                    tag = "settings_mini_thumb_left_switch",
                ) { v -> app.settings.setMiniThumbLeft(v) }
            }
            SettingsSwitchRow(
                title = "Like & repost corner glow",
                subtitle = "Soft tinted glow in the top corner on engaged posts",
                checked = settings.voteGlow,
                tag = "settings_vote_glow_switch",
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
    item(key = "appearance_colors") {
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
                tag = "settings_amoled_switch",
            ) { v -> app.settings.setAmoled(v) }
            SettingsSwitchRow(
                title = "Separate dark mode colors",
                subtitle = "Choose a distinct palette and seed color in dark mode",
                checked = settings.separateDarkColors,
                tag = "settings_separate_dark_colors_switch",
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
    item(key = "appearance_replies") {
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
                tag = "settings_comment_avatars_switch",
            ) { v -> app.settings.setCommentAvatars(v) }
        }
    }
    item(key = "appearance_bars") {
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
                tag = "settings_nav_labels_switch",
            ) { v -> app.settings.setNavLabels(v) }
            SettingsSwitchRow(
                title = "Navigation bar outline",
                subtitle = "Subtle border around the floating pill bar",
                checked = settings.navOutline,
                tag = "settings_nav_outline_switch",
            ) { v -> app.settings.setNavOutline(v) }
        }
    }
}

/** Settings › Feeds & Media subpage sections. */
internal fun LazyListScope.feedAndMediaSettingsSection(settings: Settings) {
    item(key = "feed_general") {
        SettingsGroup("Feeds") {
            SettingsSwitchRow(
                title = "Default Home tab: Following",
                subtitle = if (settings.defaultHomeFollowing) "Opens on chronological Following" else "Opens on on-device Ilay Mix",
                checked = settings.defaultHomeFollowing,
                tag = "settings_default_home_following_switch",
            ) { following ->
                app.settings.setDefaultHomeFollowing(following)
            }
            SettingsSwitchRow(
                title = "Show view counts",
                subtitle = "Display impression counts on feed cards",
                checked = settings.showViewCounts,
                tag = "settings_show_view_counts_switch",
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
                tag = "settings_new_posts_pill_switch",
            ) { v -> app.settings.setNewPostsPill(v) }
            SettingsSwitchRow(
                title = "Re-tap tab scrolls to top",
                subtitle = "Jump to the top when tapping the active tab",
                checked = settings.backScrollsToTop,
                tag = "settings_back_scrolls_to_top_switch",
            ) { v -> app.settings.setBackScrollsToTop(v) }
            SettingsSwitchRow(
                title = "Open links in in-app Custom Tabs",
                subtitle = "Keep external articles inside Ilay for X",
                checked = settings.inAppBrowser,
                tag = "settings_in_app_browser_switch",
            ) { v -> app.settings.setInAppBrowser(v) }
        }
    }
    item(key = "feed_media") {
        SettingsGroup("Media & Data Saver") {
            SettingsSwitchRow(
                title = "Gallery carousel in feeds",
                subtitle = "Swipeable Material 3 carousel for multi-photo posts",
                checked = settings.feedGalleryCarousel,
                tag = "settings_gallery_carousel_switch",
            ) { v -> app.settings.setFeedGalleryCarousel(v) }
            SettingsSwitchRow(
                title = "Blur sensitive media",
                subtitle = "Cover sensitive photos & videos until tapped",
                checked = settings.blurSensitive,
                tag = "settings_blur_sensitive_switch",
            ) { v -> app.settings.setBlurSensitive(v) }
            SegmentedSetting(
                title = "Video autoplay",
                options = AutoplayMode.entries.map { it.label },
                selectedIndex = AutoplayMode.entries.indexOf(autoplayMode(settings.autoplayMedia, settings.autoplayWifiOnly)),
            ) { idx -> app.settings.setAutoplayMode(AutoplayMode.entries[idx]) }
            SettingsSwitchRow(
                title = "Loop videos",
                subtitle = "Continuously replay regular videos (GIFs always loop)",
                checked = settings.loopVideos,
                tag = "settings_loop_videos_switch",
            ) { v -> app.settings.setLoopVideos(v) }
            SettingsSwitchRow(
                title = "Data saver",
                subtitle = "Lower image, thumbnail, avatar & video resolutions",
                checked = settings.dataSaver,
                tag = "settings_data_saver_switch",
            ) { v -> app.settings.setDataSaver(v) }
            SettingsSwitchRow(
                title = "Mark read on scroll",
                subtitle = "Record posts as read once you scroll past them",
                checked = settings.markReadOnScroll,
                tag = "settings_mark_read_on_scroll_switch",
            ) { v -> app.settings.setMarkReadOnScroll(v) }
            SettingsSwitchRow(
                title = "Hide read posts",
                subtitle = "Skip already-viewed posts in feeds",
                checked = settings.hideReadPosts,
                tag = "settings_hide_read_posts_switch",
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
