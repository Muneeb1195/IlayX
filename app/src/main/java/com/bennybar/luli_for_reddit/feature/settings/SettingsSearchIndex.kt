package com.bennybar.luli_for_reddit.feature.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.ui.graphics.vector.ImageVector

internal enum class SettingsCategory(val title: String, val subtitle: String, val icon: ImageVector) {
    APPEARANCE("Appearance", "Live preview, layouts, colors & fonts", Icons.Rounded.Palette),
    FEED_MEDIA("Feed & Media", "Carousels, autoplay, Data Saver & timelines", Icons.Rounded.DynamicFeed),
    GESTURES("Gestures & Controls", "Swipe actions, FAB & thread controls", Icons.Rounded.TouchApp),
    MIX_FILTERS("Ilay Mix & Filters", "On-device For You ranking & muted filters", Icons.Rounded.Tune),
    NOTIF_AI("Notifications & AI", "Background alerts, AI summaries & translation", Icons.Rounded.AutoAwesome),
    DATA_HEALTH("Data, Backup & X Health", "GraphQL diagnostics, cache & JSON backup", Icons.Rounded.HealthAndSafety),
    PRIVACY_ABOUT("Privacy & About", "App lock, in-app updates & version info", Icons.Rounded.Info),
}

internal data class SettingSearchEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: SettingsCategory,
    val sectionIndex: Int,
    val keywords: List<String> = emptyList(),
)

/**
 * Pure-JVM indexed catalog of every individual setting across all 7 categories,
 * powering zero-latency deep search from the Settings Hub search bar.
 */
