package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.model.LinkPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException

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
            .dns(SafePublicDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    suspend fun resolve(preview: LinkPreview, dataSaver: Boolean = false): LinkPreview {
        val cleanedUrl = com.bennybar.luli_for_reddit.core.LinkUtils.cleanUrl(preview.url)
        val base = if (cleanedUrl.isNotBlank() && cleanedUrl != preview.url) {
            preview.copy(
                url = cleanedUrl,
                domain = preview.domain.ifBlank { com.bennybar.luli_for_reddit.core.LinkUtils.extractHost(cleanedUrl) },
                displayUrl = preview.displayUrl.ifBlank { com.bennybar.luli_for_reddit.core.LinkUtils.formatDisplayUrl(cleanedUrl) },
            )
        } else {
            preview
        }
        if (base.title.isNotBlank() && base.imageUrl.isNotBlank()) return base
        if (dataSaver) return base
        if (base.url.isBlank() || !isSafePublicUrl(base.url)) return base
        cache.get(base.url)?.let { return it }

        val res = coalescer.run(base.url) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val (finalUrl, html) = fetchSafeHtml(base.url) ?: return@runCatching base
                    val cleanFinal = com.bennybar.luli_for_reddit.core.LinkUtils.cleanUrl(finalUrl)
                    val title = extractMeta(html, "og:title")
                        .ifBlank { extractMeta(html, "twitter:title") }
                        .ifBlank { TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty() }
                    val desc = extractMeta(html, "og:description")
                        .ifBlank { extractMeta(html, "twitter:description") }
                        .ifBlank { extractMeta(html, "description") }
                    val img = extractMeta(html, "og:image")
                        .ifBlank { extractMeta(html, "twitter:image") }
                        .let { normalizeImageUrl(cleanFinal, it) }
                    val domain = base.domain.ifBlank {
                        com.bennybar.luli_for_reddit.core.LinkUtils.extractHost(cleanFinal)
                    }
                    val enriched = base.copy(
                        url = cleanFinal,
                        displayUrl = base.displayUrl.ifBlank { com.bennybar.luli_for_reddit.core.LinkUtils.formatDisplayUrl(cleanFinal) },
                        domain = domain,
                        title = base.title.ifBlank { decodeEntities(title) },
                        description = base.description.ifBlank { decodeEntities(desc) },
                        imageUrl = base.imageUrl.ifBlank { img },
                    )
                    cache.put(base.url, enriched)
                    if (cleanFinal != base.url) cache.put(cleanFinal, enriched)
                    enriched
                }
            }
        }
        return res.getOrDefault(base)
    }

    suspend fun resolveUrl(rawUrl: String, dataSaver: Boolean = false): LinkPreview? {
        val cleaned = com.bennybar.luli_for_reddit.core.LinkUtils.cleanUrl(rawUrl)
        if (cleaned.isBlank() || !isSafePublicUrl(cleaned)) return null
        val host = com.bennybar.luli_for_reddit.core.LinkUtils.extractHost(cleaned)
        val initial = LinkPreview(
            url = cleaned,
            displayUrl = com.bennybar.luli_for_reddit.core.LinkUtils.formatDisplayUrl(cleaned),
            domain = host,
        )
        return resolve(initial, dataSaver = dataSaver)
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
                val metaRedirect = com.bennybar.luli_for_reddit.core.LinkUtils.extractHtmlRedirectUrl(html)
                if (!metaRedirect.isNullOrBlank() && metaRedirect != currentUrl) {
                    val next = runCatching { URI(currentUrl).resolve(metaRedirect).toString() }.getOrNull()
                    if (!next.isNullOrBlank()) {
                        currentUrl = next
                        return@repeat
                    }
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

        /**
         * Custom OkHttp [Dns] that validates every resolved address at socket-connect time so
         * untrusted URLs cannot bypass pre-flight checks via DNS rebinding.
         */
        val SafePublicDns: Dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.isEmpty() || addresses.any { !isPublicInetAddress(it) }) {
                    throw UnknownHostException("Blocked non-public address for $hostname")
                }
                return addresses
            }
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
                return isPublicIpv4Bytes(
                    bytes[0].toInt() and 0xFF,
                    bytes[1].toInt() and 0xFF,
                    bytes[2].toInt() and 0xFF,
                    bytes[3].toInt() and 0xFF,
                )
            } else if (bytes.size == 16) {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                val b2 = bytes[2].toInt() and 0xFF
                val b3 = bytes[3].toInt() and 0xFF
                // fc00::/7 (Unique Local IPv6)
                if ((b0 and 0xFE) == 0xFC) return false
                // 100::/64 (Discard-only prefix)
                if (b0 == 0x01 && b1 == 0x00 && (2..7).all { bytes[it].toInt() == 0 }) return false
                // 2001:db8::/32 (Documentation prefix)
                if (b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8) return false
                // 64:ff9b::/96 (NAT64 well-known prefix wrapping an IPv4 address in the final 4 bytes)
                val isNat64 = b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B &&
                    (4..11).all { bytes[it].toInt() == 0 }
                if (isNat64) {
                    return isPublicIpv4Bytes(
                        bytes[12].toInt() and 0xFF,
                        bytes[13].toInt() and 0xFF,
                        bytes[14].toInt() and 0xFF,
                        bytes[15].toInt() and 0xFF,
                    )
                }
                // ::ffff:0:0/96 (IPv4-mapped IPv6)
                val isIpv4Mapped = (0..9).all { bytes[it].toInt() == 0 } &&
                    (bytes[10].toInt() and 0xFF) == 0xFF &&
                    (bytes[11].toInt() and 0xFF) == 0xFF
                if (isIpv4Mapped) {
                    return isPublicIpv4Bytes(
                        bytes[12].toInt() and 0xFF,
                        bytes[13].toInt() and 0xFF,
                        bytes[14].toInt() and 0xFF,
                        bytes[15].toInt() and 0xFF,
                    )
                }
            }
            return true
        }

        private fun isPublicIpv4Bytes(b0: Int, b1: Int, b2: Int, b3: Int): Boolean {
            // 0.0.0.0/8 ("this" network)
            if (b0 == 0) return false
            // 10.0.0.0/8 (RFC1918 private)
            if (b0 == 10) return false
            // 100.64.0.0/10 (Carrier-grade NAT / Tailscale)
            if (b0 == 100 && (b1 and 0xC0) == 64) return false
            // 127.0.0.0/8 (Loopback)
            if (b0 == 127) return false
            // 169.254.0.0/16 (Link-local / cloud metadata)
            if (b0 == 169 && b1 == 254) return false
            // 172.16.0.0/12 (RFC1918 private)
            if (b0 == 172 && (b1 and 0xF0) == 16) return false
            // 192.0.0.0/24 (IETF protocol assignments) & 192.0.2.0/24 (TEST-NET-1)
            if (b0 == 192 && b1 == 0 && (b2 == 0 || b2 == 2)) return false
            // 192.168.0.0/16 (RFC1918 private)
            if (b0 == 192 && b1 == 168) return false
            // 198.18.0.0/15 (Benchmark) & 198.51.100.0/24 (TEST-NET-2)
            if (b0 == 198 && (b1 == 18 || b1 == 19 || (b1 == 51 && b2 == 100))) return false
            // 203.0.113.0/24 (TEST-NET-3)
            if (b0 == 203 && b1 == 0 && b2 == 113) return false
            // 224.0.0.0/4 (Multicast) & 240.0.0.0/4 (Reserved / Broadcast 255.255.255.255)
            if (b0 >= 224) return false
            return true
        }

        private fun looksLikeIpLiteral(host: String): Boolean =
            host.contains(':') || host.all { it.isDigit() || it == '.' }
    }
}
