package com.bennybar.luli_for_reddit.core.net

import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import okhttp3.Interceptor
import okhttp3.Request

/**
 * Strictly host-scoped X authentication headers for private DM media CDNs (`ton.twitter.com` /
 * `ton.x.com`). Never attaches cookies, CSRF tokens, or Bearer tokens to public CDNs or
 * third-party domains.
 */
object XMediaAuth {
    private val AUTHENTICATED_DM_HOSTS = setOf(
        "ton.twitter.com",
        "ton.x.com",
    )

    /** Returns true ONLY for X's private authenticated DM media hosts. */
    fun isAuthenticatedDmMediaHost(host: String?): Boolean {
        val h = host?.trim()?.lowercase()?.trimEnd('.').orEmpty()
        if (h.isEmpty()) return false
        return h in AUTHENTICATED_DM_HOSTS ||
            h.endsWith(".ton.twitter.com") ||
            h.endsWith(".ton.x.com")
    }

    /** Applies X session auth headers ONLY when targeting HTTPS on an authenticated DM media host. */
    fun applyHeadersIfScoped(
        builder: Request.Builder,
        request: Request,
        cookieHeader: String?,
        ct0: String?,
    ): Boolean {
        if (!request.url.isHttps || !isAuthenticatedDmMediaHost(request.url.host)) return false
        val cookie = cookieHeader?.trim().orEmpty()
        if (cookie.isEmpty()) return false
        if (request.header("Cookie").isNullOrBlank()) {
            builder.header("Cookie", cookie)
        }
        if (request.header("Authorization").isNullOrBlank()) {
            builder.header("Authorization", "Bearer ${XConstants.WEB_BEARER_TOKEN}")
        }
        val csrf = ct0?.trim().orEmpty()
        if (csrf.isNotEmpty() && request.header("x-csrf-token").isNullOrBlank()) {
            builder.header("x-csrf-token", csrf)
            builder.header("x-twitter-auth-type", "OAuth2Session")
        }
        if (request.header("Referer").isNullOrBlank()) {
            builder.header("Referer", "${XConstants.BASE_URL}/")
        }
        if (request.header("Origin").isNullOrBlank()) {
            builder.header("Origin", XConstants.BASE_URL)
        }
        return true
    }

    /** OkHttp network interceptor shared by Coil, ExoPlayer, and SaveMedia for authenticated DM media. */
    fun interceptor(accountProvider: () -> XAccountSession?): Interceptor = Interceptor { chain ->
        val orig = chain.request()
        if (!orig.url.isHttps || !isAuthenticatedDmMediaHost(orig.url.host)) {
            // Strip any credentials that OkHttp might have carried forward across a 3xx redirect.
            val stripped = if (
                orig.header("Cookie") != null ||
                orig.header("Authorization") != null ||
                orig.header("x-csrf-token") != null ||
                orig.header("x-twitter-auth-type") != null
            ) {
                orig.newBuilder()
                    .removeHeader("Cookie")
                    .removeHeader("Authorization")
                    .removeHeader("x-csrf-token")
                    .removeHeader("x-twitter-auth-type")
                    .build()
            } else {
                orig
            }
            return@Interceptor chain.proceed(stripped)
        }
        val acct = runCatching { accountProvider() }.getOrNull() ?: return@Interceptor chain.proceed(orig)
        val builder = orig.newBuilder()
        applyHeadersIfScoped(builder, orig, acct.cookieHeader, acct.ct0)
        chain.proceed(builder.build())
    }
}
