package com.bennybar.luli_for_reddit.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.feature.feed.MenuLabel
import com.bennybar.luli_for_reddit.settings.PostDisplay
import com.bennybar.luli_for_reddit.settings.ThemeMode
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.rememberIlaySheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.CollapsingTitleBar
import com.bennybar.luli_for_reddit.feature.feed.FeedFab
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.TweetListView
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberCollapsingTitle
import com.bennybar.luli_for_reddit.feature.feed.rememberFabScroll
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.Route
import kotlinx.coroutines.launch

internal sealed class HomeFeedChoice(val label: String, val tag: String, val feedKey: String) {
    data object IlayMix : HomeFeedChoice("Ilay Mix", "feed_tab_ilay_mix", "ilay_mix")
    data object ForYou : HomeFeedChoice("For You", "feed_tab_for_you", "for_you")
    data object Following : HomeFeedChoice("Following", "feed_tab_following", "following")
    data class PinnedList(val id: String, val name: String) : HomeFeedChoice(name, "feed_tab_list_$id", "list:$id")
    data class PinnedCommunity(val id: String, val name: String) : HomeFeedChoice(name, "feed_tab_comm_$id", "community:$id")
}

/**
 * Resolves the active Frontpage timeline by stable [selectedFeedKey] so unpinning or reordering
 * another pinned List/Community never silently shifts the user to a different feed.
 */
internal fun resolveFrontpageFeedKey(
    availableKeys: List<String>,
    selectedFeedKey: String,
    defaultFeedKey: String,
): String {
    if (availableKeys.isEmpty()) return defaultFeedKey
    if (selectedFeedKey in availableKeys) return selectedFeedKey
    if (defaultFeedKey in availableKeys) return defaultFeedKey
    return availableKeys.first()
}

/**
 * Home tab: Ilay Mix (first page, on-device ranker), X For You, Following, and any pinned
 * X Lists / Communities with Bloom shrinking collapsing title and collapsing spring FAB.
 */
