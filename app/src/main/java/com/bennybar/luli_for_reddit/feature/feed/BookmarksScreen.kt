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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var filterQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }

    // Optimistically remove tweets that get unbookmarked while viewing Bookmarks, with Undo.
    LaunchedEffect(overrides, state.tweets) {
        val unbookmarked = state.tweets.firstOrNull { t ->
            val ov = overrides[t.id]
            ov != null && ov.isBookmarked == false
        } ?: return@LaunchedEffect
        val removed = controller.removeTweet(unbookmarked.id) ?: return@LaunchedEffect
        nav.showSnackbar(
            message = "Removed from Bookmarks",
            actionLabel = "Undo",
            onAction = {
                app.tweetOverrides.setBookmarked(removed.first, true)
                controller.restoreTweet(removed.first, removed.second)
                scope.launch {
                    runCatching { app.repository.setBookmark(removed.first.id, true).getOrThrow() }
                        .onFailure {
                            app.tweetOverrides.setBookmarked(removed.first, false)
                            controller.removeTweet(removed.first.id)
                            nav.showActionError("restore bookmark", it)
                        }
                }
            },
        )
    }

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
                val filtered = remember(state.tweets, needle) {
                    state.tweets.filter { t ->
                        t.text.lowercase().contains(needle) ||
                            t.author.handle.lowercase().contains(needle) ||
                            t.author.displayName.lowercase().contains(needle)
                    }
                }
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No bookmarks match \"$filterQuery\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    val filteredListState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState(
                        key = "bookmarks:filtered:$needle",
                        itemCount = filtered.size,
                    )
                    LazyColumn(
                        state = filteredListState,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(filtered, key = { it.id }) { tweet ->
                            Box(Modifier.animateItem()) {
                                TweetCard(tweet = tweet)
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
                            onClick = {
                                app.history.clear()
                                nav.showSnackbar("History cleared")
                            },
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
                items(entries, key = { it.id }) { entry ->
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
}

@Composable
fun OfflineScreen() {
    val saved by app.offline.state.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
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
                            onClick = {
                                scope.launch {
                                    app.offline.clearAll()
                                    nav.showSnackbar("Offline cache cleared")
                                }
                            },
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
                items(saved, key = { it.id }) { entry ->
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
