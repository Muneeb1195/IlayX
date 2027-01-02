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

internal const val MIN_EXPLICIT_KW_MULT = 0.15
internal const val MAX_EXPLICIT_KW_MULT = 2.5
internal const val MIN_DEDUP_WORD_COUNT = 4

/** O(log N) lower-bound percentile lookup over a pre-sorted array of engagement velocities. */
internal fun lowerBoundVelocityPercentile(sorted: DoubleArray, value: Double): Double {
    if (sorted.size <= 1) return 0.5
    var lo = 0
    var hi = sorted.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (sorted[mid] < value) lo = mid + 1 else hi = mid
    }
    return lo.toDouble() / (sorted.size - 1)
}

/**
 * Pure Kotlin on-device "For You" ranker for X, modeled directly after Ilay's original `Ranker.kt`:
 * - Every multiplier is strictly positive so negative signals never invert the score sign.
 * - Normalizes engagement velocity (`(likes + 2*reposts + 1.5*replies + 0.5*bookmarks) / ageHours`)
 *   as an O(N log N) within-pool percentile so smaller followed accounts compete fairly.
 * - Blends author affinity, keyword match, media-type lift, bounded explicit More/Less tuning,
 *   impression fatigue, and same-story deduplication (requiring >= 4 words on both posts).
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

    fun engagementVelocity(t: Tweet, hours: Double): Double {
        val m = t.metrics
        val raw = m.likes + (2.0 * m.reposts) + (1.5 * m.replies) + (0.5 * m.bookmarks)
        return raw / hours
    }

    val ageByIdx = DoubleArray(deduped.size)
    val velocityByIdx = DoubleArray(deduped.size)
    for (i in deduped.indices) {
        val hours = ageHours(deduped[i].tweet)
        ageByIdx[i] = hours
        velocityByIdx[i] = engagementVelocity(deduped[i].tweet, hours)
    }
    val sortedVelocities = velocityByIdx.sortedArray()

    var totalSeen = 0.0
    var totalEng = 0.0
    for (p in inputs.typeStats.values) {
        if (p.first.isFinite() && p.first > 0.0) totalSeen += p.first
        if (p.second.isFinite() && p.second > 0.0) totalEng += p.second
    }
    val globalCtr = (totalEng + 1.0) / (totalSeen + 6.0)
    fun typeMultiplier(t: Tweet): Double {
        val st = inputs.typeStats[XKeywords.mediaTypeKey(t)] ?: return 1.0
        if (!st.first.isFinite() || !st.second.isFinite() || st.first < 5.0) return 1.0
        val lift = ln(((st.second.coerceAtLeast(0.0) + 1.0) / (st.first + 6.0)) / globalCtr).coerceIn(-0.45, 0.45)
        return exp(0.55 * lift)
    }

    data class Scored(
        val candidate: XCandidate,
        val score: Double,
        val meta: ForYouMeta,
        val words: Set<String>,
    )

    val scored = deduped.mapIndexed { idx, c ->
        val t = c.tweet
        val handle = t.author.handle.lowercase()
        val words = XKeywords.extract(t.text).toSet()
        val why = mutableListOf<String>()

        val vel = lowerBoundVelocityPercentile(sortedVelocities, velocityByIdx[idx])
        val recency = exp(-ageByIdx[idx] / 28.0) // soft 28h decay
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

        // Explicit More/Less preferences (strong, bounded)
        val explicitAuthor = inputs.explicit.authors[handle] ?: 0
        val explicitAuthorMult = when {
            explicitAuthor > 0 -> { why.add("More from @${t.author.handle}"); 1.65 }
            explicitAuthor < 0 -> 0.18
            else -> 1.0
        }
        var rawExplicitKwMult = 1.0
        var boostedExplicitKw: String? = null
        for (w in words) {
            when (inputs.explicit.keywords[w] ?: 0) {
                1 -> {
                    rawExplicitKwMult *= 1.25
                    if (boostedExplicitKw == null) boostedExplicitKw = w
                }
                -1 -> rawExplicitKwMult *= 0.45
            }
        }
        val explicitKwMult = rawExplicitKwMult.coerceIn(MIN_EXPLICIT_KW_MULT, MAX_EXPLICIT_KW_MULT)
        if (boostedExplicitKw != null) why.add("Boosted topic: $boostedExplicitKw")

        // Source boost (slight preference for Following/Lists over raw algorithmic)
        val sourceMult = when (c.source) {
            "following" -> 1.15
            "list", "community" -> 1.1
            else -> 1.0
        }

        // Impression fatigue (demote posts seen repeatedly without engagement)
        val seenCount = (inputs.impressions[t.id] ?: 0).coerceAtLeast(0)
        val fatigueMult = exp(-0.32 * seenCount.coerceAtMost(4))

        val finalScore = base * authorMult * kwMult * typeMultiplier(t) *
            explicitAuthorMult * explicitKwMult * sourceMult * fatigueMult

        val reason = when {
            explicitAuthor > 0 -> "More from @${t.author.handle}"
            boostedExplicitKw != null -> "Boosted topic: $boostedExplicitKw"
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

    // Light same-story deduplication so multiple near-identical posts don't cluster.
    // Both compared posts must have >= MIN_DEDUP_WORD_COUNT words so short 1-3 word posts
    // never cause false-positive drops of longer unrelated tweets sharing a single word.
    val out = ArrayList<Tweet>(pageSize.coerceAtMost(scored.size))
    val metaMap = LinkedHashMap<String, ForYouMeta>()
    val acceptedWords = ArrayList<Set<String>>()

    for (item in scored) {
        if (out.size >= pageSize) break
        val isDuplicateStory = item.words.size >= MIN_DEDUP_WORD_COUNT && acceptedWords.any { prev ->
            prev.size >= MIN_DEDUP_WORD_COUNT && run {
                val overlap = prev.intersect(item.words).size
                overlap.toDouble() / minOf(prev.size, item.words.size) >= 0.68
            }
        }
        if (isDuplicateStory && out.size < scored.size - 1) continue
        out.add(item.candidate.tweet)
        metaMap[item.candidate.tweet.id] = item.meta
        if (item.words.size >= MIN_DEDUP_WORD_COUNT) {
            acceptedWords.add(item.words)
        }
    }

    return XRankResult(out, metaMap)
}
