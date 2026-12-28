package com.bennybar.luli_for_reddit.feature.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.inbox.InboxScreen
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import kotlinx.coroutines.launch

/** Back swipe easing shared with MediaApi. */
val BackSwipeEasing = FastOutSlowInEasing

/** Optional side-drawer hook consumed by BloomTopBar. */
val LocalSideBar = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
fun SideBarButton(open: (() -> Unit)? = null) {
    val handler = open ?: LocalSideBar.current ?: return
    IconButton(onClick = handler, modifier = Modifier.testTag("sidebar_button")) {
        Icon(Icons.Rounded.Menu, "Menu")
    }
}

@Composable
fun SideBarPage(route: Route, content: @Composable () -> Unit) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val nav = LocalNavigator.current
    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet {
                Text(
                    "Ilay for X",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                )
                NavigationDrawerItem(
                    label = { Text("Home") },
                    selected = route is Route.Home,
                    onClick = { scope.launch { drawer.close(); nav.openTabFromSideBar(0) } },
                )
                NavigationDrawerItem(
                    label = { Text("Bookmarks") },
                    selected = route is Route.Bookmarks,
                    onClick = { scope.launch { drawer.close(); nav.openFromSideBar(Route.Bookmarks) } },
                )
                NavigationDrawerItem(
                    label = { Text("Lists") },
                    selected = route is Route.Lists,
                    onClick = { scope.launch { drawer.close(); nav.openFromSideBar(Route.Lists) } },
                )
                NavigationDrawerItem(
                    label = { Text("Communities") },
                    selected = route is Route.Communities,
                    onClick = { scope.launch { drawer.close(); nav.openFromSideBar(Route.Communities) } },
                )
                NavigationDrawerItem(
                    label = { Text("Daily Digest") },
                    selected = route is Route.Digest,
                    onClick = { scope.launch { drawer.close(); nav.openFromSideBar(Route.Digest) } },
                )
                NavigationDrawerItem(
                    label = { Text("Settings") },
                    selected = route is Route.Settings,
                    onClick = { scope.launch { drawer.close(); nav.push(Route.Settings) } },
                )
            }
        },
    ) {
        CompositionLocalProvider(LocalSideBar provides { scope.launch { drawer.open() } }) {
            content()
        }
    }
}

private data class HomeNavTab(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val tag: String,
)

private val HOME_TABS = listOf(
    HomeNavTab("Home", Icons.Outlined.Home, Icons.Rounded.Home, "nav_home"),
    HomeNavTab("Explore", Icons.Outlined.Explore, Icons.Rounded.Explore, "nav_explore"),
    HomeNavTab("Inbox", Icons.Outlined.MailOutline, Icons.Rounded.Mail, "nav_inbox"),
    HomeNavTab("Profile", Icons.Outlined.PersonOutline, Icons.Rounded.Person, "nav_profile"),
)

/**
 * Bloom Material 3 Expressive Home Shell with floating "Pop" pill bottom navigation.
 */
@Composable
fun HomeScreen() {
    val nav = LocalNavigator.current
    val tabIndex by app.feed.openTab.collectAsStateWithLifecycle()
    val unread by app.inbox.unreadCount.collectAsStateWithLifecycle()

    DisposableEffect(nav) {
        nav.snackbarBottomPadding = 82.dp
        onDispose { nav.snackbarBottomPadding = 0.dp }
    }

    Box(Modifier.fillMaxSize()) {
        when (tabIndex.coerceIn(0, 3)) {
            0 -> FrontpageTab(bottomBarSpace = 96.dp)
            1 -> ExploreTab(bottomBarSpace = 96.dp)
            2 -> InboxScreen(pushed = false, bottomBarSpace = 96.dp)
            else -> AccountTab(bottomBarSpace = 96.dp)
        }

        // Floating Bloom "Pop" pill navigation bar
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 12.dp, start = 20.dp, end = 20.dp),
        ) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HOME_TABS.forEachIndexed { idx, tab ->
                    val selected = tabIndex == idx
                    val bg = if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0f)
                    val fg = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant

                    Row(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(bg)
                            .clickable { app.feed.openTab.value = idx }
                            .padding(horizontal = if (selected) 16.dp else 14.dp)
                            .testTag(tab.tag),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (idx == 2 && unread > 0) {
                            BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else "$unread") } }) {
                                Icon(if (selected) tab.selectedIcon else tab.icon, tab.label, tint = fg, modifier = Modifier.size(22.dp))
                            }
                        } else {
                            Icon(if (selected) tab.selectedIcon else tab.icon, tab.label, tint = fg, modifier = Modifier.size(22.dp))
                        }
                        if (selected) {
                            Text(
                                tab.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = fg,
                            )
                        }
                    }
                }
            }
        }
    }
}
