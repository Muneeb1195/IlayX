package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Explore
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Size
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.model.CommunitiesHubData
import com.bennybar.luli_for_reddit.model.XCommunity
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.flow.distinctUntilChanged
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
            runCatching { app.repository.myLists(forceRefresh = isRefresh) }
                .onSuccess { fresh ->
                    if (fresh.isNotEmpty() || lists.isEmpty()) {
                        lists = fresh
                        app.screenState.putLists(fresh)
                    }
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
            val cached = runCatching { app.repository.readCachedLists() }.getOrNull().orEmpty()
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
    val tweetOverrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val view = rememberView()

    val context = LocalContext.current
    val decodeWidth = feedDecodeWidth()

    val initialHub = remember { app.screenState.getCommunitiesHub() }
    var hub by remember { mutableStateOf(initialHub.first) }
    var loading by remember { mutableStateOf(initialHub.first.isEmpty) }
    var refreshing by remember { mutableStateOf(false) }
    var backgroundSyncing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    // 0 = Discover Communities, 1 = Discover Posts Feed
    var activeSection by rememberSaveable { mutableIntStateOf(0) }
    val membershipOverrides = remember {
        mutableStateMapOf<String, Boolean>().apply { putAll(app.screenState.getCommunityMemberships()) }
    }

    fun load(isRefresh: Boolean = false) {
        scope.launch {
            if (isRefresh) {
                refreshing = true
            } else if (hub.isEmpty) {
                loading = true
            } else {
                backgroundSyncing = true
            }
            error = null
            runCatching { app.repository.communitiesHub(forceRefresh = isRefresh) }
                .onSuccess { data ->
                    if (!data.isEmpty || hub.isEmpty) {
                        hub = data
                        app.screenState.putCommunitiesHub(data)
                        if (activeSection == 0 && data.discovered.isEmpty() && data.feedTweets.isNotEmpty()) {
                            activeSection = 1
                        }
                    }
                }
                .onFailure { if (hub.isEmpty) error = it }
            loading = false
            refreshing = false
            backgroundSyncing = false
        }
    }

    LaunchedEffect(Unit) {
        val (memHub, fetchedAt) = app.screenState.getCommunitiesHub()
        if (!memHub.isEmpty) {
            hub = memHub
            if (activeSection == 0 && memHub.discovered.isEmpty() && memHub.feedTweets.isNotEmpty()) {
                activeSection = 1
            }
            loading = false
            if (System.currentTimeMillis() - fetchedAt < 120_000L) return@LaunchedEffect
        } else {
            val cached = runCatching { app.repository.readCachedCommunitiesHub() }.getOrNull()
            if (cached != null && !cached.isEmpty) {
                hub = cached
                app.screenState.putCommunitiesHub(cached, nowMs = 0L)
                if (activeSection == 0 && cached.discovered.isEmpty() && cached.feedTweets.isNotEmpty()) {
                    activeSection = 1
                }
                loading = false
            }
        }
        load()
    }

    val listState = key(activeSection) {
        rememberPersistentLazyListState(
            key = "communities:$activeSection",
            itemCount = if (hub.isEmpty && loading) 0 else (hub.discovered.size + hub.feedTweets.size + 1),
        )
    }
    val collapsing = rememberPageHeader(listState)
    val cs = MaterialTheme.colorScheme
    val borderAlpha = if (cs.surface.luminance() < 0.5f) 0.24f else 0.14f

    // Lookahead Coil image prefetching for Communities Discover Feed posts.
    val prefetchedUrls = remember { LinkedHashSet<String>() }
    LaunchedEffect(listState, activeSection, hub.feedTweets, settings.dataSaver, decodeWidth) {
        if (activeSection != 1 || hub.feedTweets.isEmpty()) return@LaunchedEffect
        val loader = SingletonImageLoader.get(context)
        val headerItems = if (hub.allCommunities.any { c -> membershipOverrides[c.id] ?: c.isJoined }) 3 else 1
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { rawLast ->
                val tweetIdx = rawLast - headerItems
                if (tweetIdx < 0) return@collect
                val urls = computePrefetchUrls(
                    tweets = hub.feedTweets,
                    lastVisibleIndex = tweetIdx,
                    lookahead = 4,
                    dataSaver = settings.dataSaver,
                )
                for (url in urls) {
                    if (!prefetchedUrls.add(url)) continue
                    if (prefetchedUrls.size > 160) {
                        prefetchedUrls.firstOrNull()?.let { prefetchedUrls.remove(it) }
                    }
                    loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(url)
                            .size(Size(decodeWidth, Dimension.Undefined))
                            .precision(Precision.INEXACT)
                            .build(),
                    )
                }
            }
    }

    val joinedCommunities = remember(hub, membershipOverrides.toMap()) {
        hub.allCommunities.filter { c -> membershipOverrides[c.id] ?: c.isJoined }
    }
    val discoverCommunities = remember(hub, membershipOverrides.toMap()) {
        hub.allCommunities.filterNot { c -> membershipOverrides[c.id] ?: c.isJoined }
    }

    fun toggleJoin(community: XCommunity) {
        val currentlyJoined = membershipOverrides[community.id] ?: community.isJoined
        val next = !currentlyJoined
        Haptics.selection(view)
        membershipOverrides[community.id] = next
        scope.launch {
            runCatching { app.repository.setCommunityMembership(community.id, next).getOrThrow() }
                .onSuccess {
                    nav.showSnackbar(if (next) "Joined ${community.name}" else "Left ${community.name}")
                }
                .onFailure {
                    membershipOverrides[community.id] = currentlyJoined
                    nav.showActionError(if (next) "join community" else "leave community", it)
                }
        }
    }

    Scaffold(
        topBar = { BloomTopBar("Communities", collapsing = collapsing) },
        modifier = Modifier.collapsingHeader(collapsing),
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
                loading -> {
                    val shimmer = rememberShimmerProgress()
                    LazyColumn(
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(4) { idx ->
                            PostSkeleton(progress = { shimmer.value }, showMedia = idx % 2 == 0)
                        }
                    }
                }
                error != null && hub.isEmpty -> ErrorView(error, onRetry = { load(isRefresh = true) })
                hub.isEmpty -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ExpressiveEmptyState(
                        icon = Icons.Rounded.Groups,
                        title = "No Communities found yet",
                        subtitle = "Pull down or tap refresh to sync your joined X Communities and Discover feed.",
                        actionLabel = "Refresh Communities",
                        onAction = { load(isRefresh = true) },
                        actionTestTag = "communities_empty_refresh",
                    )
                }
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize().testTag("communities_hub_list"),
                ) {
                    // 1. Joined Communities horizontal strip
                    if (joinedCommunities.isNotEmpty()) {
                        item(key = "joined_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "Your Communities",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                )
                                Surface(
                                    shape = CircleShape,
                                    color = cs.primaryContainer,
                                ) {
                                    Text(
                                        text = "${joinedCommunities.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    )
                                }
                            }
                        }
                        item(key = "joined_strip") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth().testTag("joined_communities_row"),
                            ) {
                                items(joinedCommunities, key = { "joined_${it.id}" }) { community ->
                                    val pinned = community.id in settings.pinnedCommunityIds
                                    JoinedCommunityStripCard(
                                        community = community,
                                        pinned = pinned,
                                        borderAlpha = borderAlpha,
                                        onOpen = { nav.openCommunity(community.id, community.name) },
                                        onTogglePin = {
                                            Haptics.selection(view)
                                            app.settings.togglePinnedCommunity(community.id, community.name)
                                            nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned ${community.name} to Home")
                                        },
                                    )
                                }
                            }
                        }
                    }

                    // 2. Discover switcher (Communities vs Discover Feed)
                    item(key = "discover_tabs") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CommunitiesSegmentPill(
                                label = if (discoverCommunities.isNotEmpty()) "Discover (${discoverCommunities.size})" else "Discover",
                                icon = Icons.Rounded.Explore,
                                selected = activeSection == 0,
                                testTag = "communities_tab_discover",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    Haptics.selection(view)
                                    activeSection = 0
                                },
                            )
                            CommunitiesSegmentPill(
                                label = if (hub.feedTweets.isNotEmpty()) "Feed (${hub.feedTweets.size})" else "Discover Feed",
                                icon = Icons.Rounded.DynamicFeed,
                                selected = activeSection == 1,
                                testTag = "communities_tab_feed",
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    Haptics.selection(view)
                                    activeSection = 1
                                },
                            )
                        }
                    }

                    if (activeSection == 0) {
                        val listToShow = discoverCommunities.ifEmpty { joinedCommunities }
                        if (listToShow.isEmpty()) {
                            item(key = "discover_empty") {
                                ExpressiveEmptyState(
                                    icon = Icons.Rounded.Explore,
                                    title = "No suggested communities right now",
                                    subtitle = if (hub.feedTweets.isNotEmpty()) {
                                        "Switch to Discover Feed to browse trending community posts."
                                    } else {
                                        "Pull down to refresh community recommendations."
                                    },
                                    actionLabel = if (hub.feedTweets.isNotEmpty()) "Open Discover Feed" else "Refresh",
                                    onAction = {
                                        if (hub.feedTweets.isNotEmpty()) activeSection = 1
                                        else load(isRefresh = true)
                                    },
                                )
                            }
                        } else {
                            items(listToShow, key = { "discover_${it.id}" }) { community ->
                                val pinned = community.id in settings.pinnedCommunityIds
                                val isJoined = membershipOverrides[community.id] ?: community.isJoined
                                Box(Modifier.animateItem().padding(horizontal = 14.dp)) {
                                    XCommunityCard(
                                        community = community,
                                        pinned = pinned,
                                        joined = isJoined,
                                        borderAlpha = borderAlpha,
                                        onOpen = { nav.openCommunity(community.id, community.name) },
                                        onToggleJoin = { toggleJoin(community) },
                                        onTogglePin = {
                                            Haptics.selection(view)
                                            app.settings.togglePinnedCommunity(community.id, community.name)
                                            nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned ${community.name} to Home")
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        if (hub.feedTweets.isEmpty()) {
                            item(key = "feed_empty") {
                                ExpressiveEmptyState(
                                    icon = Icons.Rounded.DynamicFeed,
                                    title = "No Discover posts yet",
                                    subtitle = "Open any community above or pull down to refresh the Discover feed.",
                                    actionLabel = "Refresh Feed",
                                    onAction = { load(isRefresh = true) },
                                )
                            }
                        } else {
                            items(
                                items = hub.feedTweets,
                                key = { "comm_tweet_${it.id}" },
                                contentType = { tweetContentType(it) },
                            ) { tweet ->
                                val effective = remember(tweet, tweetOverrides) { app.tweetOverrides.apply(tweet) }
                                Box(Modifier.padding(horizontal = 10.dp)) {
                                    TweetCard(
                                        tweet = tweet,
                                        settingsOverride = settings,
                                        effectiveTweetOverride = effective,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun CommunitiesSegmentPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val bg by animateColorAsState(
        targetValue = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
        label = "comm_seg_bg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
        label = "comm_seg_fg",
    )
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = bg,
        border = BorderStroke(
            width = if (selected) 0.dp else 0.75.dp,
            color = if (selected) Color.Transparent else cs.outlineVariant.copy(alpha = 0.28f),
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(testTag),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun JoinedCommunityStripCard(
    community: XCommunity,
    pinned: Boolean,
    borderAlpha: Float,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = Modifier
            .width(204.dp)
            .testTag("joined_community_card_${community.id}"),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(78.dp)
                    .background(cs.secondaryContainer),
            ) {
                if (community.bannerUrl.isNotBlank()) {
                    AsyncImage(
                        model = community.bannerUrl,
                        contentDescription = community.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(Color.Black.copy(alpha = 0.12f), Color.Black.copy(alpha = 0.45f)),
                                ),
                            ),
                    )
                } else {
                    Icon(
                        Icons.Rounded.Groups,
                        contentDescription = null,
                        tint = cs.onSecondaryContainer.copy(alpha = 0.72f),
                        modifier = Modifier.size(32.dp).align(Alignment.Center),
                    )
                }
                IconButton(
                    onClick = onTogglePin,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .testTag("pin_joined_community_${community.id}"),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = cs.surface.copy(alpha = 0.78f),
                        modifier = Modifier.size(30.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                                contentDescription = if (pinned) "Unpin community" else "Pin community to Home",
                                tint = if (pinned) cs.primary else cs.onSurface,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = community.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${formatCount(community.memberCount)} members",
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun XCommunityCard(
    community: XCommunity,
    pinned: Boolean,
    joined: Boolean,
    borderAlpha: Float,
    onOpen: () -> Unit,
    onToggleJoin: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = Modifier.fillMaxWidth().testTag("community_card_${community.id}"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(cs.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (community.bannerUrl.isNotBlank()) {
                        AsyncImage(
                            model = community.bannerUrl,
                            contentDescription = community.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(Icons.Rounded.Groups, null, tint = cs.onSecondaryContainer)
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        community.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
            if (community.description.isNotBlank()) {
                Text(
                    community.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (joined) {
                    FilledTonalButton(
                        onClick = onToggleJoin,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("join_community_${community.id}"),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Joined", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Button(
                        onClick = onToggleJoin,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("join_community_${community.id}"),
                    ) {
                        Text("Join", fontWeight = FontWeight.SemiBold)
                    }
                }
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

    val feedState by controller.state.collectAsStateWithLifecycle()
    val listState = rememberPersistentLazyListState("community:$communityId", itemCount = feedState.tweets.size)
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
