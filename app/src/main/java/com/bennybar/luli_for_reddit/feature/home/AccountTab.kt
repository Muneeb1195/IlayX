package com.bennybar.luli_for_reddit.feature.home

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Drafts
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.auth.SessionState
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.feature.feed.CollapsingTitleBar
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.XAvatar
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberCollapsingTitle
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.ui.groupRowClip
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.launch

/** Profile & Account Hub tab: signed-in X account, multi-account switcher, personal library, and settings. */
@Composable
fun AccountTab(bottomBarSpace: Dp) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val view = rememberView()
    val cs = MaterialTheme.colorScheme
    val borderAlpha = if (cs.surface.luminance() < 0.5f) 0.24f else 0.14f
    val sessionState by app.session.state.collectAsStateWithLifecycle()
    val accountsTick by app.session.accountsVersion.collectAsStateWithLifecycle()
    val draftsTick by app.drafts.changes.collectAsStateWithLifecycle()
    val offlineItems by app.offline.state.collectAsStateWithLifecycle()
    val historyItems by app.history.state.collectAsStateWithLifecycle()
    val summaryItems by app.summaries.items.collectAsStateWithLifecycle()
    val draftsCount = remember(draftsTick, accountsTick) { app.drafts.list().size }
    val accounts = remember(accountsTick) { app.session.savedAccounts() }
    val loggedIn = (sessionState as? SessionState.LoggedIn)?.session
    val cachedProfile = remember(loggedIn?.handle) {
        loggedIn?.handle?.takeIf { it.isNotBlank() }?.let { h ->
            app.screenState.getProfile(h)?.user ?: app.repository.cachedUserSnapshot(h)
        }
    }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var switchingAccount by remember { mutableStateOf(false) }
    val listState = rememberPersistentLazyListState("account")
    val collapsing = rememberCollapsingTitle {
        listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
    }
    val scrollToTop = LocalScrollToTop.current
    LaunchedEffect(scrollToTop) {
        scrollToTop?.collect { tab ->
            if (tab == 3) listState.animateScrollToItem(0)
        }
    }

    Column(Modifier.fillMaxSize().collapsingHeader(collapsing)) {
        CollapsingTitleBar(
            state = collapsing,
            title = "Profile",
            hasNavigation = LocalSideBar.current != null,
            navigation = { if (LocalSideBar.current != null) SideBarButton() },
            actions = {},
        )
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = bottomBarSpace + 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "account_card", contentType = "account_card") {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (loggedIn != null && !loggedIn.anonymous) {
                            val user = XUser(
                                id = loggedIn.userId,
                                handle = loggedIn.handle,
                                displayName = loggedIn.displayName,
                                avatarUrl = loggedIn.avatarUrl,
                            )
                            Row(
                                Modifier.fillMaxWidth().clickable { nav.openUser(loggedIn.handle) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                XAvatar(user, size = 56.dp)
                                Spacer(Modifier.width(14.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        loggedIn.displayName.ifBlank { loggedIn.handle },
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        "@${loggedIn.handle}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                FilledTonalButton(
                                    onClick = { nav.openUser(loggedIn.handle) },
                                    modifier = Modifier.testTag("account_view_profile"),
                                ) { Text("Profile") }
                            }
                            if (cachedProfile != null && (cachedProfile.followingCount > 0 || cachedProfile.followersCount > 0)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Text(
                                        "${formatCount(cachedProfile.followingCount)} Following",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                nav.openFollowList(cachedProfile.id, cachedProfile.handle, cachedProfile.displayName, initialTab = 0)
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                    Text(
                                        "${formatCount(cachedProfile.followersCount)} Followers",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable {
                                                nav.openFollowList(cachedProfile.id, cachedProfile.handle, cachedProfile.displayName, initialTab = 1)
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        } else {
                            Text("Not signed in", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "Sign in with your X account for For You, Following, posting, bookmarks, Lists, and DMs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                            Button(
                                onClick = { nav.push(Route.WebLogin(clearFirst = true)) },
                                modifier = Modifier.testTag("account_signin_button"),
                            ) { Text("Sign in with X") }
                        }

                        // Multi-account switcher with real avatars
                        if (accounts.size > 1) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                            Text("Switch Account", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                accounts.forEach { acc ->
                                    val isActive = acc.handle.equals(loggedIn?.handle, ignoreCase = true)
                                    if (!isActive) {
                                        val accUser = XUser(
                                            id = acc.userId,
                                            handle = acc.handle,
                                            displayName = acc.displayName,
                                            avatarUrl = acc.avatarUrl,
                                        )
                                        Row(
                                            Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 52.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .clickable(enabled = !switchingAccount) {
                                                    if (switchingAccount) return@clickable
                                                    Haptics.selection(view)
                                                    scope.launch {
                                                        switchingAccount = true
                                                        try {
                                                            app.session.switchAccount(acc.handle)
                                                            nav.showSnackbar("Switched to @${acc.handle}")
                                                        } finally {
                                                            switchingAccount = false
                                                        }
                                                    }
                                                }
                                                .padding(horizontal = 8.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            XAvatar(accUser, size = 36.dp)
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    acc.displayName.ifBlank { "@${acc.handle}" },
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    "@${acc.handle}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 1,
                                                )
                                            }
                                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = { nav.push(Route.WebLogin(clearFirst = true)) },
                                modifier = Modifier.weight(1f).testTag("account_add_button"),
                            ) {
                                Icon(Icons.Rounded.PersonAdd, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add account")
                            }
                            if (loggedIn != null && !loggedIn.anonymous) {
                                OutlinedButton(
                                    onClick = { showLogoutDialog = true },
                                    border = BorderStroke(1.dp, cs.error.copy(alpha = 0.5f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                                    modifier = Modifier.weight(1f).testTag("account_logout_button"),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Logout, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Sign out")
                                }
                            }
                        }
                    }
                }
            }

            item(key = "library_group", contentType = "menu_group") {
                val libraryRows = listOf(
                    AccountEntry("Bookmarks", Icons.Rounded.Bookmark, "menu_bookmarks", null) { nav.push(Route.Bookmarks) },
                    AccountEntry("Saved Offline", Icons.Rounded.OfflinePin, "menu_offline", offlineItems.size.takeIf { it > 0 }) { nav.push(Route.Offline) },
                    AccountEntry("Reading History", Icons.Rounded.History, "menu_history", historyItems.size.takeIf { it > 0 }) { nav.push(Route.History) },
                    AccountEntry("Drafts", Icons.Rounded.Drafts, "menu_drafts", draftsCount.takeIf { it > 0 }) { nav.push(Route.Drafts) },
                    AccountEntry("Daily Digest", Icons.Rounded.Newspaper, "menu_digest", null) { nav.push(Route.Digest) },
                    AccountEntry("AI Summaries", Icons.Rounded.AutoAwesome, "menu_summaries", summaryItems.size.takeIf { it > 0 }) { nav.push(Route.Summaries) },
                    AccountEntry("Browse Media", Icons.Outlined.VideoLibrary, "menu_media_browser", null) { nav.push(Route.MediaBrowser("ilay_mix")) },
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        "Library",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 10.dp, bottom = 4.dp),
                    )
                    libraryRows.forEachIndexed { idx, entry ->
                        AccountMenuRow(
                            entry = entry,
                            badgeBg = cs.primaryContainer,
                            badgeFg = cs.onPrimaryContainer,
                            borderAlpha = borderAlpha,
                            first = idx == 0,
                            last = idx == libraryRows.lastIndex,
                        )
                    }
                }
            }

            item(key = "app_group", contentType = "menu_group") {
                val appRows = listOf(
                    AccountEntry("Settings & X Health", Icons.Rounded.Settings, "menu_settings", null) { nav.push(Route.Settings) },
                    AccountEntry("X Account Settings (Web)", Icons.Rounded.OpenInBrowser, "menu_x_web", null) {
                        nav.openXWeb(XConstants.ACCOUNT_SETTINGS_URL, "X Account Settings")
                    },
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        "App & Account",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 10.dp, bottom = 4.dp),
                    )
                    appRows.forEachIndexed { idx, entry ->
                        AccountMenuRow(
                            entry = entry,
                            badgeBg = cs.secondaryContainer,
                            badgeFg = cs.onSecondaryContainer,
                            borderAlpha = borderAlpha,
                            first = idx == 0,
                            last = idx == appRows.lastIndex,
                        )
                    }
                }
            }
        }
    }

    if (showLogoutDialog) {
        val handleLabel = loggedIn?.handle?.takeIf { it.isNotBlank() }?.let { "@$it" } ?: "your X account"
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("Sign out of $handleLabel?") },
            text = { Text("You will need to sign in again to access timelines, bookmarks, Lists, and Direct Messages for this account.") },
            confirmButton = {
                Button(
                    onClick = {
                        showLogoutDialog = false
                        scope.launch {
                            val currentHandle = loggedIn?.handle
                            if (!currentHandle.isNullOrBlank()) {
                                app.session.removeAccount(currentHandle)
                                nav.showSnackbar("Signed out of @$currentHandle")
                            } else {
                                app.session.logout()
                                nav.showSnackbar("Signed out")
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = cs.error,
                        contentColor = cs.onError,
                    ),
                    modifier = Modifier.testTag("confirm_logout_button"),
                ) { Text("Sign out") }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) { Text("Cancel") }
            },
        )
    }
}

private data class AccountEntry(
    val title: String,
    val icon: ImageVector,
    val tag: String,
    val count: Int?,
    val onClick: () -> Unit,
)

@Composable
private fun AccountMenuRow(
    entry: AccountEntry,
    badgeBg: Color,
    badgeFg: Color,
    borderAlpha: Float,
    first: Boolean,
    last: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val view = rememberView()
    Surface(
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = Modifier
            .fillMaxWidth()
            .groupRowClip(first = first, last = last)
            .clickable {
                Haptics.selection(view)
                entry.onClick()
            }
            .testTag(entry.tag),
    ) {
        Row(
            Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(badgeBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(entry.icon, null, tint = badgeFg, modifier = Modifier.size(19.dp))
            }
            Spacer(Modifier.width(14.dp))
            Text(
                entry.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            if (entry.count != null) {
                Surface(shape = CircleShape, color = cs.surfaceContainerHigh) {
                    Text(
                        text = if (entry.count > 999) "999+" else "${entry.count}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        }
    }
}
