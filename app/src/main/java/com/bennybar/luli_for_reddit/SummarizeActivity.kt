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
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.xUrlInText
import com.bennybar.luli_for_reddit.feature.post.SharedSummarySheet
import com.bennybar.luli_for_reddit.ui.theme.IlayTheme
import kotlinx.coroutines.flow.MutableStateFlow

/** "Summarize with Ilay" in the Android share sheet for X links. */
class SummarizeActivity : ComponentActivity() {
    private val sharedLink = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        sharedLink.value = xUrlInText(intent.getStringExtra(Intent.EXTRA_TEXT))
        setContent {
            val settings by app.settings.state.collectAsStateWithLifecycle()
            val link by sharedLink.collectAsStateWithLifecycle()
            LaunchedEffect(settings.appLock) { setRecentsScreenshotEnabled(!settings.appLock) }
            IlayTheme(settings) {
                SharedSummarySheet(
                    link = link,
                    onOpen = { tweet ->
                        if (XDeepLinks.isSafeExternalUrl(tweet.permalink)) {
                            startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(tweet.permalink), this, IlayActivity::class.java),
                            )
                        }
                        finish()
                    },
                    done = ::finish,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        sharedLink.value = xUrlInText(intent.getStringExtra(Intent.EXTRA_TEXT))
    }

    override fun onStart() {
        super.onStart()
        val locked = AppLock.locked
        findViewById<View>(android.R.id.content).visibility = if (locked) View.INVISIBLE else View.VISIBLE
        if (locked) {
            startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    override fun onResume() {
        super.onResume()
        findViewById<View>(android.R.id.content).visibility = if (AppLock.locked) View.INVISIBLE else View.VISIBLE
    }
}
