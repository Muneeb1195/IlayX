package com.bennybar.luli_for_reddit.core.net

import android.util.Log
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.storage.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure JVM math core for X's `x-client-transaction-id` header (reverse-engineered from X's
 * `ondemand.s` bundle, compatible with twikit / twscrape). Fully unit-testable without Android runtime.
 */
object XClientTransactionMath {
    const val X_EPOCH_OFFSET = 1682924400L
    const val DEFAULT_KEYWORD = "obfiowerehiring"
    const val ADDITIONAL_RANDOM_NUMBER = 3
    const val TOTAL_TIME_MS = 4096.0

    data class KeyIndices(val rowIndex: Int, val keyByteIndices: List<Int>)

    data class PersistedTxMaterial(
        val keyBytes: IntArray,
        val animationKey: String,
        val fetchedAtMs: Long,
        val source: String,
    )

    fun serializeMaterialJson(
        keyBytes: IntArray,
        animationKey: String,
        fetchedAtMs: Long,
        source: String,
    ): String {
        val rawBytes = ByteArray(keyBytes.size) { (keyBytes[it] and 0xFF).toByte() }
        val encoded = Base64.getEncoder().encodeToString(rawBytes)
        return JSONObject()
            .put("k", encoded)
            .put("a", animationKey)
            .put("t", fetchedAtMs)
            .put("s", source)
            .toString()
    }

    fun parseMaterialJson(raw: String): PersistedTxMaterial? = runCatching {
        val obj = JSONObject(raw)
        val encoded = obj.optString("k").trim()
        val animKey = obj.optString("a").trim()
        val fetchedAt = obj.optLong("t", 0L)
        val source = obj.optString("s", "Cached").ifBlank { "Cached" }
        if (encoded.isBlank() || animKey.isBlank() || fetchedAt <= 0L) return null
        val keyBytes = parseVerificationKeyBytes(encoded)
        if (keyBytes.isEmpty()) return null
        PersistedTxMaterial(keyBytes = keyBytes, animationKey = animKey, fetchedAtMs = fetchedAt, source = source)
    }.getOrNull()

    fun parseVerificationKeyBytes(base64Key: String): IntArray {
        val decoded = Base64.getDecoder().decode(base64Key.trim())
        return IntArray(decoded.size) { decoded[it].toInt() and 0xFF }
    }

    /** Extracts cubic-bezier SVG animation row numbers from an `loading-x-anim-*` `<path d="...">`. */
    fun parseSvgPathRows(pathD: String): List<List<Int>> {
        val afterM = pathD.substring(minOf(9, pathD.length))
        return afterM.split('C').mapNotNull { segment ->
            val nums = Regex("""-?\d+""").findAll(segment).mapNotNull { it.value.toIntOrNull() }.toList()
            nums.takeIf { it.isNotEmpty() }
        }
    }

    /** Extracts `(rowIndex, keyByteIndices)` from X's `ondemand.s` JS source across minified variants. */
    fun parseIndicesFromOndemandJs(js: String): KeyIndices? {
        val patterns = listOf(
            Regex("""\(\w+\[(\d{1,2})\],\s*16\)"""),
            Regex("""parseInt\(\w+\[(\d{1,2})\],\s*16\)"""),
            Regex("""\(\w+\[(\d{1,2})\]\s*%\s*16\)"""),
            Regex("""\w+\[(\d{1,2})\]\s*%\s*16"""),
        )
        for (regex in patterns) {
            val matches = regex.findAll(js)
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .filter { it in 0..63 }
                .toList()
            if (matches.size >= 4) {
                return KeyIndices(rowIndex = matches.first(), keyByteIndices = matches.drop(1).take(3))
            }
        }
        return null
    }

