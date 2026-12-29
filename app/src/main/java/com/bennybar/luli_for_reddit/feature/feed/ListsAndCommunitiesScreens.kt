package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.bennybar.luli_for_reddit.model.XCommunity
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.ErrorView
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListsScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<XList>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }

    fun load(isRefresh: Boolean = false) {
        scope.launch {
            if (isRefresh) refreshing = true else loading = lists.isEmpty()
            error = null
            runCatching { app.repository.myLists() }
                .onSuccess { lists = it }
                .onFailure { error = it }
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(Unit) { load() }

    val listState = rememberLazyListState()
    val collapsing = rememberPageHeader(listState)

    Scaffold(
        topBar = { BloomTopBar("Lists", collapsing = collapsing) },
        modifier = Modifier.collapsingHeader(collapsing),
        floatingActionButton = {
            if (app.session.isSignedIn) {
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
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && lists.isEmpty() -> ErrorView(error, onRetry = { load() })
                lists.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("You haven't created or followed any X Lists yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(lists, key = { it.id }) { list ->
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
                                onDelete = {
                                    scope.launch {
                                        runCatching { app.repository.deleteList(list.id).getOrThrow() }
                                            .onSuccess {
                                                nav.showSnackbar("Deleted ${list.name}")
                                                load(isRefresh = true)
                                            }
                                            .onFailure { nav.showActionError("delete list", it) }
                                    }
                                },
                            )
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
                scope.launch {
                    runCatching { app.repository.createList(name, desc, isPrivate).getOrThrow() }
                        .onSuccess {
                            nav.showSnackbar("Created list \"$name\"")
                            load()
                        }
                        .onFailure { nav.showActionError("create list", it) }
                }
            },
        )
    }
}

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
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_list_name"),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Make private", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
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
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val pinned = listId in settings.pinnedListIds
    val nav = LocalNavigator.current
    val listState = rememberLazyListState()
    val collapsing = rememberPageHeader(listState)

    Scaffold(
        topBar = {
            BloomTopBar(
                title = listName.ifBlank { "List" },
                collapsing = collapsing,
                actions = {
                    IconButton(onClick = {
                        app.settings.togglePinnedList(listId, listName)
                        nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned to Home")
                    }) {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunitiesScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var communities by remember { mutableStateOf<List<XCommunity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }

    fun load(isRefresh: Boolean = false) {
        scope.launch {
            if (isRefresh) refreshing = true else loading = communities.isEmpty()
            error = null
            runCatching { app.repository.myCommunities() }
                .onSuccess { communities = it }
                .onFailure { error = it }
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(Unit) { load() }

    val listState = rememberLazyListState()
    val collapsing = rememberPageHeader(listState)

    Scaffold(
        topBar = { BloomTopBar("Communities", collapsing = collapsing) },
        modifier = Modifier.collapsingHeader(collapsing),
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { load(isRefresh = true) },
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && communities.isEmpty() -> ErrorView(error, onRetry = { load() })
                communities.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No X Communities joined yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(communities, key = { it.id }) { community ->
                        val pinned = community.id in settings.pinnedCommunityIds
                        Box(Modifier.animateItem()) {
                            XCommunityCard(
                                community = community,
                                pinned = pinned,
                                onOpen = { nav.openCommunity(community.id, community.name) },
                                onTogglePin = {
                                    app.settings.togglePinnedCommunity(community.id, community.name)
                                    nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned ${community.name} to Home")
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun XCommunityCard(
    community: XCommunity,
    pinned: Boolean,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("community_card_${community.id}"),
    ) {
        Row(
            Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cs.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (!community.bannerUrl.isNullOrBlank()) {
                    AsyncImage(community.bannerUrl, community.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else {
                    Icon(Icons.Rounded.Groups, null, tint = cs.onSecondaryContainer)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(community.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (community.description.isNotBlank()) {
                    Text(community.description, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(
                    "${formatCount(community.memberCount)} members",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            IconButton(onClick = onTogglePin, modifier = Modifier.testTag("pin_community_${community.id}")) {
                Icon(
                    if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                    contentDescription = if (pinned) "Unpin community" else "Pin community to Home",
                    tint = if (pinned) cs.primary else cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun CommunityFeedScreen(communityId: String, communityName: String) {
    val controller = remember(communityId) { app.feed.communityFeed(communityId) }
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var detail by remember(communityId) { mutableStateOf<XCommunity?>(null) }
    var joined by remember(communityId) { mutableStateOf(false) }

    LaunchedEffect(communityId) {
        runCatching { app.repository.loadCommunityDetail(communityId).getOrNull() }
            .onSuccess { c ->
                detail = c
                if (c != null) joined = c.isJoined
            }
    }

    val listState = rememberLazyListState()
    val collapsing = rememberPageHeader(listState)

    Scaffold(
        topBar = {
            BloomTopBar(
                detail?.name?.ifBlank { communityName } ?: communityName.ifBlank { "Community" },
                collapsing = collapsing,
            )
        },
        modifier = Modifier.collapsingHeader(collapsing),
        floatingActionButton = {
            FloatingActionButton(
                onClick = { nav.openComposer(communityId = communityId, communityName = detail?.name ?: communityName) },
                modifier = Modifier.testTag("community_compose_fab"),
            ) {
                Icon(Icons.Rounded.Edit, "Post to community")
            }
        },
    ) { pad ->
        TweetListView(
            controller = controller,
            listState = listState,
            modifier = Modifier.padding(pad),
            emptyMessage = "No posts in this Community yet.",
            header = detail?.let { c ->
                {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (c.description.isNotBlank()) {
                                TweetRichText(
                                    text = c.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    onMentionClick = { nav.openUser(it) },
                                    onHashtagClick = { nav.openSearch(it) },
                                    onUrlClick = { nav.openLink(it) },
                                )
                            }
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${formatCount(c.memberCount)} members",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                val onToggle = {
                                    val next = !joined
                                    joined = next
                                    scope.launch {
                                        runCatching { app.repository.setCommunityMembership(communityId, next).getOrThrow() }
                                            .onFailure {
                                                joined = !next
                                                nav.showActionError(if (next) "join community" else "leave community", it)
                                            }
                                    }
                                    Unit
                                }
                                if (joined) {
                                    FilledTonalButton(onClick = onToggle, modifier = Modifier.testTag("community_join_button")) {
                                        Text("Joined")
                                    }
                                } else {
                                    Button(onClick = onToggle, modifier = Modifier.testTag("community_join_button")) {
                                        Text("Join")
                                    }
                                }
                            }
                        }
                    }
                }
            },
        )
    }
}
