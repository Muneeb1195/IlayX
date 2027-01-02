package com.bennybar.luli_for_reddit.feature.foryou

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.SocketTimeoutException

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
        learner.resetSession()
    }

    fun reasonFor(tweetId: String): String? = _meta.value[tweetId]?.reason

    fun metaFor(tweetId: String): ForYouMeta? = _meta.value[tweetId]

    private fun updateMeta(incoming: Map<String, ForYouMeta>, merge: Boolean) {
        if (!merge) {
            _meta.value = capMap(incoming, MAX_META_ENTRIES)
        } else {
            _meta.update { prev -> capMap(prev + incoming, MAX_META_ENTRIES) }
        }
    }

    /** Instant cache-first Ilay Mix from in-memory/disk cached Home timelines (zero network wait). */
    suspend fun loadCachedIlayMix(): TimelinePage? {
        val cachedFollowing = runCatchingCancellable { c.repository.readCachedHome(following = true) }.getOrNull()
        val cachedForYou = runCatchingCancellable { c.repository.readCachedHome(following = false) }.getOrNull()
        val candidates = ArrayList<XCandidate>()
        cachedFollowing?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "following")) }
        cachedForYou?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "foryou")) }
        if (candidates.isEmpty()) return null
        val result = rankCandidates(candidates, pageSize = 60)
        updateMeta(result.meta, merge = true)
        val cursor = encodeMixCursor(
            forYou = cachedForYou?.bottomCursor,
            following = cachedFollowing?.bottomCursor,
            list = null,
        )
        return TimelinePage(tweets = result.ranked, bottomCursor = cursor)
    }

    /**
     * Progressive Ilay Mix loader:
     * - Fires X For You, Following, and optional Pinned List concurrently.
     * - Caps secondary sources at [SECONDARY_SOURCE_TIMEOUT_MS] so a slow/404-healing source never stalls the feed.
     * - Emits an immediate ranked [onPartial] page as soon as the first source returns (~300ms),
     *   then blends & re-ranks once remaining sources arrive.
     * - Returns a composite cursor so scrolling to the bottom paginates smoothly.
     */
    suspend fun loadIlayMixProgressive(
        forceRefresh: Boolean = false,
        onPartial: (TimelinePage) -> Unit = {},
    ): TimelinePage = coroutineScope {
        val pinnedListId = c.settings.value.pinnedListIds.firstOrNull()?.takeIf { it.isNotBlank() }
        val totalSources = if (pinnedListId != null) 3 else 2
        val lock = Mutex()
        var forYouPage: TimelinePage? = null
        var followingPage: TimelinePage? = null
        var listPage: TimelinePage? = null
        var emittedPartial = false
        var completedSources = 0

        suspend fun buildRankedPage(mergeMeta: Boolean): TimelinePage {
            val (fySnap, flSnap, lsSnap) = lock.withLock {
                Triple(forYouPage, followingPage, listPage)
            }
            val candidates = ArrayList<XCandidate>()
            flSnap?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "following")) }
            lsSnap?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "list")) }
            fySnap?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "foryou")) }
            if (candidates.isEmpty()) return TimelinePage(emptyList())
            val result = rankCandidates(candidates, pageSize = 60)
            updateMeta(result.meta, merge = mergeMeta)
            val cursor = encodeMixCursor(
                forYou = fySnap?.bottomCursor,
                following = flSnap?.bottomCursor,
                list = lsSnap?.bottomCursor,
            )
            return TimelinePage(tweets = result.ranked, bottomCursor = cursor)
        }

        suspend fun fetchSource(timeoutMs: Long, block: suspend () -> TimelinePage): Result<TimelinePage> =
            kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
                runCatchingCancellable { block() }
            } ?: Result.failure(SocketTimeoutException("Timed out loading Ilay Mix source"))

        val forYouJob = async {
            val res = fetchSource(PRIMARY_SOURCE_TIMEOUT_MS) {
                c.repository.homeTimeline(forYou = true, forceRefresh = forceRefresh)
            }
            val page = res.getOrNull()
            val shouldEmitPartial = lock.withLock {
                completedSources++
                if (page != null && page.tweets.isNotEmpty()) {
                    forYouPage = page
                    if (!emittedPartial && completedSources < totalSources) {
                        emittedPartial = true
                        true
                    } else false
                } else false
            }
            if (shouldEmitPartial) onPartial(buildRankedPage(mergeMeta = true))
            res
        }

        val followingJob = async {
            val res = fetchSource(SECONDARY_SOURCE_TIMEOUT_MS) {
                c.repository.homeTimeline(forYou = false, forceRefresh = forceRefresh)
            }
            val page = res.getOrNull()
            val shouldEmitPartial = lock.withLock {
                completedSources++
                if (page != null && page.tweets.isNotEmpty()) {
                    followingPage = page
                    if (!emittedPartial && completedSources < totalSources) {
                        emittedPartial = true
                        true
                    } else false
                } else false
            }
            if (shouldEmitPartial) onPartial(buildRankedPage(mergeMeta = true))
            res
        }

        val listJob = async {
            if (pinnedListId == null) null
            else {
                val res = fetchSource(SECONDARY_SOURCE_TIMEOUT_MS) {
                    c.repository.listTimeline(pinnedListId, forceRefresh = forceRefresh)
                }
                val page = res.getOrNull()
                lock.withLock {
                    completedSources++
                    if (page != null && page.tweets.isNotEmpty()) listPage = page
                }
                res
            }
        }

        val sourceResults = listOfNotNull(forYouJob.await(), followingJob.await(), listJob.await())

        val finalPage = buildRankedPage(mergeMeta = false)
        if (finalPage.tweets.isNotEmpty()) return@coroutineScope finalPage

        val cached = loadCachedIlayMix()
        if (cached != null && cached.tweets.isNotEmpty()) return@coroutineScope cached

        resolveIlayMixFailure(sourceResults)?.let { throw it }
        TimelinePage(emptyList())
    }

    /** Paginates Ilay Mix using a composite cursor emitted by [loadIlayMixProgressive]. */
    suspend fun loadIlayMixPage(cursor: String): TimelinePage = coroutineScope {
        val cursors = decodeMixCursor(cursor)
        val pinnedListId = c.settings.value.pinnedListIds.firstOrNull()

        val fyDef = async {
            val cur = cursors.forYou ?: return@async null
            kotlinx.coroutines.withTimeoutOrNull(PAGE_SOURCE_TIMEOUT_MS) {
                runCatchingCancellable { c.repository.homeTimeline(forYou = true, cursor = cur) }.getOrNull()
            }
        }
        val flDef = async {
            val cur = cursors.following ?: return@async null
            kotlinx.coroutines.withTimeoutOrNull(PAGE_SOURCE_TIMEOUT_MS) {
                runCatchingCancellable { c.repository.homeTimeline(forYou = false, cursor = cur) }.getOrNull()
            }
        }
        val lsDef = async {
            val cur = cursors.list ?: return@async null
            if (pinnedListId.isNullOrBlank()) return@async null
            kotlinx.coroutines.withTimeoutOrNull(PAGE_SOURCE_TIMEOUT_MS) {
                runCatchingCancellable { c.repository.listTimeline(pinnedListId, cursor = cur) }.getOrNull()
            }
        }

        val fyPage = fyDef.await()
        val flPage = flDef.await()
        val lsPage = lsDef.await()

        val candidates = ArrayList<XCandidate>()
        flPage?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "following")) }
        lsPage?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "list")) }
        fyPage?.tweets.orEmpty().forEach { candidates.add(XCandidate(it, "foryou")) }
        if (candidates.isEmpty()) return@coroutineScope TimelinePage(emptyList())

        val result = rankCandidates(candidates, pageSize = 50)
        updateMeta(result.meta, merge = true)
        val nextCursor = encodeMixCursor(
            forYou = fyPage?.bottomCursor?.takeIf { it != cursors.forYou },
            following = flPage?.bottomCursor?.takeIf { it != cursors.following },
            list = lsPage?.bottomCursor?.takeIf { it != cursors.list },
        )
        TimelinePage(tweets = result.ranked, bottomCursor = nextCursor)
    }

    /** Convenience wrapper for callers that only need a single blended page (e.g. Daily Digest). */
    suspend fun loadIlayMix(forceRefresh: Boolean = false): TimelinePage =
        loadIlayMixProgressive(forceRefresh = forceRefresh)

    private suspend fun rankCandidates(candidates: List<XCandidate>, pageSize: Int): XRankResult =
        withContext(Dispatchers.Default) {
            rankXForYou(
                pool = candidates,
                inputs = XRankInputs(
                    authorInterest = authorInterest.snapshot(),
                    keywordInterest = keywordInterest.snapshot(),
                    typeStats = typeStats.snapshot(),
                    impressions = impressions.snapshot(),
                    explicit = explicit.value,
                ),
                pageSize = pageSize,
            )
        }

    companion object {
        private const val PRIMARY_SOURCE_TIMEOUT_MS = 6_000L
        private const val SECONDARY_SOURCE_TIMEOUT_MS = 3_500L
        private const val PAGE_SOURCE_TIMEOUT_MS = 4_500L
        internal const val MAX_META_ENTRIES = 400

        internal fun <K, V> capMap(source: Map<K, V>, maxEntries: Int): Map<K, V> {
            if (source.size <= maxEntries) return source
            val drop = source.size - maxEntries
            val out = LinkedHashMap<K, V>(maxEntries)
            var idx = 0
            for ((k, v) in source) {
                if (idx++ >= drop) out[k] = v
            }
            return out
        }

        /**
         * Returns the highest-priority failure to surface when ALL attempted Ilay Mix sources failed
         * and no cached posts exist. Returns `null` if at least one source succeeded cleanly.
         */
        internal fun resolveIlayMixFailure(results: List<Result<TimelinePage>>): Throwable? {
            if (results.isEmpty() || results.any { it.isSuccess }) return null
            val errors = results.mapNotNull { it.exceptionOrNull() }
            if (errors.isEmpty()) return null
            return errors.firstOrNull { it is XApiException.AuthOrChallengeError }
                ?: errors.firstOrNull { it is XApiException.RateLimited }
                ?: errors.first()
        }
    }
}

