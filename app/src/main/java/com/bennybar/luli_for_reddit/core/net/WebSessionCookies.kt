package com.bennybar.luli_for_reddit.core.net

import android.webkit.CookieManager
import android.webkit.WebStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.net.URLDecoder
import kotlin.coroutines.resume

/**
 * X WebView cookie synchronization and RFC-safe Cookie / Set-Cookie manipulation helpers.
 *
 * Adopts Ilay's jar-preserving strategy: if the WebView cookie jar already holds the active
 * account's `auth_token`, we do NOT wipe it — preserving X's Cloudflare / browser-check cookies
 * (`__cf_bm`, `kdt`, `guest_id`, etc.) across app launches.
 */
object WebSessionCookies {
    const val X_ORIGIN = "https://x.com/"
    const val TWITTER_ORIGIN = "https://twitter.com/"

    /** Extracts a single cookie value by name from a `; `-delimited `Cookie` header. */
    fun cookieValue(header: String?, name: String): String? {
        if (header.isNullOrBlank()) return null
        for (part in header.split(';')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            if (part.substring(0, eq).trim().equals(name, ignoreCase = false)) {
                return part.substring(eq + 1).trim().takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    /** Inserts or replaces [name]=[value] in [header], or removes it if [value] is blank. */
    fun withCookie(header: String, name: String, value: String): String {
        val map = parseCookieMap(header)
        if (value.isBlank()) map.remove(name) else map[name] = value
        return formatCookieMap(map)
    }

    /**
     * Merges every `Set-Cookie` response header into [currentHeader], respecting `Max-Age=0`,
     * expired cookies, and emptied values so rotated `ct0` / `auth_token` / `__cf_bm` / `twid`
     * values stay strictly synchronized with X's server state.
     */
    fun mergeSetCookies(currentHeader: String, setCookies: List<String>): String {
        if (setCookies.isEmpty()) return currentHeader
        val map = parseCookieMap(currentHeader)
        for (raw in setCookies) {
            val parts = raw.split(';')
            val pair = parts.firstOrNull()?.trim().orEmpty()
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val name = pair.substring(0, eq).trim()
            val value = pair.substring(eq + 1).trim()
            val maxAgeZero = parts.drop(1).any { attr ->
                val a = attr.trim().lowercase()
                a == "max-age=0" || a.startsWith("max-age=-")
            }
            if (name.isBlank()) continue
            if (maxAgeZero || value.isEmpty() || value == "\"\"") {
                map.remove(name)
            } else {
                map[name] = value
            }
        }
        return formatCookieMap(map)
    }

    /** Extracts the numeric X user ID from `twid="u=123456789"` or `twid=u%3D123456789`. */
    fun extractTwidUserId(cookieHeader: String?): String {
        val raw = cookieValue(cookieHeader, "twid") ?: return ""
        val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
        return Regex("""u=(\d+)""").find(decoded)?.groupValues?.getOrNull(1).orEmpty()
    }

    /**
     * Parses pasted cookie input for the "Import Cookies" flow.
     * Supports either a full `Cookie:` header (`auth_token=...; ct0=...; twid=...`) or
     * explicit `auth_token` + `ct0` values.
     */
    fun normalizeImportedCookies(rawHeader: String, explicitAuthToken: String = "", explicitCt0: String = ""): String {
        val cleanedRaw = rawHeader.trim()
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .trim()
        val map = parseCookieMap(cleanedRaw)
        if (explicitAuthToken.isNotBlank()) map["auth_token"] = explicitAuthToken.trim()
        if (explicitCt0.isNotBlank()) map["ct0"] = explicitCt0.trim()
        return formatCookieMap(map)
    }

    /** Reads the combined cookie string from `CookieManager` across x.com and twitter.com. */
    fun readWebViewCookies(): String {
        val jar = runCatching { CookieManager.getInstance() }.getOrNull() ?: return ""
        val map = LinkedHashMap<String, String>()
        // Merge twitter.com first, then x.com so x.com takes precedence on conflicts.
        listOf(TWITTER_ORIGIN, X_ORIGIN, "https://x.com/home").forEach { url ->
            val raw = runCatching { jar.getCookie(url) }.getOrNull().orEmpty()
            map.putAll(parseCookieMap(raw))
        }
        return formatCookieMap(map)
    }

    /**
     * Loads [cookieHeader] into Android's shared `CookieManager` only if the jar does not
     * already contain the same `auth_token`. Preserves X's Cloudflare/browser-check cookies.
     */
    suspend fun loadIntoWebView(cookieHeader: String) = withContext(Dispatchers.Main) {
        runCatching {
            val jar = CookieManager.getInstance()
            jar.setAcceptCookie(true)
            val currentJar = jar.getCookie(X_ORIGIN)
            val existingAuth = cookieValue(currentJar, "auth_token")
            val targetAuth = cookieValue(cookieHeader, "auth_token")

            suspend fun set(url: String, cookie: String) = suspendCancellableCoroutine { cont ->
                jar.setCookie(url, cookie) { if (cont.isActive) cont.resume(Unit) }
            }

            if (existingAuth != targetAuth || targetAuth.isNullOrBlank()) {
                // Account changed: expire old x.com / twitter.com cookies before writing the new session.
                for (origin in listOf(X_ORIGIN, TWITTER_ORIGIN)) {
                    val domain = if (origin == X_ORIGIN) ".x.com" else ".twitter.com"
                    for (part in jar.getCookie(origin)?.split(';') ?: emptyList()) {
                        val name = part.substringBefore('=').trim()
                        if (name.isEmpty()) continue
                        set(origin, "$name=; Domain=$domain; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
                        set(origin, "$name=; Path=/; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
                    }
                }
                for ((name, value) in parseCookieMap(cookieHeader)) {
                    val attrs = cookieAttributes(name)
                    set(X_ORIGIN, "$name=$value; Domain=.x.com; $attrs")
                    set(TWITTER_ORIGIN, "$name=$value; Domain=.twitter.com; $attrs")
                }
            } else {
                // Same account already in jar: only top up rotated ct0 if it drifted.
                val targetCt0 = cookieValue(cookieHeader, "ct0")
                if (!targetCt0.isNullOrBlank() && cookieValue(currentJar, "ct0") != targetCt0) {
                    set(X_ORIGIN, "ct0=$targetCt0; Domain=.x.com; Path=/; Secure")
                }
            }
            jar.flush()
        }
        Unit
    }

    /** Empties the shared WebView cookie jar and site storage on sign-out or when adding a new account. */
    suspend fun clearAll() = withContext(Dispatchers.Main) {
        runCatching {
            val jar = CookieManager.getInstance()
            suspendCancellableCoroutine { cont ->
                jar.removeAllCookies { if (cont.isActive) cont.resume(Unit) }
            }
            jar.flush()
        }
        runCatching {
            WebStorage.getInstance().deleteAllData()
        }
        Unit
    }

    /** Returns cookie attributes for WebView injection, adding HttpOnly to sensitive session tokens. */
    internal fun cookieAttributes(name: String): String =
        if (name.equals("auth_token", ignoreCase = true)) "Path=/; Secure; HttpOnly" else "Path=/; Secure"

    private fun parseCookieMap(header: String): LinkedHashMap<String, String> {
        val map = LinkedHashMap<String, String>()
        if (header.isBlank()) return map
        for (part in header.split(';')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            val name = part.substring(0, eq).trim().filter { it.code in 0x21..0x7E && it != ';' && it != '=' }
            val value = part.substring(eq + 1).trim().filter { it.code in 0x21..0x7E && it != ';' }
            if (name.isNotEmpty() && value.isNotEmpty()) {
                map[name] = value
            }
        }
        return map
    }

    private fun formatCookieMap(map: Map<String, String>): String =
        map.entries.joinToString("; ") { "${it.key}=${it.value}" }
}

/** Backwards-compatible top-level helpers for session management. */
suspend fun loadWebSessionCookies(cookieHeader: String) = WebSessionCookies.loadIntoWebView(cookieHeader)
suspend fun clearWebSessionCookies() = WebSessionCookies.clearAll()
