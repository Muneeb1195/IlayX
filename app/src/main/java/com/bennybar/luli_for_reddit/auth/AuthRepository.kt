package com.bennybar.luli_for_reddit.auth

import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.storage.SecureStore
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import com.bennybar.luli_for_reddit.data.XGraphqlParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Thrown during interactive X sign-in with an actionable message for the user. */
class AuthException(override val message: String) : Exception(message) {
    override fun toString() = message
}

/**
 * Verifies captured or imported X session cookies directly against X's first-party endpoints
 * (3-tier verification: `Viewer` GraphQL -> `verify_credentials.json` -> `x.com/home` `__INITIAL_STATE__`),
 * then persists the encrypted [XAccountSession] to [SecureStore].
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

        // 1. Try GraphQL Viewer
        var verifiedUser = xClient.fetchViewer(probeAccount).getOrNull()?.let { raw ->
            XGraphqlParser.parseViewerUser(raw)
        }

        // 2. Fallback to REST v1.1 account/verify_credentials.json
        if (verifiedUser == null) {
            verifiedUser = xClient.fetchVerifyCredentials(cookieHeader, ct0).getOrNull()?.let { raw ->
                runCatching { XGraphqlParser.parseLegacyUser(JSONObject(raw)) }.getOrNull()
            }
        }

        // 3. Fallback to authenticated x.com/home window.__INITIAL_STATE__
        if (verifiedUser == null) {
            verifiedUser = xClient.fetchHomeHtml(cookieHeader).getOrNull()?.let { html ->
                XGraphqlParser.parseInitialStateViewerUser(html, preferredUserId = twidUserId)
            }
        }

        // 4. Fallback to UserByRestId if we have twid userId
        if (verifiedUser == null && twidUserId.isNotBlank()) {
            verifiedUser = xClient.fetchUserByRestId(probeAccount, twidUserId).getOrNull()?.let { raw ->
                XGraphqlParser.parseUserProfile(raw)
            }
        }

        val user = verifiedUser ?: if (twidUserId.isNotBlank()) {
            // If X temporarily rate-limited profile lookup right after login, accept the valid twid + tokens
            com.bennybar.luli_for_reddit.model.XUser(
                id = twidUserId,
                handle = "user_$twidUserId",
                displayName = "X Account",
            )
        } else {
            throw AuthException("X login did not verify. Please check your cookies or finish signing in on x.com.")
        }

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
}
