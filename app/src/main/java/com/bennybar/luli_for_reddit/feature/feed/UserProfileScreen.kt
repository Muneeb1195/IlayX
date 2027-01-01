package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class ProfileTab(val label: String) {
    POSTS("Posts"),
    REPLIES("Replies"),
    MEDIA("Media"),
    LIKES("Likes"),
    HIGHLIGHTS("Highlights"),
}

/**
 * Computes visible profile tabs:
 * - X restricts Likes to the account owner only.
 * - X restricts Highlights to X Premium accounts, so free users viewing their own profile
 *   skip the permanently empty Highlights tab.
 */
internal fun visibleProfileTabs(isSelf: Boolean, verifiedType: VerifiedType): List<ProfileTab> =
    if (isSelf) {
        buildList {
            add(ProfileTab.POSTS)
            add(ProfileTab.REPLIES)
            if (verifiedType != VerifiedType.NONE) add(ProfileTab.HIGHLIGHTS)
            add(ProfileTab.MEDIA)
            add(ProfileTab.LIKES)
        }
    } else {
        listOf(ProfileTab.POSTS, ProfileTab.REPLIES, ProfileTab.HIGHLIGHTS, ProfileTab.MEDIA)
    }

@Composable
fun UserProfileScreen(handle: String) {
    val cleanHandle = remember(handle) { handle.trim().removePrefix("@") }
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val favorites by app.recentProfiles.favorites.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val contentFilters by app.contentFilters.state.collectAsStateWithLifecycle()
    val normalizedHandle = cleanHandle.lowercase()
    val isFavorite = normalizedHandle in favorites.map { it.handle.lowercase() }
    val isMuted = normalizedHandle in contentFilters.mutedHandles
    val isBlocked = normalizedHandle in contentFilters.blockedHandles

    val initialSnap = remember(cleanHandle) { app.screenState.getProfile(cleanHandle) }
    var user by remember(cleanHandle) { mutableStateOf(initialSnap?.user) }
    var loading by remember(cleanHandle) { mutableStateOf(initialSnap == null) }
    var error by remember(cleanHandle) { mutableStateOf<Throwable?>(null) }
    var following by remember(cleanHandle) { mutableStateOf(initialSnap?.following ?: false) }
    var activeTabIndex by rememberSaveable(cleanHandle) { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var listsSheetOpen by remember { mutableStateOf(false) }

    fun loadProfile() {
        scope.launch {
            loading = user == null
            error = null
            runCatchingCancellable { app.repository.userByHandle(cleanHandle) }
                .onSuccess { u ->
                    user = u
                    following = u.isFollowing
                    app.screenState.putProfile(cleanHandle, u, u.isFollowing)
                    app.recentProfiles.recordVisit(u)
                }
                .onFailure { if (user == null) error = it }
            loading = false
        }
    }

    LaunchedEffect(cleanHandle) {
        val warm = app.screenState.getProfile(cleanHandle)
        if (warm != null) {
            user = warm.user
            following = warm.following
            loading = false
            if (System.currentTimeMillis() - warm.fetchedAtMs < 90_000L) return@LaunchedEffect
        } else {
            val cached = runCatchingCancellable { app.repository.readCachedUserProfile(cleanHandle) }.getOrNull()
            if (cached != null) {
                user = cached
                following = cached.isFollowing
                app.screenState.putProfile(cleanHandle, cached, cached.isFollowing, nowMs = 0L)
                loading = false
            }
        }
        loadProfile()
    }

    val isSelf = user?.handle?.equals(app.session.handle, ignoreCase = true) == true ||
        cleanHandle.equals(app.session.handle, ignoreCase = true)
    val verifiedType = user?.verifiedType ?: VerifiedType.NONE
    val visibleTabs = remember(isSelf, verifiedType) { visibleProfileTabs(isSelf, verifiedType) }
    val safeTabIdx = activeTabIndex.coerceIn(0, visibleTabs.lastIndex)
    val activeTab = visibleTabs[safeTabIdx]

    // Gently pre-warm the Replies tab once the profile resolves so tapping Replies feels instant
    // (respects Data Saver, pacer headroom/cooldowns, and shares the same RequestCoalescer key).
    LaunchedEffect(user?.id, activeTab, settings.dataSaver) {
        val u = user ?: return@LaunchedEffect
        if (u.id.isBlank() || activeTab != ProfileTab.POSTS || settings.dataSaver) return@LaunchedEffect
        delay(350L)
        app.repository.prefetchProfileReplies(u.id, u.handle.ifBlank { cleanHandle }, settings.dataSaver)
    }

    val feedController = remember(user?.id, activeTab) {
        val u = user
        if (u == null || u.id.isBlank()) null
        else app.feed.controllerForce(
            key = "profile:${u.id}:${activeTab.name}",
            cacheProvider = { app.repository.readCachedUserTimeline(u.id, activeTab.name.lowercase()) },
        ) { cursor, force ->
            when (activeTab) {
                ProfileTab.POSTS -> app.repository.userTweets(u.id, cursor, handle = u.handle, forceRefresh = force)
                ProfileTab.REPLIES -> app.repository.userReplies(u.id, cursor, handle = u.handle, forceRefresh = force)
                ProfileTab.MEDIA -> app.repository.userMedia(u.id, cursor, handle = u.handle, forceRefresh = force)
                ProfileTab.LIKES -> app.repository.userLikes(u.id, cursor, handle = u.handle, forceRefresh = force)
                ProfileTab.HIGHLIGHTS -> app.repository.userHighlights(u.id, cursor, handle = u.handle, forceRefresh = force)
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
                            if (!isSelf && app.session.account != null && !user?.id.isNullOrBlank()) {
                                DropdownMenuItem(
                                    text = { Text("Add/remove from Lists") },
                                    leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, null) },
                                    onClick = {
                                        menuOpen = false
                                        listsSheetOpen = true
                                    },
                                    modifier = Modifier.testTag("profile_manage_lists_menu_item"),
                                )
                            }
                            if (!isSelf) {
                                DropdownMenuItem(
                                    text = { Text(if (isMuted) "Unmute @$cleanHandle" else "Mute @$cleanHandle") },
                                    leadingIcon = {
                                        Icon(
                                            if (isMuted) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                                            null,
                                        )
                                    },
                                    onClick = {
                                        menuOpen = false
                                        app.actions.setMuteUser(user?.id.orEmpty(), cleanHandle, mute = !isMuted, nav = nav)
                                    },
                                    modifier = Modifier.testTag("profile_mute_menu_item"),
                                )
                                DropdownMenuItem(
                                    text = { Text(if (isBlocked) "Unblock @$cleanHandle" else "Block @$cleanHandle") },
                                    leadingIcon = { Icon(Icons.Rounded.Block, null) },
                                    onClick = {
                                        menuOpen = false
                                        app.actions.setBlockUser(user?.id.orEmpty(), cleanHandle, block = !isBlocked, nav = nav)
                                    },
                                    modifier = Modifier.testTag("profile_block_menu_item"),
                                )
                            }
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
                val feedState by feedController.state.collectAsStateWithLifecycle()
                val profileListState = key(profile.id, activeTab) {
                    rememberPersistentLazyListState(
                        key = "profile:${cleanHandle.lowercase()}:${activeTab.name}",
                        itemCount = feedState.tweets.size,
                    )
                }
                TweetListView(
                    controller = feedController,
                    listState = profileListState,
                    modifier = Modifier.padding(pad),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
                    emptyMessage = "No ${activeTab.label.lowercase()} to show.",
                    viewingHandle = cleanHandle,
                    header = {
                        Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                            ProfileHeaderCard(
                                user = profile,
                                listState = profileListState,
                                isSelf = isSelf,
                                following = following,
                                onToggleFollow = {
                                    app.actions.setFollow(
                                        userId = profile.id,
                                        handle = cleanHandle,
                                        follow = !following,
                                        onStateChange = { following = it },
                                        nav = nav,
                                    )
                                },
                                onMessage = if (!isSelf && myId.isNotBlank() && profile.id.isNotBlank()) {
                                    { nav.openDm(buildDmConversationId(myId, profile.id), profile.displayName) }
                                } else null,
                                onOpenWebsite = { nav.openLink(it) },
                                onOpenAvatar = { url -> nav.openPicture(url, profile.displayName) },
                            )
                            Spacer(Modifier.height(8.dp))
                            PrimaryScrollableTabRow(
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

    val targetUser = user
    if (listsSheetOpen && targetUser != null && targetUser.id.isNotBlank()) {
        AddToListsSheet(
            targetUser = targetUser,
            onDismiss = { listsSheetOpen = false },
            onOpenLists = {
                listsSheetOpen = false
                nav.push(Route.Lists)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddToListsSheet(
    targetUser: XUser,
    onDismiss: () -> Unit,
    onOpenLists: () -> Unit,
) {
    val nav = LocalNavigator.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val allMemberships by app.screenState.listMembershipsFlow.collectAsStateWithLifecycle()
    val addedIds = allMemberships[targetUser.id].orEmpty()
    var lists by remember { mutableStateOf<List<XList>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyIds by remember { mutableStateOf(emptySet<String>()) }

    LaunchedEffect(targetUser.id) {
        loading = true
        error = null
        val myHandle = app.session.handle.trim().removePrefix("@")
        runCatchingCancellable { app.repository.myLists() }
            .onSuccess { all ->
                val owned = all.filter { l ->
                    l.ownerHandle.isBlank() || myHandle.isBlank() || l.ownerHandle.equals(myHandle, ignoreCase = true)
                }
                lists = owned.ifEmpty { all }
            }
            .onFailure { error = it.message ?: "Couldn't load your Lists" }
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                "Add or remove @${targetUser.handle}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "Choose a List to add or remove this account.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))

            when {
                loading -> Box(Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = onOpenLists) { Text("Open Lists") }
                }
                lists.isEmpty() -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        "You don't have any X Lists yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = onOpenLists,
                        modifier = Modifier.testTag("empty_lists_open_button"),
                    ) { Text("Create a List") }
                }
                else -> LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(lists, key = { it.id }) { list ->
                        val busy = list.id in busyIds
                        val isAdded = list.id in addedIds
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth().testTag("list_member_row_${list.id}"),
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            list.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (list.isPrivate) {
                                            Icon(
                                                Icons.Rounded.Lock,
                                                "Private list",
                                                Modifier.size(14.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Text(
                                        "${formatCount(list.memberCount)} members",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                if (busy) {
                                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    }
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (isAdded) {
                                            OutlinedButton(
                                                onClick = {
                                                    busyIds = busyIds + list.id
                                                    app.actions.setListMember(
                                                        listId = list.id,
                                                        listName = list.name,
                                                        userId = targetUser.id,
                                                        handle = targetUser.handle,
                                                        add = false,
                                                        nav = nav,
                                                    ) { busyIds = busyIds - list.id }
                                                },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                                modifier = Modifier.testTag("list_remove_member_${list.id}"),
                                            ) {
                                                Icon(Icons.Rounded.PersonRemove, null, Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Remove")
                                            }
                                        } else {
                                            FilledTonalButton(
                                                onClick = {
                                                    busyIds = busyIds + list.id
                                                    app.actions.setListMember(
                                                        listId = list.id,
                                                        listName = list.name,
                                                        userId = targetUser.id,
                                                        handle = targetUser.handle,
                                                        add = true,
                                                        nav = nav,
                                                    ) { busyIds = busyIds - list.id }
                                                },
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                                modifier = Modifier.testTag("list_add_member_${list.id}"),
                                            ) {
                                                Icon(Icons.Rounded.PersonAdd, null, Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Add")
                                            }
                                            IconButton(
                                                onClick = {
                                                    busyIds = busyIds + list.id
                                                    app.actions.setListMember(
                                                        listId = list.id,
                                                        listName = list.name,
                                                        userId = targetUser.id,
                                                        handle = targetUser.handle,
                                                        add = false,
                                                        nav = nav,
                                                    ) { busyIds = busyIds - list.id }
                                                },
                                                modifier = Modifier.testTag("list_remove_existing_${list.id}"),
                                            ) {
                                                Icon(Icons.Rounded.PersonRemove, "Remove from ${list.name}")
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
    }
}

@Composable
private fun ProfileHeaderCard(
    user: XUser,
    listState: androidx.compose.foundation.lazy.LazyListState,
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
            UserBannerHeader(user = user, listState = listState, onOpenAvatar = onOpenAvatar)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
                val nav = LocalNavigator.current
                val haptic = LocalHapticFeedback.current
                if (user.bio.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    TweetRichText(
                        text = user.bio,
                        style = MaterialTheme.typography.bodyMedium,
                        onMentionClick = { nav.openUser(it) },
                        onHashtagClick = { nav.openSearch(it) },
                        onUrlClick = { nav.openLink(it) },
                        onUrlLongClick = { nav.showLinkActionsSheet(it) },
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
                        val websiteUrl = user.website
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(8.dp))
                                .combinedClickable(
                                    onClick = { onOpenWebsite(websiteUrl) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        nav.showLinkActionsSheet(websiteUrl)
                                    },
                                )
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .testTag("profile_website_link"),
                        ) {
                            Icon(Icons.Rounded.Link, "Website", Modifier.size(14.dp), tint = cs.primary)
                            Text(
                                LinkUtils.formatDisplayUrl(websiteUrl, maxLength = 30),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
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
