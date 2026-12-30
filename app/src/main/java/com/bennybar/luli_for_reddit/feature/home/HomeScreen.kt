package com.bennybar.luli_for_reddit.feature.home

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.OfflinePin
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Newspaper
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.auth.SessionState
import com.bennybar.luli_for_reddit.feature.about.UpdateAvailablePill
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.LetterAvatar
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.feature.inbox.InboxScreen
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.SideBarItem
import com.bennybar.luli_for_reddit.ui.PullToRefreshActivity
import com.bennybar.luli_for_reddit.ui.rememberPressShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

/** Back swipe easing shared with MediaApi. */
val BackSwipeEasing = FastOutSlowInEasing

/** Optional side-drawer hook consumed by BloomTopBar. */
val LocalSideBar = staticCompositionLocalOf<(() -> Unit)?> { null }

/** Fires when the active bottom tab is re-tapped so the screen can scroll to top. */
val LocalScrollToTop = staticCompositionLocalOf<MutableSharedFlow<Int>?> { null }

@Composable
fun SideBarButton(open: (() -> Unit)? = null) {
    val handler = open ?: LocalSideBar.current ?: return
    IconButton(onClick = handler, modifier = Modifier.testTag("sidebar_button")) {
        Icon(Icons.Rounded.Menu, "Menu")
    }
}

