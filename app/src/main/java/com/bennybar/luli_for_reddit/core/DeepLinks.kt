package com.bennybar.luli_for_reddit.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.bennybar.luli_for_reddit.core.net.BoundedTtlCache
import com.bennybar.luli_for_reddit.core.net.Http
import com.bennybar.luli_for_reddit.core.net.LinkPreviewResolver
import com.bennybar.luli_for_reddit.core.net.RequestCoalescer
import com.bennybar.luli_for_reddit.core.net.await
import com.bennybar.luli_for_reddit.nav.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder
import java.util.concurrent.TimeUnit

/**
 * Pure JVM + Android deep-link parser for X links.
 * Handles `x.com`, `twitter.com`, `mobile.x.com`, `t.co`, `/i/articles/...`, `/i/redirect?url=...`,
 * bare `www.` URLs, and locally extracts tweet IDs from `fxtwitter.com` / `fixupx.com` / `vxtwitter.com`
 * without making any third-party API calls.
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
    private val URL_IN_TEXT_REGEX = Regex("""(?:https?://|www\.)[^\s<>"]+""", RegexOption.IGNORE_CASE)
    private val HANDLE_REGEX = Regex("""^[A-Za-z0-9_]{1,15}$""")

    private const val MAX_SHARED_TEXT_SCAN_CHARS = 8_192
    private val DM_CONVERSATION_ID_REGEX = Regex("""^\d+(?:-\d+)?$""")

    /** Returns true only for safe HTTP/HTTPS URLs with a non-blank host and no control characters. */
    fun isSafeHttpUrl(rawUrl: String?): Boolean {
        val trimmed = LinkUtils.normalizeUrl(rawUrl)
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return false
        val scheme = trimmed.substring(0, colon).lowercase()
        if (scheme != "https" && scheme != "http") return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return !uri.host.isNullOrBlank()
    }

    /** Returns true only for safe user-facing external schemes (`https`, `http`, `mailto`). */
    fun isSafeExternalUrl(rawUrl: String?): Boolean {
        val trimmed = LinkUtils.normalizeUrl(rawUrl)
        if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
        val colon = trimmed.indexOf(':')
        if (colon <= 0) return false
        val scheme = trimmed.substring(0, colon).lowercase()
        if (scheme !in SAFE_EXTERNAL_SCHEMES) return false
        if (scheme == "mailto") {
            val recipient = trimmed.substring("mailto:".length).substringBefore('?')
            return recipient.isNotBlank() &&
                !recipient.any { it.isWhitespace() } &&
                recipient.contains('@')
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        return !uri.host.isNullOrBlank()
    }

    /** True only when [host] equals [domain] or is a strict subdomain of [domain]. */
    fun matchesDomain(host: String?, domain: String): Boolean {
        val h = host?.lowercase()?.trim()?.trimEnd('.') ?: return false
        val d = domain.lowercase().trim().trimEnd('.')
        if (h.isEmpty() || d.isEmpty()) return false
        return h == d || h.endsWith(".$d")
    }

    /** True for official X/Twitter web and `twimg.com` media CDN hosts (never substring lookalikes). */
    fun isXMediaOrWebHost(host: String?): Boolean =
        matchesDomain(host, "twimg.com") ||
            matchesDomain(host, "x.com") ||
            matchesDomain(host, "twitter.com")

    fun isXHost(host: String?): Boolean {
        val h = host?.lowercase()?.trim()?.trimEnd('.') ?: return false
        return h in X_HOSTS || matchesDomain(h, "x.com") || matchesDomain(h, "twitter.com")
    }

    /**
     * Validates an external VIEW/SEND intent URI before accepting it into Ilay's link router.
     * Requires an explicit `http` or `https` scheme plus an allowed X/Twitter/`t.co` host so
     * crafted `javascript://x.com`, `file://x.com`, or `intent://` URIs are always rejected.
     */
    fun isAllowedIncomingXIntentUri(scheme: String?, host: String?): Boolean {
        val s = scheme?.lowercase()?.trim() ?: return false
        if (s != "https" && s != "http") return false
        return isXHost(host)
    }

    fun isTcoShortLink(url: String?): Boolean {
        val normalized = LinkUtils.normalizeUrl(url)
        if (normalized.isEmpty()) return false
        val host = runCatching { URI(normalized).host?.lowercase()?.trimEnd('.') }.getOrNull()
        return host == "t.co"
    }

    /** Extracts the first X/Twitter URL from shared plain text (bounded scan to prevent UI stalls). */
    fun xUrlInText(text: String?): String? {
        val bounded = text?.take(MAX_SHARED_TEXT_SCAN_CHARS) ?: return null
        return URL_IN_TEXT_REGEX.findAll(bounded)
            .map { LinkUtils.cleanUrl(LinkUtils.trimUrlTrailingPunctuation(it.value).first) }
            .firstOrNull { isXHost(runCatching { URI(it).host }.getOrNull()) }
    }

    /** Pure JVM route resolver from a raw URL string (unit-testable without android.net.Uri). */
    fun routeForUrlString(rawUrl: String): Route? {
        val cleaned = LinkUtils.cleanUrl(rawUrl)
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (!isXHost(host) || host == "t.co") return null

        val segs = (uri.path ?: "").split('/').filter { it.isNotBlank() }
        if (segs.isEmpty()) return Route.Home

        // Tweet status: /{handle}/status/{tweetId} or /i/status/{tweetId} or /i/web/status/{tweetId}
        val statusIdx = segs.indexOfFirst { it.equals("status", ignoreCase = true) || it.equals("statuses", ignoreCase = true) }
        if (statusIdx >= 0 && statusIdx + 1 < segs.size) {
            val tweetId = segs[statusIdx + 1].takeWhile(Char::isDigit)
            if (tweetId.isNotBlank()) {
                val handle = if (statusIdx >= 1 && !segs[0].equals("i", ignoreCase = true)) segs[0] else ""
                return Route.Thread(tweetId = tweetId, authorHandle = handle)
            }
        }

        // X Article: /i/articles/{id} or /{handle}/article/{id}
        val articleIdx = segs.indexOfFirst { it.equals("articles", ignoreCase = true) || it.equals("article", ignoreCase = true) }
        if (articleIdx >= 0 && articleIdx + 1 < segs.size) {
            val articleId = segs[articleIdx + 1].takeWhile(Char::isDigit)
            if (articleId.isNotBlank()) return Route.Article(tweetId = articleId, title = "")
        }

        // X List: /i/lists/{listId} or /i/lists
        if (segs.size >= 2 && segs[0].equals("i", ignoreCase = true) && segs[1].equals("lists", ignoreCase = true)) {
            val listId = segs.getOrNull(2)?.takeWhile(Char::isDigit).orEmpty()
            return if (listId.isNotBlank()) Route.ListFeed(listId = listId, listName = "List") else Route.Lists
        }

        // X Community: /i/communities/{communityId} or /i/communities
        if (segs.size >= 2 && segs[0].equals("i", ignoreCase = true) && segs[1].equals("communities", ignoreCase = true)) {
            val cid = segs.getOrNull(2)?.takeWhile(Char::isDigit).orEmpty()
            return if (cid.isNotBlank()) Route.CommunityFeed(communityId = cid, communityName = "Community") else Route.Communities
        }

        // Home / Explore / Compose
        if (segs[0].equals("home", ignoreCase = true) || segs[0].equals("explore", ignoreCase = true)) {
            return Route.Home
        }
        if (segs[0].equals("compose", ignoreCase = true)) {
            val action = segs.getOrNull(1)
            if (action == null || action.equals("post", ignoreCase = true) || action.equals("tweet", ignoreCase = true)) {
                return Route.Compose()
            }
        }

        // Search: /search?q=...
        if (segs[0].equals("search", ignoreCase = true)) {
            val q = extractQueryParam(uri.rawQuery, "q").orEmpty()
            return Route.Search(query = q)
        }

        // Hashtag: /hashtag/{tag}
        if (segs.size >= 2 && segs[0].equals("hashtag", ignoreCase = true)) {
            val tag = runCatching { URLDecoder.decode(segs[1], "UTF-8") }.getOrDefault(segs[1])
            return Route.Search(query = "#${tag.removePrefix("#")}")
        }

        // Messages / Notifications / Bookmarks
        if (segs[0].equals("messages", ignoreCase = true)) {
            val convId = segs.getOrNull(1)?.takeIf { DM_CONVERSATION_ID_REGEX.matches(it) }
            return if (convId != null) Route.DmThread(conversationId = convId, title = "Messages") else Route.Inbox(initialTab = 3)
        }
        if (segs[0].equals("notifications", ignoreCase = true)) return Route.Inbox(initialTab = 0)
        if (segs.size >= 2 && segs[0].equals("i", ignoreCase = true) && segs[1].equals("bookmarks", ignoreCase = true)) {
            return Route.Bookmarks
        }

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
                return runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrNull()
            }
        }
        return null
    }
}