@Composable
fun FrontpageTab(bottomBarSpace: Dp) {
    val nav = LocalNavigator.current
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val fabScroll = rememberFabScroll()
    val scrollToTop = LocalScrollToTop.current

    val choices = remember(
        settings.pinnedListIds,
        settings.pinnedListNames,
        settings.pinnedCommunityIds,
        settings.pinnedCommunityNames,
    ) {
        buildList {
            add(HomeFeedChoice.IlayMix)
            add(HomeFeedChoice.ForYou)
            add(HomeFeedChoice.Following)
            settings.pinnedListIds.forEach { id ->
                add(HomeFeedChoice.PinnedList(id, settings.pinnedListNames[id]?.takeIf { it.isNotBlank() } ?: "List"))
            }
            settings.pinnedCommunityIds.forEach { id ->
                add(HomeFeedChoice.PinnedCommunity(id, settings.pinnedCommunityNames[id]?.takeIf { it.isNotBlank() } ?: "Community"))
            }
        }
    }

    val defaultFeedKey = if (settings.defaultHomeFollowing) HomeFeedChoice.Following.feedKey else HomeFeedChoice.IlayMix.feedKey
    var selectedFeedKey by rememberSaveable { mutableStateOf(defaultFeedKey) }
    val resolvedFeedKey = resolveFrontpageFeedKey(
        availableKeys = choices.map { it.feedKey },
        selectedFeedKey = selectedFeedKey,
        defaultFeedKey = defaultFeedKey,
    )
    LaunchedEffect(resolvedFeedKey) {
        if (selectedFeedKey != resolvedFeedKey) selectedFeedKey = resolvedFeedKey
    }
    val active = choices.firstOrNull { it.feedKey == resolvedFeedKey } ?: choices.first()
    val sessionState by app.session.state.collectAsStateWithLifecycle()
    val isSignedIn = sessionState is com.bennybar.luli_for_reddit.auth.SessionState.LoggedIn
    val activeUserKey = (sessionState as? com.bennybar.luli_for_reddit.auth.SessionState.LoggedIn)?.session?.identity.orEmpty()

    val controller = remember(active, activeUserKey) {
        when (active) {
            HomeFeedChoice.IlayMix -> app.feed.ilayMix()
            HomeFeedChoice.ForYou -> app.feed.forYou()
            HomeFeedChoice.Following -> app.feed.following()
            is HomeFeedChoice.PinnedList -> app.feed.listFeed(active.id)
            is HomeFeedChoice.PinnedCommunity -> app.feed.communityFeed(active.id)
        }
    }
    val feedState by controller.state.collectAsStateWithLifecycle()
    val listState = key(active.feedKey) {
        rememberPersistentLazyListState(
            key = "home:${active.feedKey}",
            itemCount = feedState.tweets.size,
        )
    }
    val activeListState by rememberUpdatedState(listState)
    val collapsing = rememberCollapsingTitle {
        activeListState.firstVisibleItemIndex == 0 && activeListState.firstVisibleItemScrollOffset == 0
    }

    LaunchedEffect(scrollToTop) {
        scrollToTop?.collect { tab ->
            if (tab == 0) activeListState.animateScrollToItem(0)
        }
    }

    val tabActive = LocalTabActive.current
    BackHandler(enabled = tabActive && settings.backScrollsToTop && !settings.backLeavesApp && listState.firstVisibleItemIndex > 0) {
        scope.launch { listState.animateScrollToItem(0) }
    }

    val hasDrawer = LocalSideBar.current != null

    Box(Modifier.fillMaxSize().collapsingHeader(collapsing).nestedScroll(fabScroll)) {
        Column(Modifier.fillMaxSize()) {
            CollapsingTitleBar(
                state = collapsing,
                title = "Ilay for X",
                hasNavigation = hasDrawer,
                navigation = { if (hasDrawer) SideBarButton() },
                actions = {
                    IconButton(onClick = { nav.openSearch() }, modifier = Modifier.testTag("home_search_button")) {
                        Icon(Icons.Rounded.Search, "Search X")
                    }
                    IconButton(onClick = { showHomeQuickMenu(nav, active.feedKey) }, modifier = Modifier.testTag("home_menu_button")) {
                        Icon(Icons.Rounded.MoreVert, "Quick menu")
                    }
                },
            )

            // Expressive rounded stadium timeline selector
            val view = rememberView()
            val resetBottomBar = LocalResetBottomBar.current
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                itemsIndexed(
                    choices,
                    key = { _, c -> c.feedKey },
                    contentType = { _, _ -> "timeline_pill" },
                ) { _, item ->
                    val isSelected = item.feedKey == active.feedKey
                    ExpressiveTimelinePill(
                        label = item.label,
                        selected = isSelected,
                        tag = item.tag,
                        onClick = {
                            if (!isSelected) {
                                Haptics.selection(view)
                                selectedFeedKey = item.feedKey
                                resetBottomBar?.invoke()
                            }
                        },
                    )
                }
            }

            TweetListView(
                controller = controller,
                listState = listState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomBarSpace + 72.dp),
                emptyMessage = when (active) {
                    HomeFeedChoice.Following -> "Follow accounts on X to see their posts here."
                    HomeFeedChoice.IlayMix -> "Open and engage with posts to personalize your on-device Ilay Mix."
                    else -> "No posts loaded yet. Pull down to refresh."
                },
            )
        }

        if (isSignedIn) {
            val bottomBarVisible = LocalBottomBarVisible.current
            val fabBottomPadding by animateDpAsState(
                targetValue = if (bottomBarVisible) (bottomBarSpace - 6.dp).coerceAtLeast(16.dp) else 16.dp,
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 460f),
                label = "homeFabBottomPad",
            )
            val resetBottomBar = LocalResetBottomBar.current
            FeedFab(
                kind = settings.homeFab,
                expanded = fabScroll.expanded,
                hideOnScroll = settings.fabHideOnScroll,
                onNewPost = { nav.openComposer() },
                onSearch = { nav.openSearch() },
                onTop = {
                    resetBottomBar?.invoke()
                    scope.launch { listState.animateScrollToItem(0) }
                },
                onRefresh = { controller.refresh() },
                onHideRead = {
                    val next = !settings.hideReadPosts
                    app.settings.setHideReadPosts(next)
                    nav.showSnackbar(if (next) "Hiding read posts" else "Showing all posts")
                },
                onBrowseMedia = { nav.push(Route.MediaBrowser(active.feedKey)) },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = fabBottomPadding)
                    .testTag("home_compose_fab"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ExpressiveTimelinePill(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val effectsSpec = MaterialTheme.motionScheme.fastEffectsSpec<androidx.compose.ui.graphics.Color>()
    val bg by animateColorAsState(
        targetValue = if (selected) cs.primaryContainer else cs.surfaceContainerLow,
        animationSpec = effectsSpec,
        label = "timelinePillBg_$tag",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
        animationSpec = effectsSpec,
        label = "timelinePillFg_$tag",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) cs.primary.copy(alpha = 0.25f) else cs.outlineVariant.copy(alpha = 0.35f),
        animationSpec = effectsSpec,
        label = "timelinePillBorder_$tag",
    )
    Box(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = bg,
            contentColor = fg,
            border = BorderStroke(0.75.dp, borderColor),
            tonalElevation = if (selected) 2.dp else 0.dp,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun showHomeQuickMenu(nav: com.bennybar.luli_for_reddit.nav.AppNavigator, feedKey: String) {
    app.scope.launch {
        Overlays.show<Unit> { done ->
            val sheetState = rememberIlaySheetState(skipPartiallyExpanded = true)
            val scope = rememberCoroutineScope()
            val closeAndThen: ((() -> Unit)?) -> Unit = { after ->
                scope.launch {
                    runCatchingCancellable { sheetState.hide() }
                    done(null)
                    after?.invoke()
                }
            }
            ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = sheetState) {
                val s by app.settings.state.collectAsStateWithLifecycle()
                val cs = MaterialTheme.colorScheme
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(bottom = 14.dp),
                ) {
                    MenuLabel("Layout")
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PostDisplay.entries.chunked(4).forEach { row ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                row.forEach { d ->
                                    val selected = s.postDisplay == d
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .heightIn(min = 56.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(if (selected) cs.secondaryContainer else cs.surfaceContainerHigh)
                                            .selectable(selected = selected, role = Role.RadioButton) {
                                                app.settings.setPostDisplay(d)
                                            }
                                            .padding(horizontal = 4.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            d.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                            tint = if (selected) cs.onSecondaryContainer else cs.onSurfaceVariant,
                                        )
                                        Text(
                                            d.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (selected) cs.onSecondaryContainer else cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                    }
                                }
                                repeat(4 - row.size) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    MenuLabel("Quick actions")
                    val systemDark = isSystemInDarkTheme()
                    val effectiveDark = when (s.themeMode) {
                        ThemeMode.DARK -> true
                        ThemeMode.LIGHT -> false
                        ThemeMode.SYSTEM -> systemDark
                    }
                    MenuGroup {
                        item("Browse media", Icons.Outlined.VideoLibrary) {
                            closeAndThen { nav.push(Route.MediaBrowser(feedKey)) }
                        }
                        item("Autoplay media", Icons.Outlined.PlayCircleOutline, trailing = {
                            Switch(checked = s.autoplayMedia, onCheckedChange = null)
                        }) { app.settings.setAutoplayMedia(!s.autoplayMedia) }
                        item("Dark mode", Icons.Rounded.DarkMode, trailing = {
                            Switch(checked = effectiveDark, onCheckedChange = null)
                        }) { app.settings.setThemeMode(if (effectiveDark) ThemeMode.LIGHT else ThemeMode.DARK) }
                        item("Hide read posts", Icons.Rounded.VisibilityOff, trailing = {
                            Switch(checked = s.hideReadPosts, onCheckedChange = null)
                        }) { app.settings.setHideReadPosts(!s.hideReadPosts) }
                        item("Settings", Icons.Rounded.Settings) {
                            closeAndThen { nav.push(Route.Settings) }
                        }
                    }
                }
            }
        }
    }
}
