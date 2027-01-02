package com.bennybar.luli_for_reddit

import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.core.Backup
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.feature.post.SummaryPrompt
import com.bennybar.luli_for_reddit.feature.settings.AppLockToggleAction
import com.bennybar.luli_for_reddit.feature.settings.formatHexColor
import com.bennybar.luli_for_reddit.feature.settings.hsvToArgb
import com.bennybar.luli_for_reddit.feature.settings.isHexFieldError
import com.bennybar.luli_for_reddit.feature.settings.mapHue
import com.bennybar.luli_for_reddit.feature.settings.mapSaturationValue
import com.bennybar.luli_for_reddit.feature.settings.moveExploreSection
import com.bennybar.luli_for_reddit.feature.settings.moveSideBarItem
import com.bennybar.luli_for_reddit.feature.settings.parseBuiltInStyleIndex
import com.bennybar.luli_for_reddit.feature.settings.parseHex
import com.bennybar.luli_for_reddit.feature.settings.resolveAppLockToggleAction
import com.bennybar.luli_for_reddit.feature.settings.swatchContrastTint
import com.bennybar.luli_for_reddit.feature.settings.toggleExploreSection
import com.bennybar.luli_for_reddit.feature.settings.toggleSideBarItem
import com.bennybar.luli_for_reddit.settings.ExploreSection
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.SettingsStore
import com.bennybar.luli_for_reddit.settings.SideBarItem
import com.bennybar.luli_for_reddit.settings.ThemeMode
import com.bennybar.luli_for_reddit.ui.theme.resolveTextScales
import com.bennybar.luli_for_reddit.ui.theme.safeDensityFontScale
import com.bennybar.luli_for_reddit.ui.theme.safeOpaqueArgbInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Phase 9 audit regression tests: Settings persistence & clamping, Backup validation &
 * appLock exclusion, Theming reply-scale & ColorPicker safety, App Lock fail-closed policy,
 * and bounds-checked Explore/Sidebar/AI-prompt helpers.
 */
class AuditPhase9SettingsLockThemeTest {

    @Test
    fun settingsStoreUpdate_persistsInAppBrowserAndCommentTextScale() {
        val prefs = Prefs(InMemorySharedPreferences())
        val store = SettingsStore(prefs)
        assertTrue(store.value.inAppBrowser)

        store.update {
            copy(
                inAppBrowser = false,
                commentTextScale = 1.35,
                postTextScale = 1.15,
            )
        }

        val reloaded = SettingsStore(prefs)
        assertFalse(reloaded.value.inAppBrowser)
        assertEquals(1.35, reloaded.value.commentTextScale, 1e-6)
        assertEquals(1.15, reloaded.value.postTextScale, 1e-6)
    }

    @Test
    fun settingsStoreLoad_clampsOutOfRangeNumericAndNonFiniteValuesAndOpaqueColors() {
        val prefs = Prefs(InMemorySharedPreferences())
        prefs.setDouble("textScale", Double.NaN)
        prefs.setDouble("postTextScale", 9.5)
        prefs.setDouble("commentTextScale", -2.0)
        prefs.setInt("imageCacheMb", 1)
        prefs.setInt("videoCacheMb", 99_999)
        prefs.setInt("inboxCheckMinutes", 0)
        prefs.setInt("aiMaxChars", 42)
        prefs.setInt("postTextLines", 500)
        prefs.setInt("postTitleWeight", 9)
        prefs.setInt("digestOrder", -4)
        prefs.setLong("seedColor", 0x00123456L)
        prefs.setLong("customSeedColor", 0x10ABCDEFL)

        val loaded = SettingsStore(prefs).value
        assertEquals(1.0, loaded.textScale, 1e-6)
        assertEquals(SettingsStore.MAX_CONTENT_TEXT_SCALE, loaded.postTextScale, 1e-6)
        assertEquals(SettingsStore.MIN_CONTENT_TEXT_SCALE, loaded.commentTextScale, 1e-6)
        assertEquals(SettingsStore.MIN_IMAGE_CACHE_MB, loaded.imageCacheMb)
        assertEquals(SettingsStore.MAX_VIDEO_CACHE_MB, loaded.videoCacheMb)
        assertEquals(SettingsStore.MIN_INBOX_CHECK_MINUTES, loaded.inboxCheckMinutes)
        assertEquals(SettingsStore.MIN_AI_MAX_CHARS, loaded.aiMaxChars)
        assertEquals(20, loaded.postTextLines)
        assertEquals(2, loaded.postTitleWeight)
        assertEquals(0, loaded.digestOrder)
        assertEquals(0xFF123456L, loaded.seedColor)
        assertEquals(0xFFABCDEFL, loaded.customSeedColor)
    }

