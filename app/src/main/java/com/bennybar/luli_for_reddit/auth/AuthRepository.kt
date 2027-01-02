package com.bennybar.luli_for_reddit.auth

import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XApiException
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.storage.SecureStore
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import com.bennybar.luli_for_reddit.model.XUser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Thrown during interactive X sign-in with an actionable message for the user. */
class AuthException(override val message: String) : Exception(message) {
    override fun toString() = message
}

/**
 * Verifies captured or imported X session cookies directly against X's first-party endpoints
 * (4-tier verification: `Viewer` GraphQL -> `verify_credentials.json` -> `x.com/home`
 * `__INITIAL_STATE__` -> `UserByRestId`), then persists the encrypted [XAccountSession] to [SecureStore].
 */
class AuthRepository(
    private val store: SecureStore,
    private val xClient: XClient,
) {
    suspend fun completeWebLogin(rawCookieHeader: String): XAccountSession = withContext(Dispatchers.IO) {
        val cookieHeader = rawCookieHeader.trim()
        val authToken = WebSessionCookies.cookieValue(cookieHeader, "auth_token").orEmpty()
        val ct0 = WebSessionCookies.cookieValue(cookieHeader, "ct0").orEmpty()
        if (authToken.isBlank() || ct0.isBlank()) {
            throw AuthException("Missing X session cookies (auth_token / ct0). Please finish signing in.")
        }

        val twidUserId = WebSessionCookies.extractTwidUserId(cookieHeader)
        val probeAccount = XAccountSession(
            userId = twidUserId.ifBlank { "pending" },
            handle = "xuser",
            displayName = "X User",
            avatarUrl = "",
            cookieHeader = cookieHeader,
            authToken = authToken,
            ct0 = ct0,
        )

        val probeErrors = mutableListOf<Throwable>()

        // 1. Try GraphQL Viewer
        val viewerRes = xClient.fetchViewer(probeAccount)
        viewerRes.exceptionOrNull()?.let(probeErrors::add)
        var verifiedUser = viewerRes.getOrNull()?.let { raw ->
            XGraphqlParser.parseViewerUser(raw)
        }

        // 2. Fallback to REST v1.1 account/verify_credentials.json
        if (verifiedUser == null) {
            val credRes = xClient.fetchVerifyCredentials(cookieHeader, ct0)
            credRes.exceptionOrNull()?.let(probeErrors::add)
            verifiedUser = credRes.getOrNull()?.let { raw ->
                runCatching { XGraphqlParser.parseLegacyUser(JSONObject(raw)) }.getOrNull()
            }
        }

        // 3. Fallback to authenticated x.com/home window.__INITIAL_STATE__
        if (verifiedUser == null) {
            val homeRes = xClient.fetchHomeHtml(cookieHeader)
            homeRes.exceptionOrNull()?.let(probeErrors::add)
            verifiedUser = homeRes.getOrNull()?.let { html ->
                XGraphqlParser.parseInitialStateViewerUser(html, preferredUserId = twidUserId)
            }
        }

        // 4. Fallback to UserByRestId if we have twid userId
        if (verifiedUser == null && twidUserId.isNotBlank()) {
            val restRes = xClient.fetchUserByRestId(probeAccount, twidUserId)
            restRes.exceptionOrNull()?.let(probeErrors::add)
            verifiedUser = restRes.getOrNull()?.let { raw ->
                XGraphqlParser.parseUserProfile(raw)
            }
        }

        val user = verifiedUser ?: evaluateUnverifiedFallback(twidUserId, probeErrors)

        val finalAccount = XAccountSession(
            userId = user.id.ifBlank { twidUserId.ifBlank { user.handle } },
            handle = user.handle,
            displayName = user.displayName.ifBlank { user.handle },
            avatarUrl = user.avatarUrl,
            cookieHeader = cookieHeader,
            authToken = authToken,
            ct0 = ct0,
        )
        store.saveActiveAccount(finalAccount)
        finalAccount
    }

    companion object {
        /**
         * Decides whether an unverified cookie bundle with a `twid` user ID can safely fall back
         * to a placeholder profile (only during transient rate-limits or server outages).
         * Any explicit authentication, challenge-lock, or CSRF rejection MUST fail hard so expired
         * or forged cookies are never accepted as a valid session.
         */
        internal fun evaluateUnverifiedFallback(
            twidUserId: String,
            probeErrors: List<Throwable>,
        ): XUser {
            probeErrors.firstOrNull { it is XApiException.AuthOrChallengeError }?.let { err ->
                throw AuthException(
                    err.message?.takeIf { it.isNotBlank() }
                        ?: "X rejected these session cookies. Please sign in again.",
                )
            }
            probeErrors.firstOrNull { it is XApiException.CsrfMismatch }?.let {
                throw AuthException("The ct0 CSRF token did not match auth_token. Copy fresh cookies from x.com.")
            }
            probeErrors.firstOrNull { err ->
                (err is XApiException && (err.httpCode == 401 || err.httpCode == 403)) ||
                    err.message.orEmpty().let { m ->
                        m.contains("HTTP 401", ignoreCase = true) ||
                            m.contains("HTTP 403", ignoreCase = true) ||
                            m.contains("Unauthorized", ignoreCase = true)
                    }
            }?.let { err ->
                throw AuthException(
                    err.message?.takeIf { it.isNotBlank() }
                        ?: "X rejected these session cookies (HTTP 401/403). Please sign in again.",
                )
            }

            if (twidUserId.isNotBlank() && probeErrors.any { it is XApiException.RateLimited || it is XApiException.TransientServerError }) {
                return XUser(
                    id = twidUserId,
                    handle = "user_$twidUserId",
                    displayName = "X Account",
                )
            }

            throw AuthException("X login did not verify. Please check your cookies or finish signing in on x.com.")
        }
    }
}
