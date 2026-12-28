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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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

@Composable
fun ListsScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<XList>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Throwable?>(null) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            runCatching { app.repository.myLists() }
                .onSuccess { lists = it }
                .onFailure { error = it }
            loading = false
        }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(topBar = { BloomTopBar("Lists") }) { pad ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> ErrorView(error, Modifier.padding(pad), onRetry = ::load)
            lists.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("You haven't created or followed any X Lists yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().padding(pad),
            ) {
                items(lists, key = { it.id }) { list ->
                    val pinned = list.id in settings.pinnedListIds
                    XListCard(
                        list = list,
                        pinned = pinned,
                        onOpen = { nav.openList(list.id, list.name) },
                        onTogglePin = {
                            val updated = if (pinned) settings.pinnedListIds - list.id else settings.pinnedListIds + list.id
                            app.settings.update { copy(pinnedListIds = updated) }
                            nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned to Home tabs")
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun XListCard(
    list: XList,
    pinned: Boolean,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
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

    Scaffold(
        topBar = {
            BloomTopBar(
                title = listName.ifBlank { "List" },
                actions = {
                    IconButton(onClick = {
                        val updated = if (pinned) settings.pinnedListIds - listId else settings.pinnedListIds + listId
                        app.settings.update { copy(pinnedListIds = updated) }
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
    ) { pad ->
        TweetListView(
            controller = controller,
            modifier = Modifier.padding(pad),
            emptyMessage = "No posts in this List yet.",
        )
    }
}

@Composable
fun CommunitiesScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var communities by remember { mutableStateOf<List<XCommunity>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<Throwable?>(null) }

    fun load() {
        scope.launch {
            loading = true
            error = null
            runCatching { app.repository.myCommunities() }
                .onSuccess { communities = it }
                .onFailure { error = it }
            loading = false
        }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(topBar = { BloomTopBar("Communities") }) { pad ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> ErrorView(error, Modifier.padding(pad), onRetry = ::load)
            communities.isEmpty() -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                Text("No X Communities joined yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().padding(pad),
            ) {
                items(communities, key = { it.id }) { community ->
                    val pinned = community.id in settings.pinnedCommunityIds
                    XCommunityCard(
                        community = community,
                        pinned = pinned,
                        onOpen = { nav.openCommunity(community.id, community.name) },
                        onTogglePin = {
                            val updated = if (pinned) settings.pinnedCommunityIds - community.id else settings.pinnedCommunityIds + community.id
                            app.settings.update { copy(pinnedCommunityIds = updated) }
                            nav.showSnackbar(if (pinned) "Unpinned from Home" else "Pinned to Home tabs")
                        },
                    )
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
    Scaffold(
        topBar = { BloomTopBar(communityName.ifBlank { "Community" }) },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { nav.openComposer(communityId = communityId, communityName = communityName) },
                modifier = Modifier.testTag("community_compose_fab"),
            ) {
                Icon(Icons.Rounded.Edit, "Post to community")
            }
        },
    ) { pad ->
        TweetListView(
            controller = controller,
            modifier = Modifier.padding(pad),
            emptyMessage = "No posts in this Community yet.",
        )
    }
}
