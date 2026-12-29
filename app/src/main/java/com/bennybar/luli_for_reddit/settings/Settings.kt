package com.bennybar.luli_for_reddit.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material.icons.outlined.ViewDay
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.CalendarViewDay
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Spa
import androidx.compose.material.icons.rounded.TableRows
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import com.bennybar.luli_for_reddit.feature.post.SummaryPrompt

enum class AppFont(val key: String, val label: String, val description: String) {
    ROBOTO("roboto", "Default", "Your phone's own font"),
    GOOGLE_SANS("googlesans", "Google Sans", "Clean, modern geometric sans"),
    GOOGLE_SANS_FLEX("googlesansflex", "Google Sans Flex", "Material 3 Expressive: rounded titles, crisp reading text"),
    JAKARTA("jakarta", "Plus Jakarta Sans", "Rounder body with Unbounded headlines");

    companion object {
        fun parse(key: String?, fallback: AppFont) = entries.firstOrNull { it.key == key } ?: fallback
    }
}

enum class AutoplayMode(val label: String) { OFF("Off"), WIFI("On Wi-Fi only"), ALWAYS("Always") }

fun autoplayMode(media: Boolean, wifiOnly: Boolean) = when {
    !media -> AutoplayMode.OFF
    wifiOnly -> AutoplayMode.WIFI
    else -> AutoplayMode.ALWAYS
}

fun autoplayAllowed(mode: AutoplayMode, unmetered: Boolean) =
    mode == AutoplayMode.ALWAYS || (mode == AutoplayMode.WIFI && unmetered)

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
}

enum class PaletteStyle(val label: String) {
    TONAL_SPOT("Tonal spot"),
    EXPRESSIVE("Expressive"),
    VIBRANT("Vibrant"),
    FRUIT_SALAD("Fruit salad"),
    RAINBOW("Rainbow"),
    NEUTRAL("Neutral"),
    MONOCHROME("Monochrome"),
}

enum class HeaderHeight(val label: String, val description: String) {
    FOLDED("Folded", "Always compact top bar"),
    MEDIUM("Medium", "Expressive title below actions"),
    TALL("Tall", "Extra breathing room above the title"),
}

enum class CornerRoundness(val label: String, val description: String, val factor: Float) {
    ROUND("Round", "Soft, expressive Bloom corners", 1f),
    MEDIUM("Medium", "Moderately rounded", 0.6f),
    SMALL("Small", "Subtle rounding", 0.3f),
    SQUARE("Square", "Sharp corners", 0f),
}

enum class ReadDim { OFF, CARD, TEXT }

enum class HomeFab(val label: String) {
    OFF("Off"),
    NEW_POST("New post"),
    SEARCH("Search"),
    SCROLL_TOP("Scroll to top"),
    REFRESH("Refresh"),
}

enum class BrowseMediaKind(val label: String) {
    ALL("All media"),
    IMAGES("Images"),
    VIDEOS("Videos & GIFs"),
}

enum class ThreadFabPosition(val label: String) {
    LEFT("Left"),
    MIDDLE("Middle"),
    RIGHT("Right"),
}

enum class CommentStyle(val label: String) {
    SAME("Same as posts"),
    CARDS("Cards"),
    CALM("Calm"),
}

enum class PostDisplay(val label: String, val icon: ImageVector) {
    LARGE("Classic", Icons.Outlined.ViewAgenda),
    CARD("Cards", Icons.Rounded.CalendarViewDay),
    MINI("Mini cards", Icons.AutoMirrored.Rounded.ViewList),
    CALM("Calm", Icons.Rounded.Spa),
    CALM_CARDS("Calm cards", Icons.Outlined.Spa),
    COMPACT("Compact", Icons.Rounded.TableRows),
    COMPACT_CARDS("Compact cards", Icons.Outlined.ViewDay),
    ;

    val isCalm: Boolean get() = this == CALM || this == CALM_CARDS
    val readToggleOnCard: Boolean get() = this == LARGE || this == CARD || this == MINI