    @Test
    fun backup_excludesAppLockOnExportAndImport() {
        val sourcePrefs = Prefs(InMemorySharedPreferences())
        sourcePrefs.setBool("appLock", true)
        sourcePrefs.setInt("themeMode", ThemeMode.DARK.ordinal)
        sourcePrefs.setBool("inAppBrowser", false)

        assertTrue(Backup.isExcludedKey("appLock"))
        val exported = Backup.export(sourcePrefs)
        assertFalse("appLock must never be exported", exported.contains("\"appLock\""))

        val targetPrefs = Prefs(InMemorySharedPreferences())
        targetPrefs.setBool("appLock", true)
        val crafted = """
            {
              "app": "ilay_for_x",
              "version": 1,
              "data": {
                "appLock": {"t": "b", "v": false},
                "inAppBrowser": {"t": "b", "v": false}
              }
            }
        """.trimIndent()
        val imported = Backup.import(targetPrefs, crafted)
        assertEquals(1, imported)
        assertEquals(true, targetPrefs.getBool("appLock"))
        assertEquals(false, targetPrefs.getBool("inAppBrowser"))
    }

    @Test
    fun backup_rejectsUnsupportedOrMissingSchemaVersion() {
        val prefs = Prefs(InMemorySharedPreferences())
        val missingVersion = """{"app":"ilay_for_x","data":{"amoled":{"t":"b","v":true}}}"""
        val futureVersion = """{"app":"ilay_for_x","version":99,"data":{"amoled":{"t":"b","v":true}}}"""

        for (payload in listOf(missingVersion, futureVersion)) {
            try {
                Backup.import(prefs, payload)
                fail("Expected IllegalArgumentException for invalid backup version")
            } catch (_: IllegalArgumentException) {
                // expected
            }
        }
        assertNull(prefs.getBool("amoled"))
    }

    @Test
    fun backup_rejectsTypeTagSpoofedStringsAndOversizedListItems() {
        val prefs = Prefs(InMemorySharedPreferences())
        assertFalse(Backup.isSafeStringValue("${Prefs.DOUBLE_TAG}1.5"))
        assertFalse(Backup.isSafeStringValue("${Prefs.LIST_TAG}[\"a\"]"))
        assertTrue(Backup.isSafeStringValue("normal_string"))

        val giantItem = "x".repeat(Backup.MAX_LIST_ITEM_CHARS + 1)
        val crafted = """
            {
              "app": "ilay_for_x",
              "version": 1,
              "data": {
                "spoofDouble": {"t": "s", "v": "${Prefs.DOUBLE_TAG}9.9"},
                "spoofList": {"t": "s", "v": "${Prefs.LIST_TAG}[]"},
                "hugeList": {"t": "l", "v": ["$giantItem"]},
                "validKey": {"t": "s", "v": "ok"}
              }
            }
        """.trimIndent()
        val imported = Backup.import(prefs, crafted)
        assertEquals(1, imported)
        assertNull(prefs.getString("spoofDouble"))
        assertNull(prefs.getDouble("spoofDouble"))
        assertNull(prefs.getStringList("spoofList"))
        assertNull(prefs.getStringList("hugeList"))
        assertEquals("ok", prefs.getString("validKey"))
    }

    @Test
    fun backup_roundTripPreservesTypedPreferences() {
        val src = Prefs(InMemorySharedPreferences())
        src.setBool("amoled", true)
        src.setInt("imageCacheMb", 256)
        src.setDouble("commentTextScale", 1.25)
        src.setString("appFont", "googlesans")
        src.setStringList("x_pinnedListIds", listOf("10", "20"))

        val exported = Backup.export(src)
        val dst = Prefs(InMemorySharedPreferences())
        val count = Backup.import(dst, exported)
        assertEquals(5, count)
        assertEquals(true, dst.getBool("amoled"))
        assertEquals(256, dst.getInt("imageCacheMb"))
        assertEquals(1.25, dst.getDouble("commentTextScale")!!, 1e-6)
        assertEquals("googlesans", dst.getString("appFont"))
        assertEquals(listOf("10", "20"), dst.getStringList("x_pinnedListIds"))
    }

    @Test
    fun theming_resolveTextScalesWiresCommentScaleDistinctlyAndClampsDensity() {
        val settings = Settings(postTextScale = 1.25, commentTextScale = 0.9)
        val scales = resolveTextScales(settings)
        assertEquals(1.25f, scales.postText, 1e-5f)
        assertEquals(0.9f, scales.comment, 1e-5f)

        assertEquals(1f, safeDensityFontScale(Double.NaN), 1e-5f)
        assertEquals(0.75f, safeDensityFontScale(0.1), 1e-5f)
        assertEquals(1.5f, safeDensityFontScale(8.0), 1e-5f)
        assertEquals(0xFF112233.toInt(), safeOpaqueArgbInt(0x00112233L))
    }

