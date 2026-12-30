package com.bennybar.luli_for_reddit.core.net

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.bennybar.luli_for_reddit.core.XConstants
import org.json.JSONObject

/** Snapshot returned by [XWebViewSupport.HYDRATION_PROBE_JS] to detect splash-screen stalls. */
data class HydrationProbeSnapshot(
    val readyState: String,
    val inputCount: Int,
    val interactiveCount: Int,
    val visibleTextLength: Int,
    val hasSplashLogo: Boolean,
    val scriptCount: Int,
    val title: String,
) {
    /** True when X's React login/app tree has rendered interactive UI or meaningful copy. */
    val isHydrated: Boolean
        get() = inputCount > 0 || interactiveCount >= 2 || visibleTextLength >= 25
}

/**
 * Shared WebView configuration, real-Chromium User-Agent derivation, emulator rendering stability,
 * popup routing, and safe deferred teardown for X sign-in, X Web, and [XHiddenBrowser].
 */
object XWebViewSupport {
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val chromeVersionRegex = Regex("""Chrome/(\d+(?:\.\d+){1,3})""")
    private val webViewTokenRegex = Regex(""";\s*wv\b""", RegexOption.IGNORE_CASE)
    private val versionTokenRegex = Regex("""\bVersion/\d+(?:\.\d+)*\s*""", RegexOption.IGNORE_CASE)
    private val multiSpaceRegex = Regex("""\s{2,}""")

    /**
     * Extracts the real Chromium version token (e.g. `131.0.6778.260`) from the device's default
     * WebView User-Agent string.
     */
    fun extractChromeVersion(defaultUserAgent: String): String? =
        chromeVersionRegex.find(defaultUserAgent)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /**
     * Derives a clean Mobile Chrome User-Agent from the device's real default WebView User-Agent
     * by removing only the embedded Android WebView tokens (`; wv` and `Version/4.0 `) while
     * keeping the exact Chromium version aligned with `Sec-CH-UA` Client Hints.
     */
    fun sanitizeMobileUserAgent(defaultUserAgent: String): String {
        val cleaned = defaultUserAgent
            .replace(webViewTokenRegex, "")
            .replace(versionTokenRegex, "")
            .replace(multiSpaceRegex, " ")
            .trim()
        return if (cleaned.contains("Mozilla/", ignoreCase = true) && cleaned.contains("Chrome/", ignoreCase = true)) {
            cleaned
        } else {
            XConstants.MOBILE_WEB_USER_AGENT
        }
    }

    /**
     * Builds a Desktop Chrome User-Agent using the exact Chromium version running inside the
     * device's WebView so Client Hints and JS capabilities remain consistent with `x.com`.
     */
    fun buildDesktopUserAgent(defaultUserAgent: String): String {
        val version = extractChromeVersion(defaultUserAgent) ?: "135.0.0.0"
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$version Safari/537.36"
    }

    /**
     * Pure-JVM testable emulator detection from Android [Build] properties.
     * Matches Cuttlefish (`cutf_cvm`, `vsoc_`), Ranchu/Goldfish, GCE streaming emulators, and generic AVDs.
     */
    fun isEmulatorDeviceProperties(
        fingerprint: String,
        hardware: String,
        product: String,
        model: String,
        device: String,
        manufacturer: String,
        brand: String,
    ): Boolean {
        val fp = fingerprint.lowercase()
        val hw = hardware.lowercase()
        val prod = product.lowercase()
        val mod = model.lowercase()
        val dev = device.lowercase()
        val mfg = manufacturer.lowercase()
        val br = brand.lowercase()

        return fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            fp.contains("emulator") ||
            fp.contains("sdk_gphone") ||
            fp.contains("cutf") ||
            fp.contains("vsoc") ||
            hw.contains("goldfish") ||
            hw.contains("ranchu") ||
            hw.contains("cutf_cvm") ||
            hw.contains("vbox86") ||
            prod.contains("sdk") ||
            prod.contains("emulator") ||
            prod.contains("simulator") ||
            prod.contains("cutf") ||
            prod.contains("vsoc") ||
            prod.contains("gce_x86") ||
            mod.contains("google_sdk") ||
            mod.contains("emulator") ||
            mod.contains("android sdk built for") ||
            mod.contains("cuttlefish") ||
            dev.contains("generic") ||
            dev.contains("emulator") ||
            dev.contains("vsoc") ||
            mfg.contains("genymotion") ||
            (br.startsWith("generic") && dev.startsWith("generic"))
    }

