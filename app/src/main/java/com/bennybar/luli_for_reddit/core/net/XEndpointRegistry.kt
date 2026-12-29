package com.bennybar.luli_for_reddit.core.net

import android.util.Log
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.storage.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class ResolvedXEndpoint(
    val operationName: String,
    val queryId: String,
    val featuresJson: String,
    val httpMethod: String? = null,
    val fieldTogglesJson: String? = null,
    val variableFlagsJson: String? = null,
)

data class XEndpointDiagnostics(
    val syncedCount: Int = 0,
    val totalKnown: Int = XConstants.DEFAULT_QUERY_IDS.size,
    val lastSyncEpochMs: Long = 0L,
    val lastSyncSource: String = "Bundled 2026 defaults",
    val patchedFlagsCount: Int = 0,
) {
    val syncedEndpointCount: Int get() = syncedCount
    val lastSyncTimestampMs: Long get() = lastSyncEpochMs
}

/**
 * Self-healing X GraphQL operation hash (`queryId`) and feature-flag registry.
 *
 * Persisted cleanly in Ilay's [Prefs] (no Room database required):
 * 1. Seeds immediately with current 2026 [XConstants.DEFAULT_QUERY_IDS] + cached overrides.
 * 2. Live-scans `x.com` main JS / webpack bundles via OkHttp (authenticated when cookies available).
 * 3. On Code 336 ("features cannot be null"), patches missing flags in <1ms and persists them.
 * 4. If webpack scanning misses an operation or hits a bot wall, escalates to [XHiddenBrowser]
 *    to sniff live `/i/api/graphql/{queryId}/{operationName}` requests directly from Chromium.
 */
