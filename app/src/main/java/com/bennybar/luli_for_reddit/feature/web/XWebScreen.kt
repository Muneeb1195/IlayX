package com.bennybar.luli_for_reddit.feature.web

import android.net.http.SslError
import android.os.Message
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XWebViewSupport
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.Loading
import kotlinx.coroutines.launch

internal fun shouldAutoRecoverWebViewCrash(crashCount: Int): Boolean = crashCount <= 2

/** Resolves a safe shareable/external HTTP(S) URL from WebView state, never exposing `about:blank` or unsafe schemes. */
internal fun resolveShareableWebUrl(currentUrl: String?, fallbackUrl: String): String {
    val cleaned = LinkUtils.cleanUrl(currentUrl)
    if (XDeepLinks.isSafeHttpUrl(cleaned)) return cleaned
    val fallbackClean = LinkUtils.cleanUrl(fallbackUrl)
    return if (XDeepLinks.isSafeHttpUrl(fallbackClean)) fallbackClean else XConstants.ACCOUNT_SETTINGS_URL
}

/**
 * Signed-in in-app X Web utility (adapted from Ilay's `RedditWebScreen`).
 * Used for X Account Settings and resolving X `Code 326` verification/unlock challenges
 * directly inside the app, syncing refreshed cookies back into [SecureStore] on exit.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XWebScreen(
    url: String = XConstants.ACCOUNT_SETTINGS_URL,
    title: String = "X Web",
) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val surfaceArgb = MaterialTheme.colorScheme.surface.toArgb()
    val safeInitialUrl = remember(url) {
        if (XWebViewSupport.isTrustedInteractiveXUrl(url)) url else XConstants.ACCOUNT_SETTINGS_URL
    }

    var ready by remember { mutableStateOf(false) }
    var page by remember { mutableIntStateOf(0) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var useDesktopMode by remember { mutableStateOf(false) }
    var useSoftwareLayer by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var renderCrashCount by remember { mutableIntStateOf(0) }
    var renderFailed by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) {
        val view = web
        if (view != null && view.canGoBack()) {
            view.goBack()
            canGoBack = view.canGoBack()
        } else {
            canGoBack = false
        }
    }

    LaunchedEffect(Unit) {
        app.session.account?.cookieHeader?.let { cookie ->
            WebSessionCookies.loadIntoWebView(cookie)
        }
        ready = true
    }

    DisposableEffect(Unit) {
        onDispose {
            app.scope.launch {
                app.session.updateCurrentCookiesFromWebView()
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        runCatching { web?.onPause() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        runCatching { web?.onResume() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(
                        onClick = { nav.pop() },
                        modifier = Modifier.testTag("x_web_back"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val next = !useDesktopMode
                            useDesktopMode = next
                            loadProgress = 0
                            val view = web
                            if (view != null) {
                                XWebViewSupport.configureInteractiveWebView(
                                    webView = view,
                                    desktopMode = next,
                                    useSoftwareLayer = useSoftwareLayer,
                                )
                                view.loadUrl(view.url?.takeIf(XWebViewSupport::isTrustedInteractiveXUrl) ?: safeInitialUrl)
                            } else {
                                page++
                            }
                        },
                        modifier = Modifier.testTag("x_web_desktop_toggle"),
                    ) {
                        Icon(
                            imageVector = if (useDesktopMode) Icons.Rounded.Smartphone else Icons.Rounded.DesktopWindows,
                            contentDescription = if (useDesktopMode) "Switch to mobile site" else "Switch to desktop site",
                        )
                    }
                    IconButton(
                        onClick = {
                            val current = resolveShareableWebUrl(web?.url, safeInitialUrl)
                            nav.copyToClipboard(current, "Link copied")
                        },
                        modifier = Modifier.testTag("x_web_copy_link"),
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy link")
                    }
                    IconButton(
                        onClick = {
                            val current = resolveShareableWebUrl(web?.url, safeInitialUrl)
                            nav.openExternal(current)
                        },
                        modifier = Modifier.testTag("x_web_open_external"),
                    ) {
                        Icon(Icons.Rounded.OpenInBrowser, contentDescription = "Open in external browser")
                    }
                    IconButton(
                        onClick = {
                            loadProgress = 0
                            if (renderFailed) {
                                renderCrashCount = 0
                                renderFailed = false
                                useSoftwareLayer = true
                                page++
                            } else {
                                web?.reload() ?: run { page++ }
                            }
                        },
                        modifier = Modifier.testTag("x_web_reload"),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload page")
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
            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .testTag("x_web_progress"),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (renderFailed) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .widthIn(max = 480.dp)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            Icons.Rounded.Warning,
                            contentDescription = "Warning",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(40.dp),
                        )
                        Text(
                            "Web view stopped responding",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            "X Web encountered repeated renderer crashes. Reload with software rendering or continue in your browser.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = {
                                    renderCrashCount = 0
                                    renderFailed = false
                                    useSoftwareLayer = true
                                    loadProgress = 0
                                    page++
                                },
                                modifier = Modifier.testTag("x_web_crash_retry"),
                            ) {
                                Text("Reload page")
                            }
                            OutlinedButton(
                                onClick = { nav.openExternal(safeInitialUrl) },
                                modifier = Modifier.testTag("x_web_crash_open_external"),
                            ) {
                                Text("Open in browser")
                            }
                        }
                    }
                } else if (ready) {
                    key(page) {
                        AndroidView(
                            modifier = Modifier
                                .fillMaxSize()
                                .imePadding()
                                .testTag("x_web_webview"),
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
                                        useSoftwareLayer = useSoftwareLayer,
                                    )
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            loadProgress = newProgress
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
                                                onUntrustedUrl = { nav.openLink(it) },
                                            )
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(
                                            view: WebView?,
                                            url: String?,
                                            favicon: android.graphics.Bitmap?,
                                        ) {
                                            canGoBack = view?.canGoBack() == true
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            val target = request?.url ?: return true
                                            val targetStr = target.toString()
                                            if (target.scheme.equals("http", ignoreCase = true)) {
                                                nav.openLink(targetStr)
                                                return true
                                            }
                                            if (XWebViewSupport.shouldBlockExternalScheme(target.scheme)) return true
                                            if (!XWebViewSupport.isTrustedInteractiveXUrl(targetStr)) {
                                                nav.openLink(targetStr)
                                                return true
                                            }
                                            return false
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            loadProgress = 100
                                            canGoBack = view?.canGoBack() == true
                                            if (XWebViewSupport.isTrustedHeadlessOrigin(url)) {
                                                scope.launch { app.session.updateCurrentCookiesFromWebView() }
                                            }
                                        }

                                        override fun onReceivedSslError(
                                            view: WebView?,
                                            handler: SslErrorHandler?,
                                            error: SslError?,
                                        ) {
                                            handler?.cancel()
                                            nav.showSnackbar("Secure connection check failed — page blocked.")
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView,
                                            detail: RenderProcessGoneDetail,
                                        ): Boolean {
                                            renderCrashCount++
                                            if (shouldAutoRecoverWebViewCrash(renderCrashCount)) {
                                                useSoftwareLayer = true
                                                page++
                                            } else {
                                                renderFailed = true
                                            }
                                            return true
                                        }
                                    }
                                    loadUrl(safeInitialUrl)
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
                } else {
                    Loading(Modifier.align(Alignment.Center))
                }
            }
        }
    }
}
