package com.bennybar.luli_for_reddit.core.net

import android.content.Context
import androidx.webkit.WebViewCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Headers
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Genuine browser identity derived from the device's installed Android WebView Chromium engine
 * and system locale so interactive WebView login, headless recovery WebView, and direct OkHttp
 * GraphQL requests present one consistent, authentic browser profile to X.
 */
data class XBrowserIdentity(
    val userAgent: String,
    val secChUa: String,
    val secChUaMobile: String,
    val secChUaPlatform: String,
    val acceptLanguage: String,
    val clientLanguage: String,
    val chromiumVersion: String,
) {
    companion object {
        private const val FALLBACK_CHROME_VERSION = "135.0.0.0"
        private val PACKAGE_VERSION_REGEX = Regex("""(\d+(?:\.\d+){1,3})""")

        /**
         * Reads the installed Android WebView package version via [WebViewCompat] without
         * initializing the Chromium runtime or blocking cold start in `Application.onCreate()`.
         */
        fun fromContext(context: Context, locale: Locale = Locale.getDefault()): XBrowserIdentity {
            val pkgVersion = runCatching {
                WebViewCompat.getCurrentWebViewPackage(context)?.versionName
            }.getOrNull()
            return fromPackageVersion(pkgVersion, locale)
        }

        /** Pure-JVM builder from a WebView package `versionName` (e.g. `131.0.6778.260`). */
        fun fromPackageVersion(
            versionName: String?,
            locale: Locale = Locale.US,
        ): XBrowserIdentity {
            val parsed = versionName?.let { PACKAGE_VERSION_REGEX.find(it)?.groupValues?.getOrNull(1) }
            val syntheticUa = if (!parsed.isNullOrBlank()) "Chrome/$parsed" else ""
            return fromDefaultUserAgent(syntheticUa, locale)
        }

        /** Pure-JVM builder for consistent Chromium UA + Sec-CH-UA Client Hints + locale headers. */
        fun fromDefaultUserAgent(
            defaultUserAgent: String,
            locale: Locale = Locale.US,
        ): XBrowserIdentity {
            val fullVersion = XWebViewSupport.extractChromeVersion(defaultUserAgent)
                ?: FALLBACK_CHROME_VERSION
            val major = fullVersion.substringBefore('.').toIntOrNull()?.coerceIn(110, 200) ?: 135
            val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/$fullVersion Safari/537.36"
            val secChUa = """"Chromium";v="$major", "Not-A.Brand";v="8", "Google Chrome";v="$major""""

            val lang = locale.language.lowercase(Locale.ROOT).ifBlank { "en" }
            val country = locale.country.uppercase(Locale.ROOT)
            val acceptLang = when {
                lang == "en" && country.isNotBlank() -> "en-$country,en;q=0.9"
                lang == "en" -> "en-US,en;q=0.9"
                country.isNotBlank() -> "$lang-$country,$lang;q=0.9,en;q=0.8"
                else -> "$lang,en;q=0.8"
            }

            return XBrowserIdentity(
                userAgent = ua,
                secChUa = secChUa,
                secChUaMobile = "?0",
                secChUaPlatform = """"Windows"""",
                acceptLanguage = acceptLang,
                clientLanguage = lang,
                chromiumVersion = fullVersion,
            )
        }
    }
}

enum class XRequestPriority {
    /** User-initiated taps, feed loads, searches, mutations — 0ms idle delay, priority lane. */
    INTERACTIVE,

    /** Background preloading (e.g. Profile Replies warm-up) — auto-skips on low headroom or cooldown. */
    PREFETCH,
}

data class XPacerDiagnostics(
    val headroomPercent: Int = 100,
    val prefetchAllowed: Boolean = true,
    val activeRequests: Int = 0,
    val cooldownUntilEpochMs: Long = 0L,
    val statusLabel: String = "Optimal · Full headroom",
)

