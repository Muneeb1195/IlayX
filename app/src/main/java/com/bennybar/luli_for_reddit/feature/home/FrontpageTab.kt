package com.bennybar.luli_for_reddit.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.FeedFab
import com.bennybar.luli_for_reddit.feature.feed.TweetListView
import com.bennybar.luli_for_reddit.feature.feed.rememberFabScroll
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.HeaderHeight
import kotlinx.coroutines.launch

private sealed class HomeFeedChoice(val label: String, val tag: String) {
    data object ForYou : HomeFeedChoice("For You", "feed_tab_for_you")
    data object Following : HomeFeedChoice("Following", "feed_tab_following")
    data object IlayMix : HomeFeedChoice("Ilay Mix", "feed_tab_ilay_mix")
    data class PinnedList(val id: String, val name: String) : HomeFeedChoice(name, "feed_tab_list_$id")
    data class PinnedCommunity(val id: String, val name: String) : HomeFeedChoice(name, "feed_tab_comm_$id")
}

/**
 * Home tab: X For You, Following, Ilay Mix (on-device ranker), and any pinned X Lists / Communities
 * with Bloom header heights, SideBar button, and collapsing spring FAB.
 */
@Composable
fun FrontpageTab(bottomBarSpace: Dp) {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val fabScroll = rememberFabScroll()
    val scrollToTop = LocalScrollToTop.current

    val choices = remember(
        settings.pinnedListIds,
        settings.pinnedListNames,
        settings.pinnedCommunityIds,
        settings.pinnedCommunityNames,
    ) {
        buildList {
            add(HomeFeedChoice.ForYou)
            add(HomeFeedChoice.Following)
            add(HomeFeedChoice.IlayMix)
            settings.pinnedListIds.forEach { id ->
                add(HomeFeedChoice.PinnedList(id, settings.pinnedListNames[id]?.takeIf { it.isNotBlank() } ?: "List"))
            }
            settings.pinnedCommunityIds.forEach { id ->
                add(HomeFeedChoice.PinnedCommunity(id, settings.pinnedCommunityNames[id]?.takeIf { it.isNotBlank() } ?: "Community"))
            }
        }
    }

    var selectedIdx by rememberSaveable { mutableIntStateOf(if (settings.defaultHomeTab == 1) 1 else 0) }
    val safeIdx = selectedIdx.coerceIn(0, choices.lastIndex)
    val active = choices[safeIdx]

    val controller = remember(active) {
        when (active) {
            HomeFeedChoice.ForYou -> app.feed.forYou()
            HomeFeedChoice.Following -> app.feed.following()
            HomeFeedChoice.IlayMix -> app.feed.ilayMix()
            is HomeFeedChoice.PinnedList -> app.feed.listFeed(active.id)
            is HomeFeedChoice.PinnedCommunity -> app.feed.communityFeed(active.id)
        }
    }
    val listState = rememberLazyListState()

    LaunchedEffect(scrollToTop) {
        scrollToTop?.collect { tab ->
            if (tab == 0) listState.animateScrollToItem(0)
        }
    }

    val headerTopPad = when (settings.headerHeight) {
        HeaderHeight.FOLDED -> 2.dp
        HeaderHeight.MEDIUM -> 8.dp
        HeaderHeight.TALL -> 18.dp
    }
    val titleSize = when (settings.headerHeight) {
        HeaderHeight.FOLDED -> 20.sp
        HeaderHeight.MEDIUM -> 24.sp
        HeaderHeight.TALL -> 28.sp
    }

    Box(Modifier.fillMaxSize().nestedScroll(fabScroll)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Bloom header bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = if (LocalSideBar.current != null) 6.dp else 18.dp, end = 8.dp, top = headerTopPad, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SideBarButton()
                    Text(
                        "Ilay for X",
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = titleSize),
                        fontWeight = FontWeight.Bold,
                    )
                }
                Row {
                    IconButton(onClick = { nav.openSearch() }, modifier = Modifier.testTag("home_search_button")) {
                        Icon(Icons.Rounded.Search, "Search X")
                    }
                    IconButton(onClick = { nav.push(Route.Settings) }, modifier = Modifier.testTag("home_settings_button")) {
                        Icon(Icons.Rounded.Settings, "Settings")
                    }
                }
            }

            // Timeline pill selector
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(choices) { idx, item ->
                    FilterChip(
                        selected = idx == safeIdx,
                        onClick = { selectedIdx = idx },
                        label = { Text(item.label) },
                        modifier = Modifier.testTag(item.tag),
                    )
                }
            }

            TweetListView(
                controller = controller,
                listState = listState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomBarSpace + 72.dp),
                emptyMessage = when (active) {
                    HomeFeedChoice.Following -> "Follow accounts on X to see their posts here."
                    HomeFeedChoice.IlayMix -> "Open and engage with posts to personalize your on-device Ilay Mix."
                    else -> "No posts loaded yet. Pull down to refresh."
                },
            )
        }

        if (app.session.isSignedIn) {
            FeedFab(
                kind = settings.homeFab,
                expanded = fabScroll.expanded,
                hideOnScroll = settings.fabHideOnScroll,
                onNewPost = { nav.openComposer() },
                onSearch = { nav.openSearch() },
                onTop = { scope.launch { listState.animateScrollToItem(0) } },
                onRefresh = { controller.refresh() },
                onHideRead = {},
                onBrowseMedia = {},
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = bottomBarSpace - 6.dp)
                    .testTag("home_compose_fab"),
            )
        }
    }
}
