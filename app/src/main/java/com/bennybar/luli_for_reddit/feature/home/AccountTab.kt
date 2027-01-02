package com.bennybar.luli_for_reddit.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Drafts
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwitchAccount
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.auth.SessionState
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.feature.feed.CollapsingTitleBar
import com.bennybar.luli_for_reddit.feature.feed.XAvatar
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberCollapsingTitle
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.launch

/** Profile & Account Hub tab: signed-in X account, multi-account switcher, and quick tools. */
@Composable
fun AccountTab(bottomBarSpace: Dp) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val sessionState by app.session.state.collectAsStateWithLifecycle()
    val accountsTick by app.session.accountsVersion.collectAsStateWithLifecycle()
    val accounts = remember(accountsTick) { app.session.savedAccounts() }
    val loggedIn = (sessionState as? SessionState.LoggedIn)?.session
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
        item(key = "account_card", contentType = "account_card") {
            Surface(
                shape = RoundedCornerShape(26.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                                )
                                Text(
                                    "@${loggedIn.handle}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FilledTonalButton(
                                onClick = { nav.openUser(loggedIn.handle) },
                                modifier = Modifier.testTag("account_view_profile"),
                            ) { Text("Profile") }
                        }
                    } else {
                        Text("Not signed in", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Sign in with your X account for For You, Following, posting, bookmarks, Lists, and DMs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = { nav.push(Route.WebLogin(clearFirst = true)) },
                            modifier = Modifier.testTag("account_signin_button"),
                        ) { Text("Sign in with X") }
                    }

                    // Multi-account switcher
                    if (accounts.size > 1) {
                        HorizontalDivider()
                        Text("Switch Account", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        accounts.forEach { acc ->
                            val isActive = acc.handle.equals(loggedIn?.handle, ignoreCase = true)
                            if (!isActive) {
                                ListItem(
                                    headlineContent = { Text("@${acc.handle}") },
                                    supportingContent = { Text(acc.displayName) },
                                    leadingContent = { Icon(Icons.Rounded.SwitchAccount, null) },
                                    modifier = Modifier.clickable(enabled = !switchingAccount) {
                                        if (switchingAccount) return@clickable
                                        scope.launch {
                                            switchingAccount = true
                                            try {
                                                app.session.switchAccount(acc.handle)
                                                nav.showSnackbar("Switched to @${acc.handle}")
                                            } finally {
                                                switchingAccount = false
                                            }
                                        }
                                    },
                                )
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
                            FilledTonalButton(
                                onClick = { showLogoutDialog = true },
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
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    AccountMenuRow("Bookmarks", Icons.Rounded.Bookmark, "menu_bookmarks") { nav.push(Route.Bookmarks) }
                    AccountMenuRow("Lists", Icons.AutoMirrored.Rounded.List, "menu_lists") { nav.push(Route.Lists) }
                    AccountMenuRow("Communities", Icons.Rounded.Groups, "menu_communities") { nav.push(Route.Communities) }
                    AccountMenuRow("Daily Digest", Icons.Rounded.Newspaper, "menu_digest") { nav.push(Route.Digest) }
                    AccountMenuRow("AI Summaries", Icons.Rounded.AutoAwesome, "menu_summaries") { nav.push(Route.Summaries) }
                    AccountMenuRow("Browse Media", Icons.Outlined.VideoLibrary, "menu_media_browser") { nav.push(Route.MediaBrowser("ilay_mix")) }
                    AccountMenuRow("Saved Offline", Icons.Rounded.OfflinePin, "menu_offline") { nav.push(Route.Offline) }
                    AccountMenuRow("Reading History", Icons.Rounded.History, "menu_history") { nav.push(Route.History) }
                    AccountMenuRow("Drafts", Icons.Rounded.Drafts, "menu_drafts") { nav.push(Route.Drafts) }
                }
            }
        }

        item(key = "app_group", contentType = "menu_group") {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    AccountMenuRow("Settings & X Health", Icons.Rounded.Settings, "menu_settings") { nav.push(Route.Settings) }
                    AccountMenuRow("X Account Settings (Web)", Icons.Rounded.OpenInBrowser, "menu_x_web") {
                        nav.openXWeb(XConstants.ACCOUNT_SETTINGS_URL, "X Account Settings")
                    }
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
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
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

@Composable
private fun AccountMenuRow(
    title: String,
    icon: ImageVector,
    tag: String,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title, fontWeight = FontWeight.Medium) },
        leadingContent = { Icon(icon, null, tint = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.clickable(onClick = onClick).testTag(tag),
    )
}
