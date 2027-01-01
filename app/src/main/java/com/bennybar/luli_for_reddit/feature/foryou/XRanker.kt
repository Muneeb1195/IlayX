package com.bennybar.luli_for_reddit.feature.foryou

import androidx.compose.runtime.Immutable
import com.bennybar.luli_for_reddit.model.Tweet
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/** Candidate tweet entering the on-device Ilay Mix ranker. */
@Immutable
data class XCandidate(
    val tweet: Tweet,
    val source: String, // "following", "foryou", "list", "community"
)

/** Explanation metadata surfaced on feed cards and inside Tune For You. */
@Immutable
data class ForYouMeta(
    val reason: String,
    val why: List<String>,
)

data class XRankInputs(
    val authorInterest: Map<String, Double> = emptyMap(),
    val keywordInterest: Map<String, Double> = emptyMap(),
    val typeStats: Map<String, Pair<Double, Double>> = emptyMap(),
    val impressions: Map<String, Int> = emptyMap(),
    val explicit: ExplicitPrefs = ExplicitPrefs(),
    val nowMs: Long = System.currentTimeMillis(),
)

data class XRankResult(
    val ranked: List<Tweet>,
    val meta: Map<String, ForYouMeta>,
)

/**
 * Pure Kotlin on-device "For You" ranker for X, modeled directly after Ilay's original `Ranker.kt`:
 * - Every multiplier is strictly positive so negative signals never invert the score sign.
 * - Normalizes engagement velocity (`(likes + 2*reposts + 1.5*replies) / ageHours`) as a
 *   within-pool percentile so smaller followed accounts compete fairly.
 * - Blends author affinity, keyword match, media-type lift, explicit More/Less tuning,
 *   impression fatigue, and same-story deduplication.
 */
fun rankXForYou(
    pool: List<XCandidate>,
    inputs: XRankInputs,
    pageSize: Int = 50,
): XRankResult {
    if (pool.isEmpty()) return XRankResult(emptyList(), emptyMap())

    val deduped = pool.distinctBy { it.tweet.id }

    fun ageHours(t: Tweet): Double =
        if (t.createdAtEpochMs <= 0L) 6.0
        else max((inputs.nowMs - t.createdAtEpochMs) / 3_600_000.0, 0.5)

    fun engagementVelocity(t: Tweet): Double {
        val m = t.metrics
        val raw = m.likes + (2.0 * m.reposts) + (1.5 * m.replies) + (0.5 * m.bookmarks)
        return raw / ageHours(t)
    }

    val velocities = deduped.map { engagementVelocity(it.tweet) }.sorted()
    fun velocityPct(t: Tweet): Double {
        if (velocities.size <= 1) return 0.5
        val v = engagementVelocity(t)
        var lo = 0
        while (lo < velocities.size && velocities[lo] < v) lo++
        return lo.toDouble() / (velocities.size - 1)
    }

    var totalSeen = 0.0
    var totalEng = 0.0
    for (p in inputs.typeStats.values) {
        totalSeen += p.first
        totalEng += p.second
    }
    val globalCtr = (totalEng + 1.0) / (totalSeen + 6.0)
    fun typeMultiplier(t: Tweet): Double {
        val st = inputs.typeStats[XKeywords.mediaTypeKey(t)] ?: return 1.0
        if (st.first < 5.0) return 1.0
        val lift = ln(((st.second + 1.0) / (st.first + 6.0)) / globalCtr).coerceIn(-0.45, 0.45)
        return exp(0.55 * lift)
    }

    data class Scored(
        val candidate: XCandidate,
        val score: Double,
        val meta: ForYouMeta,
        val words: Set<String>,
    )

    val scored = deduped.map { c ->
        val t = c.tweet
        val handle = t.author.handle.lowercase()
        val words = XKeywords.extract(t.text).toSet()
        val why = mutableListOf<String>()

        val vel = velocityPct(t)
        val recency = exp(-ageHours(t) / 28.0) // soft 28h decay
        val base = 0.45 + (0.55 * vel) + (0.35 * recency)

        // Author affinity
        val authorRaw = inputs.authorInterest[handle] ?: 0.0
        val authorMult = exp((authorRaw * 0.16).coerceIn(-0.7, 0.9))
        if (authorRaw >= 0.8) why.add("You engage with @${t.author.handle}")

        // Keyword affinity
        var kwSum = 0.0
        var topKw: String? = null
        var topKwScore = 0.0
        for (w in words) {
            val s = inputs.keywordInterest[w] ?: 0.0
            kwSum += s
            if (s > topKwScore) {
                topKwScore = s
                topKw = w
            }
        }
        val kwMult = exp((kwSum * 0.08).coerceIn(-0.5, 0.85))
        if (topKw != null && topKwScore >= 0.6) why.add("Matches your interest in $topKw")

        // Explicit More/Less preferences (always strong)
        val explicitAuthor = inputs.explicit.authors[handle] ?: 0
        val explicitAuthorMult = when {
            explicitAuthor > 0 -> { why.add("More from @${t.author.handle}"); 1.65 }
            explicitAuthor < 0 -> 0.18
            else -> 1.0
        }
        val explicitKwMult = words.fold(1.0) { acc, w ->
            when (inputs.explicit.keywords[w] ?: 0) {
                1 -> acc * 1.25
                -1 -> acc * 0.45
                else -> acc
            }
        }

        // Source boost (slight preference for Following/Lists over raw algorithmic)
        val sourceMult = when (c.source) {
            "following" -> 1.15
            "list", "community" -> 1.1
            else -> 1.0
        }

        // Impression fatigue (demote posts seen repeatedly without engagement)
        val seenCount = inputs.impressions[t.id] ?: 0
        val fatigueMult = exp(-0.32 * seenCount.coerceAtMost(4))

        val finalScore = base * authorMult * kwMult * typeMultiplier(t) *
            explicitAuthorMult * explicitKwMult * sourceMult * fatigueMult

        val reason = when {
            explicitAuthor > 0 -> "More from @${t.author.handle}"
            authorRaw >= 0.8 -> "Because you engage with @${t.author.handle}"
            topKw != null && topKwScore >= 0.6 -> "Topic: $topKw"
            c.source == "following" && vel >= 0.7 -> "Rising in your Following"
            c.source == "list" -> "From your pinned List"
            c.source == "community" -> "From your Community"
            vel >= 0.8 -> "Trending in your feed"
            else -> "Picked on-device"
        }

        Scored(c, finalScore, ForYouMeta(reason, why), words)
    }.sortedByDescending { it.score }

    // Light same-story deduplication so multiple near-identical posts don't cluster
    val out = ArrayList<Tweet>(pageSize.coerceAtMost(scored.size))
    val metaMap = LinkedHashMap<String, ForYouMeta>()
    val acceptedWords = ArrayList<Set<String>>()

    for (item in scored) {
        if (out.size >= pageSize) break
        val isDuplicateStory = item.words.size >= 4 && acceptedWords.any { prev ->
            val overlap = prev.intersect(item.words).size
            overlap.toDouble() / minOf(prev.size, item.words.size) >= 0.68
        }
        if (isDuplicateStory && out.size < scored.size - 1) continue
        out.add(item.candidate.tweet)
        metaMap[item.candidate.tweet.id] = item.meta
        acceptedWords.add(item.words)
    }

    return XRankResult(out, metaMap)
}
