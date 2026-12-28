package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.feature.foryou.ExplicitPrefs
import com.bennybar.luli_for_reddit.feature.foryou.XCandidate
import com.bennybar.luli_for_reddit.feature.foryou.XKeywords
import com.bennybar.luli_for_reddit.feature.foryou.XRankInputs
import com.bennybar.luli_for_reddit.feature.foryou.rankXForYou
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.XUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XForYouRankerTest {

    private val now = 1_760_000_000_000L

    private fun tweet(
        id: String,
        handle: String,
        text: String,
        likes: Long = 10,
        reposts: Long = 2,
        replies: Long = 1,
        ageHours: Long = 2,
    ): Tweet = Tweet(
        id = id,
        author = XUser(id = "u_$handle", handle = handle, displayName = handle),
        text = text,
        createdAtEpochMs = now - ageHours * 3_600_000L,
        metrics = TweetMetrics(likes = likes, reposts = reposts, replies = replies),
    )

    @Test
    fun `explicit More preference boosts author above neutral high-engagement tweet`() {
        val pool = listOf(
            XCandidate(tweet("1", "alice", "Kotlin Compose animations guide", likes = 50), "following"),
            XCandidate(tweet("2", "bob", "General random news update", likes = 500), "foryou"),
        )
        val result = rankXForYou(
            pool = pool,
            inputs = XRankInputs(
                explicit = ExplicitPrefs(authors = mapOf("alice" to 1)),
                nowMs = now,
            ),
        )
        assertEquals("1", result.ranked.first().id)
        assertTrue(result.meta["1"]!!.reason.contains("@alice"))
    }

    @Test
    fun `explicit Less preference and impression fatigue demote tweet`() {
        val pool = listOf(
            XCandidate(tweet("1", "noisy", "Hot take spam", likes = 300), "foryou"),
            XCandidate(tweet("2", "good", "Deep dive into Android coroutines", likes = 40), "following"),
        )
        val result = rankXForYou(
            pool = pool,
            inputs = XRankInputs(
                explicit = ExplicitPrefs(authors = mapOf("noisy" to -1)),
                impressions = mapOf("1" to 4),
                nowMs = now,
            ),
        )
        assertEquals("2", result.ranked.first().id)
    }

    @Test
    fun `keyword extractor drops stop words and hashes`() {
        val kws = XKeywords.extract("The new #Kotlin and Compose release is amazing for Android!")
        assertTrue("kotlin" in kws)
        assertTrue("compose" in kws)
        assertTrue("android" in kws)
        assertTrue("the" !in kws)
        assertTrue("and" !in kws)
    }
}
