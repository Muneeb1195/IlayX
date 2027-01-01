package com.bennybar.luli_for_reddit.feature.post

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.model.ReplyBranch
import com.bennybar.luli_for_reddit.model.Tweet

/** Flattened view row for a single reply inside a connected [ReplyBranch]. */
@Immutable
data class ReplyNode(
    val tweet: Tweet,
    val depth: Int,
    val branchIndex: Int,
    val branchId: String,
    val isFirstInBranch: Boolean,
    val isLastInBranch: Boolean,
    val isCollapsed: Boolean = false,
    val hiddenChildCount: Int = 0,
    val showMoreCursor: String? = null,
    val showMoreLabel: String = "Show more replies",
)

/**
 * Pure Kotlin reply-thread operations (unit-testable, no Android dependency),
 * modeled after Ilay's original `CommentTree.kt`.
 */
object ReplyTree {
    /** Stable key for identifying a reply branch. */
    fun branchKey(branch: ReplyBranch, index: Int): String =
        branch.tweets.firstOrNull()?.id?.takeIf { it.isNotBlank() } ?: "branch_$index"

    /**
     * Flattens connected [ReplyBranch] turns into visible [ReplyNode] rows respecting [collapsedIds].
     * When a turn's tweet ID is in [collapsedIds], subsequent turns in that same branch are hidden
     * and the collapsed row reports [ReplyNode.hiddenChildCount].
     */
    fun flatten(
        branches: List<ReplyBranch>,
        collapsedIds: Set<String> = emptySet(),
    ): List<ReplyNode> {
        val out = ArrayList<ReplyNode>()
        branches.forEachIndexed { bIdx, branch ->
            val tweets = branch.tweets
            if (tweets.isEmpty()) return@forEachIndexed
            val bId = branchKey(branch, bIdx)
            val total = tweets.size
            for (i in tweets.indices) {
                val t = tweets[i]
                val collapsed = t.id in collapsedIds
                val remaining = total - i - 1
                val isLastVisible = collapsed || i == total - 1
                out.add(
                    ReplyNode(
                        tweet = t,
                        depth = i.coerceAtMost(4),
                        branchIndex = bIdx,
                        branchId = bId,
                        isFirstInBranch = i == 0,
                        isLastInBranch = isLastVisible,
                        isCollapsed = collapsed,
                        hiddenChildCount = if (collapsed) remaining else 0,
                        showMoreCursor = if (i == total - 1 && !collapsed) branch.showMoreCursor else null,
                        showMoreLabel = branch.showMoreLabel.ifBlank { "Show more replies" },
                    ),
                )
                if (collapsed) break
            }
        }
        return out
    }

    /**
     * Splices newly fetched [fetched] branches into [branches] at [branchIndex] in place of
     * that branch's "Show more replies" cursor, deduplicating tweet IDs so LazyColumn keys
     * never collide.
     */
    fun spliceMoreReplies(
        branches: List<ReplyBranch>,
        branchIndex: Int,
        fetched: List<ReplyBranch>,
    ): List<ReplyBranch> {
        if (branchIndex !in branches.indices) return branches
        val seenIds = branches.flatMap { it.tweets }.mapTo(HashSet()) { it.id }
        val target = branches[branchIndex]
        val extraTweets = mutableListOf<Tweet>()
        val extraBranches = mutableListOf<ReplyBranch>()
        var updatedCursor: String? = null
        var updatedLabel = target.showMoreLabel

        fetched.forEachIndexed { idx, br ->
            val fresh = br.tweets.filter { seenIds.add(it.id) }
            if (idx == 0 && fresh.isNotEmpty()) {
                extraTweets.addAll(fresh)
                updatedCursor = br.showMoreCursor
                if (br.showMoreLabel.isNotBlank()) updatedLabel = br.showMoreLabel
            } else if (fresh.isNotEmpty() || !br.showMoreCursor.isNullOrBlank()) {
                extraBranches.add(br.copy(tweets = fresh))
            }
        }

        val out = ArrayList<ReplyBranch>(branches.size + extraBranches.size)
        branches.forEachIndexed { i, br ->
            if (i == branchIndex) {
                out.add(
                    br.copy(
                        tweets = br.tweets + extraTweets,
                        showMoreCursor = updatedCursor,
                        showMoreLabel = updatedLabel,
                    ),
                )
                out.addAll(extraBranches)
            } else {
                out.add(br)
            }
        }
        return out
    }
}
