package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.model.LinkPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URI

/**
 * Lightweight, bounded OpenGraph / Twitter-card metadata resolver for external links
 * embedded in tweets that did not include a full X card payload.
 *
 * Enforces scheme checks, private/loopback IP blocking, and safe manual redirect validation
 * so untrusted tweet URLs can never probe local or private network endpoints.
 */
class LinkPreviewResolver(private val httpClient: OkHttpClient) {
    private val cache = BoundedTtlCache<String, LinkPreview>(maxEntries = 128, ttlMs = 30 * 60 * 1000L)
    private val coalescer = RequestCoalescer<String, LinkPreview>()
    private val noRedirectClient by lazy {
        httpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun resolve(preview: LinkPreview): LinkPreview {
        if (preview.title.isNotBlank() && preview.imageUrl.isNotBlank()) return preview
        if (preview.url.isBlank() || !isSafePublicUrl(preview.url)) return preview
        cache.get(preview.url)?.let { return it }

        val res = coalescer.run(preview.url) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val (finalUrl, html) = fetchSafeHtml(preview.url) ?: return@runCatching preview
                    val title = extractMeta(html, "og:title")
                        .ifBlank { extractMeta(html, "twitter:title") }
                        .ifBlank { TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty() }
                    val desc = extractMeta(html, "og:description")
                        .ifBlank { extractMeta(html, "twitter:description") }
                        .ifBlank { extractMeta(html, "description") }
                    val img = extractMeta(html, "og:image")
                        .ifBlank { extractMeta(html, "twitter:image") }
                        .let { normalizeImageUrl(finalUrl, it) }
                    val domain = preview.domain.ifBlank {
                        runCatching { URI(finalUrl).host.orEmpty().removePrefix("www.") }.getOrDefault("")
                    }
                    val enriched = preview.copy(
                        domain = domain,
                        title = preview.title.ifBlank { decodeEntities(title) },
                        description = preview.description.ifBlank { decodeEntities(desc) },
                        imageUrl = preview.imageUrl.ifBlank { img },
                    )
                    cache.put(preview.url, enriched)
                    enriched
                }
            }
        }
        return res.getOrDefault(preview)
    }

    private suspend fun fetchSafeHtml(initialUrl: String): Pair<String, String>? {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS + 1) {
            if (!isSafePublicUrl(currentUrl) || !resolvesToPublicAddressesOnly(currentUrl)) {
                return null
            }
            val req = Request.Builder()
                .url(currentUrl)
                .header("User-Agent", "Mozilla/5.0 (compatible; IlayLinkPreview/1.0)")
                .header("Accept", "text/html")
                .build()
            noRedirectClient.await(req).use { resp ->
                if (resp.isRedirect) {
                    val location = resp.header("Location")?.trim().orEmpty()
                    if (location.isBlank()) return null
                    val next = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull() ?: return null
                    currentUrl = next
                    return@repeat
                }
                if (!resp.isSuccessful) return null
                val ct = resp.header("Content-Type").orEmpty()
                if (!ct.contains("html", ignoreCase = true)) return null
                val html = resp.body.source().let { src ->
                    src.request(65_536L)
                    src.buffer.clone().readUtf8(minOf(src.buffer.size, 65_536L))
                }
                return currentUrl to html
            }
        }
        return null
    }

    private fun extractMeta(html: String, key: String): String {
        val escaped = Regex.escape(key)
        val p1 = Regex(
            """<meta[^>]+(?:property|name)=["']$escaped["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        p1.find(html)?.groupValues?.getOrNull(1)?.let { return it.trim() }
        val p2 = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$escaped["']""",
            RegexOption.IGNORE_CASE,
        )
        return p2.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty()
    }

    private fun normalizeImageUrl(pageUrl: String, imgUrl: String): String {
        if (imgUrl.isBlank()) return ""
        val candidate = when {
            imgUrl.startsWith("http://") || imgUrl.startsWith("https://") -> imgUrl
            imgUrl.startsWith("//") -> "https:$imgUrl"
            else -> runCatching { URI(pageUrl).resolve(imgUrl).toString() }.getOrDefault("")
        }
        return if (isSafePublicUrl(candidate)) candidate else ""
    }

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()

    companion object {
        private const val MAX_REDIRECTS = 3
        private val TITLE_TAG_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        /**
         * Validates that [rawUrl] uses `http` or `https` and targets a syntactically public host
         * (rejecting loopback, localhost, `.local`/`.internal`, and private literal IPs).
         */
        fun isSafePublicUrl(rawUrl: String): Boolean {
            val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "https" && scheme != "http") return false
            if (!uri.userInfo.isNullOrBlank()) return false
            val host = uri.host?.lowercase()?.trimEnd('.')?.removePrefix("[")?.removeSuffix("]") ?: return false
            if (host.isBlank()) return false
            if (host == "localhost" ||
                host.endsWith(".localhost") ||
                host.endsWith(".local") ||
                host.endsWith(".internal") ||
                host.endsWith(".home.arpa")
            ) {
                return false
            }
            // Reject literal IP addresses that belong to loopback/private/link-local/CGNAT ranges
            if (looksLikeIpLiteral(host)) {
                val addr = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
                if (!isPublicInetAddress(addr)) return false
            }
            return true
        }

        /** Verifies every DNS-resolved IP address for [rawUrl] is publicly routable. */
        fun resolvesToPublicAddressesOnly(rawUrl: String): Boolean {
            val host = runCatching { URI(rawUrl.trim()).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
            val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
            if (addresses.isEmpty()) return false
            return addresses.all { isPublicInetAddress(it) }
        }

        fun isPublicInetAddress(addr: InetAddress): Boolean {
            if (addr.isAnyLocalAddress ||
                addr.isLoopbackAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
            ) {
                return false
            }
            val bytes = addr.address
            if (bytes.size == 4) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                // 0.0.0.0/8 ("this" network)
                if (b0 == 0) return false
                // 100.64.0.0/10 (Carrier-grade NAT / Tailscale)
                if (b0 == 100 && (b1 and 0xC0) == 64) return false
                // 169.254.0.0/16 (Link-local / cloud metadata)
                if (b0 == 169 && b1 == 254) return false
                // 192.0.0.0/24 & 198.18.0.0/15 (IETF / benchmark)
                if (b0 == 198 && (b1 == 18 || b1 == 19)) return false
            } else if (bytes.size == 16) {
                val b0 = bytes[0].toInt() and 0xFF
                // fc00::/7 (Unique Local IPv6)
                if ((b0 and 0xFE) == 0xFC) return false
            }
            return true
        }

        private fun looksLikeIpLiteral(host: String): Boolean =
            host.contains(':') || host.all { it.isDigit() || it == '.' }
    }
}
