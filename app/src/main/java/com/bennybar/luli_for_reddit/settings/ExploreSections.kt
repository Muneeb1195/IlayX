package com.bennybar.luli_for_reddit.settings

import androidx.compose.runtime.Immutable

enum class ExploreSection(val id: String, val label: String) {
    TRENDS("trends", "Trending on X"),
    LISTS("lists", "X Lists"),
    COMMUNITIES("communities", "X Communities"),
    RECENT_PROFILES("recentProfiles", "Recently visited"),
    FAVORITE_ACCOUNTS("favoriteAccounts", "Favorite accounts"),
    ;

    companion object {
        const val PREFS_KEY = "x_explore_sections"

        fun parse(stored: List<String>?): List<ExploreEntry> {
            val out = mutableListOf<ExploreEntry>()
            for (raw in stored.orEmpty()) {
                val section = entries.firstOrNull { it.id == raw.removePrefix("-") } ?: continue
                if (out.none { it.section == section }) out += ExploreEntry(section, !raw.startsWith("-"))
            }
            for (section in entries) if (out.none { it.section == section }) out += ExploreEntry(section, true)
            return out
        }

        fun toPrefs(entries: List<ExploreEntry>): List<String> = entries.map { if (it.shown) it.section.id else "-${it.section.id}" }
    }
}

@Immutable
data class ExploreEntry(val section: ExploreSection, val shown: Boolean)
