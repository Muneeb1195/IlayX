package com.bennybar.luli_for_reddit.core.net

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.MessageQueue
import android.util.Log
import android.net.http.SslError
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bennybar.luli_for_reddit.core.XConstants
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** DOM + live Webpack runtime snapshot extracted from `x.com` by [XHiddenBrowser]. */
data class XDomSnapshot(
    val verificationKey: String,
    val svgPaths: List<String>,
    val ondemandUrl: String,
    val webpackOperations: List<ParsedWebpackOperation> = emptyList(),
    val featureSwitchDefaults: Map<String, Boolean> = emptyMap(),
    val scriptChunkUrls: List<String> = emptyList(),
    val isXWeb: Boolean = false,
)

/** Live GraphQL operation hash + optional features, fieldToggles, boolean variable flags & HTTP method captured from real `x.com` traffic. */
data class CapturedXOperation(
    val operationName: String,
    val queryId: String,
    val featuresJson: String? = null,
    val httpMethod: String? = null,
    val fieldTogglesJson: String? = null,
    val variableFlagsJson: String? = null,
)

/**
 * On-demand headless Chromium self-healer for X, modeled after Ilay's battle-tested
 * `RedditHomeLoader`:
 * - Normal feed/thread traffic stays on fast OkHttp (never invokes WebView).
 * - Invoked ONLY when OkHttp scraping hits an anti-bot wall, missing `twitter-site-verification`,
 *   or persistent 404 after a webpack refresh.
 * - Uses `applicationContext` offscreen WebView sized `1080x2400`, `blockNetworkImage = true`,
 *   blocks videos/fonts with `204 No Content`, guards `evaluateJavascript` with timeouts,
 *   recovers cleanly from `onRenderProcessGone`, and pauses JS timers when idle.
 */
