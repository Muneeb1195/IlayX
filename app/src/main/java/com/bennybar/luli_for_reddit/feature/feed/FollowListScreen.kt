package com.bennybar.luli_for_reddit.feature.feed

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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.RefreshBox
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Tabbed Following / Followers directory for an X user profile backed by X's live
 * `Following` and `Followers` GraphQL endpoints with pagination and quick follow toggles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FollowListScreen(
    userId: String,
    handle: String,
    displayName: String = "",
    initialTab: Int = 0,
) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val cleanHandle = handle.trim().removePrefix("@")
    val myHandle = app.session.handle.trim().removePrefix("@")

    var selectedTab by rememberSaveable(userId, initialTab) {
        mutableIntStateOf(initialTab.coerceIn(0, 1))
    }
    var users by remember(userId, selectedTab) { mutableStateOf<List<XUser>>(emptyList()) }
    var nextCursor by remember(userId, selectedTab) { mutableStateOf<String?>(null) }
    var loading by remember(userId, selectedTab) { mutableStateOf(true) }
    var refreshing by remember(userId, selectedTab) { mutableStateOf(false) }
    var loadingMore by remember(userId, selectedTab) { mutableStateOf(false) }
    var error by remember(userId, selectedTab) { mutableStateOf<Throwable?>(null) }
    var reloadNonce by remember(userId, selectedTab) { mutableIntStateOf(0) }
    val followOverrides = remember { mutableStateMapOf<String, Boolean>() }
    val listState = rememberLazyListState()

    val isFollowers = selectedTab == 1

    suspend fun loadInitial(isPullRefresh: Boolean) {
        if (isPullRefresh) refreshing = true else loading = users.isEmpty()
        error = null
        runCatchingCancellable {
            app.repository.followList(
                userId = userId,
                followers = isFollowers,
                cursor = null,
                handle = cleanHandle,
            )
        }.onSuccess { (pageUsers, cursor) ->
            users = pageUsers
            nextCursor = cursor?.takeIf { it.isNotBlank() }
        }.onFailure { err ->
            if (users.isEmpty()) error = err
            else nav.showSnackbar(err.message ?: "Couldn't refresh list")
        }
        loading = false
        refreshing = false
    }

    suspend fun loadNextPage() {
        val cursor = nextCursor ?: return
        if (loadingMore || loading || refreshing) return
        loadingMore = true
        runCatchingCancellable {
            app.repository.followList(
                userId = userId,
                followers = isFollowers,
                cursor = cursor,
                handle = cleanHandle,
            )
        }.onSuccess { (moreUsers, cursorNext) ->
            val seen = users.mapTo(HashSet()) { it.id.ifBlank { it.handle.lowercase() } }
            val appended = moreUsers.filter { seen.add(it.id.ifBlank { it.handle.lowercase() }) }
            users = users + appended
            nextCursor = cursorNext?.takeIf { it.isNotBlank() && it != cursor && appended.isNotEmpty() }
        }.onFailure { err ->
            nav.showSnackbar(err.message ?: "Couldn't load more accounts")
            nextCursor = null
        }
        loadingMore = false
    }

    LaunchedEffect(userId, selectedTab, reloadNonce) {
        loadInitial(isPullRefresh = false)
    }

    LaunchedEffect(listState, users.size, nextCursor) {
        if (nextCursor == null || users.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastIdx ->
                if (lastIdx >= (users.size - 5).coerceAtLeast(0)) {
                    loadNextPage()
                }
            }
    }

    Scaffold(
        topBar = {
            BloomTopBar(title = displayName.ifBlank { "@$cleanHandle" })
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Following") },
                    modifier = Modifier.testTag("follow_tab_following"),
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("Followers") },
                    modifier = Modifier.testTag("follow_tab_followers"),
                )
            }
            RefreshBox(
                isRefreshing = refreshing,
                onRefresh = { scope.launch { loadInitial(isPullRefresh = true) } },
                modifier = Modifier.fillMaxSize(),
            ) {
                when {
                    loading && users.isEmpty() -> Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) { Loading() }

                    error != null && users.isEmpty() -> ErrorView(
                        error,
                        Modifier.fillMaxSize(),
                        onRetry = { reloadNonce++ },
                    )

                    users.isEmpty() -> Box(
                        Modifier.fillMaxSize().padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            if (isFollowers) "No followers to show." else "Not following anyone yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    else -> LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            items = users,
                            key = { it.id.ifBlank { it.handle.lowercase() } },
                            contentType = { "follow_user_row" },
                        ) { target ->
                            val isSelf = target.handle.equals(myHandle, ignoreCase = true)
                            val key = target.id.ifBlank { target.handle.lowercase() }
                            val isFollowing = followOverrides[key] ?: target.isFollowing
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { nav.openUser(target) }
                                    .testTag("follow_user_${target.handle.lowercase()}"),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    XAvatar(user = target, size = 44.dp, onClick = { nav.openUser(target) })
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                target.displayName.ifBlank { target.handle },
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false),
                                            )
                                            VerifiedBadge(target.verifiedType, target.isProtected)
                                        }
                                        Text(
                                            "@${target.handle}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (target.bio.isNotBlank()) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                target.bio,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    if (!isSelf) {
                                        Spacer(Modifier.width(8.dp))
                                        val onToggle = {
                                            app.actions.setFollow(
                                                userId = target.id,
                                                handle = target.handle,
                                                follow = !isFollowing,
                                                onStateChange = { updated -> followOverrides[key] = updated },
                                                nav = nav,
                                            )
                                        }
                                        if (isFollowing) {
                                            FilledTonalButton(
                                                onClick = onToggle,
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            ) { Text("Following") }
                                        } else {
                                            Button(
                                                onClick = onToggle,
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                            ) { Text("Follow") }
                                        }
                                    }
                                }
                            }
                        }
                        if (loadingMore) {
                            item(key = "follow_loading_more") {
                                Box(
                                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) { Loading(Modifier.size(36.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }
}
