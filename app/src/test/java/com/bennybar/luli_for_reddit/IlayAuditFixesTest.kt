package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.BoundedTtlCache
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.feature.foryou.MixCursors
import com.bennybar.luli_for_reddit.feature.foryou.decodeMixCursor
import com.bennybar.luli_for_reddit.feature.foryou.encodeMixCursor
import com.bennybar.luli_for_reddit.settings.ExploreEntry
import com.bennybar.luli_for_reddit.settings.ExploreSection
import com.bennybar.luli_for_reddit.settings.SideBarEntry
import com.bennybar.luli_for_reddit.settings.SideBarItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IlayAuditFixesTest {

    @Test
    fun `mix cursor round-trips full and partial cursors and handles invalid input`() {
        val full = encodeMixCursor(forYou = "fy_123", following = "fl_456", list = "ls_789")
        assertNotNull(full)
        assertEquals(
            MixCursors(forYou = "fy_123", following = "fl_456", list = "ls_789"),
            decodeMixCursor(full),
        )

        val partial = encodeMixCursor(forYou = "fy_only", following = null, list = "")
        assertNotNull(partial)
        assertEquals(
            MixCursors(forYou = "fy_only", following = null, list = null),
            decodeMixCursor(partial),
        )

        assertNull(encodeMixCursor(null, "", "   ".trim()))
        assertEquals(MixCursors(), decodeMixCursor(null))
        assertEquals(MixCursors(), decodeMixCursor("not-valid-json"))
    }

    @Test
    fun `graphql js parser extracts both queryId-first and operationName-first orders`() {
        val bundleJs = """
            e.exports={queryId:"AbCdEf1234567890",operationName:"SearchTimeline",operationType:"query"};
            t.exports={"operationName":"HomeLatestTimeline","queryId":"ZzYyXx9876543210","operationType":"query"};
            n.exports={queryId:'MnOpQr1122334455',operationName:'Bookmarks'};
        """.trimIndent()

        val parsed = XEndpointRegistry.parseOperationsFromJs(bundleJs)
        assertEquals("AbCdEf1234567890", parsed["SearchTimeline"])
        assertEquals("ZzYyXx9876543210", parsed["HomeLatestTimeline"])
        assertEquals("MnOpQr1122334455", parsed["Bookmarks"])
    }

    @Test
    fun `SearchTimeline has explicit fieldToggles configured`() {
        val toggles = XConstants.fieldTogglesFor("SearchTimeline")
        assertNotNull(toggles)
        assertTrue(toggles!!.contains("withArticlePlainText"))
        assertTrue(XConstants.fieldTogglesFor("TweetDetail")!!.contains("withArticleRichContentState"))
    }

    @Test
    fun `SideBarItem preserves custom order, visibility, and keeps SETTINGS always shown`() {
        val custom = listOf(
            SideBarEntry(SideBarItem.SUMMARIES, true),
            SideBarEntry(SideBarItem.BOOKMARKS, false),
            SideBarEntry(SideBarItem.SETTINGS, false),
        )
        val encoded = SideBarItem.toPrefs(custom)
        val parsed = SideBarItem.parse(encoded)

        assertEquals(SideBarItem.SUMMARIES, parsed[0].item)
        assertTrue(parsed[0].shown)
        assertEquals(SideBarItem.BOOKMARKS, parsed[1].item)
        assertFalse(parsed[1].shown)
        val settingsEntry = parsed.first { it.item == SideBarItem.SETTINGS }
        assertTrue(settingsEntry.shown)
        assertEquals(SideBarItem.entries.size, parsed.size)
    }

    @Test
    fun `ExploreSection preserves custom order and visibility`() {
        val custom = listOf(
            ExploreEntry(ExploreSection.FAVORITE_ACCOUNTS, true),
            ExploreEntry(ExploreSection.TRENDS, false),
            ExploreEntry(ExploreSection.COMMUNITIES, true),
        )
        val parsed = ExploreSection.parse(ExploreSection.toPrefs(custom))

        assertEquals(ExploreSection.FAVORITE_ACCOUNTS, parsed[0].section)
        assertTrue(parsed[0].shown)
        assertEquals(ExploreSection.TRENDS, parsed[1].section)
        assertFalse(parsed[1].shown)
        assertEquals(ExploreSection.COMMUNITIES, parsed[2].section)
        assertTrue(parsed[2].shown)
        assertEquals(ExploreSection.entries.size, parsed.size)
    }

    @Test
    fun `BoundedTtlCache invalidates removed bookmark key and respects TTL`() {
        var now = 1_000L
        val cache = BoundedTtlCache<String, String>(maxEntries = 4, ttlMs = 5_000L, clock = { now })
        cache.put("bookmarks_u1_", "page1")
        assertEquals("page1", cache.get("bookmarks_u1_"))

        cache.remove("bookmarks_u1_")
        assertNull(cache.get("bookmarks_u1_"))

        cache.put("list_1_", "listPage")
        now += 6_000L
        assertNull(cache.get("list_1_"))
    }
}
