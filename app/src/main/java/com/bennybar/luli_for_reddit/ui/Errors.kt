@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.bennybar.luli_for_reddit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.Analytics
import com.bennybar.luli_for_reddit.core.net.XApiException
import java.io.IOException
import java.util.concurrent.CancellationException

/** Turns raw X / network exceptions into friendly, actionable copy. */
fun friendlyError(e: Any?): String {
    if (e is RuntimeException && e !is CancellationException && e !is XApiException) Analytics.nonFatal(e)
    if (e is XApiException) {
        return when (e) {
            is XApiException.AuthOrChallengeError ->
                if (e.isChallengeLocked) "X requested a quick verification check. Open X Web to confirm."
                else (e.message ?: "Your X session expired. Sign in again to continue.")
            is XApiException.RateLimited -> e.message ?: rateLimited()
            is XApiException.NotFoundOrInvalidTxId -> "X updated this endpoint or the post was removed. Pull to refresh to sync."
            is XApiException.MissingFeatureFlags -> "X updated GraphQL flags. Pull to refresh to retry."
            is XApiException.CsrfMismatch -> "Session token refreshed. Please try again."
            is XApiException.TransientServerError -> "X is having trouble right now. Try again shortly."
            is XApiException.GraphqlError -> e.message ?: "Something went wrong talking to X."
        }
    }
    if (e is IOException) return "You appear to be offline. Check your connection and try again."
    val s = (if (e is Throwable) e.message ?: e.toString() else e.toString()).removePrefix("Exception: ")
    val lower = s.lowercase()
    return when {
        "socket" in lower || "connection" in lower || "unable to resolve host" in lower ->
            "You appear to be offline. Check your connection and try again."
        "401" in lower -> "Your X session expired. Sign in again to continue."
        "403" in lower -> "You don't have permission to view or do that."
        "404" in lower -> "Not found — this post or account may have been removed."
        "429" in lower -> rateLimited()
        "500" in lower || "502" in lower || "503" in lower -> "X is having trouble right now. Try again shortly."
        else -> s
    }
}

fun isChallengeError(e: Any?): Boolean = (e as? XApiException.AuthOrChallengeError)?.isChallengeLocked == true
fun isSessionExpiredError(e: Any?): Boolean = (e as? XApiException.AuthOrChallengeError)?.isChallengeLocked == false

private fun rateLimited(): String {
    val left = runCatching { app.rateLimit.value?.secondsLeft() }.getOrNull() ?: 0
    return when {
        left <= 0 -> "X is rate-limiting right now. Try again in a moment."
        left < 60 -> "X is rate-limiting. Try again in ${left}s."
        else -> "X is rate-limiting. Try again in about ${(left + 59) / 60} min."
    }
}

/** Consistent empty / error state with optional primary retry and secondary action (e.g. Open X Web). */
@Composable
fun ErrorView(
    message: Any?,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null,
    icon: ImageVector = Icons.Rounded.CloudOff,
    retryLabel: String = "Retry",
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(
            if (message is String) message else friendlyError(message),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyMedium,
        )
        if (onRetry != null || (secondaryLabel != null && onSecondary != null)) {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onRetry != null) {
                    FilledTonalButton(
                        onClick = onRetry,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.testTag("error_retry_button"),
                    ) { Text(retryLabel) }
                }
                if (secondaryLabel != null && onSecondary != null) {
                    OutlinedButton(
                        onClick = onSecondary,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.testTag("error_secondary_button"),
                    ) { Text(secondaryLabel) }
                }
            }
        }
    }
}
