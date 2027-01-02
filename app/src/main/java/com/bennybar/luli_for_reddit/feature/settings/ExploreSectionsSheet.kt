package com.bennybar.luli_for_reddit.feature.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.settings.ExploreEntry
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.switchThumb

/** Bounds-checked reorder helper preventing rapid-tap out-of-bounds crashes. */
internal fun moveExploreSection(items: List<ExploreEntry>, index: Int, delta: Int): List<ExploreEntry> {
    val target = index + delta
    if (index !in items.indices || target !in items.indices || index == target) return items
    return items.toMutableList().apply { add(target, removeAt(index)) }
}

/** Bounds-checked visibility toggle helper for Explore sections. */
internal fun toggleExploreSection(items: List<ExploreEntry>, index: Int, shown: Boolean): List<ExploreEntry> {
    if (index !in items.indices) return items
    return items.toMutableList().apply { set(index, get(index).copy(shown = shown)) }
}

/**
 * Settings › Explore sections (ported from Ilay for Reddit's `ExploreSectionsSheet.kt`):
 * reorder or hide sections shown on the Explore tab.
 */
internal fun showExploreSections() {
    Overlays.launch { dismiss ->
        OverlaySheet<Unit>(done = { dismiss() }) { _ ->
            val s by app.settings.state.collectAsStateWithLifecycle()
            val items = s.exploreSections
            SectionHeader("Explore sections", "Shown on the Explore tab, in this order")
            items.forEachIndexed { i, entry ->
                key(entry.section) {
                    val label = entry.section.label
                    SettingTile(
                        label,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        app.settings.setExploreSections(moveExploreSection(items, i, -1))
                                    },
                                    enabled = i > 0,
                                    modifier = Modifier.testTag("explore_section_up_${entry.section.id}"),
                                ) { Icon(Icons.Rounded.KeyboardArrowUp, "Move $label up") }
                                IconButton(
                                    onClick = {
                                        app.settings.setExploreSections(moveExploreSection(items, i, +1))
                                    },
                                    enabled = i < items.lastIndex,
                                    modifier = Modifier.testTag("explore_section_down_${entry.section.id}"),
                                ) { Icon(Icons.Rounded.KeyboardArrowDown, "Move $label down") }
                                Switch(
                                    checked = entry.shown,
                                    onCheckedChange = { v ->
                                        app.settings.setExploreSections(toggleExploreSection(items, i, v))
                                    },
                                    thumbContent = switchThumb(entry.shown),
                                    modifier = Modifier
                                        .semantics { contentDescription = "Show $label" }
                                        .testTag("explore_section_toggle_${entry.section.id}"),
                                )
                            }
                        },
                    )
                }
            }
            TextButton(
                onClick = { app.settings.setExploreSections(null) },
                modifier = Modifier
                    .padding(start = 12.dp)
                    .testTag("explore_sections_reset_button"),
            ) {
                Text("Reset to default")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
