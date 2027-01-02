package com.bennybar.luli_for_reddit

import android.app.Activity
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.ui.theme.IlayTheme

/** Asks for the phone's fingerprint, face or PIN; [onResult] says whether it was given. */
fun Activity.askToUnlock(
    title: String,
    signal: CancellationSignal = CancellationSignal(),
    onErrorMessage: (String?) -> Unit = {},
    onResult: (Boolean) -> Unit,
): CancellationSignal {
    fun deliver(ok: Boolean, err: String? = null) {
        if (isFinishing || isDestroyed) return
        if (!ok) onErrorMessage(err)
        onResult(ok)
    }
    try {
        BiometricPrompt.Builder(this)
            .setTitle(title)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(
                signal, mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = deliver(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        val msg = when (errorCode) {
                            BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
                            BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                            -> "Authentication cancelled. Tap Unlock to try again."
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
                            BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
                            -> "Too many attempts. Use your device PIN or wait a moment."
                            else -> errString?.toString()?.takeIf { it.isNotBlank() }
                                ?: "Could not verify identity. Tap Unlock to retry."
                        }
                        deliver(false, msg)
                    }
                },
            )
    } catch (_: SecurityException) {
        deliver(false, "Biometric authentication is unavailable on this device.")
    } catch (_: IllegalStateException) {
        deliver(false, "Biometric prompt could not be opened. Tap Unlock to retry.")
    } catch (_: IllegalArgumentException) {
        deliver(false, "Device lock is not configured.")
    }
    return signal
}

/**
 * Settings › App lock's screen: an activity of its own over [IlayActivity], so it also covers
 * its sheets, dialogs and media viewers, which are windows of their own.
 */
class LockActivity : ComponentActivity() {
    // Asked once each time it comes up; after Cancel, by the button.
    private var asked = false
    private var promptSignal: CancellationSignal? = null
    private var statusMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setRecentsScreenshotEnabled(false)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        // Back leaves Ilay: never to what's underneath.
        onBackPressedDispatcher.addCallback(this) { moveTaskToBack(true) }
        setContent {
            val settings by app.settings.state.collectAsStateWithLifecycle()
            IlayTheme(settings) {
                Surface(Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .safeDrawingPadding()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    ) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = "Locked",
                            modifier = Modifier.size(48.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text("Ilay is locked", style = MaterialTheme.typography.titleLarge)
                        statusMessage?.let { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.testTag("app_lock_status_text"),
                            )
                        }
                        Button(
                            onClick = ::ask,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("app_lock_unlock_button"),
                        ) { Text("Unlock") }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Unlocked meanwhile in another of Ilay's windows, or the phone's screen lock was removed.
        if (!AppLock.locked) return finish()
        if (!asked) ask()
    }

    override fun onStop() {
        super.onStop()
        promptSignal?.cancel()
        promptSignal = null
        asked = false
    }

    override fun onDestroy() {
        promptSignal?.cancel()
        promptSignal = null
        super.onDestroy()
    }

    private fun ask() {
        asked = true
        statusMessage = null
        promptSignal?.cancel()
        val signal = CancellationSignal()
        promptSignal = signal
        askToUnlock(
            title = "Unlock Ilay",
            signal = signal,
            onErrorMessage = { statusMessage = it },
        ) { ok ->
            if (promptSignal === signal) promptSignal = null
            if (ok) {
                AppLock.unlock()
                app.media.inlinePlayer.appUnlocked()
                finish()
            }
        }
    }
}
