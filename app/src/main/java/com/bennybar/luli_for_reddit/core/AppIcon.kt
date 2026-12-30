package com.bennybar.luli_for_reddit.core

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.bennybar.luli_for_reddit.IlayActivity
import com.bennybar.luli_for_reddit.R

/**
 * The launcher icon's colour (Settings › Appearance › App icon). Each option maps to an
 * `<activity-alias>` in `AndroidManifest.xml`; exactly one is enabled at a time.
 *
 * Manifest shorthand names (`.MainActivity`, `.IconOcean`, …) are resolved by Android against
 * the module's `namespace` (`com.bennybar.luli_for_reddit`), NOT the runtime `applicationId`
 * (`context.packageName`). Pairing `context.packageName` with the manifest namespace ensures
 * `PackageManager.setComponentEnabledSetting` always targets the real registered alias.
 */
enum class AppIcon(val key: String, val label: String, val alias: String, val background: Int, val foreground: Int) {
    VIOLET("violet", "Violet", ".MainActivity", R.drawable.ic_icon_bg_violet, R.drawable.ic_icon_fg_violet),
    OCEAN("ocean", "Ocean", ".IconOcean", R.drawable.ic_icon_bg_ocean, R.drawable.ic_icon_fg_ocean),
    FOREST("forest", "Forest", ".IconForest", R.drawable.ic_icon_bg_forest, R.drawable.ic_icon_fg_forest),
    SUNSET("sunset", "Sunset", ".IconSunset", R.drawable.ic_icon_bg_sunset, R.drawable.ic_icon_fg_sunset),
    MIDNIGHT("midnight", "Midnight", ".IconMidnight", R.drawable.ic_icon_bg_midnight, R.drawable.ic_icon_fg_midnight),
    /** The mark in colour on white, like Google's own app icons. */
    WHITE("white", "White", ".IconWhite", R.drawable.ic_icon_bg_white, R.drawable.ic_icon_fg_white);

    companion object {
        internal val MANIFEST_NAMESPACE: String =
            IlayActivity::class.java.name.substringBeforeLast('.')

        fun parse(key: String?): AppIcon = entries.firstOrNull { it.key == key } ?: VIOLET

        internal fun componentClassName(manifestNamespace: String, icon: AppIcon): String =
            if (icon.alias.startsWith('.')) "$manifestNamespace${icon.alias}" else icon.alias

        internal fun transitionPlan(target: AppIcon): List<Pair<AppIcon, Boolean>> =
            buildList(entries.size) {
                // Enable target first so there is never a moment with zero active launcher entries.
                add(target to true)
                for (other in entries) {
                    if (other != target) add(other to false)
                }
            }

        /**
         * Enables [icon]'s launcher alias and disables the others without killing the app.
         * Returns true if the target alias was enabled cleanly.
         */
        fun apply(context: Context, icon: AppIcon): Boolean {
            val pm = context.packageManager
            val appPkg = context.packageName
            var enabledTarget = false
            for ((candidate, shouldEnable) in transitionPlan(icon)) {
                val component = ComponentName(appPkg, componentClassName(MANIFEST_NAMESPACE, candidate))
                val state = if (shouldEnable) {
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                } else {
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                }
                val ok = runCatching {
                    pm.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
                }.isSuccess
                if (shouldEnable) {
                    enabledTarget = ok
                    // Never disable other aliases if enabling the target failed.
                    if (!ok) return false
                }
            }
            return enabledTarget
        }
    }
}
