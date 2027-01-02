package com.bennybar.luli_for_reddit.feature.auth

import android.net.http.SslError
import android.os.Message
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.HydrationProbeSnapshot
import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XWebViewSupport
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.Loading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Dual-mode X authentication screen:
 * 1. **Web Login**: Embedded WebView loading `x.com` directly with real-Chromium UA alignment,
 *    emulator-safe rendering, popup routing, Desktop/Mobile toggle, live diagnostics, DOM
 *    hydration stall detection, and continuous `CookieManager` polling for `auth_token` + `ct0`.
 * 2. **Import Cookies**: Masked paste of a full `Cookie:` header or `auth_token` + `ct0` pair.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebLoginScreen(
    clearFirst: Boolean = false,
    startOnImport: Boolean = false,
) {
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val surfaceArgb = MaterialTheme.colorScheme.surface.toArgb()

    val isEmulator = remember { XWebViewSupport.isEmulatorDevice() }
    val chromiumVersion = remember(context) { XWebViewSupport.detectChromiumVersion(context) }

    var selectedTab by rememberSaveable { mutableIntStateOf(if (startOnImport) 1 else 0) }
    var ready by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var web by remember { mutableStateOf<WebView?>(null) }

    // WebView mode, progress, and diagnostics state
    var useDesktopMode by rememberSaveable { mutableStateOf(false) }
    var useSoftwareLayer by rememberSaveable { mutableStateOf(false) }
    var targetUrl by rememberSaveable { mutableStateOf(XConstants.LOGIN_URL) }
    var currentUrl by remember { mutableStateOf(XConstants.LOGIN_URL) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var pageFinishedToken by remember { mutableIntStateOf(0) }
    var probeSnapshot by remember { mutableStateOf<HydrationProbeSnapshot?>(null) }
    var hydrated by remember { mutableStateOf(false) }
    var stallDetected by remember { mutableStateOf(false) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var consoleErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var diagnosticsExpanded by remember { mutableStateOf(false) }
    var bannerDismissed by remember { mutableStateOf(false) }
    var renderCrashCount by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }

    BackHandler(enabled = selectedTab == 0 && canGoBack && !signingIn) {
        val view = web
        if (view != null && view.canGoBack()) {
            view.goBack()
            canGoBack = view.canGoBack()
        } else {
            canGoBack = false
        }
    }

    // Import tab state (cleared immediately on successful login)
    var rawCookieInput by remember { mutableStateOf("") }
    var authTokenInput by remember { mutableStateOf("") }
    var ct0Input by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (clearFirst) {
            WebSessionCookies.clearAll()
        }
        ready = true
    }

    // If the user opened "Add X Account" (clearFirst = true) and backed out without signing in,
    // restore the currently active signed-in account's cookies into Android's WebView cookie jar.
    DisposableEffect(clearFirst) {
        onDispose {
            val activeCookie = app.session.account?.cookieHeader
            if (shouldRestoreActiveWebCookiesOnExit(clearFirst, done, activeCookie) && activeCookie != null) {
                app.scope.launch {
                    WebSessionCookies.loadIntoWebView(activeCookie)
                }
            }
        }
    }

    fun isCurrentWebView(candidate: WebView?): Boolean =
        shouldAcceptWebLoginCallback(
            callbackViewIdentity = candidate?.let(System::identityHashCode),
            activeViewIdentity = web?.let(System::identityHashCode),
        )

    fun resetNavigationDiagnostics(nextUrl: String = targetUrl) {
        currentUrl = nextUrl
        loadProgress = 0
        probeSnapshot = null
        hydrated = false
        stallDetected = false
        lastError = null
        bannerDismissed = false
    }

    fun checkWebCookies(manual: Boolean = false) {
        if (done || signingIn || selectedTab != 0) return
        val fullCookie = WebSessionCookies.readWebViewCookies()
        val auth = WebSessionCookies.cookieValue(fullCookie, "auth_token")
        val ct0 = WebSessionCookies.cookieValue(fullCookie, "ct0")
        if (auth.isNullOrBlank() || ct0.isNullOrBlank()) {
            if (manual) {
                val hint = when {
                    auth.isNullOrBlank() && ct0.isNullOrBlank() ->
                        "No X login cookies detected yet — finish signing in below."
                    auth.isNullOrBlank() ->
                        "CSRF cookie found, still waiting for X sign-in completion."
                    else ->
                        "Session cookie found, waiting for X CSRF token — reloading page."
                }
                nav.showSnackbar(hint)
                if (!auth.isNullOrBlank() && ct0.isNullOrBlank()) {
                    web?.loadUrl(XConstants.HOME_URL)
                }
            }
            return
        }

        done = true
        signingIn = true
        scope.launch {
            try {
                app.session.loginWithWebSession(fullCookie)
                if (clearFirst || app.session.hasAccount) nav.pop()
            } catch (e: CancellationException) {
                done = false
                signingIn = false
                throw e
            } catch (e: Exception) {
                val msg = (e.message ?: e.toString()).removePrefix("Exception: ")
                nav.showSnackbar(if (clearFirst) "Could not add X account: $msg" else msg)
                WebSessionCookies.clearAll()
                signingIn = false
                done = false
                resetNavigationDiagnostics(targetUrl)
                page++
            }
        }
    }

    fun switchDesktopMode(nextDesktop: Boolean) {
        if (signingIn) return
        useDesktopMode = nextDesktop
        renderCrashCount = 0
        consoleErrors = emptyList()
        resetNavigationDiagnostics(targetUrl)
        val view = web
        if (view != null) {
            XWebViewSupport.configureInteractiveWebView(
                webView = view,
                desktopMode = nextDesktop,
                noCache = clearFirst,
                useSoftwareLayer = useSoftwareLayer,
            )
            view.loadUrl(targetUrl)
        } else {
            page++
        }
    }

    fun clearAndReload(nextUrl: String = targetUrl) {
        if (signingIn) return
        targetUrl = nextUrl
        renderCrashCount = 0
        consoleErrors = emptyList()
        resetNavigationDiagnostics(nextUrl)
        scope.launch {
            WebSessionCookies.clearAll()
            runCatching { web?.clearCache(true) }
            page++
        }
    }

    // Continuous 700ms polling catches XHR / SPA sign-ins without a full page reload
    LaunchedEffect(ready, selectedTab, signingIn, done) {
        if (!ready || selectedTab != 0 || signingIn || done) return@LaunchedEffect
        while (!done && !signingIn) {
            checkWebCookies(manual = false)
            delay(700)
        }
    }

    // Automatic DOM hydration probe: checks 4s and 8s after page finish whether X's login UI mounted
    LaunchedEffect(pageFinishedToken, page, selectedTab, done) {
        if (selectedTab != 0 || pageFinishedToken == 0 || done) return@LaunchedEffect

        suspend fun runProbe(): HydrationProbeSnapshot? {
            val currentView = web ?: return null
            return withTimeoutOrNull(2_000L) {
                val deferred = CompletableDeferred<String?>()
                runCatching {
                    currentView.evaluateJavascript(XWebViewSupport.HYDRATION_PROBE_JS) { raw ->
                        if (!deferred.isCompleted) deferred.complete(raw)
                    }
                }.onFailure {
                    if (!deferred.isCompleted) deferred.complete(null)
                }
                XWebViewSupport.parseHydrationProbeResult(deferred.await())
            }
        }

        delay(4_000L)
        val first = runProbe()
        if (first != null) {
            probeSnapshot = first
            if (first.isHydrated) {
                hydrated = true
                stallDetected = false
                return@LaunchedEffect
            }
        }

        delay(4_000L)
        val second = runProbe()
        if (second != null) {
            probeSnapshot = second
            if (second.isHydrated) {
                hydrated = true
                stallDetected = false
            } else if (!done) {
                stallDetected = true
                bannerDismissed = false
            }
        }
    }

    val showDiagnosticBanner = selectedTab == 0 && (
        diagnosticsExpanded || (!bannerDismissed && (stallDetected || lastError != null))
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (clearFirst) "Add X Account" else "Sign in to X") },
                navigationIcon = {
                    IconButton(
                        onClick = { if (!signingIn) nav.pop() },
                        enabled = !signingIn,
                        modifier = Modifier.testTag("web_login_close"),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                },
                actions = {
                    if (selectedTab == 0) {
                        IconButton(
                            enabled = !signingIn,
                            onClick = { clearAndReload(targetUrl) },
                            modifier = Modifier.testTag("web_login_reset_reload"),
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = "Clear cookies and reload")
                        }
                        IconButton(
                            enabled = !signingIn,
                            onClick = {
                                resetNavigationDiagnostics(currentUrl)
                                web?.reload() ?: run { page++ }
                            },
                            modifier = Modifier.testTag("web_login_reload"),
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reload sign-in page")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    enabled = !signingIn,
                    onClick = { selectedTab = 0 },
                    text = { Text("Sign in on x.com") },
                    modifier = Modifier.testTag("login_tab_web"),
                )
                Tab(
                    selected = selectedTab == 1,
                    enabled = !signingIn,
                    onClick = { selectedTab = 1 },
                    text = { Text("Import Cookies") },
                    modifier = Modifier.testTag("login_tab_import"),
                )
            }

            if (selectedTab == 0) {
                WebLoginControlStrip(
                    useDesktopMode = useDesktopMode,
                    diagnosticsActive = showDiagnosticBanner,
                    hasWarning = stallDetected || lastError != null,
                    controlsEnabled = !signingIn,
                    onToggleDesktop = { switchDesktopMode(!useDesktopMode) },
                    onVerifySession = { checkWebCookies(manual = true) },
                    onToggleDiagnostics = {
                        if (showDiagnosticBanner) {
                            diagnosticsExpanded = false
                            bannerDismissed = true
                        } else {
                            diagnosticsExpanded = true
                            bannerDismissed = false
                        }
                    },
                )

                if (loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { loadProgress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .testTag("web_login_progress"),
                    )
                }

                AnimatedVisibility(
                    visible = showDiagnosticBanner,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    WebLoginDiagnosticsCard(
                        chromiumVersion = chromiumVersion,
                        useDesktopMode = useDesktopMode,
                        useSoftwareLayer = useSoftwareLayer,
                        isEmulator = isEmulator,
                        currentUrl = currentUrl,
                        loadProgress = loadProgress,
                        hydrated = hydrated,
                        stallDetected = stallDetected,
                        probeSnapshot = probeSnapshot,
                        lastError = lastError,
                        consoleErrors = consoleErrors,
                        targetUrl = targetUrl,
                        controlsEnabled = !signingIn,
                        onDismiss = {
                            diagnosticsExpanded = false
                            bannerDismissed = true
                        },
                        onTryAlternateMode = { switchDesktopMode(!useDesktopMode) },
                        onToggleSoftwareLayer = {
                            if (!signingIn) {
                                useSoftwareLayer = !useSoftwareLayer
                                resetNavigationDiagnostics(targetUrl)
                                page++
                            }
                        },
                        onResetAlternateUrl = {
                            val next = if (targetUrl == XConstants.LOGIN_URL) {
                                XConstants.LOGIN_FALLBACK_URL
                            } else {
                                XConstants.LOGIN_URL
                            }
                            clearAndReload(next)
                        },
                        onSwitchToImport = { if (!signingIn) selectedTab = 1 },
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (selectedTab == 0) {
                    if (ready) {
                        key(page) {
                            AndroidView(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .imePadding()
                                    .testTag("web_login_webview"),
                                factory = { ctx ->
                                    val view = WebView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                        )
                                        setBackgroundColor(surfaceArgb)
                                        XWebViewSupport.configureInteractiveWebView(
                                            webView = this,
                                            desktopMode = useDesktopMode,
                                            noCache = clearFirst,
                                            useSoftwareLayer = useSoftwareLayer,
                                        )
                                        if (clearFirst) {
                                            clearCache(true)
                                        }
                                        webChromeClient = object : WebChromeClient() {
                                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                                if (!isCurrentWebView(view)) return
                                                loadProgress = newProgress
                                                if (newProgress >= 100) {
                                                    checkWebCookies(manual = false)
                                                }
                                            }

                                            override fun onCreateWindow(
                                                view: WebView?,
                                                isDialog: Boolean,
                                                isUserGesture: Boolean,
                                                resultMsg: Message?,
                                            ): Boolean {
                                                val parent = view ?: return false
                                                if (!isCurrentWebView(parent)) return false
                                                return XWebViewSupport.handlePopupWindow(
                                                    parentView = parent,
                                                    resultMsg = resultMsg,
                                                    onUntrustedUrl = { nav.openInAppBrowser(it) },
                                                )
                                            }

                                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                    val text = consoleMessage.message().orEmpty().trim()
                                                    if (text.isNotBlank() && text !in consoleErrors) {
                                                        consoleErrors = (consoleErrors + text.take(140)).takeLast(5)
                                                    }
                                                }
                                                return super.onConsoleMessage(consoleMessage)
                                            }
                                        }
                                        webViewClient = object : WebViewClient() {
                                            override fun onPageStarted(
                                                view: WebView?,
                                                url: String?,
                                                favicon: android.graphics.Bitmap?,
                                            ) {
                                                if (!isCurrentWebView(view)) return
                                                if (!url.isNullOrBlank()) currentUrl = url
                                                canGoBack = view?.canGoBack() == true
                                                hydrated = false
                                                stallDetected = false
                                                probeSnapshot = null
                                            }

                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                            ): Boolean {
                                                if (!isCurrentWebView(view)) return true
                                                checkWebCookies(manual = false)
                                                val target = request?.url ?: return true
                                                if (XWebViewSupport.shouldBlockExternalScheme(target.scheme)) return true
                                                val targetStr = target.toString()
                                                if (!XWebViewSupport.isTrustedInteractiveXUrl(targetStr)) {
                                                    if (targetStr.startsWith("https://", ignoreCase = true)) {
                                                        nav.openInAppBrowser(targetStr)
                                                    }
                                                    return true
                                                }
                                                return false
                                            }

                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                if (!isCurrentWebView(view)) return
                                                if (!url.isNullOrBlank()) currentUrl = url
                                                loadProgress = 100
                                                canGoBack = view?.canGoBack() == true
                                                checkWebCookies(manual = false)
                                                pageFinishedToken++
                                            }

                                            override fun onReceivedError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                error: WebResourceError?,
                                            ) {
                                                if (!isCurrentWebView(view)) return
                                                if (request?.isForMainFrame == true) {
                                                    lastError = "Network error (${error?.errorCode}): ${error?.description}"
                                                    bannerDismissed = false
                                                }
                                            }

                                            override fun onReceivedHttpError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                errorResponse: WebResourceResponse?,
                                            ) {
                                                if (!isCurrentWebView(view)) return
                                                if (request?.isForMainFrame == true && errorResponse != null && errorResponse.statusCode >= 400) {
                                                    lastError = "HTTP ${errorResponse.statusCode} ${errorResponse.reasonPhrase.orEmpty()}".trim()
                                                    bannerDismissed = false
                                                }
                                            }

                                            override fun onReceivedSslError(
                                                view: WebView?,
                                                handler: SslErrorHandler?,
                                                error: SslError?,
                                            ) {
                                                handler?.cancel()
                                                if (!isCurrentWebView(view)) return
                                                lastError = "TLS/SSL verification error (${error?.primaryError})"
                                                bannerDismissed = false
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView,
                                                detail: RenderProcessGoneDetail,
                                            ): Boolean {
                                                if (!isCurrentWebView(view)) return true
                                                renderCrashCount++
                                                if (renderCrashCount <= 2) {
                                                    useSoftwareLayer = true
                                                    resetNavigationDiagnostics(targetUrl)
                                                    page++
                                                } else {
                                                    lastError = "WebView renderer stopped repeatedly. Try Desktop mode, Reset, or Import Cookies."
                                                    bannerDismissed = false
                                                }
                                                return true
                                            }
                                        }
                                        loadUrl(targetUrl)
                                    }
                                    web = view
                                    view
                                },
                                onRelease = {
                                    if (web === it) web = null
                                    XWebViewSupport.destroyWebViewSafely(it)
                                },
                            )
                        }
                    }
                } else {
                    ImportCookiesForm(
                        rawCookieInput = rawCookieInput,
                        authTokenInput = authTokenInput,
                        ct0Input = ct0Input,
                        importError = importError,
                        signingIn = signingIn,
                        onRawCookieChange = { rawCookieInput = it; importError = null },
                        onAuthTokenChange = { authTokenInput = it; importError = null },
                        onCt0Change = { ct0Input = it; importError = null },
                        onSubmit = {
                            if (done || signingIn) return@ImportCookiesForm
                            importError = null
                            done = true
                            signingIn = true
                            val rawSnap = rawCookieInput
                            val authSnap = authTokenInput
                            val ct0Snap = ct0Input
                            scope.launch {
                                try {
                                    app.session.importCookies(rawSnap, authSnap, ct0Snap)
                                    rawCookieInput = ""
                                    authTokenInput = ""
                                    ct0Input = ""
                                    if (clearFirst) nav.pop()
                                } catch (e: CancellationException) {
                                    done = false
                                    signingIn = false
                                    throw e
                                } catch (e: Exception) {
                                    importError = e.message ?: "Could not verify X cookies"
                                    done = false
                                    signingIn = false
                                }
                            }
                        },
                    )
                }

                if (!ready || signingIn) {
                    Loading(Modifier.align(Alignment.Center))
                }
            }
        }
    }
}
