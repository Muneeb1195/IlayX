package com.bennybar.luli_for_reddit.feature.feed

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import kotlinx.coroutines.launch

@Composable
fun BookmarksScreen() {
    val controller = remember { app.feed.bookmarks() }
    val state by controller.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val contentFilters by app.contentFilters.state.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var filterQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }

    val listState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState("bookmarks:all", itemCount = state.tweets.size)
    val collapsing = rememberPageHeader(listState)
    Scaffold(
        topBar = { BloomTopBar("Bookmarks", collapsing = collapsing) },
        modifier = Modifier.collapsingHeader(collapsing),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (state.tweets.isNotEmpty() || filterQuery.isNotBlank()) {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = { Text("Filter loaded bookmarks…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (filterQuery.isNotBlank()) {
                        {
                            IconButton(onClick = { filterQuery = "" }) {
                                Icon(Icons.Rounded.Close, "Clear filter")
                            }
                        }
                    } else null,
                    singleLine = true,
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .testTag("bookmarks_filter_input"),
                )
            }
            val needle = filterQuery.trim().lowercase()
            if (needle.isNotBlank()) {
                val filtered = remember(state.tweets, overrides, contentFilters, needle) {
                    state.tweets.mapNotNull { raw ->
                        val ov = overrides[raw.id]
                        if (ov?.deleted == true || ov?.isBookmarked == false) return@mapNotNull null
                        if (contentFilters.hides(raw)) return@mapNotNull null
                        val applied = app.tweetOverrides.applySingle(raw, ov)
                        val matches = applied.text.lowercase().contains(needle) ||
                            applied.author.handle.lowercase().contains(needle) ||
                            applied.author.displayName.lowercase().contains(needle)
                        if (matches) applied else null
                    }
                }
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No bookmarks match \"$filterQuery\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    val filteredListState = rememberLazyListState()
                    LazyColumn(
                        state = filteredListState,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            items = filtered,
                            key = { it.id },
                            contentType = { tweetContentType(it) },
                        ) { tweet ->
                            Box(Modifier.animateItem()) {
                                TweetCard(
                                    tweet = tweet,
                                    settingsOverride = settings,
                                    effectiveTweetOverride = tweet,
                                )
                            }
                        }
                    }
                }
            } else {
                TweetListView(
                    controller = controller,
                    listState = listState,
                    emptyMessage = "No bookmarked posts yet.",
                )
            }
        }
    }
}

@Composable
fun HistoryScreen() {
    val entries by app.history.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    var showClearDialog by remember { mutableStateOf(false) }
    val listState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState("history", itemCount = entries.size)
    val collapsing = rememberPageHeader(listState)
    Scaffold(
        topBar = {
            BloomTopBar(
                title = "Reading History",
                collapsing = collapsing,
                actions = {
                    if (entries.isNotEmpty()) {
                        IconButton(
                            onClick = { showClearDialog = true },
                            modifier = Modifier.testTag("clear_history_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, "Clear history")
                        }
                    }
                },
            )
        },
        modifier = Modifier.collapsingHeader(collapsing),
    ) { pad ->
        if (entries.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("Posts you open will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().padding(pad),
            ) {
                items(entries, key = { it.id }, contentType = { "saved_entry" }) { entry ->
                    Box(Modifier.animateItem()) {
                        SavedEntryCard(
                            handle = entry.authorHandle,
                            displayName = entry.authorName,
                            snippet = entry.textSnippet,
                            timestampMs = entry.viewedAt,
                            tag = "history_card_${entry.id}",
                            onClick = { nav.openTweetId(entry.id, entry.authorHandle) },
                        )
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear reading history?") },
            text = { Text("This removes all ${entries.size} recently viewed posts from your device.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        app.history.clear()
                        nav.showSnackbar("History cleared")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_clear_history"),
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
fun OfflineScreen() {
    val saved by app.offline.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var showClearDialog by remember { mutableStateOf(false) }
    val listState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState("offline", itemCount = saved.size)
    val collapsing = rememberPageHeader(listState)
    Scaffold(
        topBar = {
            BloomTopBar(
                title = "Saved Offline",
                collapsing = collapsing,
                actions = {
                    if (saved.isNotEmpty()) {
                        IconButton(
                            onClick = { showClearDialog = true },
                            modifier = Modifier.testTag("clear_offline_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, "Clear offline posts")
                        }
                    }
                },
            )
        },
        modifier = Modifier.collapsingHeader(collapsing),
    ) { pad ->
        if (saved.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text(
                    "Save threads from any post's ⋯ menu to read offline.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().padding(pad),
            ) {
                items(saved, key = { it.id }, contentType = { "saved_entry" }) { entry ->
                    Box(Modifier.animateItem()) {
                        SavedEntryCard(
                            handle = entry.authorHandle,
                            displayName = "",
                            snippet = entry.title,
                            timestampMs = entry.savedAt,
                            tag = "offline_card_${entry.id}",
                            onClick = { nav.openTweetId(entry.id, entry.authorHandle) },
                        )
                    }
                }
            }
        }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear saved offline posts?") },
            text = { Text("This deletes all ${saved.size} threads saved for offline reading on this device.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearDialog = false
                        scope.launch {
                            app.offline.clearAll()
                            nav.showSnackbar("Offline cache cleared")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_clear_offline"),
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SavedEntryCard(
    handle: String,
    displayName: String,
    snippet: String,
    timestampMs: Long,
    tag: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (displayName.isNotBlank()) "$displayName · @$handle" else "@$handle",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (timestampMs > 0L) {
                    Text(
                        relativeTime(timestampMs / 1000.0),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
            if (snippet.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    snippet,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
