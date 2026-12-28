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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.ErrorView
import kotlinx.coroutines.launch

private enum class ProfileTab(val label: String) {
    POSTS("Posts"),
    REPLIES("Replies"),
    MEDIA("Media"),
    LIKES("Likes"),
    HIGHLIGHTS("Highlights"),
}

@Composable
fun UserProfileScreen(handle: String) {
    val cleanHandle = remember(handle) { handle.trim().removePrefix("@") }
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val favorites by app.recentProfiles.favorites.collectAsStateWithLifecycle()
    val isFavorite = cleanHandle.lowercase() in favorites.map { it.handle.lowercase() }

    var user by remember(cleanHandle) { mutableStateOf<XUser?>(null) }
    var loading by remember(cleanHandle) { mutableStateOf(true) }
    var error by remember(cleanHandle) { mutableStateOf<Throwable?>(null) }
    var following by remember(cleanHandle) { mutableStateOf(false) }
    var activeTabIndex by remember(cleanHandle) { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }

    fun loadProfile() {
        scope.launch {
            loading = true
            error = null
            runCatching { app.repository.userByHandle(cleanHandle) }
                .onSuccess { u ->
                    user = u
                    following = u.isFollowing
                    app.recentProfiles.recordVisit(u)
                }
                .onFailure { error = it }
            loading = false
        }
    }

    LaunchedEffect(cleanHandle) { loadProfile() }

    val isSelf = user?.handle?.equals(app.session.handle, ignoreCase = true) == true ||
        cleanHandle.equals(app.session.handle, ignoreCase = true)
    // X made Likes private to the account owner only.
    val visibleTabs = remember(isSelf) {
        if (isSelf) {
            listOf(ProfileTab.POSTS, ProfileTab.REPLIES, ProfileTab.HIGHLIGHTS, ProfileTab.MEDIA, ProfileTab.LIKES)
        } else {
            listOf(ProfileTab.POSTS, ProfileTab.REPLIES, ProfileTab.HIGHLIGHTS, ProfileTab.MEDIA)
        }
    }
    val safeTabIdx = activeTabIndex.coerceIn(0, visibleTabs.lastIndex)
    val activeTab = visibleTabs[safeTabIdx]
    val feedController = remember(user?.id, activeTab) {
        val u = user
        if (u == null || u.id.isBlank()) null
        else app.feed.controller("profile:${u.id}:${activeTab.name}") { cursor ->
            when (activeTab) {
                ProfileTab.POSTS -> app.repository.userTweets(u.id, cursor, handle = u.handle)
                ProfileTab.REPLIES -> app.repository.userReplies(u.id, cursor, handle = u.handle)
                ProfileTab.MEDIA -> app.repository.userMedia(u.id, cursor, handle = u.handle)
                ProfileTab.LIKES -> app.repository.userLikes(u.id, cursor, handle = u.handle)
                ProfileTab.HIGHLIGHTS -> app.repository.userHighlights(u.id, cursor, handle = u.handle)
            }
        }
    }

    Scaffold(
        topBar = {
            BloomTopBar(
                title = user?.displayName?.ifBlank { "@$cleanHandle" } ?: "@$cleanHandle",
                actions = {
                    IconButton(
                        onClick = { nav.openSearch(fromHandle = cleanHandle) },
                        modifier = Modifier.testTag("profile_search_button"),
                    ) {
                        Icon(Icons.Rounded.Search, "Search posts by @$cleanHandle")
                    }
                    IconButton(
                        onClick = {
                            app.recentProfiles.toggleFavorite(
                                user ?: XUser(id = "", handle = cleanHandle, displayName = cleanHandle),
                            )
                            nav.showSnackbar(if (isFavorite) "Removed from favorites" else "Added to favorites")
                        },
                        modifier = Modifier.testTag("profile_favorite_button"),
                    ) {
                        Icon(
                            if (isFavorite) Icons.Rounded.Star else Icons.Outlined.StarBorder,
                            if (isFavorite) "Unfavorite profile" else "Favorite profile",
                            tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Rounded.MoreVert, "Profile options")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Mute @$cleanHandle") },
                                leadingIcon = { Icon(Icons.Rounded.VolumeOff, null) },
                                onClick = {
                                    menuOpen = false
                                    app.contentFilters.muteAccount(cleanHandle)
                                    user?.id?.let { uid -> scope.launch { runCatching { app.repository.muteUser(uid, true) } } }
                                    nav.showSnackbar("Muted @$cleanHandle")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Block @$cleanHandle") },
                                leadingIcon = { Icon(Icons.Rounded.Block, null) },
                                onClick = {
                                    menuOpen = false
                                    app.contentFilters.add("blocked", cleanHandle)
                                    user?.id?.let { uid -> scope.launch { runCatching { app.repository.blockUser(uid, true) } } }
                                    nav.showSnackbar("Blocked @$cleanHandle")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Open on x.com") },
                                leadingIcon = { Icon(Icons.Rounded.Link, null) },
                                onClick = {
                                    menuOpen = false
                                    nav.openXWeb("${XConstants.BASE_URL}/$cleanHandle", "@$cleanHandle")
                                },
                            )
                        }
                    }
                },
            )
        },
    ) { pad ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null && user == null -> ErrorView(error, Modifier.padding(pad), onRetry = ::loadProfile)
            user != null && feedController != null -> {
                val profile = user!!
                val myId = app.session.session?.userId.orEmpty()
                TweetListView(
                    controller = feedController,
                    modifier = Modifier.padding(pad),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                    emptyMessage = "No ${activeTab.label.lowercase()} to show.",
                    header = {
                        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            ProfileHeaderCard(
                                user = profile,
                                isSelf = isSelf,
                                following = following,
                                onToggleFollow = {
                                    val next = !following
                                    following = next
                                    scope.launch {
                                        runCatching { app.repository.setFollow(profile.id, next) }
                                            .onFailure {
                                                following = !next
                                                nav.showActionError(if (next) "follow" else "unfollow", it)
                                            }
                                    }
                                },
                                onMessage = if (!isSelf && myId.isNotBlank() && profile.id.isNotBlank()) {
                                    { nav.openDm(buildDmConversationId(myId, profile.id), profile.displayName) }
                                } else null,
                                onOpenWebsite = { nav.openLink(it) },
                                onOpenAvatar = { url -> nav.openPicture(url, profile.displayName) },
                            )
                            Spacer(Modifier.height(8.dp))
                            ScrollableTabRow(
                                selectedTabIndex = safeTabIdx,
                                edgePadding = 4.dp,
                                divider = {},
                                containerColor = MaterialTheme.colorScheme.surface,
                            ) {
                                visibleTabs.forEachIndexed { idx, tab ->
                                    Tab(
                                        selected = safeTabIdx == idx,
                                        onClick = { activeTabIndex = idx },
                                        text = { Text(tab.label) },
                                        modifier = Modifier.testTag("profile_tab_${tab.name.lowercase()}"),
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ProfileHeaderCard(
    user: XUser,
    isSelf: Boolean,
    following: Boolean,
    onToggleFollow: () -> Unit,
    onMessage: (() -> Unit)?,
    onOpenWebsite: (String) -> Unit,
    onOpenAvatar: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            // Banner
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(118.dp)
                    .background(cs.primaryContainer),
            ) {
                if (!user.bannerUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = user.bannerUrl,
                        contentDescription = "Profile banner",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    XAvatar(
                        user = user,
                        size = 68.dp,
                        onClick = { user.avatarUrl?.let(onOpenAvatar) },
                    )
                    if (!isSelf) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (onMessage != null) {
                                FilledTonalButton(
                                    onClick = onMessage,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("profile_message_button"),
                                ) {
                                    Icon(Icons.Rounded.Mail, "Message @${user.handle}", Modifier.size(18.dp))
                                }
                            }
                            if (following) {
                                FilledTonalButton(
                                    onClick = onToggleFollow,
                                    modifier = Modifier.testTag("profile_follow_button"),
                                ) { Text("Following") }
                            } else {
                                Button(
                                    onClick = onToggleFollow,
                                    modifier = Modifier.testTag("profile_follow_button"),
                                ) { Text("Follow") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        user.displayName.ifBlank { user.handle },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    VerifiedBadge(user.verifiedType, user.isProtected)
                }
                Text(
                    buildString {
                        append("@${user.handle}")
                        if (user.followsViewer) append(" · Follows you")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                if (user.bio.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    val nav = LocalNavigator.current
                    TweetRichText(
                        text = user.bio,
                        style = MaterialTheme.typography.bodyMedium,
                        onMentionClick = { nav.openUser(it) },
                        onHashtagClick = { nav.openSearch(it) },
                        onUrlClick = { nav.openLink(it) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!user.location.isNullOrBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Icon(Icons.Rounded.LocationOn, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                            Text(user.location, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        }
                    }
                    if (!user.website.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.clickable { onOpenWebsite(user.website) },
                        ) {
                            Icon(Icons.Rounded.Link, null, Modifier.size(14.dp), tint = cs.primary)
                            Text(
                                user.website.removePrefix("https://").removePrefix("http://").take(26),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary,
                            )
                        }
                    }
                }
                if (!user.joinedDate.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.CalendarMonth, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                        Text(user.joinedDate, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        "${formatCount(user.followingCount)} Following",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "${formatCount(user.followersCount)} Followers",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

private fun buildDmConversationId(a: String, b: String): String {
    val la = a.toLongOrNull()
    val lb = b.toLongOrNull()
    return if (la != null && lb != null) {
        if (la <= lb) "$la-$lb" else "$lb-$la"
    } else {
        "$a-$b"
    }
}
