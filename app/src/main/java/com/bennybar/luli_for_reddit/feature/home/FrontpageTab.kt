package com.bennybar.luli_for_reddit.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.CollapsingTitleBar
import com.bennybar.luli_for_reddit.feature.feed.FeedFab
import com.bennybar.luli_for_reddit.feature.feed.TweetListView
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberCollapsingTitle
import com.bennybar.luli_for_reddit.feature.feed.rememberFabScroll
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import kotlinx.coroutines.launch

private sealed class HomeFeedChoice(val label: String, val tag: String) {
    data object IlayMix : HomeFeedChoice("Ilay Mix", "feed_tab_ilay_mix")
    data object ForYou : HomeFeedChoice("For You", "feed_tab_for_you")
    data object Following : HomeFeedChoice("Following", "feed_tab_following")
    data class PinnedList(val id: String, val name: String) : HomeFeedChoice(name, "feed_tab_list_$id")
    data class PinnedCommunity(val id: String, val name: String) : HomeFeedChoice(name, "feed_tab_comm_$id")
}

/**
 * Home tab: Ilay Mix (first page, on-device ranker), X For You, Following, and any pinned
 * X Lists / Communities with Bloom shrinking collapsing title and collapsing spring FAB.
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
            add(HomeFeedChoice.IlayMix)
            add(HomeFeedChoice.ForYou)
            add(HomeFeedChoice.Following)
            settings.pinnedListIds.forEach { id ->
                add(HomeFeedChoice.PinnedList(id, settings.pinnedListNames[id]?.takeIf { it.isNotBlank() } ?: "List"))
            }
            settings.pinnedCommunityIds.forEach { id ->
                add(HomeFeedChoice.PinnedCommunity(id, settings.pinnedCommunityNames[id]?.takeIf { it.isNotBlank() } ?: "Community"))
            }
        }
    }

    var selectedIdx by rememberSaveable { mutableIntStateOf(if (settings.defaultHomeFollowing) 2 else 0) }
    val safeIdx = selectedIdx.coerceIn(0, choices.lastIndex)
    val active = choices[safeIdx]

    val controller = remember(active) {
        when (active) {
            HomeFeedChoice.IlayMix -> app.feed.ilayMix()
            HomeFeedChoice.ForYou -> app.feed.forYou()
            HomeFeedChoice.Following -> app.feed.following()
            is HomeFeedChoice.PinnedList -> app.feed.listFeed(active.id)
            is HomeFeedChoice.PinnedCommunity -> app.feed.communityFeed(active.id)
        }
    }
    val listState = rememberLazyListState()
    val collapsing = rememberCollapsingTitle {
        listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
    }

    LaunchedEffect(scrollToTop) {
        scrollToTop?.collect { tab ->
            if (tab == 0) listState.animateScrollToItem(0)
        }
    }

    val hasDrawer = LocalSideBar.current != null

    Box(Modifier.fillMaxSize().collapsingHeader(collapsing).nestedScroll(fabScroll)) {
        Column(Modifier.fillMaxSize()) {
            CollapsingTitleBar(
                state = collapsing,
                title = "Ilay for X",
                hasNavigation = hasDrawer,
                navigation = { if (hasDrawer) SideBarButton() },
                actions = {
                    IconButton(onClick = { nav.openSearch() }, modifier = Modifier.testTag("home_search_button")) {
                        Icon(Icons.Rounded.Search, "Search X")
                    }
                    IconButton(onClick = { nav.push(Route.Settings) }, modifier = Modifier.testTag("home_settings_button")) {
                        Icon(Icons.Rounded.Settings, "Settings")
                    }
                },
            )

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
