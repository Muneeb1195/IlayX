package com.bennybar.luli_for_reddit.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppIconTest {

    @Test
    fun componentClassName_usesManifestNamespace_notApplicationId() {
        val ns = AppIcon.MANIFEST_NAMESPACE
        assertEquals("com.bennybar.luli_for_reddit", ns)
        assertEquals("com.bennybar.luli_for_reddit.MainActivity", AppIcon.componentClassName(ns, AppIcon.VIOLET))
        assertEquals("com.bennybar.luli_for_reddit.IconOcean", AppIcon.componentClassName(ns, AppIcon.OCEAN))
        assertEquals("com.bennybar.luli_for_reddit.IconForest", AppIcon.componentClassName(ns, AppIcon.FOREST))
        assertEquals("com.bennybar.luli_for_reddit.IconSunset", AppIcon.componentClassName(ns, AppIcon.SUNSET))
        assertEquals("com.bennybar.luli_for_reddit.IconMidnight", AppIcon.componentClassName(ns, AppIcon.MIDNIGHT))
        assertEquals("com.bennybar.luli_for_reddit.IconWhite", AppIcon.componentClassName(ns, AppIcon.WHITE))
    }

    @Test
    fun allEntriesHaveUniqueKeysAndAliases() {
        val keys = AppIcon.entries.map { it.key }.toSet()
        val aliases = AppIcon.entries.map { it.alias }.toSet()
        assertEquals(AppIcon.entries.size, keys.size)
        assertEquals(AppIcon.entries.size, aliases.size)
    }

    @Test
    fun parse_fallsBackToVioletForNullOrUnknown() {
        assertEquals(AppIcon.VIOLET, AppIcon.parse(null))
        assertEquals(AppIcon.VIOLET, AppIcon.parse("unknown"))
        assertEquals(AppIcon.SUNSET, AppIcon.parse("sunset"))
        assertEquals(AppIcon.WHITE, AppIcon.parse("white"))
    }

    @Test
    fun transitionPlan_enablesTargetFirst_thenDisablesAllOthers() {
        for (target in AppIcon.entries) {
            val plan = AppIcon.transitionPlan(target)
            assertEquals(AppIcon.entries.size, plan.size)
            assertEquals(target, plan.first().first)
            assertTrue("Target alias must be enabled first", plan.first().second)
            val others = plan.drop(1)
            assertTrue("All other aliases must be disabled", others.all { !it.second })
            assertFalse("Target must not be disabled", others.any { it.first == target })
        }
    }
}
