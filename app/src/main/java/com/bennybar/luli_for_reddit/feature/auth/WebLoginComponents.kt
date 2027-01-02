package com.bennybar.luli_for_reddit.feature.auth

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.HydrationProbeSnapshot
import com.bennybar.luli_for_reddit.core.net.XWebViewSupport

/** Returns true only when a WebView callback originates from the currently mounted WebView instance. */
internal fun shouldAcceptWebLoginCallback(
    callbackViewIdentity: Int?,
    activeViewIdentity: Int?,
): Boolean = callbackViewIdentity != null && activeViewIdentity != null && callbackViewIdentity == activeViewIdentity

/**
 * Returns true when aborting an "Add X Account" flow (`clearFirst = true`) must restore the
 * currently signed-in account's WebView cookies that were cleared upon opening the screen.
 */
internal fun shouldRestoreActiveWebCookiesOnExit(
    clearFirst: Boolean,
    loginSucceeded: Boolean,
    activeAccountCookieHeader: String?,
): Boolean = clearFirst && !loginSucceeded && !activeAccountCookieHeader.isNullOrBlank()

@Composable
internal fun WebLoginControlStrip(
    useDesktopMode: Boolean,
    diagnosticsActive: Boolean,
    hasWarning: Boolean,
    controlsEnabled: Boolean,
    onToggleDesktop: () -> Unit,
    onVerifySession: () -> Unit,
    onToggleDiagnostics: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = useDesktopMode,
                enabled = controlsEnabled,
                onClick = onToggleDesktop,
                label = { Text(if (useDesktopMode) "Desktop" else "Mobile") },
                leadingIcon = {
                    Icon(
                        imageVector = if (useDesktopMode) Icons.Rounded.DesktopWindows else Icons.Rounded.Smartphone,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("web_login_desktop_toggle"),
            )

            AssistChip(
                enabled = controlsEnabled,
                onClick = onVerifySession,
                label = { Text("Verify Session") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("web_login_verify_session"),
            )

            FilterChip(
                selected = diagnosticsActive,
                onClick = onToggleDiagnostics,
                label = { Text(if (hasWarning) "Issue Detected" else "Diagnostics") },
                leadingIcon = {
                    Icon(
                        imageVector = if (hasWarning) Icons.Rounded.WarningAmber else Icons.Rounded.BugReport,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("web_login_diagnostics_toggle"),
            )
        }
    }
}

@Composable
internal fun WebLoginDiagnosticsCard(
    chromiumVersion: String,
    useDesktopMode: Boolean,
    useSoftwareLayer: Boolean,
    isEmulator: Boolean,
    currentUrl: String,
    loadProgress: Int,
    hydrated: Boolean,
    stallDetected: Boolean,
    probeSnapshot: HydrationProbeSnapshot?,
    lastError: String?,
    consoleErrors: List<String>,
    targetUrl: String,
    controlsEnabled: Boolean,
    onDismiss: () -> Unit,
    onTryAlternateMode: () -> Unit,
    onToggleSoftwareLayer: () -> Unit,
    onResetAlternateUrl: () -> Unit,
    onSwitchToImport: () -> Unit,
) {
    val isErrorState = lastError != null
    val containerColor = if (isErrorState) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = if (isErrorState) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag("web_login_diagnostics_card"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = when {
                        isErrorState -> Icons.Rounded.ErrorOutline
                        stallDetected -> Icons.Rounded.WarningAmber
                        else -> Icons.Rounded.BugReport
                    },
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = when {
                        isErrorState -> "Sign-in page error"
                        stallDetected -> "X.com is still on the logo screen"
                        else -> "WebView sign-in diagnostics"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("web_login_diagnostics_dismiss"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Hide diagnostics",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            if (lastError != null) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (stallDetected) {
                Text(
                    text = "The X login script has not rendered form inputs yet. Try Desktop mode, reset to /login, or use Import Cookies.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.85f),
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val modeTag = if (useDesktopMode) "Desktop UA" else "Mobile UA"
                    val layerTag = if (useSoftwareLayer) " • Software layer" else ""
                    val envTag = if (isEmulator) " • Emulator" else ""
                    Text(
                        text = "Engine: Chromium $chromiumVersion • $modeTag$layerTag$envTag",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val domStatus = when {
                        hydrated -> "Mounted (${probeSnapshot?.inputCount ?: 0} inputs, ${probeSnapshot?.interactiveCount ?: 0} controls)"
                        stallDetected -> "Logo splash only (${probeSnapshot?.scriptCount ?: 0} scripts, state=${probeSnapshot?.readyState ?: "?"})"
                        else -> "Loading ($loadProgress%)"
                    }
                    Text(
                        text = "DOM: $domStatus",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "URL: ${XWebViewSupport.sanitizeUrlForDisplay(currentUrl)}",
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (consoleErrors.isNotEmpty()) {
                        Text(
                            text = "JS Error: ${consoleErrors.last()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledTonalButton(
                    enabled = controlsEnabled,
                    onClick = onTryAlternateMode,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_try_alt_mode"),
                ) {
                    Text(if (useDesktopMode) "Try Mobile" else "Try Desktop")
                }

                OutlinedButton(
                    enabled = controlsEnabled,
                    onClick = onResetAlternateUrl,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_reset_alt_url"),
                ) {
                    Text(if (targetUrl == XConstants.LOGIN_URL) "Reset & Try /login" else "Reset & Reload")
                }

                OutlinedButton(
                    enabled = controlsEnabled,
                    onClick = onToggleSoftwareLayer,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_toggle_sw_layer"),
                ) {
                    Text(if (useSoftwareLayer) "Standard Render" else "Safe SW Render")
                }

                TextButton(
                    enabled = controlsEnabled,
                    onClick = onSwitchToImport,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("web_login_switch_import"),
                ) {
                    Text("Import Cookies")
                }
            }
        }
    }
}

@Composable
internal fun ImportCookiesForm(
    rawCookieInput: String,
    authTokenInput: String,
    ct0Input: String,
    importError: String?,
    signingIn: Boolean,
    onRawCookieChange: (String) -> Unit,
    onAuthTokenChange: (String) -> Unit,
    onCt0Change: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    var showTokens by remember { mutableStateOf(false) }
    val tokenKeyboard = remember {
        KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Password,
        )
    }
    val tokenTransformation = if (showTokens) VisualTransformation.None else PasswordVisualTransformation()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            "Paste your browser's full Cookie header from x.com, or enter auth_token and ct0 below. All credentials are stored encrypted on this device.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        OutlinedTextField(
            value = rawCookieInput,
            onValueChange = onRawCookieChange,
            label = { Text("Full Cookie header (optional)") },
            placeholder = { Text("auth_token=...; ct0=...; twid=u%3D...") },
            keyboardOptions = tokenKeyboard,
            minLines = 3,
            maxLines = 5,
            enabled = !signingIn,
            modifier = Modifier.fillMaxWidth().testTag("import_cookie_header_field"),
        )

        OutlinedTextField(
            value = authTokenInput,
            onValueChange = onAuthTokenChange,
            label = { Text("auth_token") },
            singleLine = true,
            enabled = !signingIn,
            keyboardOptions = tokenKeyboard,
            visualTransformation = tokenTransformation,
            trailingIcon = {
                IconButton(
                    onClick = { showTokens = !showTokens },
                    modifier = Modifier.testTag("import_tokens_visibility_toggle"),
                ) {
                    Icon(
                        imageVector = if (showTokens) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        contentDescription = if (showTokens) "Hide tokens" else "Show tokens",
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("import_auth_token_field"),
        )

        OutlinedTextField(
            value = ct0Input,
            onValueChange = onCt0Change,
            label = { Text("ct0 (CSRF token)") },
            singleLine = true,
            enabled = !signingIn,
            keyboardOptions = tokenKeyboard,
            visualTransformation = tokenTransformation,
            modifier = Modifier.fillMaxWidth().testTag("import_ct0_field"),
        )

        if (!importError.isNullOrBlank()) {
            Text(
                importError,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Spacer(Modifier.height(4.dp))

        Button(
            enabled = !signingIn,
            onClick = onSubmit,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .testTag("import_cookies_submit"),
        ) {
            Text("Verify & Sign In")
        }
    }
}