    companion object {
        /** Parse from persisted enum name, falling back to legacy 3-item ordinal (0=CALM, 1=CARD, 2=COMPACT). */
        fun fromStored(name: String?, legacyOrdinal: Int?): PostDisplay {
            if (!name.isNullOrBlank()) {
                entries.firstOrNull { it.name == name }?.let { return it }
            }
            return when (legacyOrdinal) {
                0 -> CALM
                1 -> CARD
                2 -> COMPACT
                else -> CALM
            }
        }
    }
}

enum class SwipeAction(val key: String, val label: String, val icon: ImageVector) {
    NONE("none", "Nothing", Icons.Rounded.Block),
    LIKE("like", "Like", Icons.Rounded.Favorite),
    REPOST("repost", "Repost", Icons.Rounded.Repeat),
    BOOKMARK("bookmark", "Bookmark", Icons.Rounded.Bookmark),
    REPLY("reply", "Reply", Icons.AutoMirrored.Rounded.Reply),
    COLLAPSE("collapse", "Collapse", Icons.Rounded.UnfoldLess),
    TRANSLATE("translate", "Translate", Icons.Rounded.Translate);

    companion object {
        fun parse(key: String?, fallback: SwipeAction) = entries.firstOrNull { it.key == key } ?: fallback
    }
}

