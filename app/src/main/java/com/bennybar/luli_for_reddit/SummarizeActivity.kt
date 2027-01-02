package com.bennybar.luli_for_reddit

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.xUrlInText
import com.bennybar.luli_for_reddit.feature.post.SharedSummarySheet
import com.bennybar.luli_for_reddit.ui.theme.IlayTheme
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.URI

/** Resolves a safe internal X permalink to open in [IlayActivity], falling back to canonical status URL. */
internal fun resolveSafeSummarizeOpenUrl(permalink: String?, tweetId: String): String? {
    val cleaned = LinkUtils.cleanUrl(permalink)
    if (XDeepLinks.isSafeHttpUrl(cleaned)) {
        val host = runCatching { URI(cleaned).host }.getOrNull()
        if (XDeepLinks.isXHost(host)) return cleaned
    }
    val numericId = tweetId.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
    return "https://x.com/i/status/$numericId"
}

/** "Summarize with Ilay" in the Android share sheet for X links. */
class SummarizeActivity : ComponentActivity() {
    private val sharedLink = MutableStateFlow<String?>(null)
    private val lockGateActive = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        lockGateActive.value = AppLock.locked
        sharedLink.value = extractSharedLink(intent)
        setContent {
            val settings by app.settings.state.collectAsStateWithLifecycle()
            val link by sharedLink.collectAsStateWithLifecycle()
            val locked by lockGateActive.collectAsStateWithLifecycle()
            val unlockTick by AppLock.unlockEvents.collectAsStateWithLifecycle()
            val unlocked = !locked && !AppLock.locked && unlockTick >= 0
            LaunchedEffect(settings.appLock) { setRecentsScreenshotEnabled(!settings.appLock) }
            IlayTheme(settings) {
                if (unlocked) {
                    SharedSummarySheet(
                        link = link,
                        onOpen = { tweet ->
                            val targetUrl = resolveSafeSummarizeOpenUrl(tweet.permalink, tweet.id)
                            if (targetUrl != null) {
                                startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl), this, IlayActivity::class.java),
                                )
                            }
                            finish()
                        },
                        done = ::finish,
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedLink.value = extractSharedLink(intent)
    }

    override fun onStart() {
        super.onStart()
        val locked = AppLock.locked
        lockGateActive.value = locked
        findViewById<View>(android.R.id.content).visibility = if (locked) View.INVISIBLE else View.VISIBLE
        if (locked) {
            startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    override fun onResume() {
        super.onResume()
        val locked = AppLock.locked
        lockGateActive.value = locked
        findViewById<View>(android.R.id.content).visibility = if (locked) View.INVISIBLE else View.VISIBLE
    }

    private fun extractSharedLink(intent: Intent?): String? {
        intent ?: return null
        return xUrlInText(intent.getStringExtra(Intent.EXTRA_TEXT))
            ?: xUrlInText(intent.getStringExtra(Intent.EXTRA_SUBJECT))
    }
}
