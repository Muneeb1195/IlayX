package com.bennybar.luli_for_reddit.feature.digest

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.post.AiService
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicInteger

data class DigestSnapshot(
    val generatedAtMs: Long = 0L,
    val aiBriefing: String? = null,
    val topTweets: List<Tweet> = emptyList(),
)

/**
 * Aggregates parallel timeline/list fetch results for Daily Digest.
 * Fails loudly only when EVERY source fails; deduplicates tweets in source order whenever
 * at least one source succeeds.
 */
internal fun aggregateDigestSources(results: List<Result<List<Tweet>>>): Result<List<Tweet>> {
    if (results.isEmpty()) return Result.success(emptyList())
    if (results.all { it.isFailure }) {
        val err = results.firstNotNullOfOrNull { it.exceptionOrNull() }
            ?: IllegalStateException("Could not load Daily Digest sources.")
        return Result.failure(err)
    }
    val collected = LinkedHashMap<String, Tweet>()
    results.forEach { res ->
        res.getOrNull()?.forEach { tweet ->
            collected.putIfAbsent(tweet.id, tweet)
        }
    }
    return Result.success(collected.values.toList())
}

/** Builds a curated Daily Digest from Following, pinned Lists, and favorite X accounts. */
class DigestModule(private val app: AppContainer) : UserScoped {
    private val _snapshot = MutableStateFlow(DigestSnapshot())
    val snapshot: StateFlow<DigestSnapshot> = _snapshot

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<Throwable?>(null)
    val error: StateFlow<Throwable?> = _error

    private val generation = AtomicInteger(0)

    suspend fun generate() {
        if (!app.session.isSignedIn) {
            _error.value = IllegalStateException("Sign in with your X account to build a Daily Digest.")
            return
        }
        val myGen = generation.incrementAndGet()
        _loading.value = true
        _error.value = null
        try {
            val pinnedIds = app.settings.value.pinnedListIds.take(3)
            val sourceResults = coroutineScope {
                val followingDef = async {
                    runCatchingCancellable { app.repository.homeTimeline(forYou = false).tweets }
                }
                val listDefs = pinnedIds.map { listId ->
                    async {
                        runCatchingCancellable { app.repository.listTimeline(listId).tweets }
                    }
                }
                listOf(followingDef.await()) + listDefs.awaitAll()
            }
            if (generation.get() != myGen) return

            val aggregated = aggregateDigestSources(sourceResults).getOrThrow()

            // Rank by engagement (likes + 2x reposts), filtered through content filters
            val filters = app.contentFilters.state.value
            val ranked = aggregated
                .filter { !it.isPromoted && !filters.hides(it) && it.text.isNotBlank() }
                .sortedByDescending { it.metrics.likes + it.metrics.reposts * 2 }
                .take(15)

            // Optional AI narrative briefing if user configured an AI API key
            val apiKey = app.secureStore.getOpenAiApiKey().orEmpty()
            val briefing = if (apiKey.isNotBlank() && ranked.isNotEmpty()) {
                val prompt = buildString {
                    append("Summarize today's most important X posts into 3–5 crisp thematic bullets. Mention @handles.\n\n")
                    ranked.take(12).forEachIndexed { idx, t ->
                        append("${idx + 1}. @${t.author.handle} (${t.metrics.likes} likes): ${t.text.replace('\n', ' ').take(260)}\n")
                    }
                }
                val s = app.settings.value
                runCatchingCancellable {
                    AiService.digest(
                        baseUrl = s.aiBaseUrl,
                        apiKey = apiKey,
                        model = s.aiModel,
                        system = "You write concise, neutral daily briefings from X posts using clean Markdown.",
                        user = prompt,
                    )
                }.getOrNull()
            } else null

            if (generation.get() != myGen) return
            _snapshot.value = DigestSnapshot(
                generatedAtMs = System.currentTimeMillis(),
                aiBriefing = briefing,
                topTweets = ranked,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            if (generation.get() == myGen) _error.value = e
        } finally {
            if (generation.get() == myGen) _loading.value = false
        }
    }

    override fun onUserChanged(username: String) {
        generation.incrementAndGet()
        _snapshot.value = DigestSnapshot()
        _loading.value = false
        _error.value = null
    }
}