@Immutable
data class Settings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val amoled: Boolean = false,
    val useDynamicColor: Boolean = false,
    val paletteStyle: PaletteStyle = PaletteStyle.EXPRESSIVE,
    val appFont: AppFont = AppFont.GOOGLE_SANS,
    val seedColor: Long = DEFAULT_SEED,
    val customSeedColor: Long? = null,
    val separateDarkColors: Boolean = false,
    val darkUseDynamicColor: Boolean = false,
    val darkPaletteStyle: PaletteStyle = PaletteStyle.EXPRESSIVE,
    val darkSeedColor: Long = DEFAULT_SEED,
    val cornerRoundness: CornerRoundness = CornerRoundness.ROUND,
    val commentCornerRoundness: CornerRoundness = CornerRoundness.ROUND,
    val postDisplay: PostDisplay = PostDisplay.CALM,
    val miniThumbLeft: Boolean = false,
    val voteGlow: Boolean = true,
    val postTextLines: Int = 0, // 0 = layout default
    val postTitleWeight: Int = 0, // 0 = layout default, 1 = bold, 2 = regular
    val markReadOnScroll: Boolean = false,
    val hideReadPosts: Boolean = false,
    val commentStyle: CommentStyle = CommentStyle.SAME,
    val commentTextScale: Double = 1.0,
    val commentAvatars: Boolean = true,
    val tapToCollapse: Boolean = true,
    val collapseTopLevel: Boolean = false,
    val volumeKeyNavigation: Boolean = false,
    val swipeCommentStart: SwipeAction = SwipeAction.LIKE,
    val swipeCommentEnd: SwipeAction = SwipeAction.COLLAPSE,
    val threadFabPosition: ThreadFabPosition = ThreadFabPosition.RIGHT,
    val threadButtonsHideOnScroll: Boolean = true,
    val browseMediaKind: BrowseMediaKind = BrowseMediaKind.ALL,
    val checkUpdates: Boolean = true,
    val installUpdatesInApp: Boolean = true,
    val headerHeight: HeaderHeight = HeaderHeight.MEDIUM,
    val inAppBrowser: Boolean = true,
    val dataSaver: Boolean = false,
    val blurSensitive: Boolean = true,
    val swipeActions: Boolean = true,
    val swipePostStart: SwipeAction = SwipeAction.LIKE,
    val swipePostEnd: SwipeAction = SwipeAction.BOOKMARK,
    val dimRead: Boolean = false,
    val dimReadTextOnly: Boolean = true,
    val trackHistory: Boolean = true,
    val saveSearchHistory: Boolean = true,
    val newPostsPill: Boolean = true,
    val showRecentlyVisited: Boolean = true,
    val appLock: Boolean = false,
    val defaultHomeFollowing: Boolean = false,
    val textScale: Double = 1.0,
    val postTextScale: Double = 1.0,
    val autoplayMedia: Boolean = true,
    val autoplayWifiOnly: Boolean = false,
    val autoplaySound: Boolean = false,
    val feedGalleryCarousel: Boolean = true,
    val viewerMuted: Boolean = false,
    val viewerControlsHidden: Boolean = false,
    val loopVideos: Boolean = false,
    val imageCacheMb: Int = 512,
    val videoCacheMb: Int = 200,
    val notifyInbox: Boolean = false,
    val inboxCheckMinutes: Int = 15,
    val homeFab: HomeFab = HomeFab.NEW_POST,
    val fabHideOnScroll: Boolean = false,
    val navLabels: Boolean = true,
    val navStyle: Int = 0, // 0 bottom pill bar, 1 side drawer, 2 both
    val navOutline: Boolean = true,
    val backScrollsToTop: Boolean = true,
    val backLeavesApp: Boolean = false,
    val sideBarItems: List<SideBarEntry> = SideBarItem.parse(null),
    val exploreSections: List<ExploreEntry> = ExploreSection.parse(null),
    // Translation
    val autoTranslate: Boolean = false,
    val translateSecondLanguage: String = "",
    val translateService: String = "openai", // "openai" | "azure" | "deepl"
    val azureRegion: String = "",
    // Daily Digest
    val digestEnabled: Boolean = true,
    val digestSize: Int = 1, // 0 Brief, 1 Standard, 2 Full
    val digestAi: Boolean = false,
    val digestOverview: Boolean = true,
    val digestNotify: Boolean = false,
    val digestTime: Int = 480, // 08:00 local
    val digestLanguage: String? = null,
    val digestOrder: Int = 0, // 0 default, 1 newest, 2 most popular
    val digestShowRead: Boolean = false,
    val digestSwipe: Boolean = true,
    // AI Summaries & Ask
    val aiModel: String = "gpt-5.4-mini",
    val aiSummaryStyle: Int = 1,
    val aiPrompts: List<SummaryPrompt> = emptyList(),
    val aiSummaryPrompt: String = "",
    val aiSummaryLanguage: String = "",
    val aiMaxChars: Int = 100_000,
    val aiUseCustomUrl: Boolean = false,
    val aiBaseUrl: String = "https://api.openai.com",
    // App Icon
    val appIcon: String = "violet",
    // X-specific feed, pinning & cache controls
    val pinnedListIds: List<String> = emptyList(),
    val pinnedListNames: Map<String, String> = emptyMap(),
    val pinnedCommunityIds: List<String> = emptyList(),
    val pinnedCommunityNames: Map<String, String> = emptyMap(),
    val showViewCounts: Boolean = true,
    val hidePromoted: Boolean = true,
    val preferXNativeTranslate: Boolean = true,
    val offlineCache: Boolean = true,
) {
    val defaultHomeTab: Int get() = if (defaultHomeFollowing) 1 else 0
    val blurSensitiveMedia: Boolean get() = blurSensitive
    val swipeActionsEnabled: Boolean get() = swipeActions
    val inboxNotifications: Boolean get() = notifyInbox
    val inboxPollMinutes: Int get() = inboxCheckMinutes

    companion object {
        const val DEFAULT_SEED: Long = 0xFF6750A4
    }
}

data class ColorChoice(val useDynamicColor: Boolean, val seedColor: Long, val paletteStyle: PaletteStyle)

fun Settings.colorChoice(dark: Boolean): ColorChoice =
    if (dark && separateDarkColors) ColorChoice(darkUseDynamicColor, darkSeedColor, darkPaletteStyle)
    else ColorChoice(useDynamicColor, seedColor, paletteStyle)

val Settings.readDim: ReadDim
    get() = if (!dimRead) ReadDim.OFF else if (dimReadTextOnly) ReadDim.TEXT else ReadDim.CARD

val Settings.commentsCalm: Boolean
    get() = when (commentStyle) {
        CommentStyle.SAME -> postDisplay.isCalm
        CommentStyle.CALM -> true
        CommentStyle.CARDS -> false
    }
