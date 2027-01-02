package com.bennybar.luli_for_reddit.feature.home

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.auth.SessionState
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.LetterAvatar
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.settings.SideBarItem
import com.bennybar.luli_for_reddit.ui.rememberPressShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Reconciles initial Home tab selection so an explicit external intent override (e.g. tapping an
 * inbox notification which sets [liveOpenTab] to 2 before Home composes) is never clobbered by a
 * default [savedTab] of 0, while process recreation still restores a non-zero [savedTab].
 */
internal fun resolveInitialHomeTab(
    liveOpenTab: Int,
    savedTab: Int,
    maxTabIndex: Int = 3,
): Int {
    val live = liveOpenTab.coerceIn(0, maxTabIndex)
    val saved = savedTab.coerceIn(0, maxTabIndex)
    return if (live != 0) live else saved
}

/**
 * Maps a horizontal drag across the floating pill bar to a target tab index, inverting drag sign
 * under RTL layouts where slots are placed right-to-left via `placeRelative`.
 */
internal fun resolvePillDragTarget(
    startTab: Int,
    dragAccumPx: Float,
    stepPx: Float,
    isRtl: Boolean,
    lastTabIndex: Int = 3,
): Int {
    if (stepPx <= 0f || lastTabIndex <= 0) return startTab.coerceIn(0, lastTabIndex.coerceAtLeast(0))
    val effectiveDrag = if (isRtl) -dragAccumPx else dragAccumPx
    val delta = (effectiveDrag / stepPx).toInt()
    return (startTab + delta).coerceIn(0, lastTabIndex)
}

internal data class HomeNavTab(
    val label: String,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val tag: String,
)

