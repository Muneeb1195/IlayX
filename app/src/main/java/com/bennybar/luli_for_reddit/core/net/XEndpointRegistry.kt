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
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

data class ParsedWebpackOperation(
    val operationName: String,
    val queryId: String,
    val operationType: String? = null,
    val featureSwitches: List<String> = emptyList(),
    val fieldToggles: List<String> = emptyList(),
)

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
    val lastSyncSource: String = "Bundled 2027 defaults",
    val patchedFlagsCount: Int = 0,
    val directSuccessCount: Int = 0,
    val fallbackCount: Int = 0,
    val degradedOperations: List<String> = emptyList(),
) {
    val syncedEndpointCount: Int get() = syncedCount
    val lastSyncTimestampMs: Long get() = lastSyncEpochMs
}

/**
 * Self-healing X GraphQL manifest (`queryId`, HTTP method, exact `featureSwitches`, `fieldToggles`,
 * and live default switch config) synced directly from X's live Webpack bundles and runtime.
 *
 * Sync strategy:
 * 1. Restores persisted manifest & verified-op state synchronously from [Prefs] on cold start.
 * 2. Quietly refreshes in the background on launch when older than 6h or missing critical operations:
 *    - Stage A: Fast parallel OkHttp download of `x.com` HTML + `main.*.js` + lazy CDN chunks (`abs.twimg.com`).
 *    - Stage B (only if Stage A hits a bot check or misses critical ops): Single-shot `x.com/home`
 *      headless runtime dump extracting `webpackChunk_twitter_responsive_web` modules,
 *      `__INITIAL_STATE__.featureSwitch.defaultConfig`, lazy chunk CDN URLs, and `txId` DOM material.
 * 3. Patches Code 336 missing feature flags in <1ms and re-syncs automatically on HTTP 404 deploy rotation.
 */
