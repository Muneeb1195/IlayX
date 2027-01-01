package com.bennybar.luli_for_reddit.core.net

import okhttp3.Headers
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Typed X API error hierarchy enabling exact recovery strategies without blind retries:
 * - [RateLimited]: short-circuits per (account, operation) until X's `x-rate-limit-reset`
 * - [AuthOrChallengeError]: distinguishes expired session (32/64/89/239) vs Code 326 unlock challenge
 * - [CsrfMismatch]: rotated `ct0` / HTTP 403 CSRF error -> sync & single transparent retry
 * - [MissingFeatureFlags]: Code 336 -> instant in-memory feature patch & retry
 * - [NotFoundOrInvalidTxId]: HTTP 404 -> refresh txId / webpack / XHiddenBrowser capture
 * - [TransientServerError]: 5xx / LoadShed / OverCapacity -> single bounded retry
 */
sealed class XApiException(
    message: String,
    val httpCode: Int = 0,
    val xErrorCode: Int? = null,
) : Exception(message) {

    class RateLimited(
        val operationName: String,
        val resetAtEpochMs: Long,
        httpCode: Int = 429,
    ) : XApiException(
        message = buildRateLimitMessage(operationName, resetAtEpochMs),
        httpCode = httpCode,
        xErrorCode = 88,
    )

    class AuthOrChallengeError(
        message: String,
        httpCode: Int,
        xErrorCode: Int? = null,
        val isChallengeLocked: Boolean = false,
    ) : XApiException(message, httpCode, xErrorCode)

    class CsrfMismatch(
        message: String = "X CSRF token rotated",
        httpCode: Int = 403,
    ) : XApiException(message, httpCode, 353)

    class MissingFeatureFlags(
        val operationName: String,
        val missingFlags: Set<String>,
        httpCode: Int = 400,
    ) : XApiException("Missing X GraphQL feature flags: ${missingFlags.joinToString()}", httpCode, 336)

    class NotFoundOrInvalidTxId(
        val operationName: String,
        httpCode: Int = 404,
    ) : XApiException("X endpoint or transaction ID rejected for $operationName (HTTP $httpCode)", httpCode)

    class TransientServerError(
        message: String,
        httpCode: Int,
        xErrorCode: Int? = null,
    ) : XApiException(message, httpCode, xErrorCode)

    class GraphqlError(
        message: String,
        httpCode: Int,
        xErrorCode: Int? = null,
    ) : XApiException(message, httpCode, xErrorCode)

    companion object {
        private fun buildRateLimitMessage(op: String, resetAtEpochMs: Long): String {
            val remainingSec = ((resetAtEpochMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(1L)
            val mins = remainingSec / 60
            val secs = remainingSec % 60
            val wait = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
            return "X rate limit reached for $op. Try again in $wait."
        }
    }
}

/**
 * Classifies raw X HTTP/GraphQL responses into exact [XApiException] variants or returns `null`
 * when the response is valid and usable.
 */
object XErrorClassifier {
    private val featureMissingRegex = Regex(
        """features cannot be null:\s*([a-zA-Z0-9_,\s-]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun classifyResponse(
        operationName: String,
        httpCode: Int,
        body: String,
        headers: Headers? = null,
        requireUsableData: Boolean = false,
    ): XApiException? {
        if (httpCode == 429) {
            val resetMs = parseResetHeaderMs(headers) ?: (System.currentTimeMillis() + 120_000L)
            return XApiException.RateLimited(operationName, resetMs, httpCode)
        }

        val json = runCatching { if (body.isNotBlank() && body.trimStart().startsWith("{")) JSONObject(body) else null }.getOrNull()
        val errors = json?.optJSONArray("errors")
        var firstCode: Int? = null
        var firstMsg = ""
        val missingFlags = LinkedHashSet<String>()

        if (errors != null) {
            for (i in 0 until errors.length()) {
                val err = errors.optJSONObject(i) ?: continue
                val code = if (err.has("code")) err.optInt("code", -1).takeIf { it >= 0 } else null
                val msg = err.optString("message")
                if (firstCode == null && code != null) firstCode = code
                if (firstMsg.isBlank() && msg.isNotBlank()) firstMsg = msg

                // Code 336 or feature-flag validation error
                if (code == 336 || msg.contains("features cannot be null", ignoreCase = true)) {
                    featureMissingRegex.find(msg)?.groupValues?.getOrNull(1)
                        ?.split(',')
                        ?.map { it.trim().trim('.', '"', '\'') }
                        ?.filter { it.isNotBlank() }
                        ?.forEach { missingFlags.add(it) }
                }
            }
        }

        if (missingFlags.isNotEmpty()) {
            return XApiException.MissingFeatureFlags(operationName, missingFlags, httpCode)
        }

        // Idempotent mutation responses where X confirms the desired state is already applied
        if (isIdempotentAlreadyApplied(operationName, firstCode, firstMsg)) {
            return null
        }

        // Rate-limit reported inside HTTP 200 GraphQL error body (code 88)
        if (firstCode == 88) {
            val resetMs = parseResetHeaderMs(headers) ?: (System.currentTimeMillis() + 120_000L)
            return XApiException.RateLimited(operationName, resetMs, httpCode)
        }

        // CSRF token rotated (HTTP 403 code 353 or "Could not authenticate you" / csrf header mismatch)
        if (httpCode == 403 && (firstCode == 353 || firstMsg.contains("csrf", ignoreCase = true))) {
            return XApiException.CsrfMismatch(firstMsg.ifBlank { "X CSRF token mismatch" }, httpCode)
        }

        // Account challenge / locked (Code 326) -> guide user to in-app XWebScreen to complete verification
        if (firstCode == 326) {
            return XApiException.AuthOrChallengeError(
                message = "X requires a quick account verification check. Open X Web in-app to complete it.",
                httpCode = httpCode,
                xErrorCode = 326,
                isChallengeLocked = true,
            )
        }

        // Session expired / invalid auth
        if (httpCode == 401 || firstCode in setOf(32, 64, 89, 239)) {
            return XApiException.AuthOrChallengeError(
                message = firstMsg.ifBlank { "Your X session expired. Please sign in again." },
                httpCode = httpCode,
                xErrorCode = firstCode,
                isChallengeLocked = false,
            )
        }

        if (httpCode == 403) {
            return XApiException.AuthOrChallengeError(
                message = firstMsg.ifBlank { "Access denied by X (HTTP 403)." },
                httpCode = httpCode,
                xErrorCode = firstCode,
                isChallengeLocked = firstMsg.contains("locked", ignoreCase = true) ||
                    firstMsg.contains("challenge", ignoreCase = true),
            )
        }

        if (httpCode == 404) {
            return XApiException.NotFoundOrInvalidTxId(operationName, httpCode)
        }

        if (httpCode in 500..599 || firstCode == 130 || firstCode == 131 ||
            firstMsg.contains("LoadShed", ignoreCase = true) ||
            firstMsg.contains("Over capacity", ignoreCase = true)
        ) {
            return XApiException.TransientServerError(
                message = firstMsg.ifBlank { "X is temporarily overloaded (HTTP $httpCode)." },
                httpCode = httpCode,
                xErrorCode = firstCode,
            )
        }

        if (httpCode !in 200..299) {
            return XApiException.GraphqlError(
                message = firstMsg.ifBlank { "X returned HTTP $httpCode for $operationName" },
                httpCode = httpCode,
                xErrorCode = firstCode,
            )
        }

        // HTTP 200: check if GraphQL returned errors with no usable payload (e.g. {"data":{"user":{"result":{"timeline_v2":{}}}},"errors":[...]})
        if (json != null && firstMsg.isNotBlank()) {
            val dataObj = json.optJSONObject("data")
            val hasUsableData = hasMeaningfulGraphqlPayload(dataObj)
            val isSchemaError = firstMsg.contains("Unknown argument", ignoreCase = true) ||
                firstMsg.contains("Cannot query field", ignoreCase = true) ||
                firstMsg.contains("Query: Unspecified", ignoreCase = true) ||
                firstMsg.contains("Variable", ignoreCase = true)
            if (!hasUsableData && (requireUsableData || isSchemaError)) {
                return XApiException.GraphqlError(firstMsg, httpCode, firstCode)
            }
        }
        return null
    }

    /**
     * Returns true when X reports that the requested mutation state is already in effect
     * (e.g., code 139 already favorited, code 327 already retweeted, or already bookmarked).
     */
    internal fun isIdempotentAlreadyApplied(
        operationName: String,
        errorCode: Int?,
        errorMessage: String,
    ): Boolean {
        val op = operationName.lowercase()
        val msg = errorMessage.lowercase()
        return when {
            op == "favoritetweet" && (errorCode == 139 || msg.contains("already favorited")) -> true
            op == "createretweet" && (errorCode == 327 || msg.contains("already retweeted")) -> true
            op == "createbookmark" && (msg.contains("already bookmarked") || msg.contains("already exists")) -> true
            op == "deletebookmark" && (msg.contains("not bookmarked") || msg.contains("does not exist")) -> true
            op == "joincommunity" && msg.contains("already a member") -> true
            else -> false
        }
    }

    /**
     * Returns true when a GraphQL `data` object actually contains populated instructions,
     * concrete entity data, or non-blank scalar mutation confirmations (e.g. `"tweet_bookmark_put": "Done"`)
     * rather than nested empty `{}` containers next to `errors`.
     */
    internal fun hasMeaningfulGraphqlPayload(obj: JSONObject?, depth: Int = 0): Boolean {
        if (obj == null || obj.length() == 0 || depth > 10) return false
        val instructions = obj.optJSONArray("instructions")
        if (instructions != null && instructions.length() > 0) return true
        if (obj.optString("rest_id").isNotBlank() && (obj.has("legacy") || obj.has("core"))) return true
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "__typename") continue
            val v = obj.opt(k)
            when (v) {
                is JSONObject -> if (hasMeaningfulGraphqlPayload(v, depth + 1)) return true
                is org.json.JSONArray -> if (v.length() > 0) return true
                is String -> if (v.isNotBlank()) return true
                is Boolean, is Number -> return true
            }
        }
        return false
    }

    fun parseResetHeaderMs(headers: Headers?): Long? {
        val raw = headers?.get("x-rate-limit-reset")?.toLongOrNull() ?: return null
        return if (raw > 10_000_000_000L) raw else raw * 1000L
    }
}

/**
 * Per-(account, operation) rate-limit window tracker so exhausted endpoints short-circuit in 0ms
 * without hammering X until `x-rate-limit-reset`.
 */
class XRateLimitTracker(private val clock: () -> Long = System::currentTimeMillis) {
    private val blockedUntil = ConcurrentHashMap<String, Long>()
    private val remainingMap = ConcurrentHashMap<String, Int>()

    private fun key(accountId: String, op: String) = "${accountId.lowercase()}:$op"

    fun getBlockedUntilEpochMs(accountId: String, operationName: String): Long? {
        val k = key(accountId, operationName)
        val until = blockedUntil[k] ?: return null
        if (clock() >= until) {
            blockedUntil.remove(k)
            return null
        }
        return until
    }

    fun recordResponseHeaders(accountId: String, operationName: String, headers: Headers) {
        val k = key(accountId, operationName)
        val remaining = headers["x-rate-limit-remaining"]?.toIntOrNull()
        if (remaining != null) {
            remainingMap[k] = remaining
            if (remaining <= 0) {
                val resetMs = XErrorClassifier.parseResetHeaderMs(headers) ?: (clock() + 60_000L)
                blockedUntil[k] = resetMs
            }
        }
    }

    fun markExhausted(accountId: String, operationName: String, resetAtEpochMs: Long) {
        val k = key(accountId, operationName)
        blockedUntil[k] = resetAtEpochMs.coerceAtLeast(clock() + 10_000L)
        remainingMap[k] = 0
    }

    fun clearForAccount(accountId: String) {
        val prefix = "${accountId.lowercase()}:"
        blockedUntil.keys.removeIf { it.startsWith(prefix) }
        remainingMap.keys.removeIf { it.startsWith(prefix) }
    }

    fun activeLimitsSnapshot(): Map<String, Long> {
        val now = clock()
        return blockedUntil.filterValues { it > now }
    }
}