    /** Returns true when running on a virtualized Android emulator (including cloud Cuttlefish/Ranchu). */
    fun isEmulatorDevice(): Boolean = isEmulatorDeviceProperties(
        fingerprint = Build.FINGERPRINT.orEmpty(),
        hardware = Build.HARDWARE.orEmpty(),
        product = Build.PRODUCT.orEmpty(),
        model = Build.MODEL.orEmpty(),
        device = Build.DEVICE.orEmpty(),
        manufacturer = Build.MANUFACTURER.orEmpty(),
        brand = Build.BRAND.orEmpty(),
    )

    /** Resolves the real-Chromium Mobile or Desktop User-Agent for the current WebView engine. */
    fun resolveUserAgent(context: Context, desktopMode: Boolean): String {
        val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        return if (desktopMode) {
            buildDesktopUserAgent(defaultUa)
        } else {
            sanitizeMobileUserAgent(defaultUa)
        }
    }

    /** Returns the device's installed Chromium WebView package version for diagnostics. */
    fun detectChromiumVersion(context: Context): String {
        val pkgVersion = runCatching {
            WebViewCompat.getCurrentWebViewPackage(context)?.versionName
        }.getOrNull()
        if (!pkgVersion.isNullOrBlank()) return pkgVersion
        val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrDefault("")
        return extractChromeVersion(defaultUa) ?: "Unknown"
    }

