package com.bennybar.luli_for_reddit.core

import java.net.URI
import java.net.URLDecoder

/**
 * Pure JVM URL normalization, tracking-parameter stripping, display formatting,
 * balanced-punctuation trimming, and duplicate trailing link suppression.
 */
object LinkUtils {
    private val GLOBAL_TRACKING_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "gbraid", "wbraid", "msclkid", "yclid",
        "mc_cid", "mc_eid", "igshid", "igsh", "si", "twclid",
        "ref_src", "ref_url", "mkt_tok", "_hsenc", "_hsmi", "hsctatracking",
        "vero_id", "vero_conv", "oly_enc_id", "oly_anon_id", "wickedid",
        "rb_clickid", "zanpid", "sscid",
    )

    private val X_ONLY_TRACKING_PARAMS = setOf(
        "s", "t", "cxt", "cn", "ref_src", "ref_url",
    )

    private val TRAILING_PUNCTUATION = setOf(
        '.', ',', ';', ':', '!', '?', '\'', '"', '”', '’', '»', '|', '•', '·', '—', '–', '`',
    )

    private val URL_CANDIDATE_REGEX = Regex(
        """(?:https?://|(?<![A-Za-z0-9_])www\.)[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]+""",
        RegexOption.IGNORE_CASE,
    )

    /** Normalizes bare `www.` links to `https://` while preserving existing schemes and trims whitespace. */
    fun normalizeUrl(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("www.", ignoreCase = true) -> "https://$trimmed"
            trimmed.startsWith("//") -> "https:$trimmed"
            else -> trimmed
        }
    }

    private const val MAX_REDIRECT_UNWRAP_DEPTH = 3

    /**
     * Unwraps `/i/redirect?url=...` wrappers and strips known tracking parameters
     * (`utm_*`, `fbclid`, `gclid`, `si`, `igsh`, and X share params `s`/`t`) while
     * preserving meaningful parameters (such as YouTube `t` timestamps and search `q`).
     */
    fun cleanUrl(raw: String?): String = cleanUrlInternal(raw, depth = 0)

    private fun cleanUrlInternal(raw: String?, depth: Int): String {
        val normalized = normalizeUrl(raw)
        if (normalized.isEmpty()) return ""

        val colon = normalized.indexOf(':')
        if (colon <= 0) return normalized
        val scheme = normalized.substring(0, colon).lowercase()
        if (scheme != "http" && scheme != "https") return normalized

        val uri = runCatching { URI(normalized) }.getOrNull() ?: return normalized
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return normalized
        if (host.isBlank()) return normalized

        // Unwrap X's /i/redirect?url=<encoded> wrapper (bounded depth to prevent recursive DoS).
        val path = uri.rawPath.orEmpty()
        if (depth < MAX_REDIRECT_UNWRAP_DEPTH &&
            XDeepLinks.isXHost(host) &&
            path.equals("/i/redirect", ignoreCase = true)
        ) {
            val target = extractQueryParam(uri.rawQuery, "url")
            if (!target.isNullOrBlank() &&
                XDeepLinks.isSafeHttpUrl(target) &&
                !normalizeUrl(target).equals(normalized, ignoreCase = true)
            ) {
                return cleanUrlInternal(target, depth + 1)
            }
        }

        val rawQuery = uri.rawQuery
        if (rawQuery.isNullOrBlank()) return normalized

        val isX = XDeepLinks.isXHost(host)
        val isSearchPath = path.equals("/search", ignoreCase = true)
        val keptParams = mutableListOf<String>()
        var strippedAny = false

        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey).lowercase()
            val shouldStrip = key.startsWith("utm_") ||
                key in GLOBAL_TRACKING_PARAMS ||
                (isX && !isSearchPath && key in X_ONLY_TRACKING_PARAMS)
            if (shouldStrip) {
                strippedAny = true
            } else {
                keptParams.add(pair)
            }
        }

        if (!strippedAny) return normalized

        val rebuilt = StringBuilder()
        rebuilt.append(uri.scheme).append("://")
        uri.rawUserInfo?.let { rebuilt.append(it).append('@') }
        rebuilt.append(uri.host)
        if (uri.port != -1) rebuilt.append(':').append(uri.port)
        rebuilt.append(path)
        if (keptParams.isNotEmpty()) {
            rebuilt.append('?').append(keptParams.joinToString("&"))
        }
        uri.rawFragment?.let { rebuilt.append('#').append(it) }
        return rebuilt.toString()
    }

    /** Formats a URL into a clean, readable `domain.com/short-path…` label. */
    fun formatDisplayUrl(rawUrl: String?, maxLength: Int = 34): String {
        val cleaned = cleanUrl(rawUrl)
        if (cleaned.isEmpty()) return ""
        val uri = runCatching { URI(cleaned) }.getOrNull()
        val display = if (uri != null && !uri.host.isNullOrBlank()) {
            val host = uri.host.removePrefix("www.").removePrefix("m.")
            val path = uri.path.orEmpty().trimEnd('/')
            val query = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
            buildString {
                append(host)
                if (path.isNotEmpty()) append(path)
                if (query.isNotEmpty() && length + 4 < maxLength) append(query)
            }
        } else {
            cleaned
                .removePrefix("https://")
                .removePrefix("http://")
                .removePrefix("www.")
                .trimEnd('/')
        }
        return if (display.length > maxLength && maxLength > 3) {
            display.take(maxLength - 1).trimEnd('/', '.', '?', '&', '-') + "…"
        } else {
            display
        }
    }

    fun extractHost(rawUrl: String?): String {
        val normalized = normalizeUrl(rawUrl)
        if (normalized.isEmpty()) return ""
        return runCatching { URI(normalized).host.orEmpty().lowercase().removePrefix("www.") }
            .getOrDefault("")
    }

    /**
     * Trims sentence-ending punctuation and unbalanced closing brackets/parentheses from a URL match
     * while preserving balanced pairs such as `https://en.wikipedia.org/wiki/Kotlin_(programming_language)`.
     * Returns `cleanUrl to trailingText`.
     */
    fun trimUrlTrailingPunctuation(raw: String): Pair<String, String> {
        var end = raw.length
        while (end > 0) {
            val ch = raw[end - 1]
            when {
                ch in TRAILING_PUNCTUATION -> end--
                ch == ')' -> {
                    val sub = raw.substring(0, end)
                    if (sub.count { it == ')' } > sub.count { it == '(' }) end-- else break
                }
                ch == ']' -> {
                    val sub = raw.substring(0, end)
                    if (sub.count { it == ']' } > sub.count { it == '[' }) end-- else break
                }
                ch == '}' -> {
                    val sub = raw.substring(0, end)
                    if (sub.count { it == '}' } > sub.count { it == '{' }) end-- else break
                }
                else -> break
            }
        }
        return raw.substring(0, end) to raw.substring(end)
    }

    /** Finds the first external (non-X, non-t.co) URL in plain text, cleaned of tracking params. */
    fun extractFirstExternalUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        for (m in URL_CANDIDATE_REGEX.findAll(text)) {
            val (candidate, _) = trimUrlTrailingPunctuation(m.value)
            val cleaned = cleanUrl(candidate)
            val host = extractHost(cleaned)
            if (host.isNotBlank() && !XDeepLinks.isXHost(host) && host != "t.co") {
                return cleaned
            }
        }
        return null
    }

    /**
     * Removes a duplicate trailing URL from [text] ONLY when [shouldStrip] is true (i.e. a link preview
     * card is actually being rendered for [previewUrl]). Inline mid-sentence links are kept intact.
     */
    fun stripTrailingDuplicateUrl(text: String, previewUrl: String?, shouldStrip: Boolean): String {
        if (!shouldStrip || text.isBlank() || previewUrl.isNullOrBlank()) return text
        val targetNorm = canonicalCompareKey(previewUrl)
        if (targetNorm.isEmpty()) return text

        val trimmed = text.trimEnd()
        val lastMatch = URL_CANDIDATE_REGEX.findAll(trimmed).lastOrNull() ?: return text
        val (candidate, trailing) = trimUrlTrailingPunctuation(lastMatch.value)
        // Must sit at the end of the text (allowing only trivial trailing punctuation/whitespace)
        val afterEnd = trimmed.substring(lastMatch.range.last + 1)
        if (afterEnd.isNotBlank() || trailing.any { it.isLetterOrDigit() }) return text

        if (canonicalCompareKey(candidate) != targetNorm) return text

        return trimmed.substring(0, lastMatch.range.first)
            .replace(Regex("[ \\t]+$"), "")
            .replace(Regex("\\n+$"), "")
            .trimEnd()
    }

    /** Canonical comparison key (lowercased host without www + path without trailing slash + cleaned query). */
    fun canonicalCompareKey(rawUrl: String?): String {
        val cleaned = cleanUrl(rawUrl)
        if (cleaned.isEmpty()) return ""
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return cleaned.lowercase().trimEnd('/')
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return cleaned.lowercase().trimEnd('/')
        val path = uri.rawPath.orEmpty().trimEnd('/')
        val query = uri.rawQuery?.takeIf { it.isNotBlank() }?.let { "?$it" }.orEmpty()
        return "$host$path$query"
    }

    /** Extracts a redirect destination from an HTML meta-refresh or simple JS `location.replace` body (e.g. t.co). */
    fun extractHtmlRedirectUrl(html: String?): String? {
        if (html.isNullOrBlank()) return null
        META_REFRESH_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.let { candidate ->
            val unescaped = candidate.replace("&amp;", "&").trim('"', '\'', ' ')
            if (XDeepLinks.isSafeHttpUrl(unescaped)) return unescaped
        }
        JS_REPLACE_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()?.let { candidate ->
            val unescaped = candidate.replace("\\/", "/").replace("&amp;", "&").trim()
            if (XDeepLinks.isSafeHttpUrl(unescaped)) return unescaped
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

    private val META_REFRESH_REGEX = Regex(
        """<meta[^>]+http-equiv=["']?refresh["']?[^>]+content=["'][^"']*url=([^"'>\s]+)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val JS_REPLACE_REGEX = Regex(
        """location\.replace\(\s*["'](https?:\\?/\\?/[^"']+)["']\s*\)""",
        RegexOption.IGNORE_CASE,
    )
}
