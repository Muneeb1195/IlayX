package com.bennybar.luli_for_reddit

import com.bennybar.luli_for_reddit.feature.post.ReplyTree
import com.bennybar.luli_for_reddit.model.ReplyBranch
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XUser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyTreeTest {

    private fun tweet(id: String, text: String = "hello $id"): Tweet = Tweet(
        id = id,
        author = XUser(id = "u_$id", handle = "user_$id", displayName = "User $id"),
        text = text,
    )

    @Test
    fun `flatten marks first and last nodes and hides collapsed children`() {
        val branches = listOf(
            ReplyBranch(
                tweets = listOf(tweet("1"), tweet("2"), tweet("3")),
                showMoreCursor = "cur_a",
                showMoreLabel = "Show more",
            ),
            ReplyBranch(tweets = listOf(tweet("4"))),
        )

        val expanded = ReplyTree.flatten(branches)
        assertEquals(listOf("1", "2", "3", "4"), expanded.map { it.tweet.id })
        assertTrue(expanded[0].isFirstInBranch)
        assertFalse(expanded[0].isLastInBranch)
        assertTrue(expanded[2].isLastInBranch)
        assertEquals("cur_a", expanded[2].showMoreCursor)
        assertTrue(expanded[3].isFirstInBranch && expanded[3].isLastInBranch)

        val collapsed = ReplyTree.flatten(branches, collapsedIds = setOf("1"))
        assertEquals(listOf("1", "4"), collapsed.map { it.tweet.id })
        assertTrue(collapsed[0].isCollapsed)
        assertTrue(collapsed[0].isLastInBranch)
        assertEquals(2, collapsed[0].hiddenChildCount)
    }

    @Test
    fun `spliceMoreReplies deduplicates tweet ids and appends in place`() {
        val initial = listOf(
            ReplyBranch(tweets = listOf(tweet("1"), tweet("2")), showMoreCursor = "cur_1"),
            ReplyBranch(tweets = listOf(tweet("10"))),
        )
        val fetched = listOf(
            ReplyBranch(tweets = listOf(tweet("2"), tweet("3"), tweet("4")), showMoreCursor = "cur_2"),
            ReplyBranch(tweets = listOf(tweet("5"))),
        )

        val spliced = ReplyTree.spliceMoreReplies(initial, branchIndex = 0, fetched = fetched)
        assertEquals(3, spliced.size)
        assertEquals(listOf("1", "2", "3", "4"), spliced[0].tweets.map { it.id })
        assertEquals("cur_2", spliced[0].showMoreCursor)
        assertEquals(listOf("5"), spliced[1].tweets.map { it.id })
        assertEquals(listOf("10"), spliced[2].tweets.map { it.id })
    }
}
