package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState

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

/**
 * Resolves a persisted logical tab name against [visibleTabs] so dynamically inserting or removing
 * tabs (e.g., Highlights appearing after self verification loads) never silently jumps the user to
 * a different tab.
 */
internal fun resolveProfileTab(visibleTabs: List<ProfileTab>, selectedTabName: String?): ProfileTab =
    visibleTabs.firstOrNull { it.name == selectedTabName } ?: visibleTabs.firstOrNull() ?: ProfileTab.POSTS

internal fun buildDmConversationId(a: String, b: String): String {
    val ta = a.trim()
    val tb = b.trim()
    val la = ta.toLongOrNull()
    val lb = tb.toLongOrNull()
    return if (la != null && lb != null) {
        if (la <= lb) "$la-$lb" else "$lb-$la"
    } else {
        "$ta-$tb"
    }
}

@Composable
fun UserProfileScreen(handle: String) {
    val cleanHandle = remember(handle) { handle.trim().removePrefix("@") }
    val nav = LocalNavigator.current
    val favorites by app.recentProfiles.favorites.collectAsStateWithLifecycle()
    val contentFilters by app.contentFilters.state.collectAsStateWithLifecycle()
    val normalizedHandle = remember(cleanHandle) { cleanHandle.lowercase() }
    val isFavorite = remember(favorites, cleanHandle) {
        favorites.any { it.handle.equals(cleanHandle, ignoreCase = true) }
    }
    val isMuted = normalizedHandle in contentFilters.mutedHandles
    val isBlocked = normalizedHandle in contentFilters.blockedHandles

    val initialSnap = remember(cleanHandle) { app.screenState.getProfile(cleanHandle) }
    val previewUser = remember(cleanHandle) {
        initialSnap?.user
            ?: NavCache.getUser(cleanHandle)?.takeIf { it.id.isNotBlank() }
            ?: app.repository.cachedUserSnapshot(cleanHandle)?.takeIf { it.id.isNotBlank() }
    }
    var user by remember(cleanHandle) { mutableStateOf(previewUser) }
    var loading by remember(cleanHandle) { mutableStateOf(previewUser == null) }
    var error by remember(cleanHandle) { mutableStateOf<Throwable?>(null) }
    var following by remember(cleanHandle) {
        mutableStateOf(initialSnap?.following ?: previewUser?.isFollowing ?: false)
    }
    var activeTabName by rememberSaveable(cleanHandle) { mutableStateOf(ProfileTab.POSTS.name) }
    var reloadNonce by remember(cleanHandle) { mutableIntStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var listsSheetOpen by remember { mutableStateOf(false) }
    var showBlockDialog by remember { mutableStateOf(false) }

    // Structured profile load: cancelling/restarting automatically on handle change or manual retry
    // prevents out-of-order network responses from overwriting fresher profile state.
    LaunchedEffect(cleanHandle, reloadNonce) {
        if (reloadNonce == 0) {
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
        }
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

    val isSelf = user?.handle?.equals(app.session.handle, ignoreCase = true) == true ||
        cleanHandle.equals(app.session.handle, ignoreCase = true)
    val verifiedType = user?.verifiedType ?: VerifiedType.NONE
    val visibleTabs = remember(isSelf, verifiedType) { visibleProfileTabs(isSelf, verifiedType) }
    val activeTab = remember(visibleTabs, activeTabName) { resolveProfileTab(visibleTabs, activeTabName) }
    val safeTabIdx = visibleTabs.indexOf(activeTab).coerceAtLeast(0)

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
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.testTag("profile_more_button"),
                        ) {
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
                                        if (isBlocked) {
                                            app.actions.setBlockUser(user?.id.orEmpty(), cleanHandle, block = false, nav = nav)
                                        } else {
                                            showBlockDialog = true
                                        }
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
                                modifier = Modifier.testTag("profile_open_web_menu_item"),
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
            error != null && user == null -> ErrorView(error, Modifier.padding(pad), onRetry = { reloadNonce++ })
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
                                    { nav.openDm(buildDmConversationId(myId, profile.id), profile.displayName, profile.handle) }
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
                                        onClick = { activeTabName = tab.name },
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

    if (showBlockDialog) {
        AlertDialog(
            onDismissRequest = { showBlockDialog = false },
            title = { Text("Block @$cleanHandle?") },
            text = { Text("Posts and replies from @$cleanHandle will be hidden from your timelines.") },
            confirmButton = {
                Button(
                    onClick = {
                        showBlockDialog = false
                        app.actions.setBlockUser(user?.id.orEmpty(), cleanHandle, block = true, nav = nav)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_block_user_button"),
                ) { Text("Block") }
            },
            dismissButton = {
                TextButton(onClick = { showBlockDialog = false }) { Text("Cancel") }
            },
        )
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