/**
 * Account-safe adaptive request governor for direct X GraphQL/REST calls:
 * - Caps concurrent in-flight GraphQL requests per account (`maxConcurrent = 3`) to prevent
 *   robotic burst spikes during cold start or rapid tab switching.
 * - Keeps single interactive user taps instant (0ms delay), applying gentle jittered spacing
 *   only on tight back-to-back bursts or when `x-rate-limit-remaining` drops below 20%.
 * - Automatically pauses background [XRequestPriority.PREFETCH] work whenever rate-limit
 *   headroom drops below 30% or after any HTTP 429 / Code 326 challenge.
 */
class XRequestPacer(
    private val maxConcurrent: Int = 3,
    private val clock: () -> Long = System::currentTimeMillis,
    private val jitterMs: (Long) -> Long = { bound ->
        if (bound <= 0L) 0L else ThreadLocalRandom.current().nextLong(bound + 1L)
    },
    private val sleepFn: suspend (Long) -> Unit = { ms -> delay(ms) },
) {
    private val semaphores = ConcurrentHashMap<String, Semaphore>()
    private val lastRequestMs = ConcurrentHashMap<String, AtomicLong>()
    private val burstCounter = ConcurrentHashMap<String, AtomicInteger>()
    private val headroomByAccount = ConcurrentHashMap<String, HeadroomState>()
    private val prefetchCooldownUntil = ConcurrentHashMap<String, Long>()
    private val inFlightCount = AtomicInteger(0)

    private val _diagnostics = MutableStateFlow(XPacerDiagnostics())
    val diagnostics: StateFlow<XPacerDiagnostics> = _diagnostics

    private data class HeadroomState(
        val remaining: Int,
        val limit: Int,
        val updatedAtMs: Long,
    ) {
        val ratio: Float
            get() = if (limit <= 0) 1f else (remaining.toFloat() / limit.toFloat()).coerceIn(0f, 1f)
    }

    private fun normalizeAccount(accountId: String): String =
        accountId.trim().lowercase(Locale.ROOT).ifBlank { "default" }

    fun canPrefetch(accountId: String): Boolean {
        val key = normalizeAccount(accountId)
        val now = clock()
        val cooldown = prefetchCooldownUntil[key] ?: 0L
        if (now < cooldown) return false
        val hr = headroomByAccount[key]
        if (hr != null && now - hr.updatedAtMs < HEADROOM_STALE_MS) {
            if (hr.remaining <= LOW_REMAINING_ABSOLUTE || hr.ratio < PREFETCH_MIN_HEADROOM_RATIO) {
                return false
            }
        }
        return inFlightCount.get() < maxConcurrent
    }

    fun recordHeaders(accountId: String, headers: Headers) {
        val remaining = headers["x-rate-limit-remaining"]?.toIntOrNull() ?: return
        val limit = headers["x-rate-limit-limit"]?.toIntOrNull()?.coerceAtLeast(remaining) ?: maxOf(remaining, 1)
        recordHeadroom(accountId, remaining, limit)
    }

    fun recordHeadroom(accountId: String, remaining: Int, limit: Int) {
        val key = normalizeAccount(accountId)
        headroomByAccount[key] = HeadroomState(
            remaining = remaining.coerceAtLeast(0),
            limit = limit.coerceAtLeast(1),
            updatedAtMs = clock(),
        )
        publishDiagnostics(key)
    }

    fun recordRateLimitOrChallenge(accountId: String, isChallenge: Boolean) {
        val key = normalizeAccount(accountId)
        val cooldownDuration = if (isChallenge) CHALLENGE_PREFETCH_PAUSE_MS else RATE_LIMIT_PREFETCH_PAUSE_MS
        val until = clock() + cooldownDuration
        prefetchCooldownUntil.compute(key) { _, prev -> maxOf(prev ?: 0L, until) }
        publishDiagnostics(key)
    }

    fun clearForAccount(accountId: String) {
        val key = normalizeAccount(accountId)
        headroomByAccount.remove(key)
        prefetchCooldownUntil.remove(key)
        burstCounter.remove(key)
        publishDiagnostics(key)
    }

    /**
     * Executes [block] inside the account's concurrency budget with adaptive spacing.
     * For [XRequestPriority.PREFETCH], returns `null` immediately if headroom or cooldown disallows prefetching.
     */
    suspend fun <T> withPermit(
        accountId: String,
        priority: XRequestPriority = XRequestPriority.INTERACTIVE,
        block: suspend () -> T,
    ): T? {
        val key = normalizeAccount(accountId)
        if (priority == XRequestPriority.PREFETCH && !canPrefetch(key)) {
            return null
        }

        val sem = semaphores.computeIfAbsent(key) { Semaphore(maxConcurrent) }
        return sem.withPermit {
            if (priority == XRequestPriority.PREFETCH && !canPrefetch(key)) {
                return@withPermit null
            }
            val waitMs = computeSpacingDelayMs(key, priority)
            if (waitMs > 0L) {
                sleepFn(waitMs)
            }
            inFlightCount.incrementAndGet()
            publishDiagnostics(key)
            try {
                block()
            } finally {
                inFlightCount.decrementAndGet()
                publishDiagnostics(key)
            }
        }
    }

    internal fun computeSpacingDelayMs(accountKey: String, priority: XRequestPriority): Long {
        val now = clock()
        val lastAtom = lastRequestMs.computeIfAbsent(accountKey) { AtomicLong(0L) }
        val burstAtom = burstCounter.computeIfAbsent(accountKey) { AtomicInteger(0) }
        val prev = lastAtom.getAndSet(now)
        val delta = if (prev <= 0L) Long.MAX_VALUE else (now - prev).coerceAtLeast(0L)

        val burst = if (delta < BURST_WINDOW_MS) {
            burstAtom.incrementAndGet()
        } else {
            burstAtom.set(1)
            1
        }

        val hr = headroomByAccount[accountKey]?.takeIf { now - it.updatedAtMs < HEADROOM_STALE_MS }
        val lowHeadroom = hr != null && (hr.remaining <= LOW_REMAINING_ABSOLUTE || hr.ratio < INTERACTIVE_PACE_RATIO)

        return when (priority) {
            XRequestPriority.PREFETCH -> {
                val base = if (delta < PREFETCH_MIN_GAP_MS) (PREFETCH_MIN_GAP_MS - delta) else 0L
                base + jitterMs(120L)
            }
            XRequestPriority.INTERACTIVE -> when {
                lowHeadroom && delta < 350L -> (220L + jitterMs(120L))
                burst >= 3 && delta < BURST_WINDOW_MS -> (85L + jitterMs(75L))
                else -> 0L
            }
        }
    }

    private fun publishDiagnostics(accountKey: String) {
        val now = clock()
        val hr = headroomByAccount[accountKey]?.takeIf { now - it.updatedAtMs < HEADROOM_STALE_MS }
        val pct = hr?.let { (it.ratio * 100f).toInt().coerceIn(0, 100) } ?: 100
        val cooldown = prefetchCooldownUntil[accountKey]?.takeIf { it > now } ?: 0L
        val allowed = canPrefetch(accountKey)
        val label = when {
            cooldown > now -> {
                val secs = ((cooldown - now) / 1000L).coerceAtLeast(1L)
                "Cooldown (${secs}s) · Prefetch paused"
            }
            pct < 25 -> "Conserving quota (${pct}% headroom)"
            pct < 60 -> "Balanced pacing (${pct}% headroom)"
            else -> "Optimal · ${pct}% headroom"
        }
        _diagnostics.value = XPacerDiagnostics(
            headroomPercent = pct,
            prefetchAllowed = allowed,
            activeRequests = inFlightCount.get().coerceAtLeast(0),
            cooldownUntilEpochMs = cooldown,
            statusLabel = label,
        )
    }

    companion object {
        private const val BURST_WINDOW_MS = 280L
        private const val PREFETCH_MIN_GAP_MS = 220L
        private const val PREFETCH_MIN_HEADROOM_RATIO = 0.30f
        private const val INTERACTIVE_PACE_RATIO = 0.20f
        private const val LOW_REMAINING_ABSOLUTE = 10
        private const val HEADROOM_STALE_MS = 15 * 60 * 1000L
        private const val RATE_LIMIT_PREFETCH_PAUSE_MS = 5 * 60 * 1000L
        private const val CHALLENGE_PREFETCH_PAUSE_MS = 15 * 60 * 1000L
    }
}
