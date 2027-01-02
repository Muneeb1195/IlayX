package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.DynamicFeed
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.size.Dimension
import coil3.size.Precision
import coil3.size.Size
import com.bennybar.luli_for_reddit.app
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
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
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
                            modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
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
                        modifier = Modifier.fillMaxSize().widthIn(max = 720.dp).testTag("communities_hub_list"),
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
fun CommunityFeedScreen(communityId: String, communityName: String) {
    val controller = remember(communityId) { app.feed.communityFeed(communityId) }
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val membershipOverrides by app.screenState.communityMembershipsFlow.collectAsStateWithLifecycle()
    val cachedCommunity = remember(communityId) {
        app.screenState.getCommunitiesHub().first.allCommunities.firstOrNull { it.id == communityId }
    }
    var detail by remember(communityId) { mutableStateOf(cachedCommunity) }
    val joined = membershipOverrides[communityId] ?: detail?.isJoined ?: false
    val pinned = communityId in settings.pinnedCommunityIds
    val resolvedName = detail?.name?.ifBlank { communityName } ?: communityName.ifBlank { "Community" }

    LaunchedEffect(communityId) {
        runCatchingCancellable { app.repository.loadCommunityDetail(communityId).getOrNull() }
            .onSuccess { c ->
                if (c != null) {
                    detail = c
                    if (communityId !in app.screenState.getCommunityMemberships()) {
                        app.screenState.putCommunityMembership(communityId, c.isJoined)
                    }
                }
            }
    }

    val feedState by controller.state.collectAsStateWithLifecycle()
    val listState = rememberPersistentLazyListState("community:$communityId", itemCount = feedState.tweets.size)
    val collapsing = rememberPageHeader(listState)

    Scaffold(
        topBar = {
            BloomTopBar(
                title = resolvedName,
                collapsing = collapsing,
                actions = {
                    IconButton(
                        onClick = {
                            app.settings.togglePinnedCommunity(communityId, resolvedName)
                            nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned to Home")
                        },
                        modifier = Modifier.testTag("community_feed_pin_button"),
                    ) {
                        Icon(
                            if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin,
                            contentDescription = if (pinned) "Unpin community" else "Pin community to Home",
                            tint = if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
        modifier = Modifier.collapsingHeader(collapsing),
        floatingActionButton = {
            val sessionState by app.session.state.collectAsStateWithLifecycle()
            if (sessionState is com.bennybar.luli_for_reddit.auth.SessionState.LoggedIn) {
                FloatingActionButton(
                    onClick = { nav.openComposer(communityId = communityId, communityName = resolvedName) },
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
                    CommunityFeedHeaderCard(
                        community = c,
                        joined = joined,
                        nav = nav,
                        onToggleJoin = {
                            app.actions.setCommunityMembership(
                                communityId = communityId,
                                communityName = resolvedName,
                                join = !joined,
                                previousJoined = joined,
                                nav = nav,
                            )
                        },
                    )
                }
            },
        )
    }
}