private object ShortLinkResolverCache {
    val cache = BoundedTtlCache<String, String>(maxEntries = 256, ttlMs = 30 * 60 * 1000L)
    val coalescer = RequestCoalescer<String, String>()
    val client by lazy {
        Http.client.newBuilder()
            .dns(LinkPreviewResolver.SafePublicDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }
}

fun isXHost(host: String?): Boolean = XDeepLinks.isXHost(host)

fun isSafeExternalUri(uri: Uri?): Boolean = XDeepLinks.isSafeExternalUrl(uri?.toString())

fun isTcoLink(uri: Uri): Boolean = XDeepLinks.isTcoShortLink(uri.toString())

fun isTcoLink(url: String?): Boolean = XDeepLinks.isTcoShortLink(url)

fun xUrlInText(text: String?): String? = XDeepLinks.xUrlInText(text)

fun routeForXUrl(uri: Uri): Route? = XDeepLinks.routeForUrlString(uri.toString())

/** Resolves a `t.co` short link redirect target (HTTP Location + HTML meta-refresh fallback), cached and cleaned. */
suspend fun resolveTcoLink(uri: Uri): Uri? = resolveShortLink(uri)

suspend fun resolveAndCleanUrl(rawUrl: String): String {
    val normalized = LinkUtils.cleanUrl(rawUrl)
    if (!XDeepLinks.isTcoShortLink(normalized)) return normalized
    ShortLinkResolverCache.cache.get(normalized)?.let { return it }

    val res = ShortLinkResolverCache.coalescer.run(normalized) {
        withContext(Dispatchers.IO) {
            com.bennybar.luli_for_reddit.core.net.runCatchingCancellable {
                var current = normalized
                repeat(4) {
                    if (!LinkPreviewResolver.isSafePublicUrl(current) ||
                        !LinkPreviewResolver.resolvesToPublicAddressesOnly(current)
                    ) {
                        return@runCatchingCancellable current
                    }
                    // Try lightweight HEAD first, then bounded GET if t.co answers 200 OK with HTML meta-refresh.
                    val nextFromHead = com.bennybar.luli_for_reddit.core.net.runCatchingCancellable {
                        val req = Request.Builder()
                            .url(current)
                            .header("User-Agent", XConstants.WEB_USER_AGENT)
                            .head()
                            .build()
                        ShortLinkResolverCache.client.await(req).use { resp ->
                            resp.header("Location")?.trim()?.takeIf { it.isNotBlank() }
                        }
                    }.getOrNull()

                    val nextRaw = nextFromHead ?: com.bennybar.luli_for_reddit.core.net.runCatchingCancellable {
                        val req = Request.Builder()
                            .url(current)
                            .header("User-Agent", XConstants.WEB_USER_AGENT)
                            .header("Accept", "text/html,*/*")
                            .get()
                            .build()
                        ShortLinkResolverCache.client.await(req).use { resp ->
                            resp.header("Location")?.trim()?.takeIf { it.isNotBlank() }
                                ?: if (resp.isSuccessful) {
                                    val html = resp.body.source().let { src ->
                                        src.request(16_384L)
                                        src.buffer.clone().readUtf8(minOf(src.buffer.size, 16_384L))
                                    }
                                    LinkUtils.extractHtmlRedirectUrl(html)
                                } else {
                                    null
                                }
                        }
                    }.getOrNull()

                    if (nextRaw.isNullOrBlank()) return@runCatchingCancellable LinkUtils.cleanUrl(current)
                    val resolvedHop = runCatching { URI(current).resolve(nextRaw).toString() }.getOrNull()
                        ?: return@runCatchingCancellable LinkUtils.cleanUrl(current)
                    if (!LinkPreviewResolver.isSafePublicUrl(resolvedHop)) {
                        return@runCatchingCancellable LinkUtils.cleanUrl(current)
                    }
                    val cleanedHop = LinkUtils.cleanUrl(resolvedHop)
                    if (!XDeepLinks.isTcoShortLink(cleanedHop)) {
                        ShortLinkResolverCache.cache.put(normalized, cleanedHop)
                        return@runCatchingCancellable cleanedHop
                    }
                    current = cleanedHop
                }
                val finalClean = LinkUtils.cleanUrl(current)
                ShortLinkResolverCache.cache.put(normalized, finalClean)
                finalClean
            }
        }
    }
    return res.getOrDefault(normalized)
}

suspend fun resolveShortLink(uri: Uri): Uri? {
    val raw = uri.toString()
    if (!XDeepLinks.isTcoShortLink(raw)) return Uri.parse(LinkUtils.cleanUrl(raw))
    val resolved = resolveAndCleanUrl(raw)
    return if (resolved.isNotBlank() && resolved != raw) Uri.parse(resolved) else null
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
