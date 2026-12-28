package com.bennybar.luli_for_reddit.settings

import androidx.compose.runtime.Immutable

enum class SideBarItem(val id: String, val label: String) {
    BOOKMARKS("bookmarks", "Bookmarks"),
    LISTS("lists", "Lists"),
    COMMUNITIES("communities", "Communities"),
    DIGEST("digest", "Daily Digest"),
    HISTORY("history", "History"),
    OFFLINE("offline", "Read later"),
    DRAFTS("drafts", "Drafts"),
    SUMMARIES("summaries", "AI Summaries"),
    SETTINGS("settings", "Settings"),
    ;

    companion object {
        const val PREFS_KEY = "x_sidebar_items"

        fun parse(stored: List<String>?): List<SideBarEntry> {
            val out = mutableListOf<SideBarEntry>()
            for (raw in stored.orEmpty()) {
                val item = entries.firstOrNull { it.id == raw.removePrefix("-") } ?: continue
                if (out.none { it.item == item }) out += SideBarEntry(item, !raw.startsWith("-") || item == SETTINGS)
            }
            for (item in entries) if (out.none { it.item == item }) out += SideBarEntry(item, true)
            return out
        }

        fun toPrefs(entries: List<SideBarEntry>): List<String> = entries.map { if (it.shown) it.item.id else "-${it.item.id}" }
    }
}

@Immutable
data class SideBarEntry(val item: SideBarItem, val shown: Boolean)