class XEndpointRegistry(
    private val prefs: Prefs,
    private val httpClient: OkHttpClient,
    private val hiddenBrowser: XHiddenBrowser,
    private val scope: CoroutineScope,
    private val browserIdentity: XBrowserIdentity = XBrowserIdentity.fromDefaultUserAgent(""),
) {
    private val queryIds = ConcurrentHashMap<String, String>()
    private val perOpFeatures = ConcurrentHashMap<String, String>()
    private val perOpMethods = ConcurrentHashMap<String, String>()
    private val perOpFieldToggles = ConcurrentHashMap<String, String>()
    private val perOpVariableFlags = ConcurrentHashMap<String, String>()
    private val globalPatchedFlags = ConcurrentHashMap<String, Boolean>()
    private val liveFeatureDefaults = ConcurrentHashMap<String, Boolean>()
    private val verifiedOps = ConcurrentHashMap<String, Boolean>()
    private val preferredOpBySlot = ConcurrentHashMap<String, String>()
    private val directSuccessCounter = java.util.concurrent.atomic.AtomicInteger(0)
    private val fallbackCounter = java.util.concurrent.atomic.AtomicInteger(0)
    private val degradedOps = ConcurrentHashMap<String, String>()
    private val refreshMutex = Mutex()
    @Volatile private var lastRefreshAttemptMs = 0L
    @Volatile private var onDomSnapshotCaptured: (suspend (XDomSnapshot) -> Unit)? = null
    private val lastTargetedRefreshMs = ConcurrentHashMap<String, Long>()

    fun setDomSnapshotListener(listener: (suspend (XDomSnapshot) -> Unit)?) {
        onDomSnapshotCaptured = listener
    }

    fun markOperationVerified(operationName: String) {
        if (verifiedOps.put(operationName, true) != true) {
            persistVerifiedOps()
        }
    }

    fun isOperationVerified(operationName: String): Boolean = verifiedOps[operationName] == true

    /** True when the persisted manifest is older than 6 hours or missing critical verified operations. */
    fun needsLaunchSync(nowMs: Long = System.currentTimeMillis()): Boolean {
        val lastSync = _diagnostics.value.lastSyncEpochMs
        if (lastSync <= 0L || nowMs - lastSync >= LAUNCH_SYNC_TTL_MS) return true
        return CRITICAL_OPERATIONS.any { !isOperationVerified(it) }
    }

    private val _diagnostics = MutableStateFlow(XEndpointDiagnostics())
    val diagnostics: StateFlow<XEndpointDiagnostics> = _diagnostics

    init {
        queryIds.putAll(XConstants.DEFAULT_QUERY_IDS)
        restoreFromPrefs()
    }

    fun currentXpForwardedFor(): String? = hiddenBrowser.latestXpForwardedFor()

    fun isMutationOperation(operationName: String): Boolean =
        operationName in MUTATION_OPERATIONS || perOpMethods[operationName].equals("POST", ignoreCase = true)

    fun resolve(operationName: String): ResolvedXEndpoint {
        val qid = queryIds[operationName]
            ?: XConstants.DEFAULT_QUERY_IDS[operationName]
            ?: ""
        val exactPerOp = perOpFeatures[operationName]
        val mergedFeatures = when {
            !exactPerOp.isNullOrBlank() -> exactPerOp
            operationName in KNOWN_NO_FEATURES_OPS -> "{}"
            else -> mergePatchedFlags(XConstants.defaultFeaturesFor(operationName))
        }
        val effectiveMethod = perOpMethods[operationName]
            ?: if (operationName in MUTATION_OPERATIONS) "POST" else null
        return ResolvedXEndpoint(
            operationName = operationName,
            queryId = qid,
            featuresJson = mergedFeatures,
            httpMethod = effectiveMethod,
            fieldTogglesJson = perOpFieldToggles[operationName],
            variableFlagsJson = perOpVariableFlags[operationName],
        )
    }

    /** Persists the proven HTTP method (`GET` or `POST`) for an operation (e.g. after POST fallback succeeds). */
    fun recordMethod(operationName: String, method: String) {
        val upper = method.trim().uppercase()
        if (operationName.isBlank() || upper !in setOf("GET", "POST")) return
        if (perOpMethods.put(operationName, upper) != upper) {
            persistToPrefs()
        }
    }

    /** Records a successful direct OkHttp GraphQL call for X Health diagnostics (no PII). */
    fun recordDirectSuccess(operationName: String) {
        directSuccessCounter.incrementAndGet()
        degradedOps.remove(operationName)
        updateDiagnostics(source = _diagnostics.value.lastSyncSource)
    }

    /** Records when an endpoint had to fall back to XHiddenBrowser or REST. */
    fun recordFallbackUsed(operationName: String) {
        fallbackCounter.incrementAndGet()
        if (operationName.isNotBlank()) {
            degradedOps[operationName] = "fallback"
        }
        updateDiagnostics(source = _diagnostics.value.lastSyncSource)
    }

    /** Records a terminal failure classification for an endpoint (no PII/tokens). */
    fun recordEndpointFailure(operationName: String, err: Throwable) {
        if (operationName.isBlank()) return
        val label = when (err) {
            is XApiException.RateLimited -> "429"
            is XApiException.NotFoundOrInvalidTxId -> "404"
            is XApiException.MissingFeatureFlags -> "336"
            is XApiException -> err.httpCode.takeIf { it > 0 }?.toString() ?: "err"
            else -> "net"
        }
        degradedOps[operationName] = label
        updateDiagnostics(source = _diagnostics.value.lastSyncSource)
    }

    fun preferredOperationForSlot(slotKey: String): String? = preferredOpBySlot[slotKey]

    fun recordPreferredOperation(slotKey: String?, operationName: String) {
        if (slotKey.isNullOrBlank() || operationName.isBlank()) return
        if (preferredOpBySlot.put(slotKey, operationName) != operationName) {
            persistPreferredSlotOps()
        }
    }

    /**
     * Resolves an ordered candidate list of operation names against the live synced manifest,
     * putting any persisted winner for [preferredSlot] FIRST, then live-verified operations,
     * then any synced operations matching [patternFallback], then bundled/cached candidates.
     */
    fun resolveCandidateOperations(
        candidates: List<String>,
        patternFallback: Regex? = null,
        preferredSlot: String? = null,
    ): List<String> = selectCandidateOperations(
        candidates = candidates,
        knownQueryIds = queryIds,
        verifiedOperations = verifiedOps.keys,
        patternFallback = patternFallback,
        preferredWinner = preferredSlot?.let { preferredOpBySlot[it] },
    )

    /** Patches missing GraphQL feature flags reported by X Code 336 in <1ms. */
    fun patchMissingFeatures(operationName: String, missingFlags: Set<String>): Boolean {
        if (missingFlags.isEmpty()) return false
        var changed = false
        for (flag in missingFlags) {
            val defaultVal = liveFeatureDefaults[flag] ?: false
            if (flag.isNotBlank() && globalPatchedFlags.put(flag, defaultVal) == null) {
                changed = true
            }
        }
        val base = perOpFeatures[operationName]
            ?: if (operationName in KNOWN_NO_FEATURES_MUTATIONS) "{}" else XConstants.DEFAULT_FEATURES_JSON
        val obj = runCatching { JSONObject(base) }.getOrElse { JSONObject() }
        for (flag in missingFlags) {
            if (!obj.has(flag)) {
                obj.put(flag, liveFeatureDefaults[flag] ?: false)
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

    /** Marks an operation's cached queryId as unverified after an HTTP 404 deploy rotation. */
    fun invalidateVerified(operationName: String) {
        verifiedOps.remove(operationName)
    }

    /** Records live operations sniffed by [XHiddenBrowser]. */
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

    /** Records parsed Webpack operation descriptors (queryId + method + featureSwitches + fieldToggles). */
    internal fun applyParsedOperations(
        ops: Collection<ParsedWebpackOperation>,
        defaults: Map<String, Boolean> = emptyMap(),
    ): Int {
        if (defaults.isNotEmpty()) {
            liveFeatureDefaults.putAll(defaults)
        }
        var updated = 0
        val currentDefaults = liveFeatureDefaults.toMap()
        for (op in ops) {
            if (op.operationName.isBlank() || op.queryId.isBlank()) continue
            queryIds[op.operationName] = op.queryId
            verifiedOps[op.operationName] = true
            updated++
            when (op.operationType?.lowercase()) {
                "mutation" -> perOpMethods[op.operationName] = "POST"
                "query" -> perOpMethods.putIfAbsent(op.operationName, "GET")
            }
            if (op.featureSwitches.isNotEmpty()) {
                val base = perOpFeatures[op.operationName] ?: XConstants.DEFAULT_FEATURES_JSON
                perOpFeatures[op.operationName] = buildFeaturesJson(
                    requiredSwitches = op.featureSwitches,
                    liveDefaults = currentDefaults,
                    fallbackBaseJson = base,
                )
            } else if (op.operationType.equals("mutation", ignoreCase = true) || op.operationName in KNOWN_NO_FEATURES_MUTATIONS) {
                perOpFeatures.putIfAbsent(op.operationName, "{}")
            }
            if (op.fieldToggles.isNotEmpty()) {
                buildFieldTogglesJson(op.fieldToggles, perOpFieldToggles[op.operationName])?.let {
                    perOpFieldToggles[op.operationName] = it
                }
            }
        }
        return updated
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

    suspend fun captureMatchingGraphqlResponsesViaBrowser(
        pageUrl: String,
        cookieHeader: String?,
        matchPredicate: (String) -> Boolean,
        settleAfterFirstMs: Long = 950L,
        timeoutMs: Long = 10_500L,
        isComplete: (Map<String, String>) -> Boolean = { false },
    ): Map<String, String> {
        val responses = hiddenBrowser.captureMatchingGraphqlResponses(
            pageUrl = pageUrl,
            cookieHeader = cookieHeader,
            matchPredicate = matchPredicate,
            settleAfterFirstMs = settleAfterFirstMs,
            timeoutMs = timeoutMs,
            isComplete = isComplete,
        )
        recordCapturedOperations(hiddenBrowser.capturedOperationsSnapshot(), source = "Headless WebView (multi-op)")
        return responses
    }

    /**
     * Quiet background launch sync: skips immediately if the persisted manifest is fresh (<6h)
     * and all critical operations are verified; otherwise runs Stage A (OkHttp) + Stage B
     * (single-shot `x.com/home` runtime dump if OkHttp hits a bot check or misses critical ops).
     */
    fun scheduleLaunchSync(cookieHeader: String? = null) {
        if (!needsLaunchSync()) return
        scope.launch(Dispatchers.IO) {
            refreshFromLiveBundles(
                cookieHeader = cookieHeader,
                force = true,
                allowBrowserFallback = true,
            )
        }
    }

    /** Non-blocking background refresh triggered after a 404 or on startup if stale. */
    fun scheduleBackgroundRefresh(cookieHeader: String? = null) {
        val now = System.currentTimeMillis()
        if (now - lastRefreshAttemptMs < BACKGROUND_THROTTLE_MS && !needsLaunchSync(now)) return
        scope.launch(Dispatchers.IO) {
            refreshFromLiveBundles(
                cookieHeader = cookieHeader,
                force = needsLaunchSync(),
                allowBrowserFallback = true,
            )
        }
    }

    /**
     * Non-blocking targeted refresh for a single stale operation (never blocks UI).
     * Runs live webpack bundle scanning first and escalates to a single runtime dump/sniff if needed.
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
        scope.launch(Dispatchers.IO) {
            val beforeQid = queryIds[operationName]
            refreshFromLiveBundles(
                cookieHeader = cookieHeader,
                force = true,
                allowBrowserFallback = allowBrowserHeal,
                targetOperation = operationName,
            )
            val updatedByManifest = queryIds[operationName] != null && queryIds[operationName] != beforeQid
            if (allowBrowserHeal && !updatedByManifest) {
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
     * Live-scans `x.com` HTML + `main.*.js` + lazy CDN webpack chunks for full GraphQL operation
     * descriptors (`queryId`, `operationType`, `featureSwitches`, `fieldToggles`).
     * If OkHttp hits a bot interstitial or misses critical/target operations and [allowBrowserFallback]
     * is true, runs a single `x.com/home` runtime dump to extract the live Webpack registry,
     * `featureSwitch.defaultConfig`, lazy CDN chunk URLs (fetched via fast OkHttp), and `txId` DOM snapshot.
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
        val targetSatisfied = if (targetOperation != null) {
            val currentQid = queryIds[targetOperation]
            currentQid != null && (if (!beforeTargetQid.isNullOrBlank()) currentQid != beforeTargetQid else isOperationVerified(targetOperation))
        } else {
            CRITICAL_OPERATIONS.all { isOperationVerified(it) }
        }

        if (directCount > 0) {
            persistToPrefs()
            updateDiagnostics(source = "Live Webpack manifest", syncedNow = true)
        }
        if (directCount >= 8 && targetSatisfied) {
            return@withLock directCount
        }

        if (allowBrowserFallback) {
            val (dom, captured) = hiddenBrowser.captureDomAndEndpoints(cookieHeader = cookieHeader)
            var totalUpdated = directCount
            if (dom != null) {
                // Hydrate XClientTransactionIdProvider immediately from this exact same DOM snapshot.
                runCatching { onDomSnapshotCaptured?.invoke(dom) }
                if (dom.featureSwitchDefaults.isNotEmpty() || dom.webpackOperations.isNotEmpty()) {
                    totalUpdated += applyParsedOperations(dom.webpackOperations, dom.featureSwitchDefaults)
                }
                // Download unloaded lazy CDN chunks (Search, Profile, Lists, Communities) via fast OkHttp.
                if (dom.scriptChunkUrls.isNotEmpty()) {
                    val orderedUrls = prioritizeChunkUrls(dom.scriptChunkUrls, targetOperation, maxChunks = 36)
                    totalUpdated += downloadAndExtractChunks(orderedUrls, targetOperation, beforeTargetQid)
                }
            }
            if (captured.isNotEmpty()) {
                recordCapturedOperations(captured, source = "Live Webpack + Runtime sync")
                totalUpdated += captured.size
            }
            if (totalUpdated > 0) {
                persistToPrefs()
                updateDiagnostics(source = "Live Webpack + Runtime sync", syncedNow = true)
                return@withLock totalUpdated
            }
        }
        directCount
    }

    /** Targets a single missing/404 operation by sniffing the corresponding X page or scanning Webpack for mutations. */
    suspend fun healOperationViaBrowser(
        operationName: String,
        cookieHeader: String?,
        contextHint: String? = null,
        forceRefresh: Boolean = true,
    ): Boolean {
        // Mutations are never triggered by passively loading an X page; extract their fresh queryId
        // directly from live Webpack chunks + runtime module factories instead of timing out on XHR sniffing.
        if (isMutationOperation(operationName)) {
            val beforeQid = queryIds[operationName]
            val updated = refreshFromLiveBundles(
                cookieHeader = cookieHeader,
                force = true,
                allowBrowserFallback = true,
                targetOperation = operationName,
            )
            val afterQid = queryIds[operationName]
            return !afterQid.isNullOrBlank() && afterQid != beforeQid
        }
        val hintUrl = contextHint?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        val pageUrl = when (operationName) {
            "HomeTimeline", "HomeLatestTimeline", "Viewer" -> "${XConstants.BASE_URL}/home"
            "SearchTimeline" -> hintUrl ?: "${XConstants.BASE_URL}/search?q=x&src=typed_query"
            "Bookmarks" -> "${XConstants.BASE_URL}/i/bookmarks"
            "ListsManagementPageTimeline", "ListLatestTweetsTimeline" -> "${XConstants.BASE_URL}/i/lists"
            "CommunitiesMainPageTimeline", "CommunitiesExploreTimeline",
            "CommunitiesRankedTimeline", "CommunitiesMembershipsSlice",
            "UserCommunities", "CommunitiesTabBar", "CommunitiesSearchSlice",
            "CommunityTweetsTimeline", "CommunityRankedTimeline",
            "CommunitiesFetchOneQuery", "CommunityQuery",
            -> hintUrl ?: "${XConstants.BASE_URL}/i/communities"
            "TweetDetail", "TweetResultByRestId" -> hintUrl ?: "${XConstants.BASE_URL}/home"
            "UserTweets", "UserTweetsAndReplies", "UserMedia",
            "Likes", "UserHighlightsTweets", "UserByScreenName",
            -> hintUrl ?: "${XConstants.BASE_URL}/home"
            else -> hintUrl ?: "${XConstants.BASE_URL}/home"
        }
        val cap = hiddenBrowser.sniffOperation(operationName, pageUrl, cookieHeader, forceRefresh = forceRefresh)
        val all = hiddenBrowser.capturedOperationsSnapshot()
        if (all.isNotEmpty()) recordCapturedOperations(all, source = "Headless WebView self-heal")
        return cap != null
    }

    private suspend fun scanWebpackBundles(cookieHeader: String?, targetOperation: String? = null): Int = withContext(Dispatchers.IO) {
        runCatching {
            val hasCookies = !cookieHeader.isNullOrBlank()
            val url = if (hasCookies) "${XConstants.BASE_URL}/home" else "${XConstants.BASE_URL}/"
            val reqBuilder = Request.Builder()
                .url(url)
                .header("User-Agent", browserIdentity.userAgent)
                .header("Accept-Language", browserIdentity.acceptLanguage)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("sec-fetch-dest", "document")
                .header("sec-fetch-mode", "navigate")
                .header("sec-fetch-site", if (hasCookies) "same-origin" else "none")
            if (hasCookies) {
                reqBuilder.header("Cookie", cookieHeader)
                reqBuilder.header("Referer", "${XConstants.BASE_URL}/")
            }

            val html = httpClient.await(reqBuilder.build()).use { resp ->
                if (!resp.isSuccessful) return@withContext 0
                resp.body.string()
            }

            // Extract any inline featureSwitch defaultConfig directly from SSR HTML when present.
            val htmlDefaults = parseFeatureSwitchDefaultsFromHtml(html)
            if (htmlDefaults.isNotEmpty()) liveFeatureDefaults.putAll(htmlDefaults)

            val idToUrl = extractChunkIdToUrlMap(html)
            val scriptUrls = selectBundleUrlsFromHtml(html, targetOperation)
            val beforeTarget = targetOperation?.let { queryIds[it] }
            downloadAndExtractChunks(
                scriptUrls = scriptUrls,
                targetOperation = targetOperation,
                beforeTarget = beforeTarget,
                chunkIdToUrl = idToUrl,
            )
        }.onFailure {
            Log.d(TAG, "Webpack scan failed: ${it.message}")
        }.getOrDefault(0)
    }

    private suspend fun downloadAndExtractChunks(
        scriptUrls: List<String>,
        targetOperation: String?,
        beforeTarget: String?,
        chunkIdToUrl: Map<String, String> = emptyMap(),
    ): Int = withContext(Dispatchers.IO) {
        var updated = 0
        val fetchedUrls = HashSet<String>(scriptUrls)
        val discoveredNumericIds = LinkedHashSet<String>()
        // Download webpack chunks concurrently in bounded batches of 8 (~6-8x faster than sequential).
        for (batch in scriptUrls.chunked(8)) {
            val batchResults = coroutineScope {
                batch.map { url ->
                    async(Dispatchers.IO) {
                        val body = runCatching {
                            httpClient.await(
                                Request.Builder().url(url).header("User-Agent", browserIdentity.userAgent).build(),
                            ).use { resp -> if (resp.isSuccessful) resp.body.string() else "" }
                        }.getOrDefault("")
                        url to body
                    }
                }.awaitAll()
            }
            for ((url, js) in batchResults) {
                if (js.isBlank()) continue
                updated += extractOperationsFromJs(js)
                if (chunkIdToUrl.isNotEmpty()) {
                    val lower = url.substringAfterLast('/').lowercase()
                    if (lower.startsWith("bundle.communities") ||
                        lower.startsWith("bundle.userlists") ||
                        lower.startsWith("bundle.bookmarks") ||
                        lower.startsWith("bundle.hometimeline") ||
                        lower.startsWith("bundle.userprofile") ||
                        lower.startsWith("bundle.search")
                    ) {
                        discoveredNumericIds.addAll(extractDynamicChunkIds(js))
                    }
                }
            }
            if (targetOperation != null &&
                queryIds[targetOperation] != null &&
                queryIds[targetOperation] != beforeTarget &&
                isOperationVerified(targetOperation)
            ) {
                return@withContext updated
            }
        }
        // Second bounded wave: follow `.e(<chunkId>)` dynamic imports from entrypoint bundles
        // (catches numeric-only chunks like `30518` containing Communities ops).
        if (discoveredNumericIds.isNotEmpty() && chunkIdToUrl.isNotEmpty()) {
            val extraUrls = discoveredNumericIds.mapNotNull { chunkIdToUrl[it] }
                .filter { fetchedUrls.add(it) }
                .take(16)
            for (batch in extraUrls.chunked(8)) {
                val batchResults = coroutineScope {
                    batch.map { url ->
                        async(Dispatchers.IO) {
                            runCatching {
                                httpClient.await(
                                    Request.Builder().url(url).header("User-Agent", browserIdentity.userAgent).build(),
                                ).use { resp -> if (resp.isSuccessful) resp.body.string() else "" }
                            }.getOrDefault("")
                        }
                    }.awaitAll()
                }
                for (js in batchResults) {
                    if (js.isNotBlank()) updated += extractOperationsFromJs(js)
                }
                if (targetOperation != null &&
                    queryIds[targetOperation] != null &&
                    queryIds[targetOperation] != beforeTarget &&
                    isOperationVerified(targetOperation)
                ) {
                    break
                }
            }
        }
        updated
    }

    internal fun selectBundleUrlsFromHtml(
        html: String,
        targetOperation: String? = null,
        maxChunks: Int = if (targetOperation != null) 36 else 24,
    ): List<String> = selectBundleUrls(html, targetOperation, maxChunks)

    internal fun extractOperationsFromJs(js: String): Int {
        val parsed = parseOperationDescriptorsFromJs(js)
        return applyParsedOperations(parsed.values)
    }

    private fun mergePatchedFlags(baseJson: String): String {
        if (globalPatchedFlags.isEmpty()) return baseJson
        val obj = runCatching { JSONObject(baseJson) }.getOrElse { JSONObject() }
        for ((flag, v) in globalPatchedFlags) {
            if (!obj.has(flag)) obj.put(flag, v)
        }
        return obj.toString()
    }

    private fun persistVerifiedOps() {
        runCatching {
            val arr = JSONArray()
            verifiedOps.keys.forEach { arr.put(it) }
            prefs.setString(PREF_VERIFIED_OPS, arr.toString())
        }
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
            prefs.getString(PREF_LIVE_FEATURE_DEFAULTS)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    liveFeatureDefaults[k] = obj.optBoolean(k, false)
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
            prefs.getString(PREF_VERIFIED_OPS)?.let { raw ->
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val op = arr.optString(i)
                    if (op.isNotBlank()) verifiedOps[op] = true
                }
            }
            prefs.getString(PREF_PREFERRED_SLOT_OPS)?.let { raw ->
                val obj = JSONObject(raw)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k)
                    if (k.isNotBlank() && v.isNotBlank()) preferredOpBySlot[k] = v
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

    private fun persistPreferredSlotOps() {
        runCatching {
            val obj = JSONObject()
            preferredOpBySlot.forEach { (k, v) -> obj.put(k, v) }
            prefs.setString(PREF_PREFERRED_SLOT_OPS, obj.toString())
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

            val dObj = JSONObject()
            liveFeatureDefaults.forEach { (k, v) -> dObj.put(k, v) }
            prefs.setString(PREF_LIVE_FEATURE_DEFAULTS, dObj.toString())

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

            persistVerifiedOps()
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
            directSuccessCount = directSuccessCounter.get(),
            fallbackCount = fallbackCounter.get(),
            degradedOperations = degradedOps.keys.sorted().take(8),
        )
    }

    companion object {
        private const val TAG = "XEndpointRegistry"
        private const val BACKGROUND_THROTTLE_MS = 5 * 60 * 1000L
        internal const val LAUNCH_SYNC_TTL_MS = 6 * 60 * 60 * 1000L
        private const val PREF_QUERY_IDS = "x_endpoint_query_ids"
        private const val PREF_PATCHED_FLAGS = "x_endpoint_patched_flags"
        private const val PREF_LIVE_FEATURE_DEFAULTS = "x_endpoint_live_feature_defaults"
        private const val PREF_PER_OP_FEATURES = "x_endpoint_per_op_features"
        private const val PREF_PER_OP_METHODS = "x_endpoint_per_op_methods"
        private const val PREF_PER_OP_FIELD_TOGGLES = "x_endpoint_per_op_field_toggles"
        private const val PREF_PER_OP_VAR_FLAGS = "x_endpoint_per_op_var_flags"
        private const val PREF_VERIFIED_OPS = "x_endpoint_verified_ops"
        private const val PREF_PREFERRED_SLOT_OPS = "x_endpoint_preferred_slots"
        private const val PREF_LAST_SYNC = "x_endpoint_last_sync_ms"
        private const val PREF_LAST_SOURCE = "x_endpoint_last_source"

        const val SLOT_COMMUNITIES_JOINED = "communities_joined"
        const val SLOT_COMMUNITIES_EXPLORE = "communities_explore"
        const val SLOT_COMMUNITY_DETAIL = "community_detail"
        const val SLOT_COMMUNITY_TWEETS = "community_tweets"

        internal val KNOWN_NO_FEATURES_MUTATIONS = setOf(
            "CreateBookmark",
            "DeleteBookmark",
            "FavoriteTweet",
            "UnfavoriteTweet",
            "CreateRetweet",
            "DeleteRetweet",
            "DeleteTweet",
            "DeleteList",
            "createBookmarkFolder",
            "bookmarkTweetToFolder",
            "RemoveTweetFromBookmarkFolder",
            "DeleteBookmarkFolder",
            "EditBookmarkFolder",
        )

        internal val KNOWN_NO_FEATURES_OPS = KNOWN_NO_FEATURES_MUTATIONS + setOf(
            "CommunityQuery",
            "CommunitiesFetchOneQuery",
            "BookmarkFoldersSlice",
        )

        internal val MUTATION_OPERATIONS = KNOWN_NO_FEATURES_MUTATIONS + setOf(
            "CreateTweet",
            "CreateList",
            "ListAddMember",
            "ListRemoveMember",
            "JoinCommunity",
            "LeaveCommunity",
        )

        internal val CRITICAL_OPERATIONS = listOf(
            "HomeTimeline",
            "TweetDetail",
            "SearchTimeline",
            "Bookmarks",
            "UserTweets",
            "UserTweetsAndReplies",
            "UserHighlightsTweets",
            "UserMedia",
            "Likes",
            "CreateBookmark",
            "DeleteBookmark",
            "FavoriteTweet",
            "UnfavoriteTweet",
            "CreateRetweet",
            "DeleteRetweet",
            "CreateTweet",
            "DeleteTweet",
        )

        private val MAIN_SCRIPT_REGEX =
            Regex("""https://abs\.twimg\.com/responsive-web/client-web[^"'\s]*main\.[a-f0-9]{6,24}a\.js""", RegexOption.IGNORE_CASE)
        private val CHUNK_MAP_ENTRY_REGEX =
            Regex("""["']([A-Za-z0-9._/~-]{2,160})["']\s*:\s*["']([a-f0-9]{7,24})["']""")
        private val NUMERIC_NAME_MAP_REGEX =
            Regex("""(\d{1,8})\s*:\s*["']([A-Za-z0-9._/~-]{2,160})["']""")
        private val NUMERIC_HASH_MAP_REGEX =
            Regex("""(\d{1,8})\s*:\s*["']([a-f0-9]{7,24})["']""")
        private val DYNAMIC_CHUNK_IMPORT_REGEX =
            Regex("""\.e\((\d{1,8})\)""")
        private val GQL_OP_REGEX =
            Regex("""["'`]?queryId["'`]?\s*:\s*["'`]([A-Za-z0-9_-]{12,64})["'`]\s*,\s*["'`]?operationName["'`]?\s*:\s*["'`]([A-Za-z0-9_]+)["'`]""")
        private val GQL_OP_REVERSED_REGEX =
            Regex("""["'`]?operationName["'`]?\s*:\s*["'`]([A-Za-z0-9_]+)["'`]\s*,\s*["'`]?queryId["'`]?\s*:\s*["'`]([A-Za-z0-9_-]{12,64})["'`]""")
        private val RELAY_OP_REGEX =
            Regex("""params\s*:\s*\{[^}]{0,260}?["'`]?id["'`]?\s*:\s*["'`]([A-Za-z0-9_-]{12,64})["'`][^}]{0,260}?["'`]?name["'`]?\s*:\s*["'`]([A-Za-z0-9_]+)["'`]""")
        private val RELAY_OP_REVERSED_REGEX =
            Regex("""params\s*:\s*\{[^}]{0,260}?["'`]?name["'`]?\s*:\s*["'`]([A-Za-z0-9_]+)["'`][^}]{0,260}?["'`]?id["'`]?\s*:\s*["'`]([A-Za-z0-9_-]{12,64})["'`]""")
        private val OP_TYPE_REGEX =
            Regex("""["'`]?operation(?:Type|Kind)["'`]?\s*:\s*["'`](query|mutation)["'`]""", RegexOption.IGNORE_CASE)
        private val FEATURE_SWITCHES_REGEX =
            Regex("""["'`]?featureSwitches["'`]?\s*:\s*\[([^\]]*)\]""")
        private val FIELD_TOGGLES_REGEX =
            Regex("""["'`]?fieldToggles["'`]?\s*:\s*\[([^\]]*)\]""")
        private val QUOTED_STRING_REGEX =
            Regex("""["'`]([A-Za-z0-9_.-]+)["'`]""")
        private val FEATURE_DEFAULT_ENTRY_REGEX =
            Regex("""["']([a-z][a-z0-9_]{4,96})["']\s*:\s*\{\s*["']value["']\s*:\s*["']?(true|false)["']?\s*\}""")

        /**
         * Builds a map from numeric Webpack chunk ID -> full `abs.twimg.com` chunk URL,
         * covering both named chunks (`shared~...`, `bundle.*`) and numeric-only chunks (e.g. `30518`).
         */
        internal fun extractChunkIdToUrlMap(html: String): Map<String, String> {
            val idToName = HashMap<String, String>()
            NUMERIC_NAME_MAP_REGEX.findAll(html).forEach { m ->
                val id = m.groupValues[1]
                val value = m.groupValues[2]
                if (!value.matches(Regex("[a-f0-9]{7,24}")) && !value.startsWith("i18n/")) {
                    idToName.putIfAbsent(id, value)
                }
            }
            val out = LinkedHashMap<String, String>()
            NUMERIC_HASH_MAP_REGEX.findAll(html).forEach { m ->
                val id = m.groupValues[1]
                val hash = m.groupValues[2]
                val name = idToName[id] ?: id
                if (!name.startsWith("i18n/")) {
                    out.putIfAbsent(id, "https://abs.twimg.com/responsive-web/client-web/$name.${hash}a.js")
                }
            }
            return out
        }

        /** Extracts Webpack dynamic chunk IDs referenced via `.e(<id>)` inside JS bundles. */
        internal fun extractDynamicChunkIds(js: String): Set<String> =
            DYNAMIC_CHUNK_IMPORT_REGEX.findAll(js).map { it.groupValues[1] }.toCollection(LinkedHashSet())

        /**
         * Extracts `main.<hash>.js`, always prioritizes core `endpoints.*` and `api` chunks first
         * so they are never evicted by generic UI chunks, then adds domain-specific chunks.
         * Supports both string-keyed and numeric-ID Webpack chunk maps.
         */
        internal fun selectBundleUrls(
            html: String,
            targetOperation: String? = null,
            maxChunks: Int = if (targetOperation != null) 36 else 24,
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
            // Pair numeric webpack chunk IDs (id -> name) with (id -> hexHash) when split into two tables.
            val idToName = HashMap<String, String>()
            NUMERIC_NAME_MAP_REGEX.findAll(html).forEach { m ->
                val id = m.groupValues[1]
                val value = m.groupValues[2]
                if (!value.matches(Regex("[a-f0-9]{7,16}")) && !value.startsWith("i18n/")) {
                    idToName.putIfAbsent(id, value)
                }
            }
            if (idToName.isNotEmpty()) {
                NUMERIC_HASH_MAP_REGEX.findAll(html).forEach { m ->
                    val id = m.groupValues[1]
                    val hash = m.groupValues[2]
                    val name = idToName[id]
                    if (!name.isNullOrBlank()) {
                        chunkMap.putIfAbsent(name, hash)
                    }
                }
            }

            val candidates = chunkMap.entries.map { (name, hash) ->
                "https://abs.twimg.com/responsive-web/client-web/$name.${hash}a.js"
            }
            ordered.addAll(prioritizeChunkUrls(candidates, targetOperation, maxChunks))
            return ordered.take(maxChunks)
        }

        internal fun prioritizeChunkUrls(
            urls: List<String>,
            targetOperation: String? = null,
            maxChunks: Int = 36,
        ): List<String> {
            val keywords = domainKeywordsFor(targetOperation)
            val mainAndCore = mutableListOf<String>()
            val domainPriority = mutableListOf<String>()
            val criticalLazy = mutableListOf<String>()
            val secondary = mutableListOf<String>()
            for (url in urls) {
                val lower = url.substringAfterLast('/').lowercase()
                when {
                    lower.startsWith("main.") || lower.startsWith("api.") ||
                        lower.startsWith("endpoints.") || lower.contains("endpoints") ->
                        mainAndCore.add(url)
                    keywords.any { lower.contains(it) } ->
                        domainPriority.add(url)
                    lower.startsWith("shared~bundle.compose~bundle.hometimeline") ||
                        lower.startsWith("shared~bundle.bookmarkfolders~bundle.bookmarks") ||
                        lower.startsWith("shared~jetfuelwrapper") ||
                        lower.startsWith("bundle.communities.") ||
                        lower.startsWith("bundle.userlists.") ||
                        lower.startsWith("bundle.bookmarks.") ||
                        lower.startsWith("bundle.hometimeline.") ||
                        lower.contains("search") || lower.contains("bookmark") ->
                        criticalLazy.add(url)
                    lower.contains("profile") ||
                        lower.contains("highlight") || lower.contains("replies") ||
                        lower.contains("likes") || lower.contains("media") ||
                        lower.contains("list") ||
                        lower.contains("communit") || lower.contains("tweetdetail") ||
                        lower.contains("compose") || lower.contains("home") ||
                        lower.contains("shared~") ->
                        secondary.add(url)
                }
            }
            val ordered = LinkedHashSet<String>()
            ordered.addAll(mainAndCore)
            ordered.addAll(domainPriority)
            ordered.addAll(criticalLazy)
            ordered.addAll(secondary)
            return ordered.take(maxChunks)
        }

        private fun domainKeywordsFor(operationName: String?): List<String> {
            val op = operationName?.lowercase().orEmpty()
            return when {
                op.isBlank() -> emptyList()
                op.contains("bookmark") -> listOf("bookmark", "shared~", "home", "bundle.", "tweet")
                op.contains("favorite") || op.contains("retweet") || op == "createtweet" || op == "deletetweet" ->
                    listOf("shared~", "compose", "home", "bundle.", "tweet", "action")
                op.contains("list") -> listOf("list", "shared~", "bundle.")
                op.contains("communit") -> listOf("communit", "shared~", "bundle.")
                op.contains("like") || op.contains("highlight") || op.contains("usertweet") ||
                    op.contains("replies") || op.contains("usermedia") || op.contains("userby") ->
                    listOf("profile", "replies", "highlights", "likes", "media", "userprofile", op)
                op.contains("tweet") -> listOf("tweetdetail", "conversation", "detail", "shared~")
                op.contains("search") -> listOf("search", "explore", "timeline")
                else -> listOf(op, "shared~")
            }
        }

        /**
         * Parses full GraphQL operation descriptors (`queryId`, `operationName`, `operationType`,
         * `metadata.featureSwitches`, `metadata.fieldToggles`) from X's minified Webpack bundles.
         */
        internal fun parseOperationDescriptorsFromJs(js: String): Map<String, ParsedWebpackOperation> {
            val out = LinkedHashMap<String, ParsedWebpackOperation>()
            fun captureMatch(match: MatchResult, qid: String, op: String) {
                if (qid.isBlank() || op.isBlank()) return
                // Bound snippet strictly within the enclosing module object (never bleed from previous/next ops).
                var windowStart = match.range.first
                val minStart = (match.range.first - 60).coerceAtLeast(0)
                while (windowStart > minStart) {
                    val prevChar = js[windowStart - 1]
                    if (prevChar == '}') break
                    windowStart--
                    if (prevChar == '{') break
                }
                val windowEnd = (match.range.last + 2_200).coerceAtMost(js.length)
                val rawWindow = js.substring(windowStart, windowEnd)
                val relAfterMatch = (match.range.last - windowStart + 1).coerceAtMost(rawWindow.length)
                val nextOpIdx = rawWindow.indexOf("operationName", startIndex = relAfterMatch)
                val nextQidIdx = rawWindow.indexOf("queryId", startIndex = relAfterMatch)
                val cutIdx = listOf(nextOpIdx, nextQidIdx).filter { it > 0 }.minOrNull() ?: rawWindow.length
                val snippet = rawWindow.substring(0, cutIdx)

                val opType = OP_TYPE_REGEX.find(snippet)?.groupValues?.getOrNull(1)?.lowercase()
                val switches = FEATURE_SWITCHES_REGEX.find(snippet)?.groupValues?.getOrNull(1)?.let { arr ->
                    QUOTED_STRING_REGEX.findAll(arr).map { it.groupValues[1] }.distinct().toList()
                }.orEmpty()
                val toggles = FIELD_TOGGLES_REGEX.find(snippet)?.groupValues?.getOrNull(1)?.let { arr ->
                    QUOTED_STRING_REGEX.findAll(arr).map { it.groupValues[1] }.distinct().toList()
                }.orEmpty()

                val existing = out[op]
                if (existing == null || switches.size > existing.featureSwitches.size || toggles.size > existing.fieldToggles.size) {
                    out[op] = ParsedWebpackOperation(
                        operationName = op,
                        queryId = qid,
                        operationType = opType ?: existing?.operationType,
                        featureSwitches = if (switches.isNotEmpty()) switches else existing?.featureSwitches.orEmpty(),
                        fieldToggles = if (toggles.isNotEmpty()) toggles else existing?.fieldToggles.orEmpty(),
                    )
                }
            }

            for (match in GQL_OP_REGEX.findAll(js)) {
                captureMatch(match, match.groupValues[1], match.groupValues[2])
            }
            for (match in GQL_OP_REVERSED_REGEX.findAll(js)) {
                captureMatch(match, match.groupValues[2], match.groupValues[1])
            }
            for (match in RELAY_OP_REGEX.findAll(js)) {
                captureMatch(match, match.groupValues[1], match.groupValues[2])
            }
            for (match in RELAY_OP_REVERSED_REGEX.findAll(js)) {
                captureMatch(match, match.groupValues[2], match.groupValues[1])
            }
            return out
        }

        internal fun parseOperationsFromJs(js: String): Map<String, String> =
            parseOperationDescriptorsFromJs(js).mapValues { it.value.queryId }

        internal fun parseFeatureSwitchDefaultsFromHtml(html: String): Map<String, Boolean> {
            val out = LinkedHashMap<String, Boolean>()
            for (match in FEATURE_DEFAULT_ENTRY_REGEX.findAll(html)) {
                out[match.groupValues[1]] = match.groupValues[2] == "true"
            }
            return out
        }

        /**
         * Pure-JVM candidate selector: prioritizes verified live candidates first, then known
         * candidates in ranked order, then any live-discovered operations matching [patternFallback].
         */
        internal fun selectCandidateOperations(
            candidates: List<String>,
            knownQueryIds: Map<String, String>,
            verifiedOperations: Set<String>,
            patternFallback: Regex? = null,
            preferredWinner: String? = null,
        ): List<String> {
            val ordered = LinkedHashSet<String>()
            // 0. Persisted proven winner for this capability goes FIRST (zero wasted candidate hops)
            if (!preferredWinner.isNullOrBlank() && !knownQueryIds[preferredWinner].isNullOrBlank()) {
                ordered.add(preferredWinner)
            }
            // 1. Live-verified candidates in preference order
            for (op in candidates) {
                if (op in verifiedOperations && !knownQueryIds[op].isNullOrBlank()) {
                    ordered.add(op)
                }
            }
            // 2. Live-verified dynamic matches from Webpack (e.g., newly renamed Communit* ops)
            if (patternFallback != null) {
                for (op in verifiedOperations.sorted()) {
                    if (patternFallback.containsMatchIn(op) && !knownQueryIds[op].isNullOrBlank()) {
                        ordered.add(op)
                    }
                }
            }
            // 3. Remaining unverified candidates that still have a bundled/cached queryId
            for (op in candidates) {
                if (!knownQueryIds[op].isNullOrBlank()) {
                    ordered.add(op)
                }
            }
            return ordered.toList()
        }

        /**
         * Builds the exact-scoped JSON `features` map for an operation matching X's real web client:
         * - When [requiredSwitches] is non-empty (extracted from Webpack `metadata.featureSwitches`),
         *   emits ONLY those declared switches (avoiding HTTP 400/414 bloat from unrelated global flags),
         *   resolved in order: X's live `featureSwitch.defaultConfig` -> curated fallback -> `false`.
         * - When [requiredSwitches] is empty, falls back to [fallbackBaseJson].
         */
        internal fun buildFeaturesJson(
            requiredSwitches: List<String>,
            liveDefaults: Map<String, Boolean>,
            fallbackBaseJson: String = XConstants.DEFAULT_FEATURES_JSON,
        ): String {
            val fallbackObj = runCatching { JSONObject(fallbackBaseJson) }.getOrElse { JSONObject() }
            if (requiredSwitches.isEmpty()) return fallbackObj.toString()
            val scoped = JSONObject()
            for (flag in requiredSwitches) {
                if (flag.isBlank()) continue
                val value = when {
                    liveDefaults.containsKey(flag) -> liveDefaults[flag] == true
                    fallbackObj.has(flag) -> fallbackObj.optBoolean(flag, false)
                    else -> false
                }
                scoped.put(flag, value)
            }
            return scoped.toString()
        }

        /**
         * Builds the JSON `fieldToggles` map from an operation's Webpack `metadata.fieldToggles`,
         * keeping safe defaults for rich articles and auxiliary user labels.
         */
        internal fun buildFieldTogglesJson(
            requiredToggles: List<String>,
            existingJson: String? = null,
        ): String? {
            if (requiredToggles.isEmpty()) return existingJson
            val existingObj = existingJson?.let { runCatching { JSONObject(it) }.getOrNull() }
            val obj = JSONObject()
            for (toggle in requiredToggles) {
                if (toggle.isBlank()) continue
                val value = when {
                    existingObj != null && existingObj.has(toggle) -> existingObj.optBoolean(toggle, false)
                    toggle == "withArticleRichContentState" || toggle == "withAuxiliaryUserLabels" -> true
                    else -> false
                }
                obj.put(toggle, value)
            }
            return if (obj.length() > 0) obj.toString() else null
        }
    }
}