class XHiddenBrowser(private val appContext: Context) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutex = Mutex()
    private val capturedOps = ConcurrentHashMap<String, CapturedXOperation>()
    private val bridgeResponses = ConcurrentHashMap<String, String>()
    private val responseSignal = Channel<Unit>(Channel.CONFLATED)

    @Volatile private var webView: WebView? = null
    @Volatile private var paused = false
    @Volatile private var trustedOriginActive = false
    @Volatile private var lastXpffToken: String? = null
    @Volatile private var lastXpffCapturedMs: Long = 0L
    private val activeConsumers = AtomicInteger(0)
    private val initialized = AtomicBoolean(false)

    private val gqlPathRegex = Regex("""/i/api/graphql/([A-Za-z0-9_-]{12,64})/([A-Za-z0-9_]+)""")

    private inner class NativeBridge {
        @JavascriptInterface
        fun onGraphql(operationName: String?, body: String?) {
            if (!trustedOriginActive) return
            val op = operationName?.trim().orEmpty()
            val payload = body.orEmpty()
            if (!isValidBridgePayload(op, payload)) return
            if (!bridgeResponses.containsKey(op) && bridgeResponses.size >= MAX_BRIDGE_ENTRIES) {
                bridgeResponses.keys.firstOrNull()?.let { bridgeResponses.remove(it) }
            }
            bridgeResponses[op] = payload
            responseSignal.trySend(Unit)
        }

        @JavascriptInterface
        fun onXpff(token: String?) {
            if (!trustedOriginActive) return
            recordXpForwardedFor(token)
        }
    }

    /** Returns any live GraphQL operations sniffed so far during WebView activity. */
    fun capturedOperationsSnapshot(): Map<String, CapturedXOperation> = capturedOps.toMap()

    /**
     * Returns the most recently observed live `x-xp-forwarded-for` (XPFF) integrity header
     * from Chromium's `x.com` traffic if still within X's 5-minute TTL window.
     */
    fun latestXpForwardedFor(nowMs: Long = System.currentTimeMillis()): String? {
        val token = lastXpffToken?.takeIf { it.isNotBlank() } ?: return null
        return if (nowMs - lastXpffCapturedMs < XPFF_TTL_MS) token else null
    }

    internal fun recordXpForwardedFor(token: String?, nowMs: Long = System.currentTimeMillis()) {
        val clean = token?.trim().orEmpty()
        if (isValidXpffToken(clean)) {
            lastXpffToken = clean
            lastXpffCapturedMs = nowMs
        }
    }

    /**
     * Loads `https://x.com/home` (or `https://x.com` when logged out) inside the headless WebView,
     * waits for Chromium to pass any JS challenge and render the real DOM, and extracts:
     * - `<meta name="twitter-site-verification" content="...">`
     * - All `[id^="loading-x-anim-"]` SVG `<path>` `d` attributes
     * - The active `ondemand.s.<hash>a.js` script URL
     * Meanwhile `shouldInterceptRequest` automatically captures any live `/i/api/graphql/{id}/{op}` URLs.
     */
    suspend fun captureDomAndEndpoints(
        cookieHeader: String? = null,
        targetUrl: String = "${XConstants.BASE_URL}/home",
        timeoutMs: Long = 12_000L,
        waitForOperation: String? = null,
    ): Pair<XDomSnapshot?, Map<String, CapturedXOperation>> = mutex.withLock {
        if (!XWebViewSupport.isTrustedHeadlessOrigin(targetUrl)) {
            return@withLock null to capturedOps.toMap()
        }
        if (!cookieHeader.isNullOrBlank()) {
            WebSessionCookies.loadIntoWebView(cookieHeader)
        }
        val beforeCount = capturedOps.size
        activeConsumers.incrementAndGet()
        try {
            waitForMainIdle()
            val snapshot = withTimeoutOrNull(timeoutMs) {
                val view = ensureWebView()
                val loaded = CompletableDeferred<Unit>()
                withContext(Dispatchers.Main) {
                    if (paused) {
                        view.onResume()
                        paused = false
                    }
                    view.webViewClient = buildClient(
                        onFinished = { if (!loaded.isCompleted) loaded.complete(Unit) },
                    )
                    view.loadUrl(targetUrl)
                }

                // Wait for initial load or up to 5s, then poll DOM / intercepted GraphQL requests
                withTimeoutOrNull(5_000L) { loaded.await() }
                var dom: XDomSnapshot? = null
                if (!waitForOperation.isNullOrBlank()) {
                    // Wait specifically until React fires the target operation (e.g., SearchTimeline / UserTweetsAndReplies)
                    val deadline = System.currentTimeMillis() + (timeoutMs - 500L).coerceAtLeast(3_000L)
                    while (System.currentTimeMillis() < deadline) {
                        if (webView !== view) break
                        if (capturedOps.containsKey(waitForOperation)) {
                            dom = evaluateDomSnapshot(view)
                            return@withTimeoutOrNull dom
                        }
                        delay(300L)
                    }
                    dom = evaluateDomSnapshot(view)
                    return@withTimeoutOrNull dom
                }
                repeat(12) {
                    if (webView !== view) return@withTimeoutOrNull dom
                    dom = evaluateDomSnapshot(view)
                    val snap = dom
                    if (snap != null && snap.verificationKey.isNotBlank() && snap.svgPaths.size >= 4) {
                        // Give React a brief extra moment to fire HomeTimeline/Viewer so shouldInterceptRequest sniffs live hashes
                        if (capturedOps.size == beforeCount) delay(800L)
                        return@withTimeoutOrNull snap
                    }
                    delay(450L)
                }
                dom
            }
            snapshot to capturedOps.toMap()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Hidden browser capture failed: ${t.message}")
            null to capturedOps.toMap()
        } finally {
            if (activeConsumers.decrementAndGet() <= 0) {
                pauseIdleWebView()
            }
        }
    }

    /**
     * Navigates the headless WebView to a specific X page (e.g., `/search?q=...`, `/i/bookmarks`,
     * or `/<handle>/with_replies`) solely to sniff its live GraphQL `queryId`, `features`, and HTTP method.
     */
    suspend fun sniffOperation(
        operationName: String,
        pageUrl: String,
        cookieHeader: String?,
        timeoutMs: Long = 12_000L,
        forceRefresh: Boolean = false,
    ): CapturedXOperation? {
        if (forceRefresh) {
            capturedOps.remove(operationName)
        } else {
            capturedOps[operationName]?.let { return it }
        }
        captureDomAndEndpoints(
            cookieHeader = cookieHeader,
            targetUrl = pageUrl,
            timeoutMs = timeoutMs,
            waitForOperation = operationName,
        )
        return capturedOps[operationName]
    }

    /**
     * Loads [pageUrl] inside the authenticated headless WebView with a `fetch`/`XMLHttpRequest`
     * interceptor injected on `onPageStarted` & `onPageFinished`, then returns the exact live
     * JSON response body that `x.com`'s own web app receives for [operationName].
     */
    suspend fun captureGraphqlResponse(
        operationName: String,
        pageUrl: String,
        cookieHeader: String?,
        timeoutMs: Long = 11_000L,
    ): String? = mutex.withLock {
        if (!XWebViewSupport.isTrustedHeadlessOrigin(pageUrl)) return@withLock null
        if (!cookieHeader.isNullOrBlank()) {
            WebSessionCookies.loadIntoWebView(cookieHeader)
        }
        bridgeResponses.remove(operationName)
        while (responseSignal.tryReceive().isSuccess) { /* drain stale signals */ }
        activeConsumers.incrementAndGet()
        try {
            waitForMainIdle()
            withTimeoutOrNull(timeoutMs) {
                val view = ensureWebView()
                val loaded = CompletableDeferred<Unit>()
                withContext(Dispatchers.Main) {
                    if (paused) {
                        view.onResume()
                        paused = false
                    }
                    val safeOp = operationName.replace(Regex("[^A-Za-z0-9_]"), "")
                    val clearCapturedJs =
                        "(function(){try{if(window.__ilayCaptured){delete window.__ilayCaptured['$safeOp'];}}catch(e){}})();"
                    runCatching { view.evaluateJavascript(clearCapturedJs, null) }
                    view.webViewClient = buildClient(
                        onStarted = { v ->
                            runCatching { v?.evaluateJavascript(clearCapturedJs, null) }
                            injectResponseHook(v)
                        },
                        onLoadResource = { v -> injectResponseHook(v) },
                        onFinished = {
                            injectResponseHook(view)
                            if (!loaded.isCompleted) loaded.complete(Unit)
                        },
                    )
                    view.loadUrl(pageUrl)
                }
                val deadline = System.currentTimeMillis() + (timeoutMs - 400L).coerceAtLeast(2_500L)
                var pollTick = 0
                while (System.currentTimeMillis() < deadline) {
                    if (webView !== view) break
                    // Instant push path via @JavascriptInterface (0ms poll overhead)
                    bridgeResponses[operationName]?.takeIf { it.length > 40 }?.let { pushed ->
                        return@withTimeoutOrNull pushed
                    }
                    // Periodic fallback read in case JS hook ran before bridge bind
                    if (pollTick % 3 == 2) {
                        val captured = readCapturedResponse(view, operationName)
                        if (!captured.isNullOrBlank() && captured.length > 40) {
                            readCapturedXpff(view)?.let { recordXpForwardedFor(it) }
                            return@withTimeoutOrNull captured
                        }
                    }
                    pollTick++
                    withTimeoutOrNull(180L) { responseSignal.receive() }
                }
                readCapturedXpff(view)?.let { recordXpForwardedFor(it) }
                bridgeResponses[operationName]?.takeIf { it.length > 40 }
                    ?: readCapturedResponse(view, operationName)?.takeIf { it.length > 40 }
            }
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Hidden browser response capture failed for $operationName: ${t.message}")
            null
        } finally {
            if (activeConsumers.decrementAndGet() <= 0) {
                pauseIdleWebView()
            }
        }
    }

    /**
     * Loads [pageUrl] once inside the authenticated headless WebView and collects EVERY live
     * GraphQL JSON response whose operation name matches [matchPredicate]. Uses instant native
     * JS-bridge push delivery and exits immediately when [isComplete] returns true (or after
     * [settleAfterFirstMs] once the first match arrives).
     */
    suspend fun captureMatchingGraphqlResponses(
        pageUrl: String,
        cookieHeader: String?,
        matchPredicate: (String) -> Boolean,
        settleAfterFirstMs: Long = 950L,
        timeoutMs: Long = 10_500L,
        isComplete: (Map<String, String>) -> Boolean = { false },
    ): Map<String, String> = mutex.withLock {
        if (!XWebViewSupport.isTrustedHeadlessOrigin(pageUrl)) return@withLock emptyMap()
        if (!cookieHeader.isNullOrBlank()) {
            WebSessionCookies.loadIntoWebView(cookieHeader)
        }
        bridgeResponses.clear()
        while (responseSignal.tryReceive().isSuccess) { /* drain stale signals */ }
        activeConsumers.incrementAndGet()
        try {
            waitForMainIdle()
            withTimeoutOrNull(timeoutMs) {
                val view = ensureWebView()
                val loaded = CompletableDeferred<Unit>()
                val clearAllJs = "(function(){try{window.__ilayCaptured={};}catch(e){}})();"
                withContext(Dispatchers.Main) {
                    if (paused) {
                        view.onResume()
                        paused = false
                    }
                    runCatching { view.evaluateJavascript(clearAllJs, null) }
                    view.webViewClient = buildClient(
                        onStarted = { v ->
                            runCatching { v?.evaluateJavascript(clearAllJs, null) }
                            injectResponseHook(v)
                        },
                        onLoadResource = { v -> injectResponseHook(v) },
                        onFinished = {
                            injectResponseHook(view)
                            if (!loaded.isCompleted) loaded.complete(Unit)
                        },
                    )
                    view.loadUrl(pageUrl)
                }
                val deadline = System.currentTimeMillis() + (timeoutMs - 400L).coerceAtLeast(2_500L)
                var firstMatchAt = 0L
                val collected = LinkedHashMap<String, String>()
                var pollTick = 0
                while (System.currentTimeMillis() < deadline) {
                    if (webView !== view) break
                    for ((op, body) in bridgeResponses) {
                        if (body.length > 40 && matchPredicate(op)) {
                            collected[op] = body
                        }
                    }
                    if (collected.isEmpty() && pollTick % 4 == 3) {
                        val snapshot = readAllCapturedResponses(view)
                        for ((op, body) in snapshot) {
                            if (body.length > 40 && matchPredicate(op)) {
                                collected[op] = body
                            }
                        }
                    }
                    if (collected.isNotEmpty()) {
                        if (isComplete(collected)) break
                        if (firstMatchAt == 0L) {
                            firstMatchAt = System.currentTimeMillis()
                        } else if (System.currentTimeMillis() - firstMatchAt >= settleAfterFirstMs) {
                            break
                        }
                    }
                    pollTick++
                    withTimeoutOrNull(160L) { responseSignal.receive() }
                }
                // One quick sweep of bridgeResponses in case a sibling response landed on exit
                for ((op, body) in bridgeResponses) {
                    if (body.length > 40 && matchPredicate(op)) {
                        collected[op] = body
                    }
                }
                readCapturedXpff(view)?.let { recordXpForwardedFor(it) }
                collected.toMap()
            } ?: emptyMap()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.w(TAG, "Hidden browser multi-op capture failed for $pageUrl: ${t.message}")
            emptyMap()
        } finally {
            if (activeConsumers.decrementAndGet() <= 0) {
                pauseIdleWebView()
            }
        }
    }

    /** Clears cached account-scoped bridge responses, XPFF tokens, and sniffed ops without destroying the WebView. */
    fun clearAccountState() {
        trustedOriginActive = false
        lastXpffToken = null
        lastXpffCapturedMs = 0L
        bridgeResponses.clear()
        capturedOps.clear()
    }

    /** Tears down the offscreen WebView (e.g., on sign-out). */
    suspend fun destroy() = mutex.withLock {
        withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
            val current = webView
            webView = null
            paused = false
            clearAccountState()
            XWebViewSupport.destroyWebViewSafely(current)
        }
    }

    private suspend fun waitForMainIdle() = withContext(Dispatchers.Main) {
        if (initialized.get()) return@withContext
        withTimeoutOrNull(250L) {
            val deferred = CompletableDeferred<Unit>()
            val idleHandler = MessageQueue.IdleHandler {
                if (!deferred.isCompleted) deferred.complete(Unit)
                false
            }
            Looper.myQueue().addIdleHandler(idleHandler)
            mainHandler.postDelayed({
                if (!deferred.isCompleted) deferred.complete(Unit)
            }, 120L)
            deferred.await()
        }
        initialized.set(true)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWebView(): WebView = withContext(Dispatchers.Main) {
        webView?.let { return@withContext it }
        val view = WebView(appContext).apply {
            layout(0, 0, 1080, 2400)
            XWebViewSupport.configureHeadlessWebView(this)
            addJavascriptInterface(NativeBridge(), "__ilayBridge")
        }
        webView = view
        paused = false
        view
    }

    private fun buildClient(
        onStarted: ((WebView?) -> Unit)? = null,
        onLoadResource: ((WebView?) -> Unit)? = null,
        onFinished: () -> Unit,
    ): WebViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
            val target = request?.url?.toString()
            return !XWebViewSupport.isTrustedHeadlessOrigin(target)
        }

        override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
            trustedOriginActive = XWebViewSupport.isTrustedHeadlessOrigin(url)
            if (trustedOriginActive) {
                onStarted?.invoke(view)
            }
        }

        override fun onLoadResource(view: WebView?, url: String?) {
            if (trustedOriginActive) {
                onLoadResource?.invoke(view)
            }
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val url = request?.url?.toString() ?: return null
            val isTrustedHost = XWebViewSupport.isTrustedHeadlessOrigin(url)
            // Block untrusted third-party iframe/subdocument loads so external frames cannot invoke __ilayBridge.
            if (request.isForMainFrame == false && !isTrustedHost && !isAllowedHeadlessSubresourceHost(url)) {
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    204,
                    "No Content",
                    emptyMap(),
                    ByteArrayInputStream(ByteArray(0)),
                )
            }
            // Capture live x-xp-forwarded-for (XPFF) anti-bot integrity header ONLY from trusted X origins
            if (isTrustedHost) {
                request.requestHeaders?.entries?.firstOrNull {
                    it.key.equals("x-xp-forwarded-for", ignoreCase = true)
                }?.value?.let { xpff -> recordXpForwardedFor(xpff) }
            }

            // Sniff live GraphQL operation hashes + features + fieldToggles from real X web traffic
            val match = gqlPathRegex.find(url)
            if (match != null) {
                val queryId = match.groupValues[1]
                val opName = match.groupValues[2]
                val features = extractQueryParam(url, "features")
                val fieldToggles = extractQueryParam(url, "fieldToggles")
                val variableFlags = extractBooleanVariableFlags(extractQueryParam(url, "variables"))
                val method = request.method?.uppercase()
                if (queryId.isNotBlank() && opName.isNotBlank()) {
                    capturedOps[opName] = CapturedXOperation(
                        operationName = opName,
                        queryId = queryId,
                        featuresJson = features,
                        httpMethod = method,
                        fieldTogglesJson = fieldToggles,
                        variableFlagsJson = variableFlags,
                    )
                }
            }
            // Drop heavy media, images, fonts, and third-party analytics cleanly with 204 for 2-3x faster capture
            if (shouldBlockHeadlessAsset(url)) {
                return WebResourceResponse(
                    "text/plain",
                    "utf-8",
                    204,
                    "No Content",
                    emptyMap(),
                    ByteArrayInputStream(ByteArray(0)),
                )
            }
            return null
        }

        override fun onPageFinished(view: WebView?, url: String?) {
            trustedOriginActive = XWebViewSupport.isTrustedHeadlessOrigin(url)
            onFinished()
        }

        override fun onReceivedSslError(
            view: WebView?,
            handler: SslErrorHandler?,
            error: SslError?,
        ) {
            trustedOriginActive = false
            handler?.cancel()
            Log.w(TAG, "Blocked untrusted SSL certificate in headless WebView (${error?.primaryError})")
            onFinished()
        }

        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
            Log.w(TAG, "Hidden X WebView renderer died (didCrash=${detail?.didCrash()}); resetting")
            trustedOriginActive = false
            if (webView === view) {
                webView = null
                paused = false
            }
            XWebViewSupport.destroyWebViewSafely(view)
            onFinished()
            return true
        }
    }

    private fun injectResponseHook(view: WebView?) {
        runCatching { view?.evaluateJavascript(RESPONSE_HOOK_JS, null) }
    }

    private suspend fun readCapturedResponse(view: WebView, operationName: String): String? = withTimeoutOrNull(1_500L) {
        withContext(Dispatchers.Main) {
            val deferred = CompletableDeferred<String?>()
            val safeOp = operationName.replace(Regex("[^A-Za-z0-9_]"), "")
            val js = "(function(){try{return (window.__ilayCaptured&&window.__ilayCaptured['$safeOp'])||null;}catch(e){return null;}})();"
            view.evaluateJavascript(js) { result ->
                if (!deferred.isCompleted) deferred.complete(result)
            }
            val raw = deferred.await() ?: return@withContext null
            if (raw.isBlank() || raw == "null") return@withContext null
            runCatching {
                if (raw.startsWith("\"")) JSONObject("""{"v":$raw}""").getString("v")
                else raw
            }.getOrNull()
        }
    }

    private suspend fun readAllCapturedResponses(view: WebView): Map<String, String> = withTimeoutOrNull(1_800L) {
        withContext(Dispatchers.Main) {
            val deferred = CompletableDeferred<String?>()
            val js = "(function(){try{return JSON.stringify(window.__ilayCaptured||{});}catch(e){return '{}';}})();"
            view.evaluateJavascript(js) { result ->
                if (!deferred.isCompleted) deferred.complete(result)
            }
            val raw = deferred.await() ?: return@withContext emptyMap()
            if (raw.isBlank() || raw == "null") return@withContext emptyMap()
            val unwrapped = runCatching {
                if (raw.startsWith("\"")) JSONObject("""{"v":$raw}""").getString("v") else raw
            }.getOrDefault(raw)
            val obj = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return@withContext emptyMap()
            val out = LinkedHashMap<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k)
                if (k.isNotBlank() && v.isNotBlank()) out[k] = v
            }
            out
        }
    } ?: emptyMap()

    private suspend fun readCapturedXpff(view: WebView): String? = withTimeoutOrNull(800L) {
        withContext(Dispatchers.Main) {
            val deferred = CompletableDeferred<String?>()
            val js = "(function(){try{return window.__ilayLastXpff||null;}catch(e){return null;}})();"
            view.evaluateJavascript(js) { result ->
                if (!deferred.isCompleted) deferred.complete(result)
            }
            val raw = deferred.await() ?: return@withContext null
            if (raw.isBlank() || raw == "null") return@withContext null
            runCatching {
                if (raw.startsWith("\"")) JSONObject("""{"v":$raw}""").getString("v") else raw
            }.getOrNull()
        }
    }

    private suspend fun evaluateDomSnapshot(view: WebView): XDomSnapshot? = withTimeoutOrNull(2_000L) {
        withContext(Dispatchers.Main) {
            val deferred = CompletableDeferred<String?>()
            view.evaluateJavascript(DOM_EXTRACT_JS) { result ->
                if (!deferred.isCompleted) deferred.complete(result)
            }
            val raw = deferred.await() ?: return@withContext null
            parseDomExtractResult(raw)
        }
    }

    private suspend fun pauseIdleWebView() = withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
        runCatching {
            val view = webView ?: return@runCatching
            view.stopLoading()
            // Use per-WebView onPause() only; never call global pauseTimers() which freezes visible WebViews!
            if (!paused) {
                view.onPause()
                paused = true
            }
        }
    }

    private fun parseDomExtractResult(rawJsString: String): XDomSnapshot? {
        if (rawJsString.isBlank() || rawJsString == "null") return null
        // evaluateJavascript wraps string return values in JSON quotes
        val unwrapped = runCatching {
            if (rawJsString.startsWith("\"")) JSONObject("""{"v":$rawJsString}""").getString("v")
            else rawJsString
        }.getOrDefault(rawJsString)
        val obj = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return null
        val key = obj.optString("verification").trim()
        val ondemand = obj.optString("ondemand").trim()
        val pathsArr: JSONArray = obj.optJSONArray("svgPaths") ?: JSONArray()
        val paths = ArrayList<String>(pathsArr.length())
        for (i in 0 until pathsArr.length()) {
            val p = pathsArr.optString(i)
            if (p.isNotBlank()) paths.add(p)
        }
        val webpackOps = ArrayList<ParsedWebpackOperation>()
        obj.optJSONArray("webpackOps")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val opName = item.optString("operationName").trim()
                val qid = item.optString("queryId").trim()
                if (opName.isBlank() || qid.isBlank()) continue
                val opType = item.optString("operationType").trim().takeIf { it.isNotBlank() }
                val switches = ArrayList<String>()
                item.optJSONArray("featureSwitches")?.let { fs ->
                    for (j in 0 until fs.length()) {
                        val s = fs.optString(j).trim()
                        if (s.isNotBlank()) switches.add(s)
                    }
                }
                val toggles = ArrayList<String>()
                item.optJSONArray("fieldToggles")?.let { ft ->
                    for (j in 0 until ft.length()) {
                        val s = ft.optString(j).trim()
                        if (s.isNotBlank()) toggles.add(s)
                    }
                }
                webpackOps.add(
                    ParsedWebpackOperation(
                        operationName = opName,
                        queryId = qid,
                        operationType = opType,
                        featureSwitches = switches,
                        fieldToggles = toggles,
                    ),
                )
            }
        }
        val featureDefaults = LinkedHashMap<String, Boolean>()
        obj.optJSONObject("featureDefaults")?.let { fd ->
            val keys = fd.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = fd.opt(k)
                if (v is Boolean) featureDefaults[k] = v
            }
        }
        val scriptUrls = LinkedHashSet<String>()
        obj.optJSONArray("scriptUrls")?.let { urls ->
            for (i in 0 until urls.length()) {
                val u = urls.optString(i).trim()
                if (u.startsWith("https://abs.twimg.com/")) scriptUrls.add(u)
            }
        }
        if (key.isBlank() && paths.isEmpty() && ondemand.isBlank() && webpackOps.isEmpty() && scriptUrls.isEmpty()) {
            return null
        }
        return XDomSnapshot(
            verificationKey = key,
            svgPaths = paths,
            ondemandUrl = ondemand,
            webpackOperations = webpackOps,
            featureSwitchDefaults = featureDefaults,
            scriptChunkUrls = scriptUrls.toList(),
            isXWeb = obj.optBoolean("isXWeb", false),
        )
    }

    private fun extractQueryParam(url: String, key: String): String? {
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return null
        val query = url.substring(qIdx + 1)
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            if (pair.substring(0, eq) == key) {
                return runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull()
            }
        }
        return null
    }

    /** Extracts only boolean schema flags (e.g. withCommunity, withVoice, withV2Timeline) from a live variables JSON. */
    private fun extractBooleanVariableFlags(variablesJson: String?): String? {
        if (variablesJson.isNullOrBlank()) return null
        val obj = runCatching { JSONObject(variablesJson) }.getOrNull() ?: return null
        val out = JSONObject()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.opt(k)
            if (v is Boolean && k != "includePromotedContent") {
                out.put(k, v)
            }
        }
        return if (out.length() > 0) out.toString() else null
    }

    companion object {
        private const val TAG = "XHiddenBrowser"
        /** X's WASM XPFF integrity token expires at 300s; use 270s (4.5 min) TTL to stay safely fresh. */
        internal const val XPFF_TTL_MS = 270_000L
        internal const val MAX_BRIDGE_PAYLOAD_CHARS = 4 * 1024 * 1024
        internal const val MAX_BRIDGE_ENTRIES = 32
        private val BRIDGE_OP_REGEX = Regex("""^[A-Za-z0-9_]{2,96}$""")

        /** Validates operation name and payload bounds received over the headless JS bridge. */
        internal fun isValidBridgePayload(operationName: String, body: String): Boolean =
            BRIDGE_OP_REGEX.matches(operationName) && body.length in 21..MAX_BRIDGE_PAYLOAD_CHARS

        /** Validates length bounds and printable ASCII header characters on XPFF tokens. */
        internal fun isValidXpffToken(token: String): Boolean =
            token.length in 16..2048 && token.all { it.code in 0x21..0x7E }

        internal fun isAllowedHeadlessSubresourceHost(url: String): Boolean {
            val host = runCatching { android.net.Uri.parse(url).host?.lowercase()?.trimEnd('.') }.getOrNull().orEmpty()
            return host == "abs.twimg.com" ||
                host.endsWith(".twimg.com") ||
                host == "x.com" ||
                host.endsWith(".x.com") ||
                host == "twitter.com" ||
                host.endsWith(".twitter.com")
        }

        /**
         * Pure-JVM asset filter for headless fallback pages: blocks heavy media, avatars, fonts,
         * and analytics/ad beacons while keeping `x.com`, `api.x.com`, and `abs.twimg.com` JS/WASM intact.
         */
        internal fun shouldBlockHeadlessAsset(url: String): Boolean {
            val lower = url.lowercase()
            if (lower.contains("/i/api/") || lower.contains("ondemand.s.") || lower.endsWith(".wasm")) {
                return false
            }
            val pathPart = lower.substringBefore('?').substringBefore('#')
            if (lower.contains("video.twimg.com") ||
                lower.contains("pbs.twimg.com/media") ||
                lower.contains("pbs.twimg.com/profile_images") ||
                lower.contains("pbs.twimg.com/profile_banners") ||
                lower.contains("pbs.twimg.com/card_img") ||
                lower.contains("pbs.twimg.com/ext_tw_video_thumb") ||
                lower.contains("pbs.twimg.com/tweet_video_thumb") ||
                lower.contains("analytics.twitter.com") ||
                lower.contains("ads-twitter.com") ||
                lower.contains("google-analytics.com") ||
                lower.contains("googletagmanager.com") ||
                lower.contains("doubleclick.net") ||
                lower.contains("syndication.twitter.com") ||
                lower.contains("cdn.syndication.twimg.com")
            ) {
                return true
            }
            return pathPart.endsWith(".woff2") ||
                pathPart.endsWith(".woff") ||
                pathPart.endsWith(".ttf") ||
                pathPart.endsWith(".mp4") ||
                pathPart.endsWith(".m3u8") ||
                pathPart.endsWith(".png") ||
                pathPart.endsWith(".jpg") ||
                pathPart.endsWith(".jpeg") ||
                pathPart.endsWith(".webp") ||
                pathPart.endsWith(".gif") ||
                pathPart.endsWith(".ico")
        }

        private val RESPONSE_HOOK_JS = """
            (function() {
              try {
                if (window.__ilayHooked) return;
                window.__ilayHooked = true;
                window.__ilayCaptured = window.__ilayCaptured || {};
                var re = /\/i\/api\/graphql\/[A-Za-z0-9_-]+\/([A-Za-z0-9_]+)/;
                function deliverResponse(op, txt) {
                  try {
                    if (op && txt && txt.length > 20) {
                      window.__ilayCaptured[op] = txt;
                      if (window.__ilayBridge && typeof window.__ilayBridge.onGraphql === 'function') {
                        window.__ilayBridge.onGraphql(op, txt);
                      }
                    }
                  } catch (e) {}
                }
                function recordHeader(k, v) {
                  try {
                    if (k && String(k).toLowerCase() === 'x-xp-forwarded-for' && v && String(v).length >= 16) {
                      var s = String(v);
                      window.__ilayLastXpff = s;
                      if (window.__ilayBridge && typeof window.__ilayBridge.onXpff === 'function') {
                        window.__ilayBridge.onXpff(s);
                      }
                    }
                  } catch (e) {}
                }
                if (window.fetch) {
                  var origFetch = window.fetch;
                  window.fetch = function() {
                    var arg = arguments[0];
                    var init = arguments[1];
                    try {
                      var hdrs = (init && init.headers) || (arg && arg.headers);
                      if (hdrs) {
                        if (typeof hdrs.forEach === 'function') {
                          hdrs.forEach(function(v, k) { recordHeader(k, v); });
                        } else if (typeof hdrs === 'object') {
                          Object.keys(hdrs).forEach(function(k) { recordHeader(k, hdrs[k]); });
                        }
                      }
                    } catch (e) {}
                    var url = (typeof arg === 'string') ? arg : (arg && arg.url ? arg.url : '');
                    var p = origFetch.apply(this, arguments);
                    var m = url ? url.match(re) : null;
                    if (m && m[1]) {
                      var op = m[1];
                      p.then(function(resp) {
                        if (resp && resp.ok && resp.clone) {
                          resp.clone().text().then(function(txt) {
                            deliverResponse(op, txt);
                          }).catch(function(){});
                        }
                      }).catch(function(){});
                    }
                    return p;
                  };
                }
                if (window.XMLHttpRequest) {
                  var origOpen = XMLHttpRequest.prototype.open;
                  var origSend = XMLHttpRequest.prototype.send;
                  var origSetHeader = XMLHttpRequest.prototype.setRequestHeader;
                  XMLHttpRequest.prototype.setRequestHeader = function(name, value) {
                    recordHeader(name, value);
                    return origSetHeader.apply(this, arguments);
                  };
                  XMLHttpRequest.prototype.open = function(method, url) {
                    this.__ilayUrl = (typeof url === 'string') ? url : '';
                    return origOpen.apply(this, arguments);
                  };
                  XMLHttpRequest.prototype.send = function() {
                    var self = this;
                    var m = self.__ilayUrl ? self.__ilayUrl.match(re) : null;
                    if (m && m[1]) {
                      var op = m[1];
                      self.addEventListener('load', function() {
                        try {
                          if (self.status >= 200 && self.status < 300 && self.responseText && self.responseText.length > 20) {
                            deliverResponse(op, self.responseText);
                          }
                        } catch (e) {}
                      });
                    }
                    return origSend.apply(this, arguments);
                  };
                }
              } catch (e) {}
            })();
        """.trimIndent()

        private val DOM_EXTRACT_JS = """
            (function() {
              var out = { verification: '', svgPaths: [], ondemand: '', webpackOps: [], featureDefaults: {}, scriptUrls: [], isXWeb: false };
              try {
                out.isXWeb = !!window.__INITIAL_DATA__;
              } catch (e) {}
              try {
                var meta = document.querySelector('meta[name="twitter-site-verification"]');
                out.verification = meta ? (meta.getAttribute('content') || '') : '';
              } catch (e) {}
              try {
                var svgs = Array.prototype.slice.call(document.querySelectorAll('[id^="loading-x-anim"]'));
                svgs.sort(function(a, b) {
                  var ai = parseInt((a.id || '').replace(/\D+/g, ''), 10) || 0;
                  var bi = parseInt((b.id || '').replace(/\D+/g, ''), 10) || 0;
                  return ai - bi;
                });
                svgs.forEach(function(svg) {
                  var paths = svg.querySelectorAll('path');
                  if (paths.length >= 2) {
                    out.svgPaths.push(paths[1].getAttribute('d') || '');
                  } else if (paths.length === 1) {
                    out.svgPaths.push(paths[0].getAttribute('d') || '');
                  }
                });
              } catch (e) {}
              try {
                var urlSet = {};
                var scripts = document.querySelectorAll('script[src]');
                for (var i = 0; i < scripts.length; i++) {
                  var src = scripts[i].getAttribute('src') || '';
                  if (src.indexOf('ondemand.s.') >= 0 && !out.ondemand) out.ondemand = src;
                  if (src.indexOf('abs.twimg.com/responsive-web/') >= 0 && !urlSet[src]) {
                    urlSet[src] = true;
                    out.scriptUrls.push(src);
                  }
                }
                if (out.isXWeb) {
                  var imTag = document.querySelector('script[type="importmap"]');
                  if (imTag && imTag.textContent) {
                    var im = JSON.parse(imTag.textContent);
                    var imps = im && im.imports ? Object.values(im.imports) : [];
                    for (var ii = 0; ii < imps.length && out.scriptUrls.length < 160; ii++) {
                      var iu = String(imps[ii] || '');
                      if (iu.indexOf('https://abs.twimg.com/x-web/') === 0 && iu.endsWith('.js') && !urlSet[iu]) {
                        urlSet[iu] = true;
                        out.scriptUrls.push(iu);
                      }
                    }
                  }
                }
                var html = document.documentElement ? document.documentElement.innerHTML : '';
                if (!out.ondemand) {
                  var m = html.match(/ondemand\.s\.([a-f0-9]{6,24})a\.js/i);
                  if (m) out.ondemand = 'https://abs.twimg.com/responsive-web/client-web/ondemand.s.' + m[1] + 'a.js';
                }
                if (!out.ondemand) {
                  var om = html.match(/(\d{1,8})\s*:\s*["']ondemand\.s["']/);
                  if (om && om[1]) {
                    var hr = new RegExp('\\b' + om[1] + '\\s*:\\s*["\']([a-f0-9]{6,24})["\']');
                    var hm = hr.exec(html.slice(om.index + om[0].length)) || hr.exec(html);
                    if (hm && hm[1]) out.ondemand = 'https://abs.twimg.com/responsive-web/client-web/ondemand.s.' + hm[1] + 'a.js';
                  }
                }
                var chunkRe = /["']([A-Za-z0-9._\/~-]{2,160})["']\s*:\s*["']([a-f0-9]{7,24})["']/g;
                var cm;
                while ((cm = chunkRe.exec(html)) !== null && out.scriptUrls.length < 100) {
                  var cname = cm[1];
                  var chash = cm[2];
                  if (cname.indexOf('i18n/') === 0) continue;
                  var low = cname.toLowerCase();
                  if (low === 'api' || low.indexOf('endpoints') >= 0 || low.indexOf('search') >= 0 ||
                      low.indexOf('profile') >= 0 || low.indexOf('bookmark') >= 0 || low.indexOf('list') >= 0 ||
                      low.indexOf('communit') >= 0 || low.indexOf('tweet') >= 0 || low.indexOf('highlight') >= 0 ||
                      low.indexOf('replies') >= 0 || low.indexOf('likes') >= 0 || low.indexOf('media') >= 0 ||
                      low.indexOf('shared~') >= 0 || low.indexOf('compose') >= 0 || low.indexOf('home') >= 0 ||
                      low.indexOf('bundle.') >= 0) {
                    var cu = 'https://abs.twimg.com/responsive-web/client-web/' + cname + '.' + chash + 'a.js';
                    if (!urlSet[cu]) { urlSet[cu] = true; out.scriptUrls.push(cu); }
                  }
                }
              } catch (e) {}
              try {
                var fs = window.__INITIAL_STATE__ && window.__INITIAL_STATE__.featureSwitch;
                var sources = [fs && fs.defaultConfig, fs && fs.user && fs.user.config];
                for (var si = 0; si < sources.length; si++) {
                  var cfg = sources[si];
                  if (!cfg || typeof cfg !== 'object') continue;
                  var keys = Object.keys(cfg);
                  for (var ki = 0; ki < keys.length; ki++) {
                    var k = keys[ki];
                    var entry = cfg[k];
                    if (entry && typeof entry.value === 'boolean') {
                      out.featureDefaults[k] = entry.value;
                    } else if (entry && entry.value === 'true') {
                      out.featureDefaults[k] = true;
                    } else if (entry && entry.value === 'false') {
                      out.featureDefaults[k] = false;
                    } else if (typeof entry === 'boolean') {
                      out.featureDefaults[k] = entry;
                    } else if (entry === 'true') {
                      out.featureDefaults[k] = true;
                    } else if (entry === 'false') {
                      out.featureDefaults[k] = false;
                    }
                  }
                }
              } catch (e) {}
              try {
                var chunkArr = window.webpackChunk_twitter_responsive_web;
                if (chunkArr && typeof chunkArr.push === 'function') {
                  var seenOps = {};
                  chunkArr.push([['__ilay_manifest_' + Date.now()], {}, function(req) {
                    var cache = req && req.c ? req.c : {};
                    var mids = Object.keys(cache);
                    for (var mi = 0; mi < mids.length; mi++) {
                      var mod = cache[mids[mi]];
                      var exp = mod && mod.exports;
                      if (exp && typeof exp === 'object' && typeof exp.queryId === 'string' && typeof exp.operationName === 'string') {
                        if (!seenOps[exp.operationName]) {
                          seenOps[exp.operationName] = true;
                          var meta = exp.metadata || {};
                          out.webpackOps.push({
                            operationName: exp.operationName,
                            queryId: exp.queryId,
                            operationType: typeof exp.operationType === 'string' ? exp.operationType : '',
                            featureSwitches: Array.isArray(meta.featureSwitches) ? meta.featureSwitches : [],
                            fieldToggles: Array.isArray(meta.fieldToggles) ? meta.fieldToggles : []
                          });
                        }
                      }
                    }
                    // Also inspect unloaded module factory sources in req.m (zero side effects)
                    // so mutations like CreateBookmark/DeleteBookmark/FavoriteTweet are always discovered.
                    var mods = req && req.m ? req.m : {};
                    var fids = Object.keys(mods);
                    var qRe = /["'`]?queryId["'`]?\s*:\s*["'`]([A-Za-z0-9_-]{12,64})["'`]\s*,\s*["'`]?operationName["'`]?\s*:\s*["'`]([A-Za-z0-9_]+)["'`]/;
                    var tRe = /["']?operationType["']?\s*:\s*["'](query|mutation)["']/i;
                    var fsRe = /["']?featureSwitches["']?\s*:\s*\[([^\]]*)\]/;
                    var ftRe = /["']?fieldToggles["']?\s*:\s*\[([^\]]*)\]/;
                    var strRe = /["']([A-Za-z0-9_.-]+)["']/g;
                    function parseArr(m) {
                      if (!m || !m[1]) return [];
                      var res = [];
                      var sm;
                      strRe.lastIndex = 0;
                      while ((sm = strRe.exec(m[1])) !== null) res.push(sm[1]);
                      return res;
                    }
                    for (var fi = 0; fi < fids.length; fi++) {
                      var fn = mods[fids[fi]];
                      if (typeof fn !== 'function') continue;
                      var src = Function.prototype.toString.call(fn);
                      if (src.length > 4096 || src.indexOf('queryId') < 0 || src.indexOf('operationName') < 0) continue;
                      var qm = qRe.exec(src);
                      if (!qm) continue;
                      var opName = qm[2];
                      if (seenOps[opName]) continue;
                      seenOps[opName] = true;
                      var tm = tRe.exec(src);
                      out.webpackOps.push({
                        operationName: opName,
                        queryId: qm[1],
                        operationType: tm ? tm[1].toLowerCase() : '',
                        featureSwitches: parseArr(fsRe.exec(src)),
                        fieldToggles: parseArr(ftRe.exec(src))
                      });
                    }
                  }]);
                }
              } catch (e) {}
              return JSON.stringify(out);
            })();
        """.trimIndent()
    }
}