internal data class MixCursors(
    val forYou: String? = null,
    val following: String? = null,
    val list: String? = null,
)

internal fun encodeMixCursor(forYou: String?, following: String?, list: String?): String? {
    val obj = org.json.JSONObject()
    if (!forYou.isNullOrBlank()) obj.put("fy", forYou)
    if (!following.isNullOrBlank()) obj.put("fl", following)
    if (!list.isNullOrBlank()) obj.put("ls", list)
    return if (obj.length() == 0) null else obj.toString()
}

internal fun decodeMixCursor(raw: String?): MixCursors {
    if (raw.isNullOrBlank()) return MixCursors()
    val obj = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return MixCursors()
    return MixCursors(
        forYou = obj.optString("fy").takeIf { it.isNotBlank() },
        following = obj.optString("fl").takeIf { it.isNotBlank() },
        list = obj.optString("ls").takeIf { it.isNotBlank() },
    )
}

/** Single place where Ilay Mix learns from user interactions. Thread-safe and bounded. */
class ForYouLearner internal constructor(
    private val m: ForYouModule,
    private val maxSessionEntries: Int = MAX_SESSION_DEDUPE,
) {
    private val lock = Any()
    private val seen = LinkedHashSet<String>()
    private val passive = LinkedHashSet<String>()

    private fun markOnce(set: LinkedHashSet<String>, key: String): Boolean = synchronized(lock) {
        if (!set.add(key)) return@synchronized false
        while (set.size > maxSessionEntries) {
            val oldest = set.firstOrNull() ?: break
            set.remove(oldest)
        }
        true
    }

    internal fun sessionSeenCount(): Int = synchronized(lock) { seen.size }
    internal fun sessionPassiveCount(): Int = synchronized(lock) { passive.size }

    fun resetSession() = synchronized(lock) {
        seen.clear()
        passive.clear()
    }

    fun impression(tweet: Tweet) {
        if (!markOnce(seen, tweet.id)) return
        m.impressions.record(tweet.id)
        m.typeStats.recordSeen(XKeywords.mediaTypeKey(tweet))
    }

    fun open(tweet: Tweet) {
        if (!markOnce(passive, "open:${tweet.id}")) return
        bumpAll(tweet, authorDelta = 0.25, keywordDelta = 0.12)
    }

    fun dwell(tweet: Tweet) {
        if (!markOnce(passive, "dwell:${tweet.id}")) return
        bumpAll(tweet, authorDelta = 0.35, keywordDelta = 0.18)
        m.typeStats.recordEngaged(XKeywords.mediaTypeKey(tweet))
    }

    fun read(tweet: Tweet, long: Boolean) {
        val tag = if (long) "longread:${tweet.id}" else "read:${tweet.id}"
        if (!markOnce(passive, tag)) return
        val w = if (long) 0.55 else 0.3
        bumpAll(tweet, authorDelta = w, keywordDelta = w * 0.5)
    }

    fun bounce(tweet: Tweet) {
        if (!markOnce(passive, "bounce:${tweet.id}")) return
        bumpAll(tweet, authorDelta = -0.15, keywordDelta = -0.08)
    }

    fun viewMedia(tweet: Tweet) {
        if (!markOnce(passive, "media:${tweet.id}")) return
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

    companion object {
        internal const val MAX_SESSION_DEDUPE = 2_000
    }
}