    /** Computes the animation key hex string from key bytes, SVG path rows, and key byte indices. */
    fun computeAnimationKey(
        keyBytes: IntArray,
        svgPaths: List<String>,
        indices: KeyIndices,
    ): String {
        if (keyBytes.size <= indices.rowIndex || svgPaths.isEmpty()) return ""
        val frameIndex = keyBytes[5] % svgPaths.size
        val rows = parseSvgPathRows(svgPaths[frameIndex])
        if (rows.isEmpty()) return ""
        val row = rows[(keyBytes[indices.rowIndex] % 16) % rows.size]
        if (row.size < 11) return ""

        var frameTimeProduct = 1L
        for (idx in indices.keyByteIndices) {
            if (idx < keyBytes.size) frameTimeProduct *= (keyBytes[idx] % 16).toLong()
        }
        val frameTime = roundJs(frameTimeProduct.toDouble() / 10.0) * 10.0
        val targetTime = frameTime / TOTAL_TIME_MS

        val fromColor = doubleArrayOf(row[0].toDouble(), row[1].toDouble(), row[2].toDouble(), 1.0)
        val toColor = doubleArrayOf(row[3].toDouble(), row[4].toDouble(), row[5].toDouble(), 1.0)
        val fromRotation = doubleArrayOf(0.0)
        val toRotation = doubleArrayOf(solveScale(row[6].toDouble(), 60.0, 360.0, true))

        val curves = DoubleArray(4) { i ->
            solveScale(row[7 + i].toDouble(), if (i % 2 == 1) -1.0 else 0.0, 1.0, false)
        }
        val valT = evaluateCubicBezier(curves[0], curves[1], curves[2], curves[3], targetTime)

        val color = DoubleArray(4) { i -> interpolate(fromColor[i], toColor[i], valT).coerceIn(0.0, 255.0) }
        val angleDeg = interpolate(fromRotation[0], toRotation[0], valT)
        val matrix = rotationMatrix(angleDeg)

        val hexParts = ArrayList<String>(7)
        for (i in 0..2) hexParts.add(color[i].roundToInt().coerceIn(0, 255).toString(16))
        for (v in matrix) {
            val rounded = (abs(v) * 100.0).roundToInt() / 100.0
            hexParts.add(floatToHex(rounded))
        }
        hexParts.add("0")
        hexParts.add("0")
        return hexParts.joinToString("").replace(".", "").replace("-", "")
    }

