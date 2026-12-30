package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.core.storage.AesGcmEnvelope
import com.bennybar.luli_for_reddit.model.CommunitiesHubData
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.TrendItem
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XCommunity
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.state.ScreenStateStore
import com.bennybar.luli_for_reddit.state.ScrollAnchor
import com.bennybar.luli_for_reddit.ui.computeDeferredScrollRestore
import javax.crypto.KeyGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatePreservationAndCryptoTest {

    @Test
    fun screenStateStore_evictsLruScrollAnchorsAndClearsOnAccountSwitch() {
        val store = ScreenStateStore(maxScrollAnchors = 2, maxProfiles = 2, maxThreads = 2, maxSearchQueries = 2)

        store.saveScroll("home:for_you", 12, 180)
        store.saveScroll("home:following", 5, 44)
        // Touch home:for_you so home:following becomes LRU
        assertEquals(ScrollAnchor(12, 180), store.getScroll("home:for_you"))
        store.saveScroll("explore", 3, 20)

        assertEquals(ScrollAnchor(12, 180), store.getScroll("home:for_you"))
        assertNull(store.getScroll("home:following"))
        assertEquals(ScrollAnchor(3, 20), store.getScroll("explore"))

        // Populate other caches and confirm onUserChanged clears everything cleanly
        val user = XUser(id = "u1", handle = "alice", displayName = "Alice")
        val tweet = Tweet(id = "t1", author = user, text = "Hello")
        store.putProfile("@Alice", user, following = true, nowMs = 1_000L)
        store.putThread("t1", ThreadConversation(focalTweet = tweet), quotes = listOf(tweet), sortMode = "Recency", nowMs = 1_000L)
        store.updateSearch("Compose") { it.copy(peopleHeader = listOf(user), peopleUsers = listOf(user)) }
        store.putTrends(listOf(TrendItem(name = "#Android", query = "#Android")), nowMs = 1_000L)
        store.putLists(listOf(XList(id = "l1", name = "Devs")), nowMs = 1_000L)
        store.putCommunitiesHub(CommunitiesHubData(discovered = listOf(XCommunity(id = "c1", name = "Kotlin"))), nowMs = 1_000L)
        store.putCommunityMembership("c1", true)

        assertNotNull(store.getProfile("alice"))
        assertEquals("Recency", store.getThread("t1")?.sortMode)
        assertEquals(1, store.getSearch("compose")?.peopleUsers?.size)

        store.onUserChanged("bob")

        assertNull(store.getScroll("home:for_you"))
        assertNull(store.getProfile("alice"))
        assertNull(store.getThread("t1"))
        assertNull(store.getSearch("compose"))
        assertTrue(store.getTrends().first.isEmpty())
        assertTrue(store.getLists().first.isEmpty())
        assertTrue(store.getCommunitiesHub().first.isEmpty)
        assertTrue(store.getCommunityMemberships().isEmpty())
    }

    @Test
    fun computeDeferredScrollRestore_handlesHydrationClampingAndUserMovement() {
        val pending = ScrollAnchor(index = 25, offset = 140)

        // List not hydrated yet -> wait
        assertNull(computeDeferredScrollRestore(pending, currentIndex = 0, currentOffset = 0, itemCount = 0))

        // List hydrated with plenty of items -> exact restore
        assertEquals(
            ScrollAnchor(index = 25, offset = 140),
            computeDeferredScrollRestore(pending, currentIndex = 0, currentOffset = 0, itemCount = 40),
        )

        // List hydrated with fewer items -> clamp index safely and reset offset
        assertEquals(
            ScrollAnchor(index = 9, offset = 0),
            computeDeferredScrollRestore(pending, currentIndex = 0, currentOffset = 0, itemCount = 10),
        )

        // User already scrolled -> do not override
        assertNull(computeDeferredScrollRestore(pending, currentIndex = 2, currentOffset = 0, itemCount = 40))

        // Top anchor needs no restore
        assertNull(computeDeferredScrollRestore(ScrollAnchor(0, 0), currentIndex = 0, currentOffset = 0, itemCount = 40))
    }

    @Test
    fun aesGcmEnvelope_roundTripsUsesFreshIvAndRejectsTampering() {
        val gen = KeyGenerator.getInstance("AES").apply { init(256) }
        val keyA = gen.generateKey()
        val keyB = gen.generateKey()

        val secret = """{"auth_token":"abc123","ct0":"xyz789","emoji":"✨"}"""
        val enc1 = AesGcmEnvelope.encrypt(secret, keyA)
        val enc2 = AesGcmEnvelope.encrypt(secret, keyA)

        assertTrue(enc1.startsWith("v2:"))
        assertNotEquals("Each write must use a fresh random 12-byte IV", enc1, enc2)
        assertEquals(secret, AesGcmEnvelope.decrypt(enc1, keyA))
        assertEquals(secret, AesGcmEnvelope.decrypt(enc2, keyA))

        // Wrong key must fail authentication cleanly (null, no crash)
        assertNull(AesGcmEnvelope.decrypt(enc1, keyB))

        // Tampered ciphertext must fail GCM tag verification cleanly
        val tampered = enc1.dropLast(2) + if (enc1.endsWith("AA")) "BB" else "AA"
        assertNull(AesGcmEnvelope.decrypt(tampered, keyA))

        // Legacy/unprefixed payload rejected cleanly
        assertNull(AesGcmEnvelope.decrypt("plain-text", keyA))
    }
}
