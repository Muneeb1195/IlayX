package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.storage.SecureStore
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.FormBody
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Low-level HTTP transport, retry/self-healing engine, cookie merger, and guest-token
 * coordinator backing [XClient].
 */
internal class XClientTransport(
    private val httpClient: OkHttpClient,
    private val secureStore: SecureStore,
    val registry: XEndpointRegistry,
    val txIdProvider: XClientTransactionIdProvider,
    val rateLimitTracker: XRateLimitTracker,
    val browserIdentity: XBrowserIdentity,
    val pacer: XRequestPacer,
    private val onRateLimitUpdate: ((RateLimit) -> Unit)?,
    var onAccountCookiesUpdated: ((XAccountSession) -> Unit)? = null,
) {
    val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val generation = AtomicInteger(0)
    private val cookieSyncMutex = Mutex()

    @Volatile private var currentAccount: XAccountSession? = null
    @Volatile private var guestToken: String? = null
    @Volatile private var guestTokenFetchedMs: Long = 0L
    private val guestTokenMutex = Mutex()

    val fastClient: OkHttpClient by lazy {
        httpClient.newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    fun setActiveAccount(account: XAccountSession?) {
        generation.incrementAndGet()
        currentAccount = account
    }

    fun refreshActiveCookies(account: XAccountSession) {
        val cur = currentAccount
        if (cur == null || cur.handle.equals(account.handle, ignoreCase = true)) {
            currentAccount = account
        }
    }

    fun invalidateSession() {
        generation.incrementAndGet()
        guestToken = null
        guestTokenFetchedMs = 0L
    }

    fun activeAccount(): XAccountSession? = currentAccount

    fun currentGeneration(): Int = generation.get()

    suspend fun executeGraphqlGet(
        operationName: String,
        variables: JSONObject,
        account: XAccountSession,
        refererOverride: String? = null,
        useFastClient: Boolean = false,
        forceNetwork: Boolean = false,
        allowBrowserHeal: Boolean = true,
        allowManifestRefreshOn404: Boolean = true,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
    ): Result<String> = executeGraphql(
        isPost = false,
        operationName = operationName,
        variables = variables,
        account = account,
        refererOverride = refererOverride,
        validateData = true,
        useFastClient = useFastClient,
        forceNetwork = forceNetwork,
        allowBrowserHeal = allowBrowserHeal,
        allowManifestRefreshOn404 = allowManifestRefreshOn404,
        priority = priority,
    )

    suspend fun executeGraphqlPost(
        operationName: String,
        variables: JSONObject,
        account: XAccountSession,
        refererOverride: String? = null,
        useFastClient: Boolean = false,
        allowSelfHeal: Boolean = true,
        forceHttpMethod: Boolean = false,
    ): Result<String> = executeGraphql(
        isPost = true,
        operationName = operationName,
        variables = variables,
        account = account,
        txIdRefreshed = !allowSelfHeal,
        browserHealed = !allowSelfHeal,
        refererOverride = refererOverride,
        validateData = true,
        useFastClient = useFastClient,
        forceNetwork = false,
        allowBrowserHeal = allowSelfHeal,
        allowManifestRefreshOn404 = allowSelfHeal,
        priority = XRequestPriority.INTERACTIVE,
        forceHttpMethod = forceHttpMethod,
    )

    private suspend fun executeGraphql(
        isPost: Boolean,
        operationName: String,
        variables: JSONObject,
        account: XAccountSession,
        txIdRefreshed: Boolean = false,
        featurePatchesApplied: Int = 0,
        csrfRetried: Boolean = false,
        browserHealed: Boolean = false,
        transientRetries: Int = 0,
        refererOverride: String? = null,
        validateData: Boolean = false,
        useFastClient: Boolean = false,
        forceNetwork: Boolean = false,
        allowBrowserHeal: Boolean = true,
        allowManifestRefreshOn404: Boolean = true,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
        forceHttpMethod: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        rateLimitTracker.getBlockedUntilEpochMs(activeAcct.userId, operationName)?.let { resetAt ->
            return@withContext Result.failure(XApiException.RateLimited(operationName, resetAt))
        }

        val resolved = registry.resolve(operationName)
        if (resolved.queryId.isBlank()) {
            return@withContext Result.failure(XApiException.NotFoundOrInvalidTxId(operationName, 404))
        }
        val path = "/i/api/graphql/${resolved.queryId}/${resolved.operationName}"
        val usePost = if (forceHttpMethod) isPost else when (resolved.httpMethod?.uppercase()) {
            "POST" -> true
            "GET" -> false
            else -> isPost
        }
        val method = if (usePost) "POST" else "GET"
        val txId = txIdProvider.generate(method, path, activeAcct.cookieHeader)

        val effectiveVariables = XClient.mergeSniffedVariableFlags(variables, resolved.variableFlagsJson)
        val fieldToggles = resolved.fieldTogglesJson?.takeIf { it.isNotBlank() }
            ?: XConstants.fieldTogglesFor(operationName)
        val req = runCatchingCancellable {
            if (usePost) {
                val payload = XClient.buildGraphqlPostPayload(
                    variables = effectiveVariables,
                    featuresJson = resolved.featuresJson,
                    queryId = resolved.queryId,
                    fieldTogglesJson = fieldToggles,
                )
                buildBaseRequest("${XConstants.BASE_URL}$path", activeAcct, txId, refererOverride, isGraphql = true)
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
            } else {
                val urlBuilder = "${XConstants.BASE_URL}$path".toHttpUrl().newBuilder()
                    .addQueryParameter("variables", effectiveVariables.toString())
                    .addQueryParameter("features", resolved.featuresJson)
                if (!fieldToggles.isNullOrBlank()) {
                    urlBuilder.addQueryParameter("fieldToggles", fieldToggles)
                }
                val reqBuilder = buildBaseRequest(urlBuilder.build().toString(), activeAcct, txId, refererOverride, isGraphql = true).get()
                if (forceNetwork) reqBuilder.cacheControl(CacheControl.FORCE_NETWORK)
                reqBuilder.build()
            }
        }.getOrElse { return@withContext Result.failure(it) }

        val startGen = generation.get()
        val client = if (useFastClient) fastClient else httpClient
        val tripleResult = pacer.withPermit(activeAcct.userId, priority) {
            runCatchingCancellable {
                client.await(req).use { resp ->
                    Triple(resp.code, resp.body.string(), resp.headers)
                }
            }
        } ?: return@withContext Result.failure(IllegalStateException("Prefetch skipped to preserve X rate-limit headroom"))
        val triple = tripleResult.getOrElse { return@withContext Result.failure(it) }

        val (code, body, headers) = triple
        rateLimitTracker.recordResponseHeaders(activeAcct.userId, operationName, headers)
        pacer.recordHeaders(activeAcct.userId, headers)
        emitRateLimit(headers)
        val updatedAcct = syncResponseCookies(activeAcct, startGen, headers)

        val classified = XErrorClassifier.classifyResponse(
            operationName = operationName,
            httpCode = code,
            body = body,
            headers = headers,
            requireUsableData = validateData,
        )
        if (classified == null) {
            registry.markOperationVerified(operationName)
            registry.recordDirectSuccess(operationName)
            return@withContext Result.success(body)
        }

        when (classified) {
            is XApiException.RateLimited -> {
                rateLimitTracker.markExhausted(updatedAcct.userId, operationName, classified.resetAtEpochMs)
                pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = false)
                Result.failure(classified)
            }

            is XApiException.CsrfMismatch -> {
                if (!csrfRetried && updatedAcct.ct0 != activeAcct.ct0) {
                    executeGraphql(
                        isPost, operationName, variables, updatedAcct,
                        txIdRefreshed = txIdRefreshed, featurePatchesApplied = featurePatchesApplied,
                        csrfRetried = true, browserHealed = browserHealed,
                        transientRetries = transientRetries, refererOverride = refererOverride,
                        validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                        allowBrowserHeal = allowBrowserHeal,
                        allowManifestRefreshOn404 = allowManifestRefreshOn404,
                        priority = priority,
                    )
                } else {
                    Result.failure(classified)
                }
            }

            is XApiException.MissingFeatureFlags -> {
                if (featurePatchesApplied < MAX_FEATURE_PATCH_WAVES && registry.patchMissingFeatures(operationName, classified.missingFlags)) {
                    executeGraphql(
                        isPost, operationName, variables, updatedAcct,
                        txIdRefreshed = txIdRefreshed, featurePatchesApplied = featurePatchesApplied + 1,
                        csrfRetried = csrfRetried, browserHealed = browserHealed,
                        transientRetries = transientRetries, refererOverride = refererOverride,
                        validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                        allowBrowserHeal = allowBrowserHeal,
                        allowManifestRefreshOn404 = allowManifestRefreshOn404,
                        priority = priority,
                    )
                } else {
                    registry.scheduleBackgroundRefresh(updatedAcct.cookieHeader)
                    Result.failure(classified)
                }
            }

            is XApiException.TransientServerError -> {
                if (shouldRetryTransientGraphqlError(
                        isPost = usePost,
                        isMutation = registry.isMutationOperation(operationName),
                        transientRetries = transientRetries,
                    )
                ) {
                    delay(450L)
                    executeGraphql(
                        isPost, operationName, variables, updatedAcct,
                        txIdRefreshed = txIdRefreshed, featurePatchesApplied = featurePatchesApplied,
                        csrfRetried = csrfRetried, browserHealed = browserHealed,
                        transientRetries = transientRetries + 1, refererOverride = refererOverride,
                        validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                        allowBrowserHeal = allowBrowserHeal,
                        allowManifestRefreshOn404 = allowManifestRefreshOn404,
                        priority = priority,
                    )
                } else {
                    Result.failure(classified)
                }
            }

            is XApiException.NotFoundOrInvalidTxId -> {
                if (allowManifestRefreshOn404 && !browserHealed) {
                    val beforeQueryId = resolved.queryId
                    registry.invalidateVerified(operationName)
                    // Layer 2: Automatic fast manifest + genuine txId resync on 404 deploy rotation.
                    val txRefreshedNow = if (!txIdRefreshed) {
                        txIdProvider.forceRefresh(
                            timeoutMs = 2_000L,
                            cookieHeader = updatedAcct.cookieHeader,
                            allowBrowserFallback = false,
                        )
                    } else {
                        false
                    }
                    registry.refreshFromLiveBundles(
                        cookieHeader = updatedAcct.cookieHeader,
                        force = true,
                        allowBrowserFallback = allowBrowserHeal,
                        targetOperation = operationName,
                    )
                    val updatedByManifest = registry.resolve(operationName).queryId != beforeQueryId
                    val isMutation = registry.isMutationOperation(operationName)
                    val browserCaptured = if (allowBrowserHeal && !updatedByManifest && !isMutation) {
                        registry.healOperationViaBrowser(
                            operationName = operationName,
                            cookieHeader = updatedAcct.cookieHeader,
                            contextHint = refererOverride,
                            forceRefresh = true,
                        )
                    } else {
                        false
                    }
                    if (updatedByManifest || browserCaptured || txRefreshedNow) {
                        executeGraphql(
                            isPost, operationName, variables, updatedAcct,
                            txIdRefreshed = true, featurePatchesApplied = featurePatchesApplied,
                            csrfRetried = csrfRetried, browserHealed = true,
                            transientRetries = transientRetries, refererOverride = refererOverride,
                            validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                            allowBrowserHeal = allowBrowserHeal,
                            allowManifestRefreshOn404 = allowManifestRefreshOn404,
                            priority = priority,
                        )
                    } else {
                        registry.recordEndpointFailure(operationName, classified)
                        Result.failure(classified)
                    }
                } else {
                    registry.recordEndpointFailure(operationName, classified)
                    Result.failure(classified)
                }
            }

            is XApiException.GraphqlError -> {
                // Let callers handle HTTP 405 immediately via POST fallback instead of stalling in browser heal.
                if (classified.httpCode == 405) {
                    registry.recordEndpointFailure(operationName, classified)
                    return@withContext Result.failure(classified)
                }
                val isMutation = registry.isMutationOperation(operationName)
                val msg = classified.message.orEmpty()
                val looksSchemaOrEndpoint = msg.contains("Unknown argument", ignoreCase = true) ||
                    msg.contains("Cannot query field", ignoreCase = true) ||
                    msg.contains("Query: Unspecified", ignoreCase = true) ||
                    msg.contains("Variable", ignoreCase = true) ||
                    classified.httpCode == 400
                if (allowBrowserHeal && !browserHealed && (!isMutation || looksSchemaOrEndpoint)) {
                    val healed = registry.healOperationViaBrowser(
                        operationName = operationName,
                        cookieHeader = updatedAcct.cookieHeader,
                        contextHint = refererOverride,
                        forceRefresh = true,
                    )
                    if (healed) {
                        executeGraphql(
                            isPost, operationName, variables, updatedAcct,
                            txIdRefreshed = true, featurePatchesApplied = featurePatchesApplied,
                            csrfRetried = csrfRetried, browserHealed = true,
                            transientRetries = transientRetries, refererOverride = refererOverride,
                            validateData = validateData, useFastClient = useFastClient, forceNetwork = forceNetwork,
                            allowBrowserHeal = allowBrowserHeal,
                            allowManifestRefreshOn404 = allowManifestRefreshOn404,
                            priority = priority,
                        )
                    } else {
                        registry.recordEndpointFailure(operationName, classified)
                        Result.failure(classified)
                    }
                } else {
                    if (!allowBrowserHeal) registry.scheduleTargetedRefresh(operationName, updatedAcct.cookieHeader)
                    registry.recordEndpointFailure(operationName, classified)
                    Result.failure(classified)
                }
            }

            is XApiException.AuthOrChallengeError -> {
                if (classified.isChallengeLocked) {
                    pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = true)
                }
                Result.failure(classified)
            }
        }
    }

    /**
     * Tries ranked live GraphQL candidate operations (persisted winner FIRST) with fast 404
     * fail-through so stale candidates never stall for 2-12 seconds; persists the winning op
     * under [slotKey] immediately on success.
     */
    suspend fun executeGraphqlCandidates(
        candidates: List<String>,
        variables: JSONObject,
        account: XAccountSession,
        refererOverride: String? = null,
        useFastClient: Boolean = true,
        patternFallback: Regex? = null,
        slotKey: String? = null,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
    ): Result<Pair<String, String>> {
        val resolvedOps = registry.resolveCandidateOperations(
            candidates = candidates,
            patternFallback = patternFallback,
            preferredSlot = slotKey,
        ).ifEmpty { candidates }
        var lastFailure: Throwable? = null
        for (op in resolvedOps.take(3)) {
            val res = executeGraphqlGet(
                operationName = op,
                variables = variables,
                account = account,
                refererOverride = refererOverride,
                useFastClient = useFastClient,
                allowBrowserHeal = false,
                allowManifestRefreshOn404 = false,
                priority = priority,
            )
            if (res.isSuccess) {
                registry.recordPreferredOperation(slotKey, op)
                return Result.success(op to res.getOrThrow())
            }
            lastFailure = res.exceptionOrNull()
            // Never hammer additional candidates if rate-limited or auth-challenged
            if (lastFailure is XApiException.RateLimited || lastFailure is XApiException.AuthOrChallengeError) {
                break
            }
        }
        // If all candidates failed with 404, do one fast authenticated manifest refresh & retry the top winner
        // before escalating to WebView capture.
        if (lastFailure is XApiException.NotFoundOrInvalidTxId && priority == XRequestPriority.INTERACTIVE) {
            val activeAcct = latestAccountSnapshot(account)
            val beforeQids = resolvedOps.associateWith { registry.resolve(it).queryId }
            registry.refreshFromLiveBundles(
                cookieHeader = activeAcct.cookieHeader,
                force = true,
                allowBrowserFallback = false,
                targetOperation = candidates.firstOrNull(),
            )
            val refreshedOps = registry.resolveCandidateOperations(
                candidates = candidates,
                patternFallback = patternFallback,
                preferredSlot = slotKey,
            ).ifEmpty { candidates }
            val topRefreshed = refreshedOps.firstOrNull()
            if (topRefreshed != null && registry.resolve(topRefreshed).queryId != beforeQids[topRefreshed]) {
                val retryRes = executeGraphqlGet(
                    operationName = topRefreshed,
                    variables = variables,
                    account = activeAcct,
                    refererOverride = refererOverride,
                    useFastClient = useFastClient,
                    allowBrowserHeal = false,
                    allowManifestRefreshOn404 = false,
                    priority = priority,
                )
                if (retryRes.isSuccess) {
                    registry.recordPreferredOperation(slotKey, topRefreshed)
                    return Result.success(topRefreshed to retryRes.getOrThrow())
                }
                lastFailure = retryRes.exceptionOrNull()
            }
        }
        return Result.failure(lastFailure ?: XApiException.NotFoundOrInvalidTxId(candidates.firstOrNull() ?: "GraphQL", 404))
    }

    suspend fun fetchOperationViaBrowserFallback(
        account: XAccountSession,
        operationName: String,
        pageUrl: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        val raw = registry.captureGraphqlResponseViaBrowser(
            operationName = operationName,
            pageUrl = pageUrl,
            cookieHeader = activeAcct.cookieHeader,
        )
        if (!raw.isNullOrBlank()) {
            registry.recordFallbackUsed(operationName)
            Result.success(raw)
        } else {
            Result.failure(XApiException.NotFoundOrInvalidTxId(operationName, 404))
        }
    }

    suspend fun fetchMatchingOperationsViaBrowserFallback(
        account: XAccountSession,
        pageUrl: String,
        matchPredicate: (String) -> Boolean,
        settleAfterFirstMs: Long = 950L,
        timeoutMs: Long = 10_500L,
        isComplete: (Map<String, String>) -> Boolean = { false },
    ): Map<String, String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        val res = registry.captureMatchingGraphqlResponsesViaBrowser(
            pageUrl = pageUrl,
            cookieHeader = activeAcct.cookieHeader,
            matchPredicate = matchPredicate,
            settleAfterFirstMs = settleAfterFirstMs,
            timeoutMs = timeoutMs,
            isComplete = isComplete,
        )
        if (res.isNotEmpty()) {
            res.keys.forEach { registry.recordFallbackUsed(it) }
        }
        res
    }

    suspend fun executeRestGet(
        path: String,
        params: Map<String, String>,
        account: XAccountSession,
        useFastClient: Boolean = false,
        csrfRetried: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        val activeAcct = latestAccountSnapshot(account)
        rateLimitTracker.getBlockedUntilEpochMs(activeAcct.userId, path)?.let { resetAt ->
            return@withContext Result.failure(XApiException.RateLimited(path, resetAt))
        }
        val req = runCatchingCancellable {
            val urlBuilder = "${XConstants.BASE_URL}$path".toHttpUrl().newBuilder()
            params.forEach { (k, v) -> urlBuilder.addQueryParameter(k, v) }
            val txId = txIdProvider.generate("GET", path, activeAcct.cookieHeader)
            buildBaseRequest(urlBuilder.build().toString(), activeAcct, txId).get().build()
        }.getOrElse { return@withContext Result.failure(it) }

        val startGen = generation.get()
        val client = if (useFastClient) fastClient else httpClient
        val tripleResult = pacer.withPermit(activeAcct.userId, XRequestPriority.INTERACTIVE) {
            runCatchingCancellable {
                client.await(req).use { resp ->
                    Triple(resp.code, resp.body.string(), resp.headers)
                }
            }
        } ?: return@withContext Result.failure(IllegalStateException("Request deferred by pacer"))
        val triple = tripleResult.getOrElse { return@withContext Result.failure(it) }

        val (code, body, headers) = triple
        rateLimitTracker.recordResponseHeaders(activeAcct.userId, path, headers)
        pacer.recordHeaders(activeAcct.userId, headers)
        emitRateLimit(headers)
        val updatedAcct = syncResponseCookies(activeAcct, startGen, headers)

        val classified = XErrorClassifier.classifyResponse(path, code, body, headers, requireUsableData = false)
            ?: return@withContext Result.success(body)

        if (classified is XApiException.CsrfMismatch && !csrfRetried && updatedAcct.ct0 != activeAcct.ct0) {
            return@withContext executeRestGet(path, params, updatedAcct, useFastClient, csrfRetried = true)
        }
        if (classified is XApiException.RateLimited) {
            rateLimitTracker.markExhausted(updatedAcct.userId, path, classified.resetAtEpochMs)
            pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = false)
        } else if (classified is XApiException.AuthOrChallengeError && classified.isChallengeLocked) {
            pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = true)
        }
        Result.failure(classified)
    }

    suspend fun postRestForm(
        account: XAccountSession,
        path: String,
        params: Map<String, String>,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val bodyBuilder = FormBody.Builder()
        params.forEach { (k, v) -> bodyBuilder.add(k, v) }
        val formBody = bodyBuilder.build()
        executeRawWithCookieSync(account, path) { acct ->
            val txId = txIdProvider.generate("POST", path, acct.cookieHeader)
            buildBaseRequest("${XConstants.BASE_URL}$path", acct, txId)
                .post(formBody)
                .build()
        }.map {}
    }

    suspend fun executeRawWithCookieSync(
        account: XAccountSession,
        opName: String,
        csrfRetried: Boolean = false,
        buildRequest: suspend (XAccountSession) -> Request,
    ): Result<String> {
        val activeAcct = latestAccountSnapshot(account)
        rateLimitTracker.getBlockedUntilEpochMs(activeAcct.userId, opName)?.let { resetAt ->
            return Result.failure(XApiException.RateLimited(opName, resetAt))
        }
        val req = runCatchingCancellable { buildRequest(activeAcct) }.getOrElse { return Result.failure(it) }
        val startGen = generation.get()
        val tripleResult = pacer.withPermit(activeAcct.userId, XRequestPriority.INTERACTIVE) {
            runCatchingCancellable {
                httpClient.await(req).use { resp ->
                    Triple(resp.code, resp.body.string(), resp.headers)
                }
            }
        } ?: return Result.failure(IllegalStateException("Request deferred by pacer"))
        val (code, body, headers) = tripleResult.getOrElse { return Result.failure(it) }

        rateLimitTracker.recordResponseHeaders(activeAcct.userId, opName, headers)
        pacer.recordHeaders(activeAcct.userId, headers)
        emitRateLimit(headers)
        val updatedAcct = syncResponseCookies(activeAcct, startGen, headers)

        val classified = XErrorClassifier.classifyResponse(opName, code, body, headers)
            ?: return Result.success(body)

        if (classified is XApiException.CsrfMismatch && !csrfRetried && updatedAcct.ct0 != activeAcct.ct0) {
            return executeRawWithCookieSync(updatedAcct, opName, csrfRetried = true, buildRequest = buildRequest)
        }
        if (classified is XApiException.RateLimited) {
            rateLimitTracker.markExhausted(updatedAcct.userId, opName, classified.resetAtEpochMs)
            pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = false)
        } else if (classified is XApiException.AuthOrChallengeError && classified.isChallengeLocked) {
            pacer.recordRateLimitOrChallenge(updatedAcct.userId, isChallenge = true)
        }
        return Result.failure(classified)
    }

    /**
     * Merges response `Set-Cookie` headers into the account's full cookie jar and persists
     * to [SecureStore] ONLY if the active account generation has not changed mid-flight.
     */
    private suspend fun syncResponseCookies(
        account: XAccountSession,
        requestGen: Int,
        headers: Headers,
    ): XAccountSession = cookieSyncMutex.withLock {
        val setCookies = headers.values("Set-Cookie")
        if (setCookies.isEmpty()) return@withLock account
        val base = latestAccountSnapshot(account)
        val merged = WebSessionCookies.mergeSetCookies(base.cookieHeader, setCookies)
        if (merged == base.cookieHeader) return@withLock base

        val newAuth = WebSessionCookies.cookieValue(merged, "auth_token").orEmpty().ifBlank { base.authToken }
        val newCt0 = WebSessionCookies.cookieValue(merged, "ct0").orEmpty().ifBlank { base.ct0 }
        val updated = base.copy(cookieHeader = merged, authToken = newAuth, ct0 = newCt0)

        if (generation.get() == requestGen && currentAccount?.handle.equals(account.handle, ignoreCase = true)) {
            currentAccount = updated
            runCatchingCancellable { secureStore.updateAccountCookie(account.handle, merged) }
            onAccountCookiesUpdated?.invoke(updated)
        }
        updated
    }

    private fun emitRateLimit(headers: Headers) {
        val cb = onRateLimitUpdate ?: return
        val remaining = headers["x-rate-limit-remaining"]?.toIntOrNull() ?: return
        val limit = headers["x-rate-limit-limit"]?.toIntOrNull() ?: remaining
        val resetMs = XErrorClassifier.parseResetHeaderMs(headers) ?: (System.currentTimeMillis() + 60_000L)
        val resetSec = ((resetMs - System.currentTimeMillis()) / 1000L).toInt().coerceAtLeast(0)
        cb(RateLimit(remaining = remaining, used = (limit - remaining).coerceAtLeast(0), resetSeconds = resetSec))
    }

    private fun latestAccountSnapshot(account: XAccountSession): XAccountSession {
        val live = currentAccount
        return if (live != null && live.handle.equals(account.handle, ignoreCase = true)) live else account
    }

    suspend fun ensureGuestToken(): String? {
        val cached = guestToken
        if (!cached.isNullOrBlank() && System.currentTimeMillis() - guestTokenFetchedMs < GUEST_TOKEN_TTL_MS) {
            return cached
        }
        return guestTokenMutex.withLock {
            val rechecked = guestToken
            if (!rechecked.isNullOrBlank() && System.currentTimeMillis() - guestTokenFetchedMs < GUEST_TOKEN_TTL_MS) {
                return@withLock rechecked
            }
            val req = Request.Builder()
                .url(XConstants.GUEST_ACTIVATE_URL)
                .header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
                .header("User-Agent", XConstants.WEB_USER_AGENT)
                .post("".toRequestBody(null))
                .build()
            runCatchingCancellable {
                fastClient.await(req).use { resp ->
                    if (!resp.isSuccessful) return@runCatchingCancellable null
                    val token = JSONObject(resp.body.string()).optString("guest_token")
                    if (token.isNotBlank()) {
                        guestToken = token
                        guestTokenFetchedMs = System.currentTimeMillis()
                        token
                    } else {
                        null
                    }
                }
            }.getOrNull()
        }
    }

    fun moderationTargetParams(targetUserId: String, handle: String): Map<String, String> {
        val cleanId = targetUserId.trim()
        val cleanHandle = handle.trim().removePrefix("@")
        return when {
            cleanId.isNotBlank() && cleanId.all(Char::isDigit) -> mapOf("user_id" to cleanId)
            cleanHandle.isNotBlank() -> mapOf("screen_name" to cleanHandle)
            else -> mapOf("user_id" to cleanId)
        }
    }

    fun buildBaseRequest(
        url: String,
        account: XAccountSession,
        txId: String,
        refererOverride: String? = null,
        isGraphql: Boolean = false,
    ): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
            .header("Cookie", account.cookieHeader)
            .header("x-csrf-token", account.ct0)
            .header("x-twitter-auth-type", "OAuth2Session")
            .header("x-twitter-active-user", "yes")
            .header("x-twitter-client-language", browserIdentity.clientLanguage)
            .header("x-client-transaction-id", txId)
            .header("User-Agent", browserIdentity.userAgent)
            .header("Accept-Language", browserIdentity.acceptLanguage)
            .header("sec-ch-ua", browserIdentity.secChUa)
            .header("sec-ch-ua-mobile", browserIdentity.secChUaMobile)
            .header("sec-ch-ua-platform", browserIdentity.secChUaPlatform)
            .header("sec-fetch-dest", "empty")
            .header("sec-fetch-mode", "cors")
            .header("sec-fetch-site", "same-origin")
            .header("Referer", refererOverride ?: "${XConstants.BASE_URL}/home")
            .header("Origin", XConstants.BASE_URL)
            .header("Accept", "*/*")
        if (isGraphql) {
            builder.header("content-type", "application/json")
        }
        val xpff = registry.currentXpForwardedFor()
            ?: XXpffGenerator.generateForCookies(account.cookieHeader, browserIdentity.userAgent)
        if (!xpff.isNullOrBlank()) {
            builder.header("x-xp-forwarded-for", xpff)
        }
        return builder
    }

    companion object {
        private const val GUEST_TOKEN_TTL_MS = 30 * 60 * 1000L
        private const val MAX_FEATURE_PATCH_WAVES = 3
        private const val MAX_TRANSIENT_GET_RETRIES = 1

        /**
         * Only idempotent read queries may auto-retry on transient 5xx responses;
         * POST / mutation operations must never auto-retry to avoid duplicate posts or side effects.
         */
        internal fun shouldRetryTransientGraphqlError(
            isPost: Boolean,
            isMutation: Boolean,
            transientRetries: Int,
        ): Boolean = !isPost && !isMutation && transientRetries < MAX_TRANSIENT_GET_RETRIES
    }
}
