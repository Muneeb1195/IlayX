package com.bennybar.luli_for_reddit.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.bennybar.luli_for_reddit.core.net.Http
import com.bennybar.luli_for_reddit.nav.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URI

/**
 * Pure JVM + Android deep-link parser for X links.
 * Handles `x.com`, `twitter.com`, `mobile.x.com`, `t.co`, and locally extracts tweet IDs
 * from `fxtwitter.com` / `fixupx.com` / `vxtwitter.com` links without making any third-party API calls.
 */
object XDeepLinks {
    private val X_HOSTS = setOf(
        "x.com", "www.x.com", "mobile.x.com",
        "twitter.com", "www.twitter.com", "mobile.twitter.com",
        "fxtwitter.com", "www.fxtwitter.com",
        "fixupx.com", "www.fixupx.com",
        "vxtwitter.com", "www.vxtwitter.com",
        "t.co",
    )

    private val RESERVED_PATHS = setOf(
        "home", "explore", "notifications", "messages", "settings",
        "search", "i", "compose", "login", "signup", "hashtag", "intent",
    )

    private val SAFE_EXTERNAL_SCHEMES = setOf("https", "http", "mailto")
    private val URL_IN_TEXT_REGEX = Regex("""https?://[^\s<>"]+""")
    private val HANDLE_REGEX = Regex("""^[A-Za-z0-9_]{1,15}$""")

    /** Returns true only for safe user-facing external schemes (`https`, `http`, `mailto`). */
    fun isSafeExternalUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim() ?: return false
        if (trimmed.isEmpty()) return false
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return false
        val scheme = trimmed.substring(0, colon).lowercase()
        if (scheme !in SAFE_EXTERNAL_SCHEMES) return false
        if (scheme == "mailto") return trimmed.length > "mailto:".length
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return !uri.host.isNullOrBlank()
    }

    fun isXHost(host: String?): Boolean {
        val h = host?.lowercase()?.trim() ?: return false
        return h in X_HOSTS || h.endsWith(".x.com") || h.endsWith(".twitter.com")
    }

    fun isTcoShortLink(url: String?): Boolean {
        val host = runCatching { URI(url ?: return false).host?.lowercase() }.getOrNull()
        return host == "t.co"
    }

    /** Extracts the first X/Twitter URL from shared plain text. */
    fun xUrlInText(text: String?): String? =
        URL_IN_TEXT_REGEX.findAll(text ?: return null)
            .map { it.value.trimEnd('.', ',', ')', '!', '?') }
            .firstOrNull { isXHost(runCatching { URI(it).host }.getOrNull()) }

    /** Pure JVM route resolver from a raw URL string (unit-testable without android.net.Uri). */
    fun routeForUrlString(rawUrl: String): Route? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (!isXHost(host) || host == "t.co") return null

        val segs = (uri.path ?: "").split('/').filter { it.isNotBlank() }
        if (segs.isEmpty()) return Route.Home

        // Tweet status: /{handle}/status/{tweetId} or /i/status/{tweetId} or /i/web/status/{tweetId}
        val statusIdx = segs.indexOfFirst { it.equals("status", ignoreCase = true) || it.equals("statuses", ignoreCase = true) }
        if (statusIdx >= 0 && statusIdx + 1 < segs.size) {
            val tweetId = segs[statusIdx + 1].takeWhile(Char::isDigit)
            if (tweetId.isNotBlank()) {
                val handle = if (statusIdx >= 1 && segs[0] != "i") segs[0] else ""
                return Route.Thread(tweetId = tweetId, authorHandle = handle)
            }
        }

        // X List: /i/lists/{listId}
        if (segs.size >= 3 && segs[0] == "i" && segs[1] == "lists") {
            val listId = segs[2].takeWhile(Char::isDigit)
            if (listId.isNotBlank()) return Route.ListFeed(listId = listId, listName = "List")
        }

        // X Community: /i/communities/{communityId}
        if (segs.size >= 3 && segs[0] == "i" && segs[1] == "communities") {
            val cid = segs[2].takeWhile(Char::isDigit)
            if (cid.isNotBlank()) return Route.CommunityFeed(communityId = cid, communityName = "Community")
        }

        // Search: /search?q=...
        if (segs[0].equals("search", ignoreCase = true)) {
            val q = extractQueryParam(uri.rawQuery, "q").orEmpty()
            return Route.Search(query = q)
        }

        // Hashtag: /hashtag/{tag}
        if (segs.size >= 2 && segs[0].equals("hashtag", ignoreCase = true)) {
            return Route.Search(query = "#${segs[1]}")
        }

        // Messages / Notifications / Bookmarks
        if (segs[0].equals("messages", ignoreCase = true)) return Route.Inbox(initialTab = 3)
        if (segs[0].equals("notifications", ignoreCase = true)) return Route.Inbox(initialTab = 0)
        if (segs.size >= 2 && segs[0] == "i" && segs[1] == "bookmarks") return Route.Bookmarks

        // Profile: /{handle}
        val first = segs[0]
        if (first.lowercase() !in RESERVED_PATHS && HANDLE_REGEX.matches(first)) {
            return Route.User(handle = first)
        }
        return null
    }

    private fun extractQueryParam(rawQuery: String?, key: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        for (pair in rawQuery.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            if (pair.substring(0, eq) == key) {
                return runCatching { java.net.URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull()
            }
        }
        return null
    }
}

fun isXHost(host: String?): Boolean = XDeepLinks.isXHost(host)

fun isSafeExternalUri(uri: Uri?): Boolean = XDeepLinks.isSafeExternalUrl(uri?.toString())

fun isTcoLink(uri: Uri): Boolean = XDeepLinks.isTcoShortLink(uri.toString())

fun isTcoLink(url: String?): Boolean = XDeepLinks.isTcoShortLink(url)

fun xUrlInText(text: String?): String? = XDeepLinks.xUrlInText(text)

fun routeForXUrl(uri: Uri): Route? = XDeepLinks.routeForUrlString(uri.toString())

/** Resolves a `t.co` short link redirect target without fetching its full page body. */
suspend fun resolveTcoLink(uri: Uri): Uri? = resolveShortLink(uri)

suspend fun resolveShortLink(uri: Uri): Uri? = withContext(Dispatchers.IO) {
    if (!XDeepLinks.isTcoShortLink(uri.toString())) return@withContext uri
    val client = Http.client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    var url = uri.toString()
    repeat(3) {
        val next = runCatching {
            val req = Request.Builder().url(url).header("User-Agent", XConstants.WEB_USER_AGENT).head().build()
            client.newCall(req).execute().use { it.header("location") }
        }.getOrNull() ?: return@withContext null
        val parsed = Uri.parse(next)
        if (!XDeepLinks.isTcoShortLink(next)) return@withContext parsed
        url = next
    }
    null
}

/** Opens [uri] in the system browser, explicitly avoiding routing back into Ilay for X links. */
fun externalViewIntent(context: Context, uri: Uri): Intent {
    val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (!isXHost(uri.host)) return intent
    val pm = context.packageManager
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
    val browser = pm.resolveActivity(probe, 0)?.activityInfo?.packageName
        ?.takeIf { it != context.packageName && it != "android" }
        ?: pm.queryIntentActivities(probe, 0).map { it.activityInfo.packageName }
            .firstOrNull { it != context.packageName }
    browser?.let(intent::setPackage)
    return intent
}