class XEndpointRegistry(
    private val prefs: Prefs,
    private val httpClient: OkHttpClient,
    private val hiddenBrowser: XHiddenBrowser,
    private val scope: CoroutineScope,
) {
    private val queryIds = ConcurrentHashMap<String, String>()
    private val perOpFeatures = ConcurrentHashMap<String, String>()
    private val perOpMethods = ConcurrentHashMap<String, String>()
    private val perOpFieldToggles = ConcurrentHashMap<String, String>()
    private val perOpVariableFlags = ConcurrentHashMap<String, String>()
    private val globalPatchedFlags = ConcurrentHashMap<String, Boolean>()
    private val verifiedOps = ConcurrentHashMap<String, Boolean>()
    private val refreshMutex = Mutex()
    @Volatile private var lastRefreshAttemptMs = 0L
    private val lastTargetedRefreshMs = ConcurrentHashMap<String, Long>()

    fun markOperationVerified(operationName: String) {
        verifiedOps[operationName] = true
    }

    fun isOperationVerified(operationName: String): Boolean = verifiedOps[operationName] == true

    private val _diagnostics = MutableStateFlow(XEndpointDiagnostics())
    val diagnostics: StateFlow<XEndpointDiagnostics> = _diagnostics

    init {
        queryIds.putAll(XConstants.DEFAULT_QUERY_IDS)
        restoreFromPrefs()
    }

    fun resolve(operationName: String): ResolvedXEndpoint {
        val qid = queryIds[operationName]
            ?: XConstants.DEFAULT_QUERY_IDS[operationName]
            ?: ""
        val baseFeatures = perOpFeatures[operationName] ?: XConstants.DEFAULT_FEATURES_JSON
        val mergedFeatures = mergePatchedFlags(baseFeatures)
        return ResolvedXEndpoint(
            operationName = operationName,
            queryId = qid,
            featuresJson = mergedFeatures,
            httpMethod = perOpMethods[operationName],
            fieldTogglesJson = perOpFieldToggles[operationName],
            variableFlagsJson = perOpVariableFlags[operationName],
        )
    }

    /** Patches missing GraphQL feature flags reported by X Code 336 in <1ms. */
    fun patchMissingFeatures(operationName: String, missingFlags: Set<String>): Boolean {
        if (missingFlags.isEmpty()) return false
        var changed = false
        for (flag in missingFlags) {
            if (flag.isNotBlank() && globalPatchedFlags.put(flag, false) == null) {
                changed = true
            }
        }
        val base = perOpFeatures[operationName] ?: XConstants.DEFAULT_FEATURES_JSON
        val obj = runCatching { JSONObject(base) }.getOrElse { JSONObject() }
        for (flag in missingFlags) {
            if (!obj.has(flag)) {
                obj.put(flag, false)
                changed = true
            }
        }
        if (changed) {
            perOpFeatures[operationName] = obj.toString()
            persistToPrefs()
            updateDiagnostics(source = _diagnostics.value.lastSyncSource)
        }
        return changed
    }

    /** Records a live operation sniffed by [XHiddenBrowser]. */
    fun recordCapturedOperations(ops: Map<String, CapturedXOperation>, source: String = "Headless WebView") {
        if (ops.isEmpty()) return
        var updated = 0
        for ((op, cap) in ops) {
            if (cap.queryId.isNotBlank()) {
                queryIds[op] = cap.queryId
                verifiedOps[op] = true
                updated++
            }
            if (!cap.featuresJson.isNullOrBlank()) {
                perOpFeatures[op] = cap.featuresJson
            }
            if (!cap.httpMethod.isNullOrBlank()) {
                perOpMethods[op] = cap.httpMethod.uppercase()
            }
            if (!cap.fieldTogglesJson.isNullOrBlank()) {
                perOpFieldToggles[op] = cap.fieldTogglesJson
            }
            if (!cap.variableFlagsJson.isNullOrBlank()) {
                perOpVariableFlags[op] = cap.variableFlagsJson
            }
        }
        if (updated > 0) {
            persistToPrefs()
            updateDiagnostics(source = source, syncedNow = true)
        }
    }

    suspend fun captureGraphqlResponseViaBrowser(
        operationName: String,
        pageUrl: String,
        cookieHeader: String?,
    ): String? {
        val raw = hiddenBrowser.captureGraphqlResponse(
            operationName = operationName,
            pageUrl = pageUrl,
            cookieHeader = cookieHeader,
        )
        recordCapturedOperations(hiddenBrowser.capturedOperationsSnapshot(), source = "Headless WebView ($operationName)")
        return raw
    }

    /** Non-blocking background refresh triggered after a 404 or on startup if stale (>12h). */
    fun scheduleBackgroundRefresh(cookieHeader: String? = null) {
        val now = System.currentTimeMillis()
        if (now - lastRefreshAttemptMs < BACKGROUND_THROTTLE_MS) return
        scope.launch {
            refreshFromLiveBundles(cookieHeader = cookieHeader, force = false, allowBrowserFallback = false)
        }
    }

    /**
     * Non-blocking targeted refresh for a single stale operation (never blocks UI).
     * Runs live webpack bundle scanning first and optionally escalates to a single headless WebView
     * sniff in the background so the next refresh/visit uses the exact live hash + variable schema.
     */
    fun scheduleTargetedRefresh(
        operationName: String,
        cookieHeader: String? = null,
        contextHint: String? = null,
        allowBrowserHeal: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        val prev = lastTargetedRefreshMs[operationName] ?: 0L
        if (now - prev < 30_000L) return
        lastTargetedRefreshMs[operationName] = now
        scope.launch {
            val beforeQid = queryIds[operationName]
            refreshFromLiveBundles(
                cookieHeader = cookieHeader,
                force = true,
                allowBrowserFallback = false,
                targetOperation = operationName,
            )
            val updatedByWebpack = queryIds[operationName] != null && queryIds[operationName] != beforeQid
            if (allowBrowserHeal && !updatedByWebpack) {
                healOperationViaBrowser(
                    operationName = operationName,
                    cookieHeader = cookieHeader,
                    contextHint = contextHint,
                    forceRefresh = true,
                )
            }
        }
    }

    suspend fun refreshFromWebBundles(
        cookieHeader: String? = null,
        force: Boolean = false,
        allowBrowserFallback: Boolean = true,
        targetOperation: String? = null,
    ): Int = refreshFromLiveBundles(
        cookieHeader = cookieHeader,
        force = force,
        allowBrowserFallback = allowBrowserFallback,
        targetOperation = targetOperation,
    )

    /**
     * Live-scans `x.com` HTML -> `main.<hash>.js` + webpack chunks for GraphQL `{queryId:"...",operationName:"..."}`
     * registrations. Falls back to [XHiddenBrowser] when [allowBrowserFallback] is true and OkHttp fails.
     */
    suspend fun refreshFromLiveBundles(
        cookieHeader: String? = null,
        force: Boolean = false,
        allowBrowserFallback: Boolean = true,
        targetOperation: String? = null,
    ): Int = refreshMutex.withLock {
        val now = System.currentTimeMillis()
        if (!force && now - lastRefreshAttemptMs < BACKGROUND_THROTTLE_MS) {
            return@withLock 0
        }
        lastRefreshAttemptMs = now

        val beforeTargetQid = targetOperation?.let { queryIds[it] }
        val directCount = scanWebpackBundles(cookieHeader, targetOperation)
        val targetUpdated = targetOperation == null || (beforeTargetQid != null && queryIds[targetOperation] != beforeTargetQid)
        if (directCount >= 8 && targetUpdated) {
            persistToPrefs()
            updateDiagnostics(source = "Live x.com webpack", syncedNow = true)
            return@withLock directCount
        }
        if (directCount > 0) {
            persistToPrefs()
            updateDiagnostics(source = "Live x.com webpack", syncedNow = true)
        }

        if (allowBrowserFallback) {
            val (_, captured) = hiddenBrowser.captureDomAndEndpoints(cookieHeader = cookieHeader)
            if (captured.isNotEmpty()) {
                recordCapturedOperations(captured, source = "Headless WebView capture")
                return@withLock captured.size
            }
        }
        directCount
    }

    /** Targets a single missing/404 operation by sniffing the corresponding X page in [XHiddenBrowser]. */
    suspend fun healOperationViaBrowser(
        operationName: String,
        cookieHeader: String?,
        contextHint: String? = null,
        forceRefresh: Boolean = true,
    ): Boolean {
        val hintUrl = contextHint?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val pageUrl = when (operationName) {
            "HomeTimeline", "HomeLatestTimeline", "Viewer" -> "${XConstants.BASE_URL}/home"
            "SearchTimeline" -> hintUrl ?: "${XConstants.BASE_URL}/search?q=x&src=typed_query"
            "Bookmarks", "CreateBookmark", "DeleteBookmark" -> "${XConstants.BASE_URL}/i/bookmarks"
            "ListsManagementPageTimeline", "ListLatestTweetsTimeline",
            "CreateList", "DeleteList", "ListAddMember", "ListRemoveMember",
            -> "${XConstants.BASE_URL}/i/lists"
            "CommunitiesMainPageTimeline", "CommunityTweetsTimeline",
            "CommunityQuery", "JoinCommunity", "LeaveCommunity",
            -> "${XConstants.BASE_URL}/i/communities"
            "TweetDetail", "TweetResultByRestId" -> hintUrl ?: "${XConstants.BASE_URL}/home"
            "UserTweets", "UserTweetsAndReplies", "UserMedia",
            "Likes", "UserHighlightsTweets", "UserByScreenName",
            -> hintUrl ?: "${XConstants.BASE_URL}/home"
            else -> "${XConstants.BASE_URL}/home"
        }
        val cap = hiddenBrowser.sniffOperation(operationName, pageUrl, cookieHeader, forceRefresh = forceRefresh)
        val all = hiddenBrowser.capturedOperationsSnapshot()
        if (all.isNotEmpty()) recordCapturedOperations(all, source = "Headless WebView self-heal")
        return cap != null
    }

    private suspend fun scanWebpackBundles(cookieHeader: String?, targetOperation: String? = null): Int = withContext(Dispatchers.IO) {
        runCatching {
            val reqBuilder = Request.Builder()
                .url("${XConstants.BASE_URL}/")
                .header("User-Agent", XConstants.WEB_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            if (!cookieHeader.isNullOrBlank()) reqBuilder.header("Cookie", cookieHeader)

            val html = httpClient.await(reqBuilder.build()).use { resp ->
                if (!resp.isSuccessful) return@withContext 0
                resp.body.string()
            }

            val scriptUrls = selectBundleUrlsFromHtml(html, targetOperation)
            val beforeTarget = targetOperation?.let { queryIds[it] }
            var updated = 0
            // Download webpack chunks concurrently in bounded batches of 6 (~5-8x faster than sequential).
            for (batch in scriptUrls.chunked(6)) {
                val batchResults = coroutineScope {
                    batch.map { url ->
                        async(Dispatchers.IO) {
                            runCatching {
                                httpClient.await(
                                    Request.Builder().url(url).header("User-Agent", XConstants.WEB_USER_AGENT).build(),
                                ).use { resp -> if (resp.isSuccessful) resp.body.string() else "" }
                            }.getOrDefault("")
                        }
                    }.awaitAll()
                }
                for (js in batchResults) {
                    if (js.isNotBlank()) updated += extractOperationsFromJs(js)
                }
                if (targetOperation != null && queryIds[targetOperation] != null && queryIds[targetOperation] != beforeTarget) {
                    break
                }
            }
            updated
        }.onFailure {
            Log.d(TAG, "Webpack scan failed: ${it.message}")
        }.getOrDefault(0)
    }

    internal fun selectBundleUrlsFromHtml(
        html: String,
        targetOperation: String? = null,
        maxChunks: Int = if (targetOperation != null) 24 else 14,
    ): List<String> = selectBundleUrls(html, targetOperation, maxChunks)

    internal fun extractOperationsFromJs(js: String): Int {
        val parsed = parseOperationsFromJs(js)
        for ((op, qid) in parsed) {
            queryIds[op] = qid
            verifiedOps[op] = true
        }
        return parsed.size
    }

    private fun mergePatchedFlags(baseJson: String): String {
        if (globalPatchedFlags.isEmpty()) return baseJson
        val obj = runCatching { JSONObject(baseJson) }.getOrElse { JSONObject() }
        for ((flag, v) in globalPatchedFlags) {
            if (!obj.has(flag)) obj.put(flag, v)
        }
        return obj.toString()
    }

    private fun restoreFromPrefs() {
        runCatching {
            prefs.getString(PREF_QUERY_IDS)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (v.isNotBlank()) queryIds[k] = v
                }
            }
            prefs.getString(PREF_PATCHED_FLAGS)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    globalPatchedFlags[k] = obj.optBoolean(k, false)
                }
            }
            prefs.getString(PREF_PER_OP_FEATURES)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (v.isNotBlank()) perOpFeatures[k] = v
                }
            }
            prefs.getString(PREF_PER_OP_METHODS)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (v.isNotBlank()) perOpMethods[k] = v.uppercase()
                }
            }
            prefs.getString(PREF_PER_OP_FIELD_TOGGLES)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (v.isNotBlank()) perOpFieldToggles[k] = v
                }
            }
            prefs.getString(PREF_PER_OP_VAR_FLAGS)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (v.isNotBlank()) perOpVariableFlags[k] = v
                }
            }
            val lastSync = prefs.getLong(PREF_LAST_SYNC) ?: 0L
            val source = prefs.getString(PREF_LAST_SOURCE) ?: "Bundled 2026 defaults"
            _diagnostics.value = XEndpointDiagnostics(
                syncedCount = queryIds.size,
                totalKnown = maxOf(XConstants.DEFAULT_QUERY_IDS.size, queryIds.size),
                lastSyncEpochMs = lastSync,
                lastSyncSource = source,
                patchedFlagsCount = globalPatchedFlags.size,
            )
        }
    }

    private fun persistToPrefs() {
        runCatching {
            val qObj = JSONObject()
            queryIds.forEach { (k, v) -> qObj.put(k, v) }
            prefs.setString(PREF_QUERY_IDS, qObj.toString())

            val fObj = JSONObject()
            globalPatchedFlags.forEach { (k, v) -> fObj.put(k, v) }
            prefs.setString(PREF_PATCHED_FLAGS, fObj.toString())

            val opFeatObj = JSONObject()
            perOpFeatures.forEach { (k, v) -> opFeatObj.put(k, v) }
            prefs.setString(PREF_PER_OP_FEATURES, opFeatObj.toString())

            val opMethodObj = JSONObject()
            perOpMethods.forEach { (k, v) -> opMethodObj.put(k, v) }
            prefs.setString(PREF_PER_OP_METHODS, opMethodObj.toString())

            val opToggleObj = JSONObject()
            perOpFieldToggles.forEach { (k, v) -> opToggleObj.put(k, v) }
            prefs.setString(PREF_PER_OP_FIELD_TOGGLES, opToggleObj.toString())

            val opVarObj = JSONObject()
            perOpVariableFlags.forEach { (k, v) -> opVarObj.put(k, v) }
            prefs.setString(PREF_PER_OP_VAR_FLAGS, opVarObj.toString())
        }
    }

    private fun updateDiagnostics(source: String, syncedNow: Boolean = false) {
        val ts = if (syncedNow) System.currentTimeMillis() else _diagnostics.value.lastSyncEpochMs
        if (syncedNow) {
            prefs.setLong(PREF_LAST_SYNC, ts)
            prefs.setString(PREF_LAST_SOURCE, source)
        }
        _diagnostics.value = XEndpointDiagnostics(
            syncedCount = queryIds.size,
            totalKnown = maxOf(XConstants.DEFAULT_QUERY_IDS.size, queryIds.size),
            lastSyncEpochMs = ts,
            lastSyncSource = source,
            patchedFlagsCount = globalPatchedFlags.size,
        )
    }

    companion object {
        private const val TAG = "XEndpointRegistry"
        private const val BACKGROUND_THROTTLE_MS = 5 * 60 * 1000L
        private const val PREF_QUERY_IDS = "x_endpoint_query_ids"
        private const val PREF_PATCHED_FLAGS = "x_endpoint_patched_flags"
        private const val PREF_PER_OP_FEATURES = "x_endpoint_per_op_features"
        private const val PREF_PER_OP_METHODS = "x_endpoint_per_op_methods"
        private const val PREF_PER_OP_FIELD_TOGGLES = "x_endpoint_per_op_field_toggles"
        private const val PREF_PER_OP_VAR_FLAGS = "x_endpoint_per_op_var_flags"
        private const val PREF_LAST_SYNC = "x_endpoint_last_sync_ms"
        private const val PREF_LAST_SOURCE = "x_endpoint_last_source"

        private val MAIN_SCRIPT_REGEX =
            Regex("""https://abs\.twimg\.com/responsive-web/client-web[^"'\s]*main\.[a-f0-9]+a\.js""", RegexOption.IGNORE_CASE)
        private val CHUNK_MAP_ENTRY_REGEX =
            Regex("""["']([A-Za-z0-9._/-]{2,64})["']\s*:\s*["']([a-f0-9]{7,16})["']""")
        private val GQL_OP_REGEX =
            Regex("""["']?queryId["']?\s*:\s*["']([A-Za-z0-9_-]{12,64})["']\s*,\s*["']?operationName["']?\s*:\s*["']([A-Za-z0-9_]+)["']""")
        private val GQL_OP_REVERSED_REGEX =
            Regex("""["']?operationName["']?\s*:\s*["']([A-Za-z0-9_]+)["']\s*,\s*["']?queryId["']?\s*:\s*["']([A-Za-z0-9_-]{12,64})["']""")

        /**
         * Extracts `main.<hash>.js`, always prioritizes core `endpoints.*` and `api` chunks first
         * so they are never evicted by generic UI chunks, then adds domain-specific chunks.
         */
        internal fun selectBundleUrls(
            html: String,
            targetOperation: String? = null,
            maxChunks: Int = if (targetOperation != null) 24 else 14,
        ): List<String> {
            val ordered = LinkedHashSet<String>()
            MAIN_SCRIPT_REGEX.findAll(html).forEach { ordered.add(it.value) }

            val chunkMap = LinkedHashMap<String, String>()
            CHUNK_MAP_ENTRY_REGEX.findAll(html).forEach { m ->
                val name = m.groupValues[1]
                val hash = m.groupValues[2]
                if (name.isNotBlank() && hash.isNotBlank() && !name.startsWith("i18n/")) {
                    chunkMap.putIfAbsent(name, hash)
                }
            }

            val keywords = domainKeywordsFor(targetOperation)
            val coreEndpoints = mutableListOf<String>()
            val domainPriority = mutableListOf<String>()
            val secondary = mutableListOf<String>()
            for ((name, hash) in chunkMap) {
                val lower = name.lowercase()
                val url = "https://abs.twimg.com/responsive-web/client-web/$name.${hash}a.js"
                when {
                    lower == "api" || lower.startsWith("endpoints.") || lower.contains("endpoints") ->
                        coreEndpoints.add(url)
                    keywords.any { lower.contains(it) } ->
                        domainPriority.add(url)
                    lower.contains("bookmark") || lower.contains("list") ||
                        lower.contains("communit") || lower.contains("tweetdetail") ||
                        lower.contains("profile") ->
                        secondary.add(url)
                }
            }
            ordered.addAll(coreEndpoints)
            ordered.addAll(domainPriority)
            ordered.addAll(secondary)
            return ordered.take(maxChunks)
        }

        private fun domainKeywordsFor(operationName: String?): List<String> {
            val op = operationName?.lowercase().orEmpty()
            return when {
                op.isBlank() -> emptyList()
                op.contains("bookmark") -> listOf("bookmark")
                op.contains("list") -> listOf("list")
                op.contains("communit") -> listOf("communit")
                op.contains("like") || op.contains("highlight") || op.contains("usertweet") ||
                    op.contains("replies") || op.contains("usermedia") || op.contains("userby") ->
                    listOf("profile", "replies", "highlights", "likes", "media", "userprofile", op)
                op.contains("tweet") -> listOf("tweetdetail", "conversation", "detail")
                op.contains("search") -> listOf("search", "explore", "timeline")
                else -> listOf(op)
            }
        }

        internal fun parseOperationsFromJs(js: String): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            for (match in GQL_OP_REGEX.findAll(js)) {
                val qid = match.groupValues[1]
                val op = match.groupValues[2]
                if (qid.isNotBlank() && op.isNotBlank()) out[op] = qid
            }
            for (match in GQL_OP_REVERSED_REGEX.findAll(js)) {
                val op = match.groupValues[1]
                val qid = match.groupValues[2]
                if (qid.isNotBlank() && op.isNotBlank()) out[op] = qid
            }
            return out
        }
    }
}