    @Test
    fun colorPicker_guardsZeroSizedLayoutsAndNonFiniteHsv() {
        val (sat, value) = mapSaturationValue(10f, 10f, width = 0, height = 0, fallbackSat = 0.4f, fallbackVal = 0.8f)
        assertEquals(0.4f, sat, 1e-5f)
        assertEquals(0.8f, value, 1e-5f)
        assertEquals(120f, mapHue(50f, width = 0, fallbackHue = 120f), 1e-5f)

        val (mappedSat, mappedVal) = mapSaturationValue(50f, 25f, width = 100, height = 100, fallbackSat = 0f, fallbackVal = 0f)
        assertEquals(0.5f, mappedSat, 1e-5f)
        assertEquals(0.75f, mappedVal, 1e-5f)

        val safeColor = hsvToArgb(Float.NaN, Float.POSITIVE_INFINITY, -1f)
        assertEquals(0xFF000000L, safeColor and 0xFF000000L)
    }

    @Test
    fun themeColors_hexValidationFormattingAndContrastTint() {
        assertEquals(0xFF6750A4L, parseHex("#6750A4"))
        assertEquals(0xFF6750A4L, parseHex("6750a4"))
        assertNull(parseHex("#GGGGGG"))
        assertTrue(isHexFieldError("GGGGGG"))
        assertTrue(isHexFieldError("#GGGGGG"))
        assertFalse(isHexFieldError("#6750A4"))
        assertFalse(isHexFieldError("#675"))
        assertEquals("#6750A4", formatHexColor(0x006750A4L))
        assertEquals(Color.Black, swatchContrastTint(Color.White))
        assertEquals(Color.White, swatchContrastTint(Color.Black))
    }

    @Test
    fun appLock_backgroundForegroundTimeoutAndFailClosedTogglePolicy() {
        AppLock.resetForTest(isUnlocked = true, leftAtMs = null)
        AppLock.onProcessBackground(now = 1_000L)
        AppLock.onProcessForeground(now = 30_000L)
        assertTrue("Short trip away (< 60s) should remain unlocked", AppLock.snapshotStateForTest().first)

        AppLock.onProcessBackground(now = 100_000L)
        AppLock.onProcessForeground(now = 100_000L + AppLock.AWAY_MS)
        assertFalse("Away >= 60s must relock", AppLock.snapshotStateForTest().first)

        assertEquals(
            AppLockToggleAction.REQUIRE_DEVICE_LOCK,
            resolveAppLockToggleAction(desiredEnabled = true, deviceSecure = false, hasActivity = true),
        )
        assertEquals(
            AppLockToggleAction.UNAVAILABLE_ACTIVITY,
            resolveAppLockToggleAction(desiredEnabled = false, deviceSecure = true, hasActivity = false),
        )
        assertEquals(
            AppLockToggleAction.PROMPT_DISABLE,
            resolveAppLockToggleAction(desiredEnabled = false, deviceSecure = true, hasActivity = true),
        )
        assertEquals(
            AppLockToggleAction.DISABLE_WITHOUT_DEVICE_LOCK,
            resolveAppLockToggleAction(desiredEnabled = false, deviceSecure = false, hasActivity = false),
        )
    }

    @Test
    fun exploreAndSidebarHelpers_guardOutOfBoundsAndKeepSettingsVisible() {
        val explore = ExploreSection.parse(null)
        assertEquals(explore, moveExploreSection(explore, index = 0, delta = -1))
        assertEquals(explore, moveExploreSection(explore, index = explore.lastIndex, delta = +1))
        assertEquals(explore, moveExploreSection(explore, index = 99, delta = -1))
        val movedExplore = moveExploreSection(explore, index = 1, delta = -1)
        assertEquals(explore[1].section, movedExplore[0].section)
        val hiddenExplore = toggleExploreSection(explore, index = 0, shown = false)
        assertFalse(hiddenExplore[0].shown)
        assertEquals(explore, toggleExploreSection(explore, index = -1, shown = false))

        val sidebar = SideBarItem.parse(null)
        val settingsIdx = sidebar.indexOfFirst { it.item == SideBarItem.SETTINGS }
        assertTrue(settingsIdx >= 0)
        val attemptedHideSettings = toggleSideBarItem(sidebar, index = settingsIdx, shown = false)
        assertTrue("Settings sidebar item must stay visible", attemptedHideSettings[settingsIdx].shown)
        assertEquals(sidebar, moveSideBarItem(sidebar, index = 99, delta = -1))
    }

    @Test
    fun aiPromptBuiltInParser_rejectsMalformedAndOutOfRangeValues() {
        assertEquals(0, parseBuiltInStyleIndex("${SummaryPrompt.BUILT_IN}0"))
        assertNull(parseBuiltInStyleIndex("${SummaryPrompt.BUILT_IN}not_an_int"))
        assertNull(parseBuiltInStyleIndex("${SummaryPrompt.BUILT_IN}999"))
        assertNull(parseBuiltInStyleIndex("${SummaryPrompt.BUILT_IN}-1"))
        assertNull(parseBuiltInStyleIndex("custom_prompt_id"))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}
