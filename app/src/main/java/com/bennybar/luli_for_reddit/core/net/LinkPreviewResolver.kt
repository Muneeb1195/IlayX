package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.model.LinkPreview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI

/**
 * Lightweight, bounded OpenGraph / Twitter-card metadata resolver for external links
 * embedded in tweets that did not include a full X card payload.
 */
class LinkPreviewResolver(private val httpClient: OkHttpClient) {
    private val cache = BoundedTtlCache<String, LinkPreview>(maxEntries = 128, ttlMs = 30 * 60 * 1000L)
    private val coalescer = RequestCoalescer<String, LinkPreview>()

    suspend fun resolve(preview: LinkPreview): LinkPreview {
        if (preview.title.isNotBlank() && preview.imageUrl.isNotBlank()) return preview
        if (preview.url.isBlank()) return preview
        cache.get(preview.url)?.let { return it }

        val res = coalescer.run(preview.url) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val req = Request.Builder()
                        .url(preview.url)
                        .header("User-Agent", "Mozilla/5.0 (compatible; IlayLinkPreview/1.0)")
                        .header("Accept", "text/html")
                        .build()
                    val html = httpClient.await(req).use { resp ->
                        if (!resp.isSuccessful) return@runCatching preview
                        val ct = resp.header("Content-Type").orEmpty()
                        if (!ct.contains("html", ignoreCase = true)) return@runCatching preview
                        resp.body.source().let { src ->
                            src.request(65_536L)
                            src.buffer.clone().readUtf8(minOf(src.buffer.size, 65_536L))
                        }
                    }
                    val title = extractMeta(html, "og:title")
                        .ifBlank { extractMeta(html, "twitter:title") }
                        .ifBlank { TITLE_TAG_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim().orEmpty() }
                    val desc = extractMeta(html, "og:description")
                        .ifBlank { extractMeta(html, "twitter:description") }
                        .ifBlank { extractMeta(html, "description") }
                    val img = extractMeta(html, "og:image")
                        .ifBlank { extractMeta(html, "twitter:image") }
                        .let { normalizeImageUrl(preview.url, it) }
                    val domain = preview.domain.ifBlank {
                        runCatching { URI(preview.url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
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
        if (imgUrl.startsWith("http://") || imgUrl.startsWith("https://")) return imgUrl
        if (imgUrl.startsWith("//")) return "https:$imgUrl"
        return runCatching { URI(pageUrl).resolve(imgUrl).toString() }.getOrDefault("")
    }

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .trim()

    companion object {
        private val TITLE_TAG_REGEX = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    }
}