    /** Generates the final base64 `x-client-transaction-id` header value. */
    fun generateTransactionId(
        method: String,
        path: String,
        keyBytes: IntArray,
        animationKey: String,
        timeNowSeconds: Long = (System.currentTimeMillis() / 1000L) - X_EPOCH_OFFSET,
        randomByte: Int = ((SecureRandom().nextInt(16) shl 4) + ((System.currentTimeMillis() % 1000L) * 16L / 1000L).toInt()) and 0xFF,
        keyword: String = DEFAULT_KEYWORD,
    ): String {
        val cleanPath = path.substringBefore('?')
        val timeBytes = ByteArray(4) { i -> ((timeNowSeconds shr (i * 8)) and 0xFF).toByte() }
        val payload = "${method.uppercase()}!$cleanPath!$timeNowSeconds$keyword$animationKey"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))

        val out = ByteArray(1 + keyBytes.size + 4 + 16 + 1)
        out[0] = (randomByte and 0xFF).toByte()
        var pos = 1
        for (b in keyBytes) out[pos++] = ((b xor randomByte) and 0xFF).toByte()
        for (b in timeBytes) out[pos++] = (((b.toInt() and 0xFF) xor randomByte) and 0xFF).toByte()
        for (i in 0 until 16) out[pos++] = (((digest[i].toInt() and 0xFF) xor randomByte) and 0xFF).toByte()
        out[pos] = ((ADDITIONAL_RANDOM_NUMBER xor randomByte) and 0xFF).toByte()

        return Base64.getEncoder().withoutPadding().encodeToString(out)
    }

    /** Fallback deterministic-length pseudo-random token when X's bootstrap HTML is unreachable. */
    fun generateFallbackId(): String {
        val bytes = ByteArray(70)
        SecureRandom().nextBytes(bytes)
        return Base64.getEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun solveScale(value: Double, minVal: Double, maxVal: Double, rounding: Boolean): Double {
        val res = value * (maxVal - minVal) / 255.0 + minVal
        return if (rounding) floor(res) else (res * 100.0).roundToInt() / 100.0
    }

    private fun interpolate(from: Double, to: Double, t: Double): Double = from * (1.0 - t) + to * t

    private fun rotationMatrix(degrees: Double): DoubleArray {
        val rad = degrees * PI / 180.0
        val c = cos(rad)
        val s = sin(rad)
        return doubleArrayOf(c, -s, s, c)
    }

    internal fun roundJs(num: Double): Double = floor(num + 0.5)

    internal fun evaluateCubicBezier(x1: Double, y1: Double, x2: Double, y2: Double, x: Double): Double {
        if (x <= 0.0) {
            val slope = when {
                x1 > 0.0 -> y1 / x1
                y1 == 0.0 && x2 > 0.0 -> y2 / x2
                else -> 0.0
            }
            return slope * x
        }
        if (x >= 1.0) {
            val slope = when {
                x2 < 1.0 -> (y2 - 1.0) / (x2 - 1.0)
                x2 == 1.0 && x1 < 1.0 -> (y1 - 1.0) / (x1 - 1.0)
                else -> 0.0
            }
            return 1.0 + slope * (x - 1.0)
        }
        var low = 0.0
        var high = 1.0
        var mid = 0.5
        repeat(28) {
            mid = (low + high) / 2.0
            val estX = bezierCoord(x1, x2, mid)
            if (abs(estX - x) < 1e-6) return bezierCoord(y1, y2, mid)
            if (estX < x) low = mid else high = mid
        }
        return bezierCoord(y1, y2, mid)
    }

    private fun bezierCoord(p1: Double, p2: Double, t: Double): Double {
        val mt = 1.0 - t
        return 3.0 * mt * mt * t * p1 + 3.0 * mt * t * t * p2 + t * t * t
    }

    internal fun floatToHex(x: Double): String {
        val sb = StringBuilder()
        var quotient = floor(x).toInt()
        var fraction = x - quotient
        if (quotient == 0) {
            sb.append('0')
        } else {
            val intPart = StringBuilder()
            while (quotient > 0) {
                val rem = quotient % 16
                intPart.append(if (rem > 9) ('a' + (rem - 10)) else ('0' + rem))
                quotient /= 16
            }
            sb.append(intPart.reverse())
        }
        if (fraction > 1e-12) {
            sb.append('.')
            repeat(16) {
                if (fraction <= 1e-12) return@repeat
                fraction *= 16.0
                val digit = floor(fraction).toInt().coerceIn(0, 15)
                fraction -= digit
                sb.append(if (digit > 9) ('a' + (digit - 10)) else ('0' + digit))
            }
        }
        return sb.toString()
    }
}

/**
 * Generates real `x-client-transaction-id` headers for X GraphQL/REST requests.
 * - Fetches `x.com` + `ondemand.s` via OkHttp first (sub-second).
 * - Automatically escalates to [XHiddenBrowser] DOM extraction if OkHttp hits an anti-bot HTML wall.
 * - Caches material for 4 hours, caps cold-start wait to 1.5s, and supports reactive refresh on 404.
 */
