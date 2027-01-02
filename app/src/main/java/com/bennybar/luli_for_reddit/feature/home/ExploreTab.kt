package com.bennybar.luli_for_reddit.feature.home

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.feed.CollapsingTitleBar
import com.bennybar.luli_for_reddit.feature.feed.ListRowSkeleton
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberCollapsingTitle
import com.bennybar.luli_for_reddit.model.TrendItem
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.ExploreSection
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.RefreshBox
import com.bennybar.luli_for_reddit.ui.groupRowClip
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Explore tab: Search bar, live X Trends, X Lists & Communities, and Favorite/Recent profiles. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreTab(bottomBarSpace: Dp) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val favorites by app.recentProfiles.favorites.collectAsStateWithLifecycle()
    val recents by app.recentProfiles.recents.collectAsStateWithLifecycle()
    val scrollToTop = LocalScrollToTop.current

    val initialTrends = remember { app.screenState.getTrends() }
    var trends by remember { mutableStateOf(initialTrends.first) }
    var loading by remember { mutableStateOf(initialTrends.first.isEmpty()) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var showClearRecentsDialog by remember { mutableStateOf(false) }
    var loadJob by remember { mutableStateOf<Job?>(null) }

    fun load(isRefresh: Boolean = false) {
        loadJob?.cancel()
        loadJob = scope.launch {
            if (isRefresh) refreshing = true else loading = trends.isEmpty()
            error = null
            runCatchingCancellable { app.repository.exploreTrends(forceRefresh = isRefresh) }
                .onSuccess { fresh ->
                    if (fresh.isNotEmpty() || trends.isEmpty()) {
                        trends = fresh
                        app.screenState.putTrends(fresh)
                    }
                }
                .onFailure { if (trends.isEmpty()) error = it }
            loading = false
            refreshing = false
        }
    }

    val listState = rememberPersistentLazyListState(
        key = "explore",
        itemCount = if (trends.isEmpty() && loading) 0 else trends.size + 1,
    )
    val collapsing = rememberCollapsingTitle {
        listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
    }

    val sessionState by app.session.state.collectAsStateWithLifecycle()
    val activeUserKey = (sessionState as? com.bennybar.luli_for_reddit.auth.SessionState.LoggedIn)?.session?.identity.orEmpty()
    LaunchedEffect(activeUserKey) {
        val (memTrends, fetchedAt) = app.screenState.getTrends()
        if (memTrends.isNotEmpty()) {
            trends = memTrends
            loading = false
            if (System.currentTimeMillis() - fetchedAt < 120_000L) return@LaunchedEffect
        } else {
            trends = emptyList()
            loading = true
            val cached = runCatchingCancellable { app.repository.readCachedTrends() }.getOrNull().orEmpty()
            if (cached.isNotEmpty()) {
                trends = cached
                app.screenState.putTrends(cached, nowMs = 0L)
                loading = false
            }
        }
        load()
    }
    LaunchedEffect(scrollToTop) {
        scrollToTop?.collect { tab ->
            if (tab == 1) listState.animateScrollToItem(0)
        }
    }

    val visibleSections = remember(settings.exploreSections, settings.showRecentlyVisited) {
        settings.exploreSections
            .filter { it.shown }
            .map { it.section }
            .filter { it != ExploreSection.RECENT_PROFILES || settings.showRecentlyVisited }
    }

    Column(Modifier.fillMaxSize().collapsingHeader(collapsing)) {
        CollapsingTitleBar(
            state = collapsing,
            title = "Explore",
            hasNavigation = LocalSideBar.current != null,
            navigation = { if (LocalSideBar.current != null) SideBarButton() },
            actions = {},
        )
        // Search pill
        Surface(
            onClick = { nav.openSearch() },
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .testTag("explore_search_pill"),
        ) {
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    "Search posts, people, or #hashtags",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        RefreshBox(
            isRefreshing = refreshing,
            onRefresh = { load(isRefresh = true) },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                state = listState,
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = bottomBarSpace + 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                var i = 0
                while (i < visibleSections.size) {
                    val section = visibleSections[i]
                    val next = visibleSections.getOrNull(i + 1)
                    // Pair Lists + Communities side-by-side when adjacent for compact Bloom density.
                    if ((section == ExploreSection.LISTS && next == ExploreSection.COMMUNITIES) ||
                        (section == ExploreSection.COMMUNITIES && next == ExploreSection.LISTS)
                    ) {
                        val firstLists = section == ExploreSection.LISTS
                        item(key = "quick_tiles_pair", contentType = "quick_tiles_pair") {
                            Row(Modifier.fillMaxWidth().animateItem(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (firstLists) {
                                    ExploreQuickTile(
                                        title = "Lists",
                                        subtitle = "Curated feeds",
                                        icon = Icons.AutoMirrored.Rounded.List,
                                        modifier = Modifier.weight(1f).testTag("explore_lists_tile"),
                                        onClick = { nav.push(Route.Lists) },
                                    )
                                    ExploreQuickTile(
                                        title = "Communities",
                                        subtitle = "Your groups",
                                        icon = Icons.Rounded.Groups,
                                        modifier = Modifier.weight(1f).testTag("explore_communities_tile"),
                                        onClick = { nav.push(Route.Communities) },
                                    )
                                } else {
                                    ExploreQuickTile(
                                        title = "Communities",
                                        subtitle = "Your groups",
                                        icon = Icons.Rounded.Groups,
                                        modifier = Modifier.weight(1f).testTag("explore_communities_tile"),
                                        onClick = { nav.push(Route.Communities) },
                                    )
                                    ExploreQuickTile(
                                        title = "Lists",
                                        subtitle = "Curated feeds",
                                        icon = Icons.AutoMirrored.Rounded.List,
                                        modifier = Modifier.weight(1f).testTag("explore_lists_tile"),
                                        onClick = { nav.push(Route.Lists) },
                                    )
                                }
                            }
                        }
                        i += 2
                        continue
                    }

                    when (section) {
                        ExploreSection.LISTS -> item(key = "section_lists", contentType = "quick_tile") {
                            ExploreQuickTile(
                                title = "Lists",
                                subtitle = "Curated feeds",
                                icon = Icons.AutoMirrored.Rounded.List,
                                modifier = Modifier.fillMaxWidth().animateItem().testTag("explore_lists_tile"),
                                onClick = { nav.push(Route.Lists) },
                            )
                        }
                        ExploreSection.COMMUNITIES -> item(key = "section_communities", contentType = "quick_tile") {
                            ExploreQuickTile(
                                title = "Communities",
                                subtitle = "Your groups",
                                icon = Icons.Rounded.Groups,
                                modifier = Modifier.fillMaxWidth().animateItem().testTag("explore_communities_tile"),
                                onClick = { nav.push(Route.Communities) },
                            )
                        }
                        ExploreSection.FAVORITE_ACCOUNTS -> {
                            val favList = favorites.map { it.handle }.distinctBy { it.lowercase() }.take(12)
                            if (favList.isNotEmpty()) {
                                item(key = "section_favorites", contentType = "favorites_row") {
                                    Column(Modifier.animateItem(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            section.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                                        )
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(favList, key = { "fav_${it.lowercase()}" }, contentType = { "favorite_chip" }) { handle ->
                                                AssistChip(
                                                    onClick = { nav.openUser(handle) },
                                                    label = { Text("@$handle") },
                                                    leadingIcon = { Icon(Icons.Rounded.Star, null, Modifier.size(16.dp)) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        ExploreSection.RECENT_PROFILES -> {
                            val recentList = recents.map { it.handle }.distinctBy { it.lowercase() }.take(12)
                            if (recentList.isNotEmpty()) {
                                item(key = "section_recents", contentType = "recents_row") {
                                    Column(Modifier.animateItem(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(
                                            Modifier.fillMaxWidth().padding(top = 4.dp, start = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                section.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                            )
                                            TextButton(
                                                onClick = { showClearRecentsDialog = true },
                                                modifier = Modifier.testTag("explore_clear_recents_button"),
                                            ) {
                                                Icon(Icons.Rounded.Close, null, Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Clear")
                                            }
                                        }
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            items(recentList, key = { "rec_${it.lowercase()}" }, contentType = { "recent_chip" }) { handle ->
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                                    modifier = Modifier.animateItem(),
                                                ) {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Box(
                                                            modifier = Modifier
                                                                .heightIn(min = 48.dp)
                                                                .clickable { nav.openUser(handle) }
                                                                .padding(start = 12.dp, end = 4.dp),
                                                            contentAlignment = Alignment.Center,
                                                        ) {
                                                            Text(
                                                                "@$handle",
                                                                style = MaterialTheme.typography.labelLarge,
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { app.recentProfiles.removeRecent(handle) },
                                                            modifier = Modifier.testTag("explore_remove_recent_${handle.lowercase()}"),
                                                        ) {
                                                            Icon(
                                                                Icons.Rounded.Close,
                                                                contentDescription = "Remove @$handle from recently visited",
                                                                modifier = Modifier.size(16.dp),
                                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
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
                        ExploreSection.TRENDS -> {
                            item(key = "trends_header", contentType = "section_header") {
                                Row(
                                    Modifier.padding(top = 6.dp, start = 4.dp).animateItem(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.TrendingUp, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                    Text(section.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                            when {
                                loading -> item(key = "trends_loading", contentType = "loading") {
                                    ListRowSkeleton(count = 5)
                                }
                                error != null && trends.isEmpty() -> item(key = "trends_error", contentType = "error") {
                                    ErrorView(error, onRetry = { load() })
                                }
                                trends.isEmpty() -> item(key = "trends_empty", contentType = "empty") {
                                    Text(
                                        "No trends available right now. Pull to refresh.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                                else -> item(key = "trends_stack", contentType = "trend_stack") {
                                    Column(
                                        Modifier.fillMaxWidth().animateItem(),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        trends.forEachIndexed { idx, trend ->
                                            TrendCard(
                                                rank = idx + 1,
                                                trend = trend,
                                                first = idx == 0,
                                                last = idx == trends.lastIndex,
                                            ) {
                                                nav.openSearch(trend.query.ifBlank { trend.name })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    i++
                }
            }
        }
    }

    if (showClearRecentsDialog) {
        AlertDialog(
            onDismissRequest = { showClearRecentsDialog = false },
            title = { Text("Clear recently visited?") },
            text = { Text("This clears your recently visited accounts list on this device.") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearRecentsDialog = false
                        app.recentProfiles.clearRecent()
                        nav.showSnackbar("Cleared recently visited accounts")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_clear_recents"),
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearRecentsDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ExploreQuickTile(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = cs.surfaceContainerLow,
        modifier = modifier,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = cs.primary, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TrendCard(
    rank: Int,
    trend: TrendItem,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .groupRowClip(first = first, last = last)
            .clickable(onClick = onClick)
            .testTag("trend_${trend.name}"),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "$rank",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = cs.primary,
                modifier = Modifier.width(22.dp),
            )
            Column(Modifier.weight(1f)) {
                if (!trend.category.isNullOrBlank()) {
                    Text(trend.category, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
                Text(
                    trend.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!trend.tweetCountLabel.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(trend.tweetCountLabel, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}