    /**
     * Suppresses Android WebView's `X-Requested-With: <package>` header when supported by the
     * WebView runtime so first-party web pages treat the browser identically to Chrome.
     */
    fun suppressRequestedWithHeader(settings: WebSettings) {
        runCatching {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
            }
        }
    }

    /**
     * Configures an interactive visible [WebView] (X sign-in, Account Settings, Code 326 unlock)
     * with full modern browser capabilities, aligned real-Chromium UA, cookie acceptance,
     * renderer priority, and optional software-layer fallback after renderer crashes.
     */
    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun configureInteractiveWebView(
        webView: WebView,
        desktopMode: Boolean,
        noCache: Boolean = false,
        useSoftwareLayer: Boolean = false,
    ) {
        if (webView.layoutParams == null) {
            webView.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            mediaPlaybackRequiresUserGesture = false
            loadsImagesAutomatically = true
            blockNetworkImage = false
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            cacheMode = if (noCache) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            userAgentString = resolveUserAgent(webView.context, desktopMode = desktopMode)
        }
        suppressRequestedWithHeader(webView.settings)

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)

        webView.isFocusable = true
        webView.isFocusableInTouchMode = true
        runCatching {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }

        webView.setLayerType(
            if (useSoftwareLayer) View.LAYER_TYPE_SOFTWARE else View.LAYER_TYPE_NONE,
            null,
        )

        // Guarantee WebView layout & JS timers are active (never stuck paused globally)
        runCatching {
            webView.resumeTimers()
            webView.onResume()
        }
    }

    /**
     * Returns true only for external app-launch URI schemes (e.g. `twitter://`, `intent://`)
     * that would kick the user out of the WebView, while allowing standard web and internal schemes.
     */
    fun shouldBlockExternalScheme(scheme: String?): Boolean {
        val normalized = scheme?.lowercase().orEmpty()
        return normalized.isNotBlank() && normalized !in ALLOWED_WEB_SCHEMES
    }

    /**
     * Strict HTTPS origin allowlist for [XHiddenBrowser] where the native JS bridge is bound.
     */
    fun isTrustedHeadlessOrigin(url: String?): Boolean {
        val raw = url?.trim().orEmpty()
        if (!raw.startsWith("https://", ignoreCase = true)) return false
        val host = runCatching { java.net.URI(raw).host?.lowercase() }.getOrNull() ?: return false
        return host == "x.com" || host.endsWith(".x.com") ||
            host == "twitter.com" || host.endsWith(".twitter.com")
    }

    /**
     * Origin allowlist for interactive signed-in [XWebScreen] (X/Twitter plus first-party OAuth
     * and anti-bot challenge providers used during Code 326 verification).
     */
    fun isTrustedInteractiveXUrl(url: String?): Boolean {
        val raw = url?.trim().orEmpty()
        if (raw.equals("about:blank", ignoreCase = true)) return true
        if (!raw.startsWith("https://", ignoreCase = true)) return false
        val host = runCatching { java.net.URI(raw).host?.lowercase() }.getOrNull() ?: return false
        return isTrustedHeadlessOrigin(raw) ||
            TRUSTED_CHALLENGE_SUFFIXES.any { host == it || host.endsWith(".$it") }
    }

    /**
     * Configures the offscreen self-healing [WebView] in [XHiddenBrowser] with real-Chromium UA,
     * suppressed `X-Requested-With`, and emulator-safe software layer.
     */
    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun configureHeadlessWebView(webView: WebView) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            useWideViewPort = true
            loadWithOverviewMode = true
            blockNetworkImage = true
            loadsImagesAutomatically = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = resolveUserAgent(webView.context, desktopMode = true)
        }
        suppressRequestedWithHeader(webView.settings)

        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)

        if (isEmulatorDevice()) {
            webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        }
        runCatching {
            webView.resumeTimers()
            webView.onResume()
        }
    }

    /**
     * Routes `window.open(...)` popups (e.g., OAuth/verification flows) into [parentView] so
     * popups inside X login never fail silently and temporary transport WebViews are always cleaned up.
     */
    fun handlePopupWindow(parentView: WebView, resultMsg: Message?): Boolean {
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        var released = false
        lateinit var popupCapture: WebView
        val releasePopup = {
            if (!released) {
                released = true
                destroyWebViewSafely(popupCapture)
            }
        }
        popupCapture = WebView(parentView.context).apply {
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url?.toString()
                    if (!target.isNullOrBlank() && (target.startsWith("https://") || target.startsWith("http://"))) {
                        parentView.loadUrl(target)
                    }
                    releasePopup()
                    return true
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    if (!url.isNullOrBlank() && (url.startsWith("https://") || url.startsWith("http://"))) {
                        parentView.loadUrl(url)
                        releasePopup()
                    }
                }
            }
        }
        mainHandler.postDelayed({ releasePopup() }, 10_000L)
        transport.webView = popupCapture
        resultMsg.sendToTarget()
        return true
    }

    /**
     * Safely detaches, clears, and defers [WebView.destroy] on the main looper so Compose view
     * disposal never triggers native Chromium teardown races on emulators or older WebViews.
     */
    fun destroyWebViewSafely(webView: WebView?) {
        val view = webView ?: return
        val teardown = Runnable {
            runCatching {
                (view.parent as? ViewGroup)?.removeView(view)
                view.stopLoading()
                view.webViewClient = WebViewClient()
                view.webChromeClient = null
                view.onPause()
                view.removeAllViews()
                view.loadUrl("about:blank")
            }
            mainHandler.postDelayed({
                runCatching { view.destroy() }
            }, 120L)
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            teardown.run()
        } else {
            mainHandler.post(teardown)
        }
    }

    /** Parses the JSON string returned by [HYDRATION_PROBE_JS]. */
    fun parseHydrationProbeResult(rawJsString: String?): HydrationProbeSnapshot? {
        if (rawJsString.isNullOrBlank() || rawJsString == "null") return null
        val unwrapped = runCatching {
            if (rawJsString.startsWith("\"")) {
                JSONObject("""{"v":$rawJsString}""").getString("v")
            } else {
                rawJsString
            }
        }.getOrDefault(rawJsString)
        val obj = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return null
        return HydrationProbeSnapshot(
            readyState = obj.optString("readyState", "unknown"),
            inputCount = obj.optInt("inputs", 0),
            interactiveCount = obj.optInt("interactive", 0),
            visibleTextLength = obj.optInt("textLen", 0),
            hasSplashLogo = obj.optBoolean("hasSplash", false),
            scriptCount = obj.optInt("scripts", 0),
            title = obj.optString("title", ""),
        )
    }

    private val ALLOWED_WEB_SCHEMES = setOf("https", "http", "about", "data", "blob", "javascript")
    private val TRUSTED_CHALLENGE_SUFFIXES = setOf(
        "twimg.com",
        "arkoselabs.com",
        "funcaptcha.com",
        "accounts.google.com",
        "appleid.apple.com",
        "challenges.cloudflare.com",
    )

    /**
     * Lightweight DOM probe run after `onPageFinished` to detect whether X's React login bundle
     * mounted interactive inputs/copy or stalled on the static SSR X logo `<svg>` splash screen.
     */
    val HYDRATION_PROBE_JS: String = """
        (function() {
          try {
            var inputs = document.querySelectorAll('input, textarea, [role="textbox"]').length;
            var interactive = document.querySelectorAll('button, [role="button"], a[href]').length;
            var text = (document.body && document.body.innerText) ? document.body.innerText.trim() : '';
            var hasSplash = Boolean(
              document.querySelector('#placeholder, [id^="loading-x-anim"], svg[aria-label="Loading…"], svg[aria-label="X"]')
            );
            var scripts = document.querySelectorAll('script').length;
            return JSON.stringify({
              readyState: document.readyState || 'unknown',
              inputs: inputs,
              interactive: interactive,
              textLen: text.length,
              hasSplash: hasSplash,
              scripts: scripts,
              title: document.title || ''
            });
          } catch (e) {
            return JSON.stringify({
              readyState: 'error',
              inputs: 0,
              interactive: 0,
              textLen: 0,
              hasSplash: false,
              scripts: 0,
              title: ''
            });
          }
        })();
    """.trimIndent()
}