internal object SettingsSearchIndex {
    val entries: List<SettingSearchEntry> = listOf(
        // Appearance (section 0 = Layout & Typography, 1 = Colors & Theme, 2 = Replies, 3 = Bars & Navigation)
        SettingSearchEntry(
            id = "post_layout",
            title = "Post layout",
            subtitle = "Switch between Calm, Cards, Compact, Mini & gallery styles",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 0,
            keywords = listOf("calm", "card", "cards", "compact", "mini", "style", "density", "layout"),
        ),
        SettingSearchEntry(
            id = "vote_glow",
            title = "Like & repost corner glow",
            subtitle = "Soft tinted glow on engaged posts",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 0,
            keywords = listOf("glow", "like", "repost", "highlight"),
        ),
        SettingSearchEntry(
            id = "post_text_lines",
            title = "Post text lines in feed",
            subtitle = "Clamp long posts in timelines (Auto, 2, 3, 5, 10)",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 0,
            keywords = listOf("lines", "clamp", "truncate", "long", "text"),
        ),
        SettingSearchEntry(
            id = "title_weight",
            title = "Author / title weight",
            subtitle = "Adjust author name boldness on cards",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 0,
            keywords = listOf("bold", "weight", "author", "typography"),
        ),
        SettingSearchEntry(
            id = "corner_roundness",
            title = "Corner roundness",
            subtitle = "Adjust card and media corner radius",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 0,
            keywords = listOf("corners", "radius", "rounded", "square", "shape"),
        ),
        SettingSearchEntry(
            id = "app_font",
            title = "Font",
            subtitle = "Choose your reading and UI typeface",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 0,
            keywords = listOf("font", "typeface", "typography", "sans", "serif", "mono"),
        ),
        SettingSearchEntry(
            id = "text_scale",
            title = "Post & UI text size",
            subtitle = "Scale post body and interface text sizes",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 0,
            keywords = listOf("size", "scale", "bigger", "smaller", "zoom", "font"),
        ),
        SettingSearchEntry(
            id = "theme_colors",
            title = "Theme & Bloom Colors",
            subtitle = "Dynamic Material 3, Bloom palettes & custom seed colors",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 1,
            keywords = listOf("color", "palette", "dynamic", "material", "accent", "seed", "bloom"),
        ),
        SettingSearchEntry(
            id = "dark_amoled",
            title = "Dark theme & AMOLED pure black",
            subtitle = "System/Dark mode and true black OLED surfaces",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 1,
            keywords = listOf("dark", "light", "amoled", "oled", "black", "night", "theme"),
        ),
        SettingSearchEntry(
            id = "app_icon",
            title = "App icon",
            subtitle = "Switch launcher icon style",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 1,
            keywords = listOf("icon", "launcher", "logo"),
        ),
        SettingSearchEntry(
            id = "reply_style",
            title = "Reply style & avatars",
            subtitle = "Customize thread reply rails, roundness, size & avatars",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 2,
            keywords = listOf("replies", "comments", "thread", "rail", "avatars"),
        ),
        SettingSearchEntry(
            id = "nav_bar",
            title = "Bars & Navigation style",
            subtitle = "Header height, bottom pill bar, drawer, labels & outline",
            category = SettingsCategory.APPEARANCE,
            sectionIndex = 3,
            keywords = listOf("navigation", "bottom", "drawer", "bar", "header", "labels", "pill"),
        ),

        // Feed & Media (section 0 = Feeds, 1 = Media & Data Saver)
        SettingSearchEntry(
            id = "default_home",
            title = "Default Home tab: Following",
            subtitle = "Open on chronological Following or Ilay Mix",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 0,
            keywords = listOf("home", "following", "for you", "chronological", "default", "start"),
        ),
        SettingSearchEntry(
            id = "view_counts",
            title = "Show view counts",
            subtitle = "Display impression counts on feed cards",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 0,
            keywords = listOf("views", "impressions", "metrics", "counts"),
        ),
        SettingSearchEntry(
            id = "dim_read",
            title = "Dim read posts",
            subtitle = "Soften already-seen posts (Off, Text only, Whole card)",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 0,
            keywords = listOf("read", "seen", "dim", "visited", "history"),
        ),
        SettingSearchEntry(
            id = "in_app_browser",
            title = "Open links in Custom Tabs",
            subtitle = "Keep external articles inside Ilay for X",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 0,
            keywords = listOf("browser", "links", "custom tabs", "chrome", "external", "url"),
        ),
        SettingSearchEntry(
            id = "gallery_carousel",
            title = "Gallery carousel in feeds",
            subtitle = "Swipeable Material 3 carousel for multi-photo posts",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 1,
            keywords = listOf("gallery", "carousel", "photos", "images", "grid"),
        ),
        SettingSearchEntry(
            id = "blur_sensitive",
            title = "Blur sensitive media",
            subtitle = "Cover sensitive photos & videos until tapped",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 1,
            keywords = listOf("nsfw", "sensitive", "blur", "spoiler", "adult"),
        ),
        SettingSearchEntry(
            id = "video_autoplay",
            title = "Video autoplay & looping",
            subtitle = "Control autoplay on Wi-Fi/cellular and video loop behavior",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 1,
            keywords = listOf("video", "autoplay", "wifi", "loop", "gif", "playback"),
        ),
        SettingSearchEntry(
            id = "data_saver",
            title = "Data saver",
            subtitle = "Lower image, avatar & video resolutions on metered networks",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 1,
            keywords = listOf("data", "saver", "bandwidth", "quality", "low", "cellular"),
        ),
        SettingSearchEntry(
            id = "read_scroll_hide",
            title = "Mark read on scroll & hide read posts",
            subtitle = "Automatically track and filter viewed posts",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 1,
            keywords = listOf("scroll", "mark read", "hide read", "history"),
        ),
        SettingSearchEntry(
            id = "media_folder",
            title = "Media download folder",
            subtitle = "Choose where saved photos and videos are stored",
            category = SettingsCategory.FEED_MEDIA,
            sectionIndex = 1,
            keywords = listOf("download", "save", "folder", "storage", "media"),
        ),

        // Gestures & Controls (section 0 = Swipe, 1 = FAB, 2 = Thread, 3 = Customize Navigation)
        SettingSearchEntry(
            id = "swipe_actions",
            title = "Swipe actions on posts",
            subtitle = "Configure left and right swipe gestures on cards",
            category = SettingsCategory.GESTURES,
            sectionIndex = 0,
            keywords = listOf("swipe", "gesture", "like", "bookmark", "reply", "repost"),
        ),
        SettingSearchEntry(
            id = "home_fab",
            title = "Home floating action button",
            subtitle = "Configure FAB action and hide-on-scroll behavior",
            category = SettingsCategory.GESTURES,
            sectionIndex = 1,
            keywords = listOf("fab", "floating", "button", "compose", "scroll"),
        ),
        SettingSearchEntry(
            id = "thread_controls",
            title = "Thread & reply controls",
            subtitle = "Reply swipes, tap-to-collapse, volume keys & jump bar",
            category = SettingsCategory.GESTURES,
            sectionIndex = 2,
            keywords = listOf("collapse", "volume", "jump", "thread", "reply", "branch"),
        ),
        SettingSearchEntry(
            id = "customize_nav",
            title = "Side bar entries & Explore sections",
            subtitle = "Reorder or hide navigation drawer items and Explore blocks",
            category = SettingsCategory.GESTURES,
            sectionIndex = 3,
            keywords = listOf("sidebar", "drawer", "explore", "reorder", "tabs", "menu"),
        ),

        // Ilay Mix & Filters
        SettingSearchEntry(
            id = "ilay_mix",
            title = "Manage Ilay Mix (For You)",
            subtitle = "On-device learned authors, keywords & reset controls",
            category = SettingsCategory.MIX_FILTERS,
            sectionIndex = 0,
            keywords = listOf("mix", "for you", "algorithm", "ranking", "personalize"),
        ),
        SettingSearchEntry(
            id = "content_filters",
            title = "Content Filters",
            subtitle = "Muted words, @accounts, #hashtags & promoted posts",
            category = SettingsCategory.MIX_FILTERS,
            sectionIndex = 0,
            keywords = listOf("mute", "filter", "block", "words", "hashtag", "ads", "promoted"),
        ),

        // Notifications & AI
        SettingSearchEntry(
            id = "notifications",
            title = "Background X notifications",
            subtitle = "Periodically check for new mentions & replies",
            category = SettingsCategory.NOTIF_AI,
            sectionIndex = 0,
            keywords = listOf("notifications", "alerts", "mentions", "background", "push"),
        ),
        SettingSearchEntry(
            id = "ai_provider",
            title = "AI Provider & API Key",
            subtitle = "Configure OpenAI-compatible model, endpoint & encrypted key",
            category = SettingsCategory.NOTIF_AI,
            sectionIndex = 1,
            keywords = listOf("ai", "summary", "summarize", "openai", "api", "key", "llm", "model"),
        ),
        SettingSearchEntry(
            id = "translation",
            title = "Prefer X native translation",
            subtitle = "Use X's built-in translator before on-device/AI fallback",
            category = SettingsCategory.NOTIF_AI,
            sectionIndex = 1,
            keywords = listOf("translate", "translation", "language"),
        ),
        SettingSearchEntry(
            id = "daily_digest",
            title = "Daily Digest settings",
            subtitle = "Order, read posts inclusion & swipe actions in Digest",
            category = SettingsCategory.NOTIF_AI,
            sectionIndex = 2,
            keywords = listOf("digest", "daily", "recap"),
        ),

        // Data, Backup & X Health
        SettingSearchEntry(
            id = "x_health",
            title = "X Connection & Endpoint Health",
            subtitle = "Inspect synced GraphQL query IDs, txId & refresh endpoints",
            category = SettingsCategory.DATA_HEALTH,
            sectionIndex = 0,
            keywords = listOf("graphql", "endpoint", "health", "refresh", "sync", "rate limit", "txid", "x web"),
        ),
        SettingSearchEntry(
            id = "storage_cache",
            title = "Storage, photo & video cache",
            subtitle = "Set cache size limits and clear cached media or timelines",
            category = SettingsCategory.DATA_HEALTH,
            sectionIndex = 1,
            keywords = listOf("cache", "storage", "clear", "space", "disk", "mb", "gb"),
        ),
        SettingSearchEntry(
            id = "backup_restore",
            title = "Export & import settings backup",
            subtitle = "Save or restore preferences & filters as JSON",
            category = SettingsCategory.DATA_HEALTH,
            sectionIndex = 2,
            keywords = listOf("backup", "export", "import", "restore", "json"),
        ),

        // Privacy & About
        SettingSearchEntry(
            id = "app_lock",
            title = "App lock",
            subtitle = "Require device biometrics or PIN when reopening Ilay for X",
            category = SettingsCategory.PRIVACY_ABOUT,
            sectionIndex = 0,
            keywords = listOf("lock", "biometric", "fingerprint", "pin", "privacy", "security"),
        ),
        SettingSearchEntry(
            id = "updates",
            title = "Check for Updates & in-app installer",
            subtitle = "Auto-check GitHub Releases, view changelogs & install APKs",
            category = SettingsCategory.PRIVACY_ABOUT,
            sectionIndex = 0,
            keywords = listOf("update", "updates", "apk", "release", "version", "changelog", "github"),
        ),
        SettingSearchEntry(
            id = "whats_new",
            title = "What's new & GitHub Repository",
            subtitle = "View release changelog and open-source project details",
            category = SettingsCategory.PRIVACY_ABOUT,
            sectionIndex = 0,
            keywords = listOf("about", "changelog", "whats new", "version", "github", "source"),
        ),
    )

    private val WHITESPACE_REGEX = Regex("\\s+")

    fun search(query: String): List<SettingSearchEntry> {
        val tokens = query.trim().lowercase().split(WHITESPACE_REGEX).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        return entries.mapNotNull { entry ->
            val titleLow = entry.title.lowercase()
            val subLow = entry.subtitle.lowercase()
            val catLow = entry.category.title.lowercase()
            val kwLow = entry.keywords.map { it.lowercase() }
            var score = 0
            for (tok in tokens) {
                val tokScore = when {
                    titleLow.startsWith(tok) -> 100
                    titleLow.contains(tok) -> 70
                    kwLow.any { it == tok } -> 65
                    kwLow.any { it.contains(tok) } -> 50
                    subLow.contains(tok) -> 35
                    catLow.contains(tok) -> 20
                    else -> 0
                }
                if (tokScore == 0) return@mapNotNull null
                score += tokScore
            }
            entry to score
        }.sortedByDescending { it.second }.map { it.first }
    }
}
