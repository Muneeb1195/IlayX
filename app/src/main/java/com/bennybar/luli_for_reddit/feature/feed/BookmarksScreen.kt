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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.model.BookmarkFolder
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.rememberIlaySheetState
import kotlinx.coroutines.launch

/** Formats a saved library entry's author line without ever producing a stray `@` when handle is blank. */
internal fun formatSavedEntryAuthor(displayName: String, handle: String): String {
    val cleanName = displayName.trim()
    val cleanHandle = handle.trim().removePrefix("@")
    return when {
        cleanName.isNotEmpty() && cleanHandle.isNotEmpty() -> "$cleanName · @$cleanHandle"
        cleanHandle.isNotEmpty() -> "@$cleanHandle"
        cleanName.isNotEmpty() -> cleanName
        else -> "Post"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookmarksScreen() {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val activeAccountKey = app.session.handle.lowercase()
    var folders by remember(activeAccountKey) { mutableStateOf<List<BookmarkFolder>>(emptyList()) }
    var selectedFolderId by androidx.compose.runtime.saveable.rememberSaveable(activeAccountKey) { mutableStateOf<String?>(null) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<BookmarkFolder?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<BookmarkFolder?>(null) }
    var folderMenuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(activeAccountKey) {
        if (app.session.account != null) {
            runCatchingCancellable { app.repository.loadBookmarkFolders() }
                .getOrNull()
                ?.getOrNull()
                ?.first
                ?.let { loaded ->
                    folders = loaded
                    if (selectedFolderId != null && loaded.none { it.id == selectedFolderId }) {
                        selectedFolderId = null
                    }
                }
        }
    }

    val selectedFolder = remember(folders, selectedFolderId) {
        selectedFolderId?.let { id -> folders.firstOrNull { it.id == id } }
    }
    val controller = remember(activeAccountKey, selectedFolder?.id) {
        val fid = selectedFolder?.id
        if (fid == null) app.feed.bookmarks() else app.feed.bookmarkFolder(fid)
    }
    val state by controller.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val contentFilters by app.contentFilters.state.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    var filterQuery by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }

    val listState = com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState(
        "bookmarks:${selectedFolder?.id ?: "all"}",
        itemCount = state.tweets.size,
    )
    val collapsing = rememberPageHeader(listState)
    Scaffold(
        topBar = {
            BloomTopBar(
                title = selectedFolder?.name ?: "Bookmarks",
                collapsing = collapsing,
                actions = {
                    if (app.session.account != null) {
                        IconButton(
                            onClick = {
                                newFolderName = ""
                                showCreateFolder = true
                            },
                            modifier = Modifier.testTag("bookmarks_new_folder_button"),
                        ) {
                            Icon(Icons.Rounded.CreateNewFolder, "New bookmark folder")
                        }
                    }
                    if (selectedFolder != null) {
                        IconButton(onClick = { folderMenuOpen = true }) {
                            Icon(Icons.Rounded.MoreVert, "Folder options")
                        }
                    }
                },
            )
        },
        modifier = Modifier.collapsingHeader(collapsing),
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (folders.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().testTag("bookmark_folders_row"),
                ) {
                    item(key = "folder_all") {
                        FilterChip(
                            selected = selectedFolderId == null,
                            onClick = { selectedFolderId = null },
                            label = { Text("All") },
                        )
                    }
                    items(folders, key = { it.id }) { folder ->
                        FilterChip(
                            selected = selectedFolderId == folder.id,
                            onClick = { selectedFolderId = folder.id },
                            label = { Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }
            if (state.tweets.isNotEmpty() || filterQuery.isNotBlank()) {
                OutlinedTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    placeholder = { Text("Filter loaded bookmarks…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (filterQuery.isNotBlank()) {
                        {
                            IconButton(
                                onClick = { filterQuery = "" },
                                modifier = Modifier.testTag("bookmarks_clear_input_button"),
                            ) {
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
                            applied.author.displayName.lowercase().contains(needle) ||
                            (applied.quotedTweet?.text?.lowercase()?.contains(needle) == true)
                        if (matches) applied else null
                    }
                }
                if (filtered.isEmpty()) {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            "No bookmarks match \"$filterQuery\".",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(12.dp))
                        FilledTonalButton(
                            onClick = { filterQuery = "" },
                            modifier = Modifier.testTag("bookmarks_clear_filter_button"),
                        ) { Text("Clear filter") }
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
                    emptyMessage = if (selectedFolder != null) "No posts in \"${selectedFolder.name}\" yet." else "No bookmarked posts yet.",
                )
            }
        }
    }

    if (folderMenuOpen && selectedFolder != null) {
        val folderSheetState = rememberIlaySheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { folderMenuOpen = false },
            sheetState = folderSheetState,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp)) {
                MenuLabel(selectedFolder.name)
                MenuGroup {
                    item("Rename folder", Icons.Rounded.Edit) {
                        folderMenuOpen = false
                        renameTarget = selectedFolder
                        renameText = selectedFolder.name
                    }
                    item("Delete folder", Icons.Rounded.DeleteOutline, danger = true) {
                        folderMenuOpen = false
                        deleteTarget = selectedFolder
                    }
                }
            }
        }
    }

    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text("New bookmark folder") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { if (it.length <= 25) newFolderName = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("bookmark_folder_name_input"),
                )
            },
            confirmButton = {
                Button(
                    enabled = newFolderName.isNotBlank(),
                    onClick = {
                        val name = newFolderName.trim()
                        showCreateFolder = false
                        scope.launch {
                            app.repository.createBookmarkFolder(name)
                                .onSuccess { created ->
                                    if (created != null) {
                                        folders = folders + created
                                    } else {
                                        app.repository.loadBookmarkFolders().getOrNull()?.first?.let { folders = it }
                                    }
                                    nav.showSnackbar("Created \"$name\"")
                                }
                                .onFailure { err ->
                                    nav.showSnackbar(err.message ?: "Couldn't create bookmark folder")
                                }
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateFolder = false }) { Text("Cancel") } },
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename folder") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { if (it.length <= 25) renameText = it },
                    label = { Text("Folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = renameText.isNotBlank(),
                    onClick = {
                        val updatedName = renameText.trim()
                        renameTarget = null
                        scope.launch {
                            app.repository.editBookmarkFolder(target.id, updatedName)
                                .onSuccess {
                                    folders = folders.map { if (it.id == target.id) it.copy(name = updatedName) else it }
                                    nav.showSnackbar("Renamed to \"$updatedName\"")
                                }
                                .onFailure { err ->
                                    nav.showSnackbar(err.message ?: "Couldn't rename folder")
                                }
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete \"${target.name}\"?") },
            text = { Text("Posts remain in your All Bookmarks feed.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            app.repository.deleteBookmarkFolder(target.id)
                                .onSuccess {
                                    folders = folders.filterNot { it.id == target.id }
                                    if (selectedFolderId == target.id) selectedFolderId = null
                                    nav.showSnackbar("Deleted \"${target.name}\"")
                                }
                                .onFailure { err ->
                                    nav.showSnackbar(err.message ?: "Couldn't delete folder")
                                }
                        }
                    },
                ) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } },
        )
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
            Box(Modifier.fillMaxSize().padding(pad).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Posts you open will appear here.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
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
                            onRemove = {
                                app.history.removeViewed(entry.id)
                                nav.showSnackbar("Removed from history")
                            },
                            removeContentDescription = "Remove from reading history",
                            removeTag = "history_delete_${entry.id}",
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
            Box(Modifier.fillMaxSize().padding(pad).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Save threads from any post's ⋯ menu to read offline.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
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
                            onRemove = {
                                app.offline.removeAsync(entry.id)
                                nav.showSnackbar("Removed from offline")
                            },
                            removeContentDescription = "Remove saved offline thread",
                            removeTag = "offline_delete_${entry.id}",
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
                        app.offline.clearAllAsync()
                        nav.showSnackbar("Offline cache cleared")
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
    onRemove: (() -> Unit)? = null,
    removeContentDescription: String = "Remove",
    removeTag: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag(tag),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = if (onRemove != null) 4.dp else 14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        formatSavedEntryAuthor(displayName, handle),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (timestampMs > 0L) {
                        Spacer(Modifier.width(8.dp))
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
            if (onRemove != null) {
                IconButton(
                    onClick = onRemove,
                    modifier = if (removeTag != null) Modifier.testTag(removeTag) else Modifier,
                ) {
                    Icon(
                        Icons.Rounded.DeleteOutline,
                        contentDescription = removeContentDescription,
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
