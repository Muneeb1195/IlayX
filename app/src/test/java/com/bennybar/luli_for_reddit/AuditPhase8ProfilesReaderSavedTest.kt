package com.bennybar.luli_for_reddit

import android.content.SharedPreferences
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.feature.feed.ProfileTab
import com.bennybar.luli_for_reddit.feature.feed.buildDmConversationId
import com.bennybar.luli_for_reddit.feature.feed.formatSavedEntryAuthor
import com.bennybar.luli_for_reddit.feature.feed.resolveProfileTab
import com.bennybar.luli_for_reddit.feature.feed.visibleProfileTabs
import com.bennybar.luli_for_reddit.feature.markdown.RedditMarkdownParser
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.state.HistoryStore
import com.bennybar.luli_for_reddit.state.OfflineStore
import com.bennybar.luli_for_reddit.state.SavedSummary
import com.bennybar.luli_for_reddit.state.SummaryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentHashMap

@OptIn(ExperimentalCoroutinesApi::class)
class AuditPhase8ProfilesReaderSavedTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    // =========================================================================
    // 1. User Profile: Stable Logical Tab Resolution & DM Conversation IDs
    // =========================================================================

    @Test
    fun `resolveProfileTab stays on Media when Highlights inserts after self verification loads`() {
        val beforeVerified = visibleProfileTabs(isSelf = true, verifiedType = VerifiedType.NONE)
        assertEquals(listOf(ProfileTab.POSTS, ProfileTab.REPLIES, ProfileTab.MEDIA, ProfileTab.LIKES), beforeVerified)

        val selectedTabName = ProfileTab.MEDIA.name
        assertEquals(ProfileTab.MEDIA, resolveProfileTab(beforeVerified, selectedTabName))

        val afterVerified = visibleProfileTabs(isSelf = true, verifiedType = VerifiedType.BLUE)
        assertEquals(
            listOf(ProfileTab.POSTS, ProfileTab.REPLIES, ProfileTab.HIGHLIGHTS, ProfileTab.MEDIA, ProfileTab.LIKES),
            afterVerified,
        )
        assertEquals(ProfileTab.MEDIA, resolveProfileTab(afterVerified, selectedTabName))
        assertEquals(3, afterVerified.indexOf(resolveProfileTab(afterVerified, selectedTabName)))
    }

    @Test
    fun `resolveProfileTab falls back cleanly when selected tab is absent or list is empty`() {
        val otherTabs = visibleProfileTabs(isSelf = false, verifiedType = VerifiedType.NONE)
        assertEquals(ProfileTab.POSTS, resolveProfileTab(otherTabs, ProfileTab.LIKES.name))
        assertEquals(ProfileTab.POSTS, resolveProfileTab(otherTabs, "UNKNOWN_TAB"))
        assertEquals(ProfileTab.POSTS, resolveProfileTab(otherTabs, null))
        assertEquals(ProfileTab.POSTS, resolveProfileTab(emptyList(), ProfileTab.MEDIA.name))
    }

    @Test
    fun `buildDmConversationId orders numeric IDs canonically and trims whitespace`() {
        assertEquals("100-200", buildDmConversationId("200", "100"))
        assertEquals("100-200", buildDmConversationId(" 100 ", " 200 "))
        assertEquals("abc-def", buildDmConversationId(" abc ", "def"))
    }

    // =========================================================================
    // 2. Saved Library Author Formatting
    // =========================================================================

    @Test
    fun `formatSavedEntryAuthor never produces stray at-sign when handle is blank`() {
        assertEquals("Ada Lovelace · @ada", formatSavedEntryAuthor("Ada Lovelace", "ada"))
        assertEquals("Ada Lovelace · @ada", formatSavedEntryAuthor(" Ada Lovelace ", " @ada "))
        assertEquals("@ada", formatSavedEntryAuthor("", "ada"))
        assertEquals("Ada Lovelace", formatSavedEntryAuthor("Ada Lovelace", ""))
        assertEquals("Ada Lovelace", formatSavedEntryAuthor("Ada Lovelace", "@"))
        assertEquals("Post", formatSavedEntryAuthor("", ""))
        assertEquals("Post", formatSavedEntryAuthor("   ", " @ "))
    }

    // =========================================================================
    // 3. Markdown URL Safety, TextLayout Offset Clamping, and Cache Guard
    // =========================================================================

    @Test
    fun `isSafeMarkdownImageUrl allows only valid http and https URLs with non-blank host`() {
        assertTrue(RedditMarkdownParser.isSafeMarkdownImageUrl("https://pbs.twimg.com/media/abc.jpg"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownImageUrl("http://example.com/img.png"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownImageUrl("HTTPS://EXAMPLE.COM/PIC.WEBP"))

        assertFalse(RedditMarkdownParser.isSafeMarkdownImageUrl("httpfoo://evil.com/x.png"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownImageUrl("javascript:alert(1)"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownImageUrl("file:///etc/passwd"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownImageUrl("data:image/png;base64,AAAA"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownImageUrl("https:///no-host.png"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownImageUrl(""))
        assertFalse(RedditMarkdownParser.isSafeMarkdownImageUrl(null))
    }

    @Test
    fun `isSafeMarkdownLinkUrl allows safe external schemes and relative mentions while rejecting unsafe schemes`() {
        assertTrue(RedditMarkdownParser.isSafeMarkdownLinkUrl("https://x.com/home"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownLinkUrl("http://example.org/path"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownLinkUrl("mailto:hello@example.com"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownLinkUrl("r/androiddev"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownLinkUrl("/r/kotlin"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownLinkUrl("u/alice_99"))
        assertTrue(RedditMarkdownParser.isSafeMarkdownLinkUrl("/u/bob-dev"))

        assertFalse(RedditMarkdownParser.isSafeMarkdownLinkUrl("javascript:alert(1)"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownLinkUrl("JAVASCRIPT:void(0)"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownLinkUrl("data:text/html,<script>alert(1)</script>"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownLinkUrl("file:///data/data/secret"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownLinkUrl("intent://scan/#Intent;end"))
        assertFalse(RedditMarkdownParser.isSafeMarkdownLinkUrl(""))
        assertFalse(RedditMarkdownParser.isSafeMarkdownLinkUrl(null))
    }

    @Test
    fun `clampSpoilerRange safely bounds stale ranges against layout text length`() {
        assertEquals(2 to 8, RedditMarkdownParser.clampSpoilerRange(2, 8, 12))
        assertEquals(2 to 5, RedditMarkdownParser.clampSpoilerRange(2, 10, 5))
        assertEquals(0 to 4, RedditMarkdownParser.clampSpoilerRange(-3, 4, 10))
        assertNull(RedditMarkdownParser.clampSpoilerRange(10, 15, 5))
        assertNull(RedditMarkdownParser.clampSpoilerRange(5, 5, 10))
        assertNull(RedditMarkdownParser.clampSpoilerRange(7, 3, 10))
        assertNull(RedditMarkdownParser.clampSpoilerRange(0, 4, 0))
    }

    @Test
    fun `clampLinkTapOffset rejects negative, end-of-string, and empty-text offsets`() {
        assertEquals(0, RedditMarkdownParser.clampLinkTapOffset(0, 5))
        assertEquals(4, RedditMarkdownParser.clampLinkTapOffset(4, 5))
        assertNull(RedditMarkdownParser.clampLinkTapOffset(5, 5))
        assertNull(RedditMarkdownParser.clampLinkTapOffset(99, 5))
        assertNull(RedditMarkdownParser.clampLinkTapOffset(-1, 5))
        assertNull(RedditMarkdownParser.clampLinkTapOffset(0, 0))
    }

    @Test
    fun `markdown parse cache skips oversized inputs while caching normal inputs`() {
        val small = "Phase 8 normal markdown **check** ${System.nanoTime()}"
        val smallDoc = RedditMarkdownParser.parse(small)
        assertTrue(smallDoc.blocks.isNotEmpty())
        assertTrue(RedditMarkdownParser.isCachedForTest(small))

        val huge = "a".repeat(RedditMarkdownParser.MAX_CACHED_INPUT_LENGTH + 64)
        val hugeDoc = RedditMarkdownParser.parse(huge)
        assertTrue(hugeDoc.blocks.isNotEmpty())
        assertFalse("Oversized markdown inputs must not bloat the LRU cache", RedditMarkdownParser.isCachedForTest(huge))
    }

    // =========================================================================
    // 4. HistoryStore: Blank-ID Filtering, Read Cap on Load, Single-Item Removal
    // =========================================================================

    @Test
    fun `history store filters blank IDs on load and enforces readCap during hydration`() {
        val prefs = Prefs(InMemorySharedPreferences())
        prefs.setStringList(
            "x_history_alice",
            listOf(
                """{"id":"","handle":"ghost","name":"Ghost","text":"Empty id","permalink":"","ts":1000}""",
                """{"id":"   ","handle":"ghost2","name":"Ghost 2","text":"Whitespace id","permalink":"","ts":2000}""",
                """{"id":"valid_1","handle":"ada","name":"Ada","text":"Hello","permalink":"/ada/status/valid_1","ts":3000}""",
            ),
        )
        // Persisted newest-first: t5, t4, t3, t2, t1 plus a blank ID; cap = 3 should keep newest 3 (t5, t4, t3).
        prefs.setString("x_read_ids_alice", "t5:500,t4:400,t3:300,:999,t2:200,t1:100")

        val store = HistoryStore(prefs = prefs, saveScope = null, readCap = 3)
        store.onUserChanged("alice")

        assertEquals(listOf("valid_1"), store.state.value.map { it.id })
        assertTrue(store.contains("t5"))
        assertTrue(store.contains("t4"))
        assertTrue(store.contains("t3"))
        assertTrue(store.contains("valid_1"))
        assertFalse("Oldest entries beyond readCap must be evicted on load", store.contains("t1"))
        assertFalse("Oldest entries beyond readCap must be evicted on load", store.contains("t2"))
        assertFalse("Blank IDs must never enter read set", store.contains(""))

        // Blank tweet IDs passed to markViewed must be ignored
        store.markViewed(fakeTweet("   ", "ignored"))
        assertEquals(listOf("valid_1"), store.state.value.map { it.id })

        // Single-entry removal deletes both history card and read marker
        store.removeViewed("valid_1")
        assertTrue(store.state.value.isEmpty())
        assertFalse(store.contains("valid_1"))
    }

    // =========================================================================
    // 5. OfflineStore: Fault-Tolerant Parsing, Atomic Writes, Mutex Concurrency, Orphan Cleanup
    // =========================================================================

    @Test
    fun `offline index parser retains valid records when another record is malformed or blank`() {
        val raw = """
            [
              {"id":"101","handle":"alice","title":"First","at":1000},
              {"id":"","handle":"bad","title":"Blank ID","at":1001},
              {"handle":"missing_id","title":"No ID","at":1002},
              "not-an-object",
              {"id":"202","handle":"bob","title":"Second","at":2000}
            ]
        """.trimIndent()
        val parsed = OfflineStore.parseOfflineIndex(raw)
        assertEquals(listOf("101", "202"), parsed.map { it.id })
        assertEquals("alice", parsed[0].authorHandle)
        assertEquals("Second", parsed[1].title)
    }

    @Test
    fun `writeFileAtomically writes content cleanly without leaving sibling tmp files`() {
        val dir = tempFolder.newFolder("atomic_write_test")
        val target = File(dir, "thread.json")
        OfflineStore.writeFileAtomically(target, """{"v":1}""")
        assertEquals("""{"v":1}""", target.readText())
        OfflineStore.writeFileAtomically(target, """{"v":2}""")
        assertEquals("""{"v":2}""", target.readText())
        val leftoverTmps = dir.listFiles()?.filter { it.name.endsWith(".tmp") }.orEmpty()
        assertTrue("No temporary files should remain after atomic rename", leftoverTmps.isEmpty())
    }

    @Test
    fun `offline store serializes concurrent saves without losing entries and cleans orphans on clearAll`() = runBlocking {
        val filesDir = tempFolder.newFolder("offline_concurrency")
        val prefs = Prefs(InMemorySharedPreferences())
        val store = OfflineStore(
            filesDir = filesDir,
            prefs = prefs,
            threadLoader = { id ->
                delay(15L)
                ThreadConversation(focalTweet = fakeTweet(id, "Body for $id"))
            },
            imagePrefetcher = null,
            ioDispatcher = Dispatchers.IO,
        )
        store.onUserChanged("alice")

        val ids = (1..8).map { "tw_$it" }
        ids.map { id ->
            async(Dispatchers.Default) {
                store.save(fakeTweet(id, "Body for $id"))
            }
        }.awaitAll()

        assertEquals(ids.toSet(), store.state.value.map { it.id }.toSet())
        for (id in ids) {
            val loaded = store.read(id)
            assertNotNull("Expected saved thread $id to be readable", loaded)
            assertEquals("Body for $id", loaded?.focalTweet?.text)
        }

        // Remove one entry and verify siblings remain
        store.remove("tw_3")
        assertFalse(store.contains("tw_3"))
        assertEquals(7, store.state.value.size)

        // Seed an orphaned JSON file in alice's directory + a saved thread in bob's directory
        val aliceDir = File(filesDir, "x_offline_threads/u_alice")
        val orphan = File(aliceDir, "orphan_999.json").apply { writeText("{}") }
        assertTrue(orphan.exists())

        store.onUserChanged("bob")
        store.save(fakeTweet("bob_1", "Bob's thread"))
        assertEquals(listOf("bob_1"), store.state.value.map { it.id })

        // Switch back to alice and clearAll: must remove alice's files + orphan while leaving bob untouched
        store.onUserChanged("alice")
        store.clearAll()
        assertTrue(store.state.value.isEmpty())
        assertFalse("Orphaned thread file must be removed by clearAll", orphan.exists())

        store.onUserChanged("bob")
        assertEquals(listOf("bob_1"), store.state.value.map { it.id })
        assertNotNull(store.read("bob_1"))
    }

    // =========================================================================
    // 6. SummaryStore: Synchronized Persistence, Early Clear, Account Isolation
    // =========================================================================

    @Test
    fun `summary store supports add, delete, undo restore, clearAll, and strict account isolation`() {
        val dir = tempFolder.newFolder("summaries_test")
        val dispatcher = StandardTestDispatcher()
        val store = SummaryStore(filesDir = dir, ioDispatcher = dispatcher)

        store.onUserChanged("alice")
        dispatcher.scheduler.advanceUntilIdle()

        val s1 = fakeSummary("p1", "alice", "Summary 1")
        val s2 = fakeSummary("p2", "alice", "Summary 2")
        store.add(s1)
        store.add(s2)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("p2", "p1"), store.entries.value.map { it.postId })

        // Delete + Undo restore
        store.delete("p2")
        assertEquals(listOf("p1"), store.entries.value.map { it.postId })
        store.add(s2)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("p2", "p1"), store.entries.value.map { it.postId })

        // Switch to bob: alice's items must not leak
        store.onUserChanged("bob")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(store.entries.value.isEmpty())

        val b1 = fakeSummary("b1", "bob", "Bob summary")
        store.add(b1)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("b1"), store.entries.value.map { it.postId })

        // Switch back to alice and verify reload from disk
        val reloaded = SummaryStore(filesDir = dir, ioDispatcher = dispatcher)
        reloaded.onUserChanged("alice")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("p2", "p1"), reloaded.entries.value.map { it.postId })

        // Early clearAll before disk load completes must NOT resurrect disk entries
        val earlyClearStore = SummaryStore(filesDir = dir, ioDispatcher = dispatcher)
        earlyClearStore.onUserChanged("alice")
        earlyClearStore.clearAll() // called before dispatcher drains disk read
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue("Early clearAll must win over in-flight disk hydration", earlyClearStore.entries.value.isEmpty())

        // Verify cleared state persisted to disk
        val afterClear = SummaryStore(filesDir = dir, ioDispatcher = dispatcher)
        afterClear.onUserChanged("alice")
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(afterClear.entries.value.isEmpty())

        // Bob's summaries must remain intact
        afterClear.onUserChanged("bob")
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("b1"), afterClear.entries.value.map { it.postId })
    }

    // =========================================================================
    // Test Fixtures
    // =========================================================================

    private fun fakeTweet(id: String, text: String): Tweet = Tweet(
        id = id,
        author = XUser(id = "u_$id", handle = "user_$id", displayName = "User $id"),
        text = text,
        metrics = TweetMetrics(),
        viewerState = ViewerState(),
    )

    private fun fakeSummary(id: String, handle: String, text: String): SavedSummary = SavedSummary(
        postId = id,
        authorHandle = handle,
        title = "Title $id",
        permalink = "https://x.com/$handle/status/$id",
        style = "Concise",
        model = "gemini",
        text = text,
        createdAt = 1_700_000_000_000L,
    )

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = ConcurrentHashMap<String, Any>()

        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { pending[key] = null }
            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) map.clear()
                for ((k, v) in pending) {
                    if (v == null) map.remove(k) else map[k] = v
                }
            }
        }
    }
}
