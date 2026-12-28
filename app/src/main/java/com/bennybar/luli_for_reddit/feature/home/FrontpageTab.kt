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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.TweetListView
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route

private sealed class HomeFeedChoice(val label: String, val tag: String) {
    data object ForYou : HomeFeedChoice("For You", "feed_tab_for_you")
    data object Following : HomeFeedChoice("Following", "feed_tab_following")
    data class PinnedList(val id: String) : HomeFeedChoice("List", "feed_tab_list_$id")
    data class PinnedCommunity(val id: String) : HomeFeedChoice("Community", "feed_tab_comm_$id")
}

/** Home tab: For You, Following, and any pinned X Lists / Communities + floating Compose button. */
@Composable
fun FrontpageTab(bottomBarSpace: Dp) {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()

    val choices = remember(settings.pinnedListIds, settings.pinnedCommunityIds) {
        buildList {
            add(HomeFeedChoice.ForYou)
            add(HomeFeedChoice.Following)
            settings.pinnedListIds.forEach { add(HomeFeedChoice.PinnedList(it)) }
            settings.pinnedCommunityIds.forEach { add(HomeFeedChoice.PinnedCommunity(it)) }
        }
    }

    var selectedIdx by rememberSaveable { mutableIntStateOf(if (settings.defaultHomeTab == 1) 1 else 0) }
    val safeIdx = selectedIdx.coerceIn(0, choices.lastIndex)
    val active = choices[safeIdx]

    val controller = remember(active) {
        when (active) {
            HomeFeedChoice.ForYou -> app.feed.forYou()
            HomeFeedChoice.Following -> app.feed.following()
            is HomeFeedChoice.PinnedList -> app.feed.listFeed(active.id)
            is HomeFeedChoice.PinnedCommunity -> app.feed.communityFeed(active.id)
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            // Bloom header bar
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "Ilay for X",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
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
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomBarSpace + 68.dp),
                emptyMessage = if (active == HomeFeedChoice.Following) {
                    "Follow accounts on X to see their posts here."
                } else {
                    "No posts loaded yet. Pull down to refresh."
                },
            )
        }

        if (app.session.isSignedIn) {
            FloatingActionButton(
                onClick = { nav.openComposer() },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = bottomBarSpace - 6.dp)
                    .testTag("home_compose_fab"),
            ) {
                Icon(Icons.Rounded.Edit, "Compose new post")
            }
        }
    }
}