class XClientTransactionIdProvider(
    private val httpClient: OkHttpClient,
    private val hiddenBrowser: XHiddenBrowser? = null,
    private val prefs: Prefs? = null,
    private val browserIdentity: XBrowserIdentity = XBrowserIdentity.fromDefaultUserAgent(""),
) {
    private data class Material(
        val keyBytes: IntArray,
        val animationKey: String,
        val fetchedAtMs: Long,
        val source: String,
    )

    private val mutex = Mutex()
    @Volatile private var material: Material? = null
    @Volatile private var lastRefreshAttemptMs = 0L

    init {
        restoreFromPrefs()
    }

    fun isReady(): Boolean {
        val current = material ?: return false
        return System.currentTimeMillis() - current.fetchedAtMs < TTL_MS
    }

    fun statusLabel(): String = material?.let {
        if (System.currentTimeMillis() - it.fetchedAtMs < TTL_MS) "Ready (${it.source})" else "Refreshing"
    } ?: "Fallback (needs sync)"

    suspend fun generate(method: String, path: String, cookieHeader: String? = null): String {
        val current = material
        val now = System.currentTimeMillis()
        if (current != null && now - current.fetchedAtMs < TTL_MS) {
            return XClientTransactionMath.generateTransactionId(
                method = method,
                path = path,
                keyBytes = current.keyBytes,
                animationKey = current.animationKey,
            )
        }
        // Bounded cold-start warm-up (<=1.5s) so UI never stalls
        val warmed = withTimeoutOrNull(COLD_START_WAIT_MS) {
            refreshInternal(force = false, cookieHeader = cookieHeader, allowBrowserFallback = false)
        }
        val m = warmed ?: material
        return if (m != null) {
            XClientTransactionMath.generateTransactionId(
                method = method,
                path = path,
                keyBytes = m.keyBytes,
                animationKey = m.animationKey,
            )
        } else {
            XClientTransactionMath.generateFallbackId()
        }
    }

    /** Hydrates genuine txId material directly from a shared [XDomSnapshot] (zero extra WebView load). */
    suspend fun hydrateFromDomSnapshot(dom: XDomSnapshot): Boolean {
        if (dom.verificationKey.isBlank() || dom.svgPaths.isEmpty()) return false
        val built = buildMaterial(
            verificationKey = dom.verificationKey,
            svgPaths = dom.svgPaths,
            ondemandUrl = dom.ondemandUrl,
            source = "Runtime Sync",
        ) ?: return false
        material = built
        persistMaterial(built)
        return true
    }

    /** Reactive refresh triggered on startup, 404, or Settings -> Refresh X Endpoints. */
    suspend fun ensureInitialized(
        cookieHeader: String? = null,
        allowBrowserFallback: Boolean = false,
    ): Boolean = if (isReady()) {
        true
    } else {
        forceRefresh(
            timeoutMs = if (allowBrowserFallback) 12_000L else 2_500L,
            cookieHeader = cookieHeader,
            allowBrowserFallback = allowBrowserFallback,
        )
    }

    suspend fun forceRefresh(
        timeoutMs: Long = 4_000L,
        cookieHeader: String? = null,
        allowBrowserFallback: Boolean = true,
    ): Boolean = withTimeoutOrNull(timeoutMs) {
        refreshInternal(force = true, cookieHeader = cookieHeader, allowBrowserFallback = allowBrowserFallback) != null
    } ?: false

    private suspend fun refreshInternal(
        force: Boolean,
        cookieHeader: String?,
        allowBrowserFallback: Boolean,
    ): Material? = mutex.withLock {
        val now = System.currentTimeMillis()
        val existing = material
        if (!force && existing != null && now - existing.fetchedAtMs < TTL_MS) return@withLock existing
        if (force && now - lastRefreshAttemptMs < MIN_FORCE_INTERVAL_MS && existing != null && now - existing.fetchedAtMs < TTL_MS) {
            return@withLock existing
        }
        lastRefreshAttemptMs = now

        // 1. Fast OkHttp path
        val direct = fetchViaOkHttp(cookieHeader)
        if (direct != null) {
            material = direct
            persistMaterial(direct)
            return@withLock direct
        }

        // 2. Headless Chromium self-healer fallback if OkHttp hit a JS challenge / bot wall
        if (allowBrowserFallback && hiddenBrowser != null) {
            val (dom, _) = hiddenBrowser.captureDomAndEndpoints(cookieHeader = cookieHeader)
            if (dom != null && dom.verificationKey.isNotBlank() && dom.svgPaths.isNotEmpty()) {
                val built = buildMaterial(
                    verificationKey = dom.verificationKey,
                    svgPaths = dom.svgPaths,
                    ondemandUrl = dom.ondemandUrl,
                    source = "Runtime Sync",
                )
                if (built != null) {
                    material = built
                    persistMaterial(built)
                    return@withLock built
                }
            }
        }
        material
    }

    private fun restoreFromPrefs() {
        val raw = prefs?.getString(PREF_TXID_MATERIAL) ?: return
        val parsed = XClientTransactionMath.parseMaterialJson(raw) ?: return
        if (System.currentTimeMillis() - parsed.fetchedAtMs < TTL_MS) {
            material = Material(
                keyBytes = parsed.keyBytes,
                animationKey = parsed.animationKey,
                fetchedAtMs = parsed.fetchedAtMs,
                source = "Cached",
            )
        }
    }

    private fun persistMaterial(m: Material) {
        val store = prefs ?: return
        runCatching {
            store.setString(
                PREF_TXID_MATERIAL,
                XClientTransactionMath.serializeMaterialJson(m.keyBytes, m.animationKey, m.fetchedAtMs, m.source),
            )
        }
    }

    private suspend fun fetchViaOkHttp(cookieHeader: String?): Material? = withContext(Dispatchers.IO) {
        runCatching {
            val hasCookies = !cookieHeader.isNullOrBlank()
            val targetUrl = if (hasCookies) "${XConstants.BASE_URL}/home" else "${XConstants.BASE_URL}/"
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", browserIdentity.userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", browserIdentity.acceptLanguage)
                .header("sec-fetch-dest", "document")
                .header("sec-fetch-mode", "navigate")
                .header("sec-fetch-site", if (hasCookies) "same-origin" else "none")
            if (hasCookies) {
                reqBuilder.header("Cookie", cookieHeader)
                reqBuilder.header("Referer", "${XConstants.BASE_URL}/")
            }

            val html = httpClient.await(reqBuilder.build()).use { resp ->
                if (!resp.isSuccessful) return@withContext null
                resp.body.string()
            }

            if (isXWebHtml(html)) {
                Log.d(TAG, "Direct txId skipped: x-web shell detected (no ondemand.s)")
                return@withContext null
            }

            val verificationKey = VERIFICATION_META_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty()
            val svgPaths = extractSvgPathsFromHtml(html)
            if (verificationKey.isBlank() || svgPaths.isEmpty()) return@withContext null

            val ondemandUrl = extractOndemandUrlFromHtml(html)
            buildMaterial(
                verificationKey = verificationKey,
                svgPaths = svgPaths,
                ondemandUrl = ondemandUrl,
                source = "Direct OkHttp",
            )
        }.onFailure {
            Log.d(TAG, "Direct txId bootstrap skipped: ${it.message}")
        }.getOrNull()
    }

    private suspend fun buildMaterial(
        verificationKey: String,
        svgPaths: List<String>,
        ondemandUrl: String,
        source: String,
    ): Material? = withContext(Dispatchers.IO) {
        runCatching {
            if (ondemandUrl.isBlank()) {
                Log.d(TAG, "Skipping txId material build: ondemand.s URL missing")
                return@withContext null
            }
            val keyBytes = XClientTransactionMath.parseVerificationKeyBytes(verificationKey)
            val js = httpClient.await(
                Request.Builder().url(ondemandUrl).header("User-Agent", browserIdentity.userAgent).build(),
            ).use { resp -> if (resp.isSuccessful) resp.body.string() else "" }
            val indices = XClientTransactionMath.parseIndicesFromOndemandJs(js)
            if (indices == null) {
                Log.d(TAG, "Skipping txId material build: could not parse KEY_BYTE indices from $ondemandUrl")
                return@withContext null
            }

            val animKey = XClientTransactionMath.computeAnimationKey(keyBytes, svgPaths, indices)
            if (animKey.isBlank()) return@withContext null
            Material(
                keyBytes = keyBytes,
                animationKey = animKey,
                fetchedAtMs = System.currentTimeMillis(),
                source = source,
            )
        }.getOrNull()
    }

    private fun extractSvgPathsFromHtml(html: String): List<String> {
        val blocks = SVG_BLOCK_REGEX.findAll(html)
            .map { m -> (m.groupValues[1].toIntOrNull() ?: 0) to m.groupValues[2] }
            .sortedBy { it.first }
            .toList()
        return blocks.mapNotNull { (_, body) ->
            val paths = PATH_D_REGEX.findAll(body).map { it.groupValues[1] }.toList()
            paths.getOrNull(1) ?: paths.firstOrNull()
        }
    }

    companion object {
        private const val TAG = "XTxIdProvider"
        private const val PREF_TXID_MATERIAL = "x_txid_material_v1"
        private const val TTL_MS = 4 * 60 * 60 * 1000L
        private const val COLD_START_WAIT_MS = 1_500L
        private const val MIN_FORCE_INTERVAL_MS = 15_000L

        private val VERIFICATION_META_REGEX =
            Regex("""<meta[^>]+name=["']twitter-site-verification["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val SVG_BLOCK_REGEX =
            Regex("""<svg[^>]+id=["']loading-x-anim-(\d+)["'][^>]*>(.*?)</svg>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val PATH_D_REGEX = Regex("""<path[^>]+d=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val ONDEMAND_DIRECT_REGEX =
            Regex("""https://abs\.twimg\.com/responsive-web/client-web[^"'\s]*ondemand\.s\.[a-f0-9]{6,24}a\.js""", RegexOption.IGNORE_CASE)
        private val ONDEMAND_NUMERIC_KEY_REGEX =
            Regex("""(\d{1,8})\s*:\s*["']ondemand\.s["']""")
        private val ONDEMAND_HASH_REGEX =
            Regex("""["']ondemand\.s["']\s*:\s*["']([a-f0-9]{6,24})["']""", RegexOption.IGNORE_CASE)

        /** Detects X's newer ESM `x-web` shell (no `responsive-web/client-web` Webpack manifest or `ondemand.s`). */
        internal fun isXWebHtml(html: String): Boolean =
            (html.contains("abs.twimg.com/x-web/", ignoreCase = true) || html.contains("window.__INITIAL_DATA__")) &&
                !html.contains("abs.twimg.com/responsive-web/", ignoreCase = true)

        /**
         * Extracts the active `ondemand.s.<hash>a.js` URL from X's HTML supporting:
         * 1. Direct script URLs
         * 2. X's March 2026 two-table numeric Webpack chunk map (`<id>:"ondemand.s"` -> `<id>:"<hex>"`)
         * 3. Legacy `"ondemand.s":"<hex>"` string maps
         */
        internal fun extractOndemandUrlFromHtml(html: String): String {
            val direct = ONDEMAND_DIRECT_REGEX.find(html)?.value
            if (!direct.isNullOrBlank()) return direct

            val numMatch = ONDEMAND_NUMERIC_KEY_REGEX.find(html)
            if (numMatch != null) {
                val id = numMatch.groupValues[1]
                val hashRegex = Regex("""\b${Regex.escape(id)}\s*:\s*["']([a-f0-9]{6,24})["']""")
                val hash = hashRegex.find(html, startIndex = numMatch.range.last + 1)?.groupValues?.getOrNull(1)
                    ?: hashRegex.find(html)?.groupValues?.getOrNull(1)
                if (!hash.isNullOrBlank()) {
                    return "https://abs.twimg.com/responsive-web/client-web/ondemand.s.${hash}a.js"
                }
            }

            val legacyHash = ONDEMAND_HASH_REGEX.find(html)?.groupValues?.getOrNull(1)
            if (!legacyHash.isNullOrBlank()) {
                return "https://abs.twimg.com/responsive-web/client-web/ondemand.s.${legacyHash}a.js"
            }
            return ""
        }
    }
}
