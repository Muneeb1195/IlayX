package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val initialLists = remember { app.screenState.getLists() }
    var lists by remember { mutableStateOf(initialLists.first) }
    var loading by remember { mutableStateOf(initialLists.first.isEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var backgroundSyncing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var pendingDeleteList by remember { mutableStateOf<XList?>(null) }

    fun load(isRefresh: Boolean = false) {
        scope.launch {
            if (isRefresh) {
                refreshing = true
            } else if (lists.isEmpty()) {
                loading = true
            } else {
                backgroundSyncing = true
            }
            error = null
            runCatchingCancellable { app.repository.myLists(forceRefresh = isRefresh) }
                .onSuccess { fresh ->
                    lists = fresh
                    app.screenState.putLists(fresh)
                }
                .onFailure { if (lists.isEmpty()) error = it }
            loading = false
            refreshing = false
            backgroundSyncing = false
        }
    }

    LaunchedEffect(Unit) {
        val (memLists, fetchedAt) = app.screenState.getLists()
        if (memLists.isNotEmpty()) {
            lists = memLists
            loading = false
            if (System.currentTimeMillis() - fetchedAt < 120_000L) return@LaunchedEffect
        } else {
            val cached = runCatchingCancellable { app.repository.readCachedLists() }.getOrNull().orEmpty()
            if (cached.isNotEmpty()) {
                lists = cached
                app.screenState.putLists(cached, nowMs = 0L)
                loading = false
            }
        }
        load()
    }

    val listState = rememberPersistentLazyListState("lists", itemCount = lists.size)
    val collapsing = rememberPageHeader(listState)
    val sessionState by app.session.state.collectAsStateWithLifecycle()
    val isSignedIn = sessionState is com.bennybar.luli_for_reddit.auth.SessionState.LoggedIn

    Scaffold(
        topBar = { BloomTopBar("Lists", collapsing = collapsing) },
        modifier = Modifier.collapsingHeader(collapsing),
        floatingActionButton = {
            if (isSignedIn) {
                FloatingActionButton(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.testTag("lists_create_fab"),
                ) {
                    Icon(Icons.Rounded.Add, "Create list")
                }
            }
        },
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { load(isRefresh = true) },
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            Box(Modifier.fillMaxSize()) {
                if (backgroundSyncing) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter),
                    )
                }
                when {
                    loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    error != null && lists.isEmpty() -> ErrorView(error, onRetry = { load() })
                    lists.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("You haven't created or followed any X Lists yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
                        ) {
                        items(lists, key = { it.id }, contentType = { "list_card" }) { list ->
                            val pinned = list.id in settings.pinnedListIds
                            val owned = list.ownerHandle.equals(app.session.handle, ignoreCase = true)
                            Box(Modifier.animateItem()) {
                                XListCard(
                                    list = list,
                                    pinned = pinned,
                                    owned = owned,
                                    onOpen = { nav.openList(list.id, list.name) },
                                    onTogglePin = {
                                        app.settings.togglePinnedList(list.id, list.name)
                                        nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned ${list.name} to Home")
                                    },
                                    onDelete = { pendingDeleteList = list },
                                )
                            }
                        }
                    }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        CreateListDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, desc, isPrivate ->
                showCreateDialog = false
                app.actions.createList(name, desc, isPrivate, nav = nav) {
                    load(isRefresh = true)
                }
            },
        )
    }

    pendingDeleteList?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteList = null },
            title = { Text("Delete \"${target.name}\"?") },
            text = {
                Text("This permanently deletes this X List and removes all members from it. This action cannot be undone.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteList = null
                        app.actions.deleteList(target.id, target.name, nav = nav) {
                            load(isRefresh = true)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_delete_list_button"),
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteList = null }) { Text("Cancel") }
            },
        )
    }
}

private const val MAX_LIST_NAME_CHARS = 25
private const val MAX_LIST_DESC_CHARS = 100

@Composable
private fun CreateListDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, description: String, isPrivate: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create X List") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= MAX_LIST_NAME_CHARS) name = it },
                    label = { Text("Name") },
                    supportingText = { Text("${name.length}/$MAX_LIST_NAME_CHARS") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_list_name"),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { if (it.length <= MAX_LIST_DESC_CHARS) description = it },
                    label = { Text("Description (optional)") },
                    supportingText = { Text("${description.length}/$MAX_LIST_DESC_CHARS") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("create_list_description"),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Make private", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = isPrivate,
                        onCheckedChange = { isPrivate = it },
                        modifier = Modifier.testTag("create_list_private_switch"),
                    )
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = { onCreate(name.trim(), description.trim(), isPrivate) },
                modifier = Modifier.testTag("create_list_confirm"),
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun XListCard(
    list: XList,
    pinned: Boolean,
    owned: Boolean,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("list_card_${list.id}"),
    ) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (!list.bannerUrl.isNullOrBlank()) {
                    AsyncImage(list.bannerUrl, list.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.AutoMirrored.Rounded.List, null, tint = cs.onPrimaryContainer)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(list.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (list.isPrivate) Icon(Icons.Rounded.Lock, "Private list", Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                }
                if (list.description.isNotBlank()) {
                    Text(list.description, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "${formatCount(list.memberCount)} members · @${list.ownerHandle}",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            if (owned) {
                IconButton(onClick = onDelete, modifier = Modifier.testTag("delete_list_${list.id}")) {
                    Icon(Icons.Rounded.Delete, "Delete list", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onTogglePin, modifier = Modifier.testTag("pin_list_${list.id}")) {
                Icon(
                    if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                    contentDescription = if (pinned) "Unpin list" else "Pin list to Home",
                    tint = if (pinned) cs.primary else cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun ListFeedScreen(listId: String, listName: String) {
    val controller = remember(listId) { app.feed.listFeed(listId) }
    val feedState by controller.state.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val pinned = listId in settings.pinnedListIds
    val nav = LocalNavigator.current
    val listState = rememberPersistentLazyListState("list:$listId", itemCount = feedState.tweets.size)
    val collapsing = rememberPageHeader(listState)

    Scaffold(
        topBar = {
            BloomTopBar(
                title = listName.ifBlank { "List" },
                collapsing = collapsing,
                actions = {
                    IconButton(
                        onClick = {
                            app.settings.togglePinnedList(listId, listName)
                            nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned to Home")
                        },
                        modifier = Modifier.testTag("list_feed_pin_button"),
                    ) {
                        Icon(
                            if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                            if (pinned) "Unpin list" else "Pin list",
                            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
        modifier = Modifier.collapsingHeader(collapsing),
    ) { pad ->
        TweetListView(
            controller = controller,
            listState = listState,
            modifier = Modifier.padding(pad),
            emptyMessage = "No posts in this List yet.",
        )
    }
}
