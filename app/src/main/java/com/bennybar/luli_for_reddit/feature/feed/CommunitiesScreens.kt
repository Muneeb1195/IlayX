package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.XCommunity
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommunitiesScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val tweetOverrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val contentFilters by app.contentFilters.state.collectAsStateWithLifecycle()
    val membershipOverrides by app.screenState.communityMembershipsFlow.collectAsStateWithLifecycle()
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
            runCatchingCancellable { app.repository.communitiesHub(forceRefresh = isRefresh) }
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
            val cached = runCatchingCancellable { app.repository.readCachedCommunitiesHub() }.getOrNull()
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

    val joinedCommunities = remember(hub, membershipOverrides) {
        hub.allCommunities.filter { c -> membershipOverrides[c.id] ?: c.isJoined }
    }
    val discoverCommunities = remember(hub, membershipOverrides) {
        hub.allCommunities.filterNot { c -> membershipOverrides[c.id] ?: c.isJoined }
    }
    val visibleFeedTweets = remember(hub.feedTweets, tweetOverrides, contentFilters) {
        hub.feedTweets.mapNotNull { raw ->
            val ov = tweetOverrides[raw.id]
            if (ov?.deleted == true) return@mapNotNull null
            if (contentFilters.hides(raw)) return@mapNotNull null
            app.tweetOverrides.applySingle(raw, ov)
        }
    }

    fun toggleJoin(community: XCommunity) {
        val currentlyJoined = membershipOverrides[community.id] ?: community.isJoined
        val next = !currentlyJoined
        Haptics.selection(view)
        app.actions.setCommunityMembership(
            communityId = community.id,
            communityName = community.name,
            join = next,
            previousJoined = currentlyJoined,
            nav = nav,
        )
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
                            items(4, contentType = { "skeleton" }) { idx ->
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
                            item(key = "joined_header", contentType = "section_header") {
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
                            item(key = "joined_strip", contentType = "joined_strip") {
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("joined_communities_row"),
                                ) {
                                    items(joinedCommunities, key = { "joined_${it.id}" }, contentType = { "joined_card" }) { community ->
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
                        item(key = "discover_tabs", contentType = "segment_switcher") {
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
                                item(key = "discover_empty", contentType = "empty") {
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
                                items(listToShow, key = { "discover_${it.id}" }, contentType = { "community_card" }) { community ->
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
                            if (visibleFeedTweets.isEmpty()) {
                                item(key = "feed_empty", contentType = "empty") {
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
                                    items = visibleFeedTweets,
                                    key = { "comm_tweet_${it.id}" },
                                    contentType = { tweetContentType(it) },
                                ) { effective ->
                                    Box(Modifier.padding(horizontal = 10.dp)) {
                                        TweetCard(
                                            tweet = effective,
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
    icon: ImageVector,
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
    val membershipOverrides by app.screenState.communityMembershipsFlow.collectAsStateWithLifecycle()
    var detail by remember(communityId) { mutableStateOf<XCommunity?>(null) }
    val joined = membershipOverrides[communityId] ?: detail?.isJoined ?: false

    LaunchedEffect(communityId) {
        runCatchingCancellable { app.repository.loadCommunityDetail(communityId).getOrNull() }
            .onSuccess { c ->
                detail = c
                if (c != null && communityId !in app.screenState.getCommunityMemberships()) {
                    app.screenState.putCommunityMembership(communityId, c.isJoined)
                }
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
            if (app.session.isSignedIn) {
                FloatingActionButton(
                    onClick = { nav.openComposer(communityId = communityId, communityName = detail?.name ?: communityName) },
                    modifier = Modifier.testTag("community_compose_fab"),
                ) {
                    Icon(Icons.Rounded.Edit, "Post to community")
                }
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
                                    onUrlLongClick = { nav.showLinkActionsSheet(it) },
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
                                    app.actions.setCommunityMembership(
                                        communityId = communityId,
                                        communityName = c.name.ifBlank { communityName },
                                        join = !joined,
                                        previousJoined = joined,
                                        nav = nav,
                                    )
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
