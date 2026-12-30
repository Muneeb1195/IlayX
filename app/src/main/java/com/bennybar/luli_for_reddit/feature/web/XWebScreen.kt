package com.bennybar.luli_for_reddit.feature.web

import android.os.Message
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XWebViewSupport
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.Loading
import kotlinx.coroutines.launch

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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            scope.launch {
                                app.session.updateCurrentCookiesFromWebView()
                                nav.pop()
                            }
                        },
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
                            loadProgress = 0
                            web?.reload() ?: run { page++ }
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
                if (ready) {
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
                                            return XWebViewSupport.handlePopupWindow(parent, resultMsg)
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                        ): Boolean {
                                            val target = request?.url ?: return true
                                            if (XWebViewSupport.shouldBlockExternalScheme(target.scheme)) return true
                                            val targetStr = target.toString()
                                            if (!XWebViewSupport.isTrustedInteractiveXUrl(targetStr)) {
                                                nav.openInBrowser(target)
                                                return true
                                            }
                                            return false
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            loadProgress = 100
                                            if (XWebViewSupport.isTrustedHeadlessOrigin(url)) {
                                                scope.launch { app.session.updateCurrentCookiesFromWebView() }
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView,
                                            detail: RenderProcessGoneDetail,
                                        ): Boolean {
                                            renderCrashCount++
                                            if (renderCrashCount <= 2) {
                                                useSoftwareLayer = true
                                                page++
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
