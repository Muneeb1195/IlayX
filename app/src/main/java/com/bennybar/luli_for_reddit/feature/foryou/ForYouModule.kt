package com.bennybar.luli_for_reddit.feature.foryou

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * On-device "For You" engine (Ilay Mix) for X.
 * Learns strictly locally in [Prefs] and never sends behavioral telemetry anywhere.
 */
class ForYouModule(private val c: AppContainer) : UserScoped {
    private val track: () -> Boolean = { c.settings.value.trackHistory }

    val authorInterest = WeightedMapStore(c.prefs, "x_fy_authors", track)
    val keywordInterest = WeightedMapStore(c.prefs, "x_fy_keywords", track)
    val typeStats = TypeStatsStore(c.prefs, track)
    val impressions = ImpressionStore(c.prefs, track)
    val explicit = ExplicitPrefsStore(c.prefs)

    private val _meta = MutableStateFlow<Map<String, ForYouMeta>>(emptyMap())
    val meta: StateFlow<Map<String, ForYouMeta>> = _meta

    val learner = ForYouLearner(this)

    override fun onUserChanged(username: String) {
        authorInterest.load(username)
        keywordInterest.load(username)
        typeStats.load(username)
        impressions.load(username)
        explicit.load(username)
        _meta.value = emptyMap()
        learner.resetSession()
    }

    fun flush() {
        authorInterest.flush()
        keywordInterest.flush()
        typeStats.flush()
        impressions.flush()
    }

    fun clearLearned() {
        authorInterest.clear()
        keywordInterest.clear()
        typeStats.clear()
        impressions.clear()
        _meta.value = emptyMap()
    }

    fun reasonFor(tweetId: String): String? = _meta.value[tweetId]?.reason

    fun metaFor(tweetId: String): ForYouMeta? = _meta.value[tweetId]

    /**
     * Fetches candidate posts from Following + X For You (+ optional first pinned List),
     * then blends & ranks them 100% locally via [rankXForYou].
     */
    suspend fun loadIlayMix(forceRefresh: Boolean = false): TimelinePage = coroutineScope {
        val followingDef = async { runCatching { c.repository.homeTimeline(forYou = false, forceRefresh = forceRefresh).tweets }.getOrDefault(emptyList()) }
        val forYouDef = async { runCatching { c.repository.homeTimeline(forYou = true, forceRefresh = forceRefresh).tweets }.getOrDefault(emptyList()) }
        val pinnedListId = c.settings.value.pinnedListIds.firstOrNull()
        val listDef = async {
            if (pinnedListId.isNullOrBlank()) emptyList()
            else runCatching { c.repository.listTimeline(pinnedListId).tweets }.getOrDefault(emptyList())
        }

        val candidates = ArrayList<XCandidate>()
        followingDef.await().forEach { candidates.add(XCandidate(it, "following")) }
        listDef.await().forEach { candidates.add(XCandidate(it, "list")) }
        forYouDef.await().forEach { candidates.add(XCandidate(it, "foryou")) }

        if (candidates.isEmpty()) return@coroutineScope TimelinePage(emptyList())

        val result = withContext(Dispatchers.Default) {
            rankXForYou(
                pool = candidates,
                inputs = XRankInputs(
                    authorInterest = authorInterest.snapshot(),
                    keywordInterest = keywordInterest.snapshot(),
                    typeStats = typeStats.snapshot(),
                    impressions = impressions.snapshot(),
                    explicit = explicit.value,
                ),
                pageSize = 60,
            )
        }
        _meta.value = result.meta
        TimelinePage(tweets = result.ranked, bottomCursor = null)
    }
}

/** Single place where Ilay Mix learns from user interactions. */
class ForYouLearner internal constructor(private val m: ForYouModule) {
    private val seen = HashSet<String>()
    private val passive = HashSet<String>()

    fun resetSession() {
        seen.clear()
        passive.clear()
    }

    fun impression(tweet: Tweet) {
        if (!seen.add(tweet.id)) return
        m.impressions.record(tweet.id)
        m.typeStats.recordSeen(XKeywords.mediaTypeKey(tweet))
    }

    fun open(tweet: Tweet) {
        if (!passive.add("open:${tweet.id}")) return
        bumpAll(tweet, authorDelta = 0.25, keywordDelta = 0.12)
    }

    fun dwell(tweet: Tweet) {
        if (!passive.add("dwell:${tweet.id}")) return
        bumpAll(tweet, authorDelta = 0.35, keywordDelta = 0.18)
        m.typeStats.recordEngaged(XKeywords.mediaTypeKey(tweet))
    }

    fun read(tweet: Tweet, long: Boolean) {
        val tag = if (long) "longread:${tweet.id}" else "read:${tweet.id}"
        if (!passive.add(tag)) return
        val w = if (long) 0.55 else 0.3
        bumpAll(tweet, authorDelta = w, keywordDelta = w * 0.5)
    }

    fun bounce(tweet: Tweet) {
        if (!passive.add("bounce:${tweet.id}")) return
        bumpAll(tweet, authorDelta = -0.15, keywordDelta = -0.08)
    }

    fun viewMedia(tweet: Tweet) {
        if (!passive.add("media:${tweet.id}")) return
        bumpAll(tweet, authorDelta = 0.2, keywordDelta = 0.1)
        m.typeStats.recordEngaged(XKeywords.mediaTypeKey(tweet))
    }

    fun like(tweet: Tweet, liked: Boolean) {
        val d = if (liked) 0.65 else -0.45
        bumpAll(tweet, authorDelta = d, keywordDelta = d * 0.45)
        if (liked) m.typeStats.recordEngaged(XKeywords.mediaTypeKey(tweet))
    }

    fun repost(tweet: Tweet, reposted: Boolean) {
        val d = if (reposted) 0.8 else -0.5
        bumpAll(tweet, authorDelta = d, keywordDelta = d * 0.5)
    }

    fun bookmark(tweet: Tweet, bookmarked: Boolean) {
        val d = if (bookmarked) 0.9 else -0.45
        bumpAll(tweet, authorDelta = d, keywordDelta = d * 0.55)
    }

    fun reply(tweet: Tweet) {
        bumpAll(tweet, authorDelta = 1.0, keywordDelta = 0.5)
    }

    fun share(tweet: Tweet) {
        bumpAll(tweet, authorDelta = 0.75, keywordDelta = 0.4)
    }

    private fun bumpAll(tweet: Tweet, authorDelta: Double, keywordDelta: Double) {
        m.authorInterest.bump(tweet.author.handle, authorDelta)
        for (kw in XKeywords.extract(tweet.text, limit = 6)) {
            m.keywordInterest.bump(kw, keywordDelta)
        }
    }
}
