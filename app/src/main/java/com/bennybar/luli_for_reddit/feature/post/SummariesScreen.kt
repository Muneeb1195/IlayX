package com.bennybar.luli_for_reddit.feature.post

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
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.formatSavedEntryAuthor
import com.bennybar.luli_for_reddit.feature.markdown.RedditMarkdown
import com.bennybar.luli_for_reddit.nav.LocalNavigator

@Composable
fun SummariesScreen() {
    val summaries by app.summaries.entries.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    var showClearDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BloomTopBar(
                title = "AI Summaries",
                actions = {
                    if (summaries.isNotEmpty()) {
                        IconButton(
                            onClick = { showClearDialog = true },
                            modifier = Modifier.testTag("clear_summaries_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, "Clear all summaries")
                        }
                    }
                },
            )
        },
    ) { pad ->
        if (summaries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Summaries you generate appear here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().padding(pad),
            ) {
                items(summaries, key = { it.tweetId }, contentType = { "summary_card" }) { entry ->
                    val authorLabel = formatSavedEntryAuthor("", entry.authorHandle)
                    val headerText = if (entry.styleName.isNotBlank()) "$authorLabel · ${entry.styleName}" else authorLabel
                    Surface(
                        onClick = { nav.openTweetId(entry.tweetId, entry.authorHandle) },
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier
                            .animateItem()
                            .fillMaxWidth()
                            .testTag("summary_card_${entry.tweetId}"),
                    ) {
                        Row(
                            Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    headerText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(4.dp))
                                RedditMarkdown(
                                    text = entry.summary,
                                    maxLines = 4,
                                    onLinkClick = { nav.openLink(it) },
                                )
                                if (entry.savedAt > 0L) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        relativeTime(entry.savedAt / 1000.0),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    app.summaries.delete(entry.tweetId)
                                    nav.showSnackbar(
                                        message = "Summary deleted",
                                        actionLabel = "Undo",
                                    ) { app.summaries.add(entry) }
                                },
                                modifier = Modifier.testTag("summary_delete_${entry.tweetId}"),
                            ) {
                                Icon(
                                    Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete summary",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear all AI summaries?") },
            text = { Text("This deletes all ${summaries.size} saved summaries from your device.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        app.summaries.clearAll()
                        nav.showSnackbar("Summaries cleared")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_clear_summaries"),
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            },
        )
    }
}
