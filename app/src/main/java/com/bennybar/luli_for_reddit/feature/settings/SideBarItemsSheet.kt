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
import com.bennybar.luli_for_reddit.settings.SideBarEntry
import com.bennybar.luli_for_reddit.settings.SideBarItem
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.switchThumb

/** Bounds-checked reorder helper preventing rapid-tap out-of-bounds crashes. */
internal fun moveSideBarItem(items: List<SideBarEntry>, index: Int, delta: Int): List<SideBarEntry> {
    val target = index + delta
    if (index !in items.indices || target !in items.indices || index == target) return items
    return items.toMutableList().apply { add(target, removeAt(index)) }
}

/** Bounds-checked visibility toggle helper; keeps [SideBarItem.SETTINGS] permanently shown. */
internal fun toggleSideBarItem(items: List<SideBarEntry>, index: Int, shown: Boolean): List<SideBarEntry> {
    if (index !in items.indices) return items
    val current = items[index]
    val effectiveShown = if (current.item == SideBarItem.SETTINGS) true else shown
    return items.toMutableList().apply { set(index, current.copy(shown = effectiveShown)) }
}

/**
 * Settings › Side bar entries (ported from Ilay for Reddit's `SideBarItemsSheet.kt`):
 * choose which entries show under the side bar's tabs, and in what order.
 */
internal fun showSideBarItems() {
    Overlays.launch { dismiss ->
        OverlaySheet<Unit>(done = { dismiss() }) { _ ->
            val s by app.settings.state.collectAsStateWithLifecycle()
            val items = s.sideBarItems
            SectionHeader("Side bar entries", "Shown under the tabs, in this order")
            items.forEachIndexed { i, entry ->
                key(entry.item) {
                    val locked = entry.item == SideBarItem.SETTINGS
                    val label = entry.item.label
                    SettingTile(
                        label,
                        subtitle = if (locked) "Always shown" else null,
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        app.settings.setSideBarItems(moveSideBarItem(items, i, -1))
                                    },
                                    enabled = i > 0,
                                    modifier = Modifier.testTag("sidebar_item_up_${entry.item.id}"),
                                ) { Icon(Icons.Rounded.KeyboardArrowUp, "Move $label up") }
                                IconButton(
                                    onClick = {
                                        app.settings.setSideBarItems(moveSideBarItem(items, i, +1))
                                    },
                                    enabled = i < items.lastIndex,
                                    modifier = Modifier.testTag("sidebar_item_down_${entry.item.id}"),
                                ) { Icon(Icons.Rounded.KeyboardArrowDown, "Move $label down") }
                                Switch(
                                    checked = entry.shown,
                                    onCheckedChange = { v ->
                                        app.settings.setSideBarItems(toggleSideBarItem(items, i, v))
                                    },
                                    enabled = !locked,
                                    thumbContent = switchThumb(entry.shown),
                                    modifier = Modifier
                                        .semantics { contentDescription = "Show $label" }
                                        .testTag("sidebar_item_toggle_${entry.item.id}"),
                                )
                            }
                        },
                    )
                }
            }
            TextButton(
                onClick = { app.settings.setSideBarItems(null) },
                modifier = Modifier
                    .padding(start = 12.dp)
                    .testTag("sidebar_items_reset_button"),
            ) {
                Text("Reset to default")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
