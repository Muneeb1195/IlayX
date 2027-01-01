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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
 * 2. **Import Cookies**: Direct paste of a full `Cookie:` header or `auth_token` + `ct0` pair.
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

    var selectedTab by remember { mutableIntStateOf(if (startOnImport) 1 else 0) }
    var ready by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var signingIn by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var web by remember { mutableStateOf<WebView?>(null) }

    // WebView mode, progress, and diagnostics state
    var useDesktopMode by remember { mutableStateOf(false) }
    var useSoftwareLayer by remember { mutableStateOf(false) }
    var targetUrl by remember { mutableStateOf(XConstants.LOGIN_URL) }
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

    BackHandler(enabled = selectedTab == 0 && canGoBack) {
        val view = web
        if (view != null && view.canGoBack()) {
            view.goBack()
            canGoBack = view.canGoBack()
        } else {
            canGoBack = false
        }
    }

    // Import tab state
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
        if (done || selectedTab != 0) return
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
                if (clearFirst) nav.pop()
            } catch (e: CancellationException) {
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
    LaunchedEffect(ready, selectedTab) {
        if (!ready || selectedTab != 0) return@LaunchedEffect
        while (true) {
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
                        onClick = { nav.pop() },
                        modifier = Modifier.testTag("web_login_close"),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                },
                actions = {
                    if (selectedTab == 0) {
                        IconButton(
                            onClick = { clearAndReload(targetUrl) },
                            modifier = Modifier.testTag("web_login_reset_reload"),
                        ) {
                            Icon(Icons.Rounded.RestartAlt, contentDescription = "Clear cookies and reload")
                        }
                        IconButton(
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
                    onClick = { selectedTab = 0 },
                    text = { Text("Sign in on x.com") },
                    modifier = Modifier.testTag("login_tab_web"),
                )
                Tab(
                    selected = selectedTab == 1,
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
                        onDismiss = {
                            diagnosticsExpanded = false
                            bannerDismissed = true
                        },
                        onTryAlternateMode = { switchDesktopMode(!useDesktopMode) },
                        onToggleSoftwareLayer = {
                            useSoftwareLayer = !useSoftwareLayer
                            resetNavigationDiagnostics(targetUrl)
                            page++
                        },
                        onResetAlternateUrl = {
                            val next = if (targetUrl == XConstants.LOGIN_URL) {
                                XConstants.LOGIN_FALLBACK_URL
                            } else {
                                XConstants.LOGIN_URL
                            }
                            clearAndReload(next)
                        },
                        onSwitchToImport = { selectedTab = 1 },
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
                                                lastError = "TLS/SSL verification error (${error?.primaryError})"
                                                bannerDismissed = false
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView,
                                                detail: RenderProcessGoneDetail,
                                            ): Boolean {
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
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .imePadding()
                            .verticalScroll(rememberScrollState())
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(
                            "Paste your browser's full Cookie header from x.com, or enter auth_token and ct0 below. All credentials are stored encrypted on this device.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        OutlinedTextField(
                            value = rawCookieInput,
                            onValueChange = { rawCookieInput = it; importError = null },
                            label = { Text("Full Cookie header (optional)") },
                            placeholder = { Text("auth_token=...; ct0=...; twid=u%3D...") },
                            minLines = 3,
                            maxLines = 5,
                            modifier = Modifier.fillMaxWidth().testTag("import_cookie_header_field"),
                        )

                        OutlinedTextField(
                            value = authTokenInput,
                            onValueChange = { authTokenInput = it; importError = null },
                            label = { Text("auth_token") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("import_auth_token_field"),
                        )

                        OutlinedTextField(
                            value = ct0Input,
                            onValueChange = { ct0Input = it; importError = null },
                            label = { Text("ct0 (CSRF token)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("import_ct0_field"),
                        )

                        if (!importError.isNullOrBlank()) {
                            Text(
                                importError!!,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        Spacer(Modifier.height(4.dp))

                        Button(
                            enabled = !signingIn,
                            onClick = {
                                importError = null
                                signingIn = true
                                scope.launch {
                                    try {
                                        app.session.importCookies(rawCookieInput, authTokenInput, ct0Input)
                                        if (clearFirst) nav.pop()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        importError = (e.message ?: "Could not verify X cookies")
                                        signingIn = false
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .testTag("import_cookies_submit"),
                        ) {
                            Text("Verify & Sign In")
                        }
                    }
                }

                if (!ready || signingIn) {
                    Loading(Modifier.align(Alignment.Center))
                }
            }
        }
    }
}

@Composable
private fun WebLoginControlStrip(
    useDesktopMode: Boolean,
    diagnosticsActive: Boolean,
    hasWarning: Boolean,
    onToggleDesktop: () -> Unit,
    onVerifySession: () -> Unit,
    onToggleDiagnostics: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = useDesktopMode,
                onClick = onToggleDesktop,
                label = { Text(if (useDesktopMode) "Desktop" else "Mobile") },
                leadingIcon = {
                    Icon(
                        imageVector = if (useDesktopMode) Icons.Rounded.DesktopWindows else Icons.Rounded.Smartphone,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("web_login_desktop_toggle"),
            )

            AssistChip(
                onClick = onVerifySession,
                label = { Text("Verify Session") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("web_login_verify_session"),
            )

            FilterChip(
                selected = diagnosticsActive,
                onClick = onToggleDiagnostics,
                label = { Text(if (hasWarning) "Issue Detected" else "Diagnostics") },
                leadingIcon = {
                    Icon(
                        imageVector = if (hasWarning) Icons.Rounded.WarningAmber else Icons.Rounded.BugReport,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("web_login_diagnostics_toggle"),
            )
        }
    }
}

@Composable
private fun WebLoginDiagnosticsCard(
    chromiumVersion: String,
    useDesktopMode: Boolean,
    useSoftwareLayer: Boolean,
    isEmulator: Boolean,
    currentUrl: String,
    loadProgress: Int,
    hydrated: Boolean,
    stallDetected: Boolean,
    probeSnapshot: HydrationProbeSnapshot?,
    lastError: String?,
    consoleErrors: List<String>,
    targetUrl: String,
    onDismiss: () -> Unit,
    onTryAlternateMode: () -> Unit,
    onToggleSoftwareLayer: () -> Unit,
    onResetAlternateUrl: () -> Unit,
    onSwitchToImport: () -> Unit,
) {
    val isErrorState = lastError != null
    val containerColor = if (isErrorState) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (isErrorState) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("web_login_diagnostics_card"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = when {
                        isErrorState -> Icons.Rounded.ErrorOutline
                        stallDetected -> Icons.Rounded.WarningAmber
                        else -> Icons.Rounded.BugReport
                    },
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = when {
                        isErrorState -> "Sign-in page error"
                        stallDetected -> "X.com is still on the logo screen"
                        else -> "WebView sign-in diagnostics"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("web_login_diagnostics_dismiss"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Hide diagnostics",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (lastError != null) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (stallDetected) {
                Text(
                    text = "The X login script has not rendered form inputs yet. Try Desktop mode, reset to /login, or use Import Cookies.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f),
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val modeTag = if (useDesktopMode) "Desktop UA" else "Mobile UA"
                    val layerTag = if (useSoftwareLayer) " • Software layer" else ""
                    val envTag = if (isEmulator) " • Emulator" else ""
                    Text(
                        text = "Engine: Chromium $chromiumVersion • $modeTag$layerTag$envTag",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val domStatus = when {
                        hydrated -> "Mounted (${probeSnapshot?.inputCount ?: 0} inputs, ${probeSnapshot?.interactiveCount ?: 0} controls)"
                        stallDetected -> "Logo splash only (${probeSnapshot?.scriptCount ?: 0} scripts, state=${probeSnapshot?.readyState ?: "?"})"
                        else -> "Loading ($loadProgress%)"
                    }
                    Text(
                        text = "DOM: $domStatus",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "URL: ${XWebViewSupport.sanitizeUrlForDisplay(currentUrl)}",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (consoleErrors.isNotEmpty()) {
                        Text(
                            text = "JS Error: ${consoleErrors.last()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    onClick = onTryAlternateMode,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_try_alt_mode"),
                ) {
                    Text(if (useDesktopMode) "Try Mobile" else "Try Desktop")
                }

                OutlinedButton(
                    onClick = onResetAlternateUrl,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_reset_alt_url"),
                ) {
                    Text(if (targetUrl == XConstants.LOGIN_URL) "Reset & Try /login" else "Reset & Reload")
                }

                OutlinedButton(
                    onClick = onToggleSoftwareLayer,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_toggle_sw_layer"),
                ) {
                    Text(if (useSoftwareLayer) "Standard Render" else "Safe SW Render")
                }

                TextButton(
                    onClick = onSwitchToImport,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_switch_import"),
                ) {
                    Text("Import Cookies")
                }
            }
        }
    }
}
