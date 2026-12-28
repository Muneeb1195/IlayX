package com.bennybar.luli_for_reddit.feature.digest

import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.feature.post.AiService
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class DigestSnapshot(
    val generatedAtMs: Long = 0L,
    val aiBriefing: String? = null,
    val topTweets: List<Tweet> = emptyList(),
)

/** Builds a curated Daily Digest from Following, pinned Lists, and favorite X accounts. */
class DigestModule(private val app: AppContainer) : UserScoped {
    private val _snapshot = MutableStateFlow(DigestSnapshot())
    val snapshot: StateFlow<DigestSnapshot> = _snapshot

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _error = MutableStateFlow<Throwable?>(null)
    val error: StateFlow<Throwable?> = _error

    suspend fun generate() {
        if (!app.session.isSignedIn) {
            _error.value = IllegalStateException("Sign in with your X account to build a Daily Digest.")
            return
        }
        _loading.value = true
        _error.value = null
        try {
            val collected = LinkedHashMap<String, Tweet>()
            // 1. Following timeline
            runCatching { app.repository.homeTimeline(forYou = false) }.getOrNull()?.tweets
                ?.forEach { collected.putIfAbsent(it.id, it) }
            // 2. Pinned X Lists (up to 3)
            app.settings.value.pinnedListIds.take(3).forEach { listId ->
                runCatching { app.repository.listTimeline(listId) }.getOrNull()?.tweets
                    ?.forEach { collected.putIfAbsent(it.id, it) }
            }
            // Rank by engagement (likes + 2x reposts), filtered through content filters
            val filters = app.contentFilters.state.value
            val ranked = collected.values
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
                runCatching {
                    AiService.digest(
                        baseUrl = s.aiBaseUrl,
                        apiKey = apiKey,
                        model = s.aiModel,
                        system = "You write concise, neutral daily briefings from X posts using clean Markdown.",
                        user = prompt,
                    )
                }.getOrNull()
            } else null

            _snapshot.value = DigestSnapshot(
                generatedAtMs = System.currentTimeMillis(),
                aiBriefing = briefing,
                topTweets = ranked,
            )
        } catch (e: Throwable) {
            _error.value = e
        } finally {
            _loading.value = false
        }
    }

    override fun onUserChanged(username: String) {
        _snapshot.value = DigestSnapshot()
        _error.value = null
    }
}