@Composable
fun SideBarPage(
    route: Route?,
    enabled: Boolean = true,
    onTab: ((Int) -> Unit)? = null,
    selectedTab: Int = -1,
    content: @Composable () -> Unit,
) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val nav = LocalNavigator.current
    val motion = MaterialTheme.motionScheme
    val backSwipe = remember { Animatable(0f) }

    LaunchedEffect(drawer.currentValue) {
        if (drawer.currentValue == DrawerValue.Closed) backSwipe.snapTo(0f)
    }

    MaterialTheme(motionScheme = MotionScheme.standard()) {
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = enabled,
            drawerContent = {
                if (enabled) {
                    PredictiveBackHandler(drawer.isOpen) { events ->
                        try {
                            events.collect { backSwipe.snapTo(it.progress) }
                            scope.launch { drawer.close() }
                        } catch (e: CancellationException) {
                            scope.launch { backSwipe.animateTo(0f) }
                            throw e
                        }
                    }
                    MaterialTheme(motionScheme = motion) {
                        BloomSideBar(
                            current = route,
                            selectedTab = selectedTab,
                            onSelectTab = { idx ->
                                scope.launch {
                                    drawer.close()
                                    if (onTab != null) onTab(idx) else nav.openTabFromSideBar(idx)
                                }
                            },
                            onOpenRoute = { target ->
                                scope.launch {
                                    drawer.close()
                                    if (target != route) nav.openFromSideBar(target)
                                }
                            },
                            onPushRoute = { target ->
                                scope.launch {
                                    drawer.close()
                                    nav.push(target)
                                }
                            },
                        )
                    }
                }
            },
        ) {
            MaterialTheme(motionScheme = motion) {
                CompositionLocalProvider(
                    LocalSideBar provides if (enabled) ({ scope.launch { drawer.open() } }) else null,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun BloomSideBar(
    current: Route?,
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    onOpenRoute: (Route) -> Unit,
    onPushRoute: (Route) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val session by app.session.state.collectAsStateWithLifecycle()
    val unread by app.inbox.unreadCount.collectAsStateWithLifecycle()
    val account = (session as? SessionState.LoggedIn)?.session

    ModalDrawerSheet(drawerContainerColor = cs.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 14.dp),
        ) {
            if (account != null) {
                val press = rememberPressShape(28.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(press.shape)
                        .background(if (selectedTab == 3) cs.secondaryContainer else cs.surfaceContainerLow)
                        .clickable(interactionSource = press.source, indication = null) { onSelectTab(3) }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LetterAvatar(
                        name = account.displayName.ifBlank { account.handle },
                        size = 54.dp,
                        container = cs.primaryContainer,
                        content = cs.onPrimaryContainer,
                        imageUrl = account.avatarUrl.takeIf { it.isNotBlank() },
                        fontSize = 22.sp,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            account.displayName.ifBlank { "@${account.handle}" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            "@${account.handle}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Text(
                    "Ilay for X",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 16.dp),
                )
            }

            Spacer(Modifier.height(6.dp))
            HOME_TABS.forEachIndexed { idx, tab ->
                if (idx == 3 && account != null) return@forEachIndexed
                SideBarNavRow(
                    label = tab.label,
                    icon = if (selectedTab == idx) tab.selectedIcon else tab.icon,
                    selected = selectedTab == idx,
                    badge = if (idx == 2 && unread > 0) unread else 0,
                    onClick = { onSelectTab(idx) },
                )
            }

            val visibleEntries = remember(settings.sideBarItems) {
                settings.sideBarItems.filter { it.shown || it.item == SideBarItem.SETTINGS }
            }
            if (visibleEntries.isNotEmpty()) {
                HorizontalDivider(Modifier.padding(vertical = 10.dp, horizontal = 12.dp), color = cs.outlineVariant.copy(alpha = 0.5f))
                visibleEntries.forEachIndexed { idx, entry ->
                    if (entry.item == SideBarItem.SETTINGS && idx == visibleEntries.lastIndex && idx > 0) {
                        HorizontalDivider(Modifier.padding(vertical = 10.dp, horizontal = 12.dp), color = cs.outlineVariant.copy(alpha = 0.5f))
                    }
                    when (entry.item) {
                        SideBarItem.BOOKMARKS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Bookmarks) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                            selected = current is Route.Bookmarks,
                            onClick = { onOpenRoute(Route.Bookmarks) },
                        )
                        SideBarItem.LISTS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = Icons.AutoMirrored.Rounded.List,
                            selected = current is Route.Lists,
                            onClick = { onOpenRoute(Route.Lists) },
                        )
                        SideBarItem.COMMUNITIES -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Communities) Icons.Rounded.Groups else Icons.Outlined.Groups,
                            selected = current is Route.Communities,
                            onClick = { onOpenRoute(Route.Communities) },
                        )
                        SideBarItem.DIGEST -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Digest) Icons.Rounded.Newspaper else Icons.Outlined.Newspaper,
                            selected = current is Route.Digest,
                            onClick = { onOpenRoute(Route.Digest) },
                        )
                        SideBarItem.HISTORY -> SideBarNavRow(
                            label = entry.item.label,
                            icon = Icons.Rounded.History,
                            selected = current is Route.History,
                            onClick = { onOpenRoute(Route.History) },
                        )
                        SideBarItem.OFFLINE -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Offline) Icons.Rounded.OfflinePin else Icons.Outlined.OfflinePin,
                            selected = current is Route.Offline,
                            onClick = { onOpenRoute(Route.Offline) },
                        )
                        SideBarItem.DRAFTS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Drafts) Icons.Rounded.EditNote else Icons.Outlined.EditNote,
                            selected = current is Route.Drafts,
                            onClick = { onOpenRoute(Route.Drafts) },
                        )
                        SideBarItem.SUMMARIES -> SideBarNavRow(
                            label = entry.item.label,
                            icon = Icons.Rounded.AutoAwesome,
                            selected = current is Route.Summaries,
                            onClick = { onOpenRoute(Route.Summaries) },
                        )
                        SideBarItem.SETTINGS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Settings) Icons.Rounded.Settings else Icons.Outlined.Settings,
                            selected = current is Route.Settings,
                            onClick = { onPushRoute(Route.Settings) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SideBarNavRow(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badge: Int = 0,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val press = rememberPressShape(24.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .clip(press.shape)
            .background(if (selected) cs.secondaryContainer else cs.surfaceContainerLow.copy(alpha = 0f))
            .clickable(interactionSource = press.source, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            null,
            tint = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) cs.onSecondaryContainer else cs.onSurface,
            modifier = Modifier.weight(1f),
        )
        if (badge > 0) {
            Badge { Text(if (badge > 99) "99+" else "$badge") }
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
 * Bloom Material 3 Expressive Home Shell with spring-animated "Pop" pill bottom navigation,
 * horizontal drag-to-switch tabs with haptics, scroll-hide animation, and optional side drawer.
 */
@Composable
fun HomeScreen() {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val tabIndex by app.feed.openTab.collectAsStateWithLifecycle()
    val unread by app.inbox.unreadCount.collectAsStateWithLifecycle()
    val scrollToTop = remember { MutableSharedFlow<Int>(extraBufferCapacity = 1) }
    val saveableStateHolder = rememberSaveableStateHolder()

    var savedTab by rememberSaveable { mutableIntStateOf(tabIndex.coerceIn(0, 3)) }
    var savedHistoryCsv by rememberSaveable { mutableStateOf("") }
    val tabHistory = remember {
        mutableStateListOf<Int>().apply {
            if (savedHistoryCsv.isNotBlank()) {
                savedHistoryCsv.split(',').mapNotNull { it.toIntOrNull() }.forEach { add(it) }
            }
        }
    }

    // Restore saved bottom tab after process recreation, and mirror live changes back to saveable state.
    LaunchedEffect(Unit) {
        if (app.feed.openTab.value != savedTab) {
            app.feed.openTab.value = savedTab
        }
    }
    LaunchedEffect(tabIndex) {
        val clamped = tabIndex.coerceIn(0, 3)
        if (savedTab != clamped) savedTab = clamped
    }

    val showBottomBar = settings.navStyle != 1 // 0 = bottom bar, 1 = drawer only, 2 = both
    val drawerEnabled = settings.navStyle != 0

    var barVisible by remember { mutableStateOf(true) }
    val scrollThreshold = with(LocalDensity.current) { 36.dp.toPx() }
    var scrollAccum by remember { mutableFloatStateOf(0f) }

    val barScrollConnection = remember(scrollThreshold, showBottomBar) {
        object : NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!showBottomBar || PullToRefreshActivity.pulling) {
                    scrollAccum = 0f
                    return Offset.Zero
                }
                if (source == NestedScrollSource.UserInput && consumed.y != 0f) {
                    if ((consumed.y < 0f) != (scrollAccum < 0f)) scrollAccum = 0f
                    scrollAccum += consumed.y
                    if (scrollAccum < -scrollThreshold) barVisible = false
                    else if (scrollAccum > scrollThreshold) barVisible = true
                }
                return Offset.Zero
            }
        }
    }

    fun selectTab(idx: Int, recordHistory: Boolean = true) {
        val current = tabIndex.coerceIn(0, 3)
        if (idx == current && settings.backScrollsToTop) {
            scrollToTop.tryEmit(idx)
        } else {
            if (recordHistory) {
                if (idx == 0) {
                    tabHistory.clear()
                } else if (current != idx) {
                    tabHistory.remove(current)
                    tabHistory.add(current)
                    while (tabHistory.size > 8) tabHistory.removeAt(0)
                }
                savedHistoryCsv = tabHistory.joinToString(",")
            }
            savedTab = idx
            app.feed.openTab.value = idx
        }
        barVisible = true
    }

    val safeTab = tabIndex.coerceIn(0, 3)
    // Back on Explore / Inbox / Profile steps back through tabHistory to Home unless backLeavesApp is enabled.
    BackHandler(enabled = !settings.backLeavesApp && safeTab != 0) {
        val prev = if (tabHistory.isNotEmpty()) tabHistory.removeAt(tabHistory.lastIndex) else 0
        savedHistoryCsv = tabHistory.joinToString(",")
        selectTab(prev, recordHistory = false)
    }

    DisposableEffect(nav, showBottomBar) {
        nav.snackbarBottomPadding = if (showBottomBar) 82.dp else 12.dp
        onDispose { nav.snackbarBottomPadding = 0.dp }
    }

    val bottomSpace = if (showBottomBar) 96.dp else 20.dp

    SideBarPage(
        route = Route.Home,
        enabled = drawerEnabled,
        onTab = { selectTab(it) },
        selectedTab = safeTab,
    ) {
        CompositionLocalProvider(LocalScrollToTop provides scrollToTop) {
            Box(Modifier.fillMaxSize().nestedScroll(barScrollConnection)) {
                AnimatedContent(
                    targetState = safeTab,
                    transitionSpec = {
                        val dir = if (targetState > initialState) 1 else -1
                        (fadeIn(tween(180)) + slideInHorizontally(spring(dampingRatio = 0.88f, stiffness = 560f)) { dir * (it / 16) }) togetherWith
                            (fadeOut(tween(130)) + slideOutHorizontally(tween(150)) { -dir * (it / 20) })
                    },
                    label = "homeTab",
                ) { current ->
                    saveableStateHolder.SaveableStateProvider(key = "home_tab_$current") {
                        when (current) {
                            0 -> FrontpageTab(bottomBarSpace = bottomSpace)
                            1 -> ExploreTab(bottomBarSpace = bottomSpace)
                            2 -> InboxScreen(pushed = false, bottomBarSpace = bottomSpace)
                            else -> AccountTab(bottomBarSpace = bottomSpace)
                        }
                    }
                }

                if (safeTab == 0) {
                    UpdateAvailablePill(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(top = 58.dp, start = 16.dp, end = 16.dp),
                    )
                }

                // Floating Bloom "Pop" pill navigation bar with spring transitions & drag-switch
                AnimatedVisibility(
                    visible = showBottomBar && barVisible,
                    enter = slideInVertically(spring(dampingRatio = 0.78f, stiffness = 420f)) { it } + fadeIn(),
                    exit = slideOutVertically(tween(200)) { it } + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 12.dp, start = 16.dp, end = 16.dp),
                ) {
                    BloomPillNavBar(
                        selectedIndex = safeTab,
                        unread = unread,
                        showLabels = settings.navLabels,
                        outlined = settings.navOutline,
                        onSelect = { selectTab(it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BloomPillNavBar(
    selectedIndex: Int,
    unread: Int,
    showLabels: Boolean,
    outlined: Boolean,
    onSelect: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val haptic = LocalHapticFeedback.current
    val view = rememberView()
    val density = LocalDensity.current
    var dragAccum by remember { mutableFloatStateOf(0f) }
    var lastHapticTab by remember { mutableIntStateOf(selectedIndex) }
    val stepPx = with(density) { 56.dp.toPx() }

    Surface(
        shape = CircleShape,
        color = cs.surfaceContainerHigh.copy(alpha = 0.96f),
        border = BorderStroke(
            width = if (outlined) 1.dp else 0.75.dp,
            color = cs.outlineVariant.copy(alpha = if (outlined) 0.50f else 0.22f),
        ),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        modifier = Modifier.pointerInput(selectedIndex) {
            detectHorizontalDragGestures(
                onDragStart = {
                    dragAccum = 0f
                    lastHapticTab = selectedIndex
                },
                onHorizontalDrag = { _, dragAmount ->
                    dragAccum += dragAmount
                    val delta = (dragAccum / stepPx).toInt()
                    val target = (selectedIndex + delta).coerceIn(0, HOME_TABS.lastIndex)
                    if (target != lastHapticTab) {
                        lastHapticTab = target
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onSelect(target)
                    }
                },
            )
        },
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HOME_TABS.forEachIndexed { idx, tab ->
                val selected = selectedIndex == idx
                val bg by animateColorAsState(
                    if (selected) cs.primaryContainer else cs.surfaceContainerHigh.copy(alpha = 0f),
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
                    label = "pillBg_$idx",
                )
                val fg by animateColorAsState(
                    if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 500f),
                    label = "pillFg_$idx",
                )
                val padH by animateDpAsState(
                    if (selected && showLabels) 16.dp else 14.dp,
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
                    label = "pillPad_$idx",
                )
                val scale by androidx.compose.animation.core.animateFloatAsState(
                    if (selected) 1.04f else 1f,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 600f),
                    label = "pillScale_$idx",
                )

                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(bg)
                        .clickable {
                            Haptics.selection(view)
                            onSelect(idx)
                        }
                        .padding(horizontal = padH)
                        .testTag(tab.tag),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val iconMod = Modifier
                        .size(22.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                    if (idx == 2 && unread > 0) {
                        BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else "$unread") } }) {
                            Icon(if (selected) tab.selectedIcon else tab.icon, tab.label, tint = fg, modifier = iconMod)
                        }
                    } else {
                        Icon(if (selected) tab.selectedIcon else tab.icon, tab.label, tint = fg, modifier = iconMod)
                    }
                    AnimatedVisibility(visible = selected && showLabels) {
                        Text(
                            tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = fg,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
