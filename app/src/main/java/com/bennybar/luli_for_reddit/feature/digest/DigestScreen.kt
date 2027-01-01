package com.bennybar.luli_for_reddit.feature.digest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.ExpressiveEmptyState
import com.bennybar.luli_for_reddit.feature.feed.TweetCard
import com.bennybar.luli_for_reddit.feature.feed.tweetContentType
import com.bennybar.luli_for_reddit.feature.markdown.RedditMarkdown
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.ErrorView
import kotlinx.coroutines.launch

@Composable
fun DigestScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val snapshot by app.digest.snapshot.collectAsStateWithLifecycle()
    val loading by app.digest.loading.collectAsStateWithLifecycle()
    val error by app.digest.error.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()

    val visibleTweets = remember(snapshot.topTweets, overrides) {
        snapshot.topTweets.mapNotNull { raw ->
            val ov = overrides[raw.id]
            if (ov?.deleted == true) null else app.tweetOverrides.applySingle(raw, ov)
        }
    }

    LaunchedEffect(Unit) {
        if (snapshot.topTweets.isEmpty() && !loading) {
            app.digest.generate()
        }
    }

    Scaffold(
        topBar = {
            BloomTopBar(
                title = "Daily Digest",
                actions = {
                    IconButton(
                        enabled = !loading,
                        onClick = { scope.launch { app.digest.generate() } },
                        modifier = Modifier.testTag("digest_refresh_button"),
                    ) {
                        Icon(Icons.Rounded.Refresh, "Refresh digest")
                    }
                },
            )
        },
    ) { pad ->
        when {
            loading && visibleTweets.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("Curating your X Daily Digest…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            error != null && visibleTweets.isEmpty() -> ErrorView(error, Modifier.padding(pad), onRetry = { scope.launch { app.digest.generate() } })
            visibleTweets.isEmpty() && snapshot.aiBriefing.isNullOrBlank() -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                ExpressiveEmptyState(
                    icon = Icons.Rounded.Newspaper,
                    title = "No posts for today's digest",
                    subtitle = "Follow accounts or pin Lists to curate your Daily Digest.",
                    actionLabel = "Refresh Digest",
                    onAction = { scope.launch { app.digest.generate() } },
                    actionTestTag = "digest_empty_refresh",
                )
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().padding(pad),
            ) {
                if (!snapshot.aiBriefing.isNullOrBlank()) {
                    item(key = "ai_briefing", contentType = "digest_briefing") {
                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                                    Text("AI Briefing", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }
                                RedditMarkdown(snapshot.aiBriefing!!, onLinkClick = { nav.openLink(it) })
                            }
                        }
                    }
                }
                item(key = "top_header", contentType = "section_header") {
                    Text(
                        "Top Posts from Your Timeline & Lists",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                    )
                }
                items(
                    items = visibleTweets,
                    key = { it.id },
                    contentType = { tweetContentType(it) },
                ) { tweet ->
                    TweetCard(
                        tweet = tweet,
                        settingsOverride = settings,
                        effectiveTweetOverride = tweet,
                    )
                }
                item(key = "digest_spacer", contentType = "spacer") { Spacer(Modifier.height(16.dp)) }
            }
        }
    }
}