internal val HOME_TABS = listOf(
    HomeNavTab("Home", Icons.Outlined.Home, Icons.Rounded.Home, "nav_home"),
    HomeNavTab("Explore", Icons.Outlined.Explore, Icons.Rounded.Explore, "nav_explore"),
    HomeNavTab("Inbox", Icons.Outlined.MailOutline, Icons.Rounded.Mail, "nav_inbox"),
    HomeNavTab("Profile", Icons.Outlined.PersonOutline, Icons.Rounded.Person, "nav_profile"),
)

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
    val backSwipe = remember { Animatable(0f) }

    LaunchedEffect(drawer.currentValue) {
        if (drawer.currentValue == DrawerValue.Closed) backSwipe.snapTo(0f)
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        gesturesEnabled = enabled,
        drawerContent = {
            if (enabled) {
                PredictiveBackHandler(drawer.isOpen) { events ->
                    try {
                        events.collect { backSwipe.snapTo(it.progress.coerceIn(0f, 1f)) }
                        drawer.close()
                    } catch (e: CancellationException) {
                        scope.launch { backSwipe.animateTo(0f) }
                        throw e
                    }
                }
                BloomSideBar(
                    current = route,
                    selectedTab = selectedTab,
                    backSwipeProgress = { backSwipe.value },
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
        },
    ) {
        CompositionLocalProvider(
            LocalSideBar provides if (enabled) ({ scope.launch { drawer.open() } }) else null,
            content = content,
        )
    }
}

@Composable
private fun BloomSideBar(
    current: Route?,
    selectedTab: Int,
    backSwipeProgress: () -> Float,
    onSelectTab: (Int) -> Unit,
    onOpenRoute: (Route) -> Unit,
    onPushRoute: (Route) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val session by app.session.state.collectAsStateWithLifecycle()
    val unread by app.inbox.unreadCount.collectAsStateWithLifecycle()
    val account = (session as? SessionState.LoggedIn)?.session

    ModalDrawerSheet(
        drawerContainerColor = cs.surfaceContainerLow,
        modifier = Modifier.graphicsLayer {
            val p = BackSwipeEasing.transform(backSwipeProgress().coerceIn(0f, 1f))
            if (p > 0f) {
                val shift = size.width * 0.16f * p
                translationX = if (isRtl) shift else -shift
                alpha = 1f - (0.12f * p)
            }
        },
    ) {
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
                        .heightIn(min = 64.dp)
                        .clip(press.shape)
                        .background(if (selectedTab == 3) cs.secondaryContainer else cs.surfaceContainerLow)
                        .selectable(
                            selected = selectedTab == 3,
                            interactionSource = press.source,
                            indication = ripple(),
                            role = Role.Tab,
                            onClick = { onSelectTab(3) },
                        )
                        .padding(horizontal = 14.dp, vertical = 14.dp)
                        .testTag("sidebar_profile_row"),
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
                    tag = "sidebar_${tab.tag}",
                    onClick = { onSelectTab(idx) },
                )
            }

            val visibleEntries = remember(settings.sideBarItems) {
                settings.sideBarItems.filter { it.shown || it.item == SideBarItem.SETTINGS }
            }
            if (visibleEntries.isNotEmpty()) {
                HorizontalDivider(
                    Modifier.padding(vertical = 10.dp, horizontal = 12.dp),
                    color = cs.outlineVariant.copy(alpha = 0.5f),
                )
                visibleEntries.forEachIndexed { idx, entry ->
                    if (entry.item == SideBarItem.SETTINGS && idx == visibleEntries.lastIndex && idx > 0) {
                        HorizontalDivider(
                            Modifier.padding(vertical = 10.dp, horizontal = 12.dp),
                            color = cs.outlineVariant.copy(alpha = 0.5f),
                        )
                    }
                    val itemTag = "sidebar_item_${entry.item.name.lowercase()}"
                    when (entry.item) {
                        SideBarItem.BOOKMARKS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Bookmarks) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                            selected = current is Route.Bookmarks,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.Bookmarks) },
                        )
                        SideBarItem.LISTS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = Icons.AutoMirrored.Rounded.List,
                            selected = current is Route.Lists,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.Lists) },
                        )
                        SideBarItem.COMMUNITIES -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Communities) Icons.Rounded.Groups else Icons.Outlined.Groups,
                            selected = current is Route.Communities,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.Communities) },
                        )
                        SideBarItem.DIGEST -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Digest) Icons.Rounded.Newspaper else Icons.Outlined.Newspaper,
                            selected = current is Route.Digest,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.Digest) },
                        )
                        SideBarItem.HISTORY -> SideBarNavRow(
                            label = entry.item.label,
                            icon = Icons.Rounded.History,
                            selected = current is Route.History,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.History) },
                        )
                        SideBarItem.OFFLINE -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Offline) Icons.Rounded.OfflinePin else Icons.Outlined.OfflinePin,
                            selected = current is Route.Offline,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.Offline) },
                        )
                        SideBarItem.DRAFTS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Drafts) Icons.Rounded.EditNote else Icons.Outlined.EditNote,
                            selected = current is Route.Drafts,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.Drafts) },
                        )
                        SideBarItem.SUMMARIES -> SideBarNavRow(
                            label = entry.item.label,
                            icon = Icons.Rounded.AutoAwesome,
                            selected = current is Route.Summaries,
                            tag = itemTag,
                            onClick = { onOpenRoute(Route.Summaries) },
                        )
                        SideBarItem.SETTINGS -> SideBarNavRow(
                            label = entry.item.label,
                            icon = if (current is Route.Settings) Icons.Rounded.Settings else Icons.Outlined.Settings,
                            selected = current is Route.Settings,
                            tag = itemTag,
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
    tag: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val press = rememberPressShape(24.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .heightIn(min = 48.dp)
            .clip(press.shape)
            .background(if (selected) cs.secondaryContainer else cs.surfaceContainerLow.copy(alpha = 0f))
            .selectable(
                selected = selected,
                interactionSource = press.source,
                indication = ripple(),
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(tag),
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

private fun lerpFloat(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

@Composable
internal fun BloomPillNavBar(
    selectedIndex: Int,
    unread: Int,
    showLabels: Boolean,
    outlined: Boolean,
    onSelect: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isAmoled = cs.surface == Color.Black
    val haptic = LocalHapticFeedback.current
    val view = rememberView()
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentSelected by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentIsRtl by rememberUpdatedState(isRtl)
    val stepPx = with(density) { 48.dp.toPx() }

    val indicatorPosState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.84f, stiffness = 520f),
        label = "navPillIndicator",
    )
    val indicatorColor = cs.primaryContainer
    val slotLefts = remember { FloatArray(HOME_TABS.size) }
    val slotWidths = remember { FloatArray(HOME_TABS.size) }
    val itemGapPx = with(density) { 4.dp.toPx().roundToInt() }

    Surface(
        shape = CircleShape,
        color = cs.surfaceContainerHigh.copy(alpha = 0.97f),
        border = BorderStroke(
            width = if (outlined) 1.dp else 0.75.dp,
            color = cs.outlineVariant.copy(
                alpha = when {
                    isAmoled && outlined -> 0.62f
                    isAmoled -> 0.36f
                    outlined -> 0.50f
                    else -> 0.24f
                },
            ),
        ),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
        modifier = Modifier
            .pointerInput(stepPx) {
                var dragAccum = 0f
                var dragStartTab = 0
                var lastHapticTab = 0
                detectHorizontalDragGestures(
                    onDragStart = {
                        dragAccum = 0f
                        dragStartTab = currentSelected
                        lastHapticTab = currentSelected
                    },
                    onHorizontalDrag = { _, dragAmount ->
                        dragAccum += dragAmount
                        val target = resolvePillDragTarget(
                            startTab = dragStartTab,
                            dragAccumPx = dragAccum,
                            stepPx = stepPx,
                            isRtl = currentIsRtl,
                            lastTabIndex = HOME_TABS.lastIndex,
                        )
                        if (target != lastHapticTab) {
                            lastHapticTab = target
                            haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            currentOnSelect(target)
                        }
                    },
                )
            },
    ) {
        Layout(
            modifier = Modifier
                .padding(horizontal = 5.dp, vertical = 4.dp)
                .drawBehind {
                    if (size.width <= 0f || size.height <= 0f) return@drawBehind
                    val clamped = indicatorPosState.value.coerceIn(0f, (HOME_TABS.size - 1).toFloat())
                    val lo = floor(clamped).toInt().coerceIn(0, HOME_TABS.lastIndex)
                    val hi = ceil(clamped).toInt().coerceIn(0, HOME_TABS.lastIndex)
                    val frac = clamped - lo
                    val left = lerpFloat(slotLefts[lo], slotLefts[hi], frac)
                    val width = lerpFloat(slotWidths[lo], slotWidths[hi], frac)
                    if (width <= 0f) return@drawBehind
                    val drawLeft = if (layoutDirection == LayoutDirection.Rtl) size.width - left - width else left
                    val radius = size.height / 2f
                    drawRoundRect(
                        color = indicatorColor,
                        topLeft = Offset(drawLeft, 0f),
                        size = Size(width, size.height),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                },
            content = {
                HOME_TABS.forEachIndexed { idx, tab ->
                    val selected = selectedIndex == idx
                    val expandProgressState = animateFloatAsState(
                        targetValue = if (showLabels && selected) 1f else 0f,
                        animationSpec = spring(dampingRatio = 0.84f, stiffness = 520f),
                        label = "navTabExpand_$idx",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        animationSpec = tween(160),
                        label = "pillFg_$idx",
                    )
                    val iconScaleState = animateFloatAsState(
                        targetValue = if (selected) 1.05f else 1f,
                        animationSpec = spring(dampingRatio = 0.78f, stiffness = 540f),
                        label = "pillScale_$idx",
                    )

                    CompactNavTabItem(
                        tab = tab,
                        selected = selected,
                        expandProgressState = expandProgressState,
                        showLabels = showLabels,
                        showBadge = idx == 2 && unread > 0,
                        unread = unread,
                        fg = fg,
                        iconScaleState = iconScaleState,
                        onClick = {
                            Haptics.selection(view)
                            onSelect(idx)
                        },
                    )
                }
            },
        ) { measurables, constraints ->
            val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
            val placeables = measurables.map { it.measure(childConstraints) }
            val totalWidth = placeables.sumOf { it.width } + itemGapPx * (placeables.size - 1).coerceAtLeast(0)
            val maxHeight = placeables.maxOfOrNull { it.height } ?: 0
            layout(totalWidth.coerceAtMost(constraints.maxWidth), maxHeight) {
                var x = 0
                placeables.forEachIndexed { i, p ->
                    slotLefts[i] = x.toFloat()
                    slotWidths[i] = p.width.toFloat()
                    p.placeRelative(x, (maxHeight - p.height) / 2)
                    x += p.width + itemGapPx
                }
            }
        }
    }
}

@Composable
private fun CompactNavTabItem(
    tab: HomeNavTab,
    selected: Boolean,
    expandProgressState: State<Float>,
    showLabels: Boolean,
    showBadge: Boolean,
    unread: Int,
    fg: Color,
    iconScaleState: State<Float>,
    onClick: () -> Unit,
) {
    val density = LocalDensity.current
    val compactWidthPx = with(density) { 48.dp.roundToPx() }
    val slotHeightPx = with(density) { 48.dp.roundToPx() }
    val horizontalPadPx = with(density) { 15.dp.roundToPx() }
    val iconLabelGapPx = with(density) { 7.dp.roundToPx() }

    Box(
        modifier = Modifier
            .height(48.dp)
            .clip(CircleShape)
            .clipToBounds()
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick,
            )
            .testTag(tab.tag),
        contentAlignment = Alignment.Center,
    ) {
        Layout(
            content = {
                NavTabIcon(
                    tab = tab,
                    selected = selected,
                    showBadge = showBadge,
                    unread = unread,
                    tint = fg,
                    iconMod = Modifier
                        .size(22.dp)
                        .graphicsLayer {
                            val s = iconScaleState.value
                            scaleX = s
                            scaleY = s
                        },
                )
                if (showLabels) {
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = fg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                    )
                }
            },
        ) { measurables, constraints ->
            val loose = Constraints(minWidth = 0, maxWidth = Constraints.Infinity, minHeight = 0, maxHeight = slotHeightPx)
            val iconPlaceable = measurables[0].measure(loose)
            val labelPlaceable = measurables.getOrNull(1)?.measure(loose)
            val p = expandProgressState.value.coerceIn(0f, 1f)
            val expandedWidthPx = if (labelPlaceable != null) {
                (horizontalPadPx * 2 + iconPlaceable.width + iconLabelGapPx + labelPlaceable.width)
                    .coerceAtLeast(compactWidthPx)
            } else {
                compactWidthPx
            }
            val currentWidth = lerpFloat(compactWidthPx.toFloat(), expandedWidthPx.toFloat(), p)
                .roundToInt()
                .coerceIn(compactWidthPx, constraints.maxWidth.coerceAtLeast(compactWidthPx))

            layout(currentWidth, slotHeightPx) {
                val visibleContentW = iconPlaceable.width +
                    if (labelPlaceable != null) ((iconLabelGapPx + labelPlaceable.width) * p).roundToInt() else 0
                val iconX = ((currentWidth - visibleContentW) / 2).coerceAtLeast(0)
                val iconY = (slotHeightPx - iconPlaceable.height) / 2
                iconPlaceable.placeRelative(iconX, iconY)

                if (labelPlaceable != null && p > 0.02f) {
                    val labelX = iconX + iconPlaceable.width + iconLabelGapPx
                    val labelY = (slotHeightPx - labelPlaceable.height) / 2
                    val labelAlpha = ((p - 0.22f) / 0.78f).coerceIn(0f, 1f)
                    labelPlaceable.placeRelativeWithLayer(labelX, labelY) {
                        alpha = labelAlpha
                    }
                }
            }
        }
    }
}

@Composable
private fun NavTabIcon(
    tab: HomeNavTab,
    selected: Boolean,
    showBadge: Boolean,
    unread: Int,
    tint: Color,
    iconMod: Modifier,
) {
    val icon = if (selected) tab.selectedIcon else tab.icon
    if (showBadge) {
        BadgedBox(badge = { Badge { Text(if (unread > 99) "99+" else "$unread") } }) {
            Icon(icon, tab.label, tint = tint, modifier = iconMod)
        }
    } else {
        Icon(icon, tab.label, tint = tint, modifier = iconMod)
    }
}
