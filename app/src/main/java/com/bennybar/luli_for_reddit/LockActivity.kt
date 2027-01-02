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
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.ui.theme.IlayTheme

/** Asks for the phone's fingerprint, face or PIN; [onResult] says whether it was given. */
fun Activity.askToUnlock(
    title: String,
    signal: CancellationSignal = CancellationSignal(),
    onResult: (Boolean) -> Unit,
): CancellationSignal {
    try {
        BiometricPrompt.Builder(this)
            .setTitle(title)
            .setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL)
            .build()
            .authenticate(
                signal, mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) = onResult(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = onResult(false)
                },
            )
    } catch (_: SecurityException) {
        onResult(false)
    } catch (_: IllegalStateException) {
        onResult(false)
    } catch (_: IllegalArgumentException) {
        onResult(false)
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
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    ) {
                        Icon(Icons.Rounded.Lock, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
                        Text("Ilay is locked", style = MaterialTheme.typography.titleLarge)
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
        promptSignal?.cancel()
        val signal = CancellationSignal()
        promptSignal = signal
        askToUnlock("Unlock Ilay", signal) { ok ->
            if (promptSignal === signal) promptSignal = null
            if (ok) {
                AppLock.unlock()
                app.media.inlinePlayer.appUnlocked()
                finish()
            }
        }
    }
}
