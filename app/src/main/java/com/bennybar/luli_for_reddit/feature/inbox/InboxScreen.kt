package com.bennybar.luli_for_reddit.feature.inbox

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.CollapsingTitleBar
import com.bennybar.luli_for_reddit.feature.feed.ExpressiveEmptyState
import com.bennybar.luli_for_reddit.feature.feed.ListRowSkeleton
import com.bennybar.luli_for_reddit.feature.feed.XAvatar
import com.bennybar.luli_for_reddit.feature.feed.collapsingHeader
import com.bennybar.luli_for_reddit.feature.feed.rememberCollapsingTitle
import com.bennybar.luli_for_reddit.feature.home.LocalScrollToTop
import com.bennybar.luli_for_reddit.feature.home.LocalSideBar
import com.bennybar.luli_for_reddit.feature.home.SideBarButton
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.NotificationType
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import androidx.compose.runtime.key
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.RefreshBox
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val INBOX_TABS = listOf("All", "Mentions", "Verified", "Messages")

/** Notifications (All / Mentions / Verified) + Direct Messages Inbox screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(
    initialTab: Int = 0,
    pushed: Boolean = false,
    bottomBarSpace: Dp = 0.dp,
) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var activeTab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, 3)) }

    val allItems by app.inbox.notifications.collectAsStateWithLifecycle()
    val mentionItems by app.inbox.mentions.collectAsStateWithLifecycle()
    val verifiedItems by app.inbox.verified.collectAsStateWithLifecycle()
    val dmConversations by app.inbox.conversations.collectAsStateWithLifecycle()
    val loading by app.inbox.loading.collectAsStateWithLifecycle()
    val loadingMore by app.inbox.loadingMore.collectAsStateWithLifecycle()
    val tabErrors by app.inbox.tabErrors.collectAsStateWithLifecycle()
    val activeError = tabErrors[activeTab]

    val currentTabCount = when (activeTab) {
        1 -> mentionItems.size
        2 -> verifiedItems.size
        3 -> dmConversations.size
        else -> allItems.size
    }

    LaunchedEffect(activeTab) {
        if (currentTabCount == 0) {
            app.inbox.refresh(activeTab)
        }
        if (activeTab == 0) app.inbox.clearBadge()
    }

    val listState = key(activeTab) {
        rememberPersistentLazyListState(
            key = "inbox:$pushed:$activeTab",
            itemCount = currentTabCount,
        )
    }
    val scrollToTop = LocalScrollToTop.current
    LaunchedEffect(scrollToTop, pushed, listState) {
        if (!pushed) {
            scrollToTop?.collect { tab ->
                if (tab == 2) listState.animateScrollToItem(0)
            }
        }
    }
    val collapsing = if (!pushed) {
        rememberCollapsingTitle { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 }
    } else null

    // Single scroll-position pagination observer for notification tabs (avoids per-item LaunchedEffects).
    LaunchedEffect(listState, activeTab, currentTabCount) {
        if (activeTab == 3 || currentTabCount <= 0) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { lastIdx ->
                if (lastIdx >= (currentTabCount - 4).coerceAtLeast(0) && app.inbox.canLoadMore(activeTab)) {
                    app.inbox.loadMore(activeTab)
                }
            }
    }

    val body: @Composable (Modifier) -> Unit = { mod ->
        Column(mod.fillMaxSize().collapsingHeader(collapsing)) {
            if (collapsing != null) {
                CollapsingTitleBar(
                    state = collapsing,
                    title = "Inbox",
                    hasNavigation = LocalSideBar.current != null,
                    navigation = { if (LocalSideBar.current != null) SideBarButton() },
                    actions = {},
                )
            }
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(INBOX_TABS, key = { _, label -> label }, contentType = { _, _ -> "inbox_tab" }) { idx, label ->
                    FilterChip(
                        selected = activeTab == idx,
                        onClick = { activeTab = idx },
                        label = { Text(label) },
                        modifier = Modifier.testTag("inbox_tab_${label.lowercase()}"),
                    )
                }
            }

            RefreshBox(
                isRefreshing = loading,
                onRefresh = { scope.launch { app.inbox.refresh(activeTab) } },
                modifier = Modifier.fillMaxSize(),
            ) {
                val listPad = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomBarSpace + 18.dp)
                if (activeTab == 3) {
                    when {
                        loading && dmConversations.isEmpty() -> ListRowSkeleton(
                            count = 6,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                        activeError != null && dmConversations.isEmpty() -> ErrorView(activeError, onRetry = { scope.launch { app.inbox.refresh(3) } })
                        dmConversations.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            ExpressiveEmptyState(
                                icon = Icons.Rounded.Mail,
                                title = "No Direct Messages yet",
                                subtitle = "Conversations you start on X will appear here.",
                                actionLabel = "Refresh",
                                onAction = { scope.launch { app.inbox.refresh(3) } },
                                actionTestTag = "inbox_dm_empty_refresh",
                            )
                        }
                        else -> LazyColumn(
                            state = listState,
                            contentPadding = listPad,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(dmConversations, key = { it.id }, contentType = { "dm_conversation" }) { convo ->
                                val peer = remember(convo, app.session.handle) {
                                    resolveDirectDmPeer(convo, app.session.handle)
                                }
                                Box(Modifier.animateItem()) {
                                    DmConversationCard(
                                        convo = convo,
                                        peer = peer,
                                        onAvatarClick = peer?.let { u -> { nav.openUser(u) } },
                                        onClick = { nav.openDm(convo.id, convo.title, peer?.handle.orEmpty()) },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val items = when (activeTab) {
                        1 -> mentionItems
                        2 -> verifiedItems
                        else -> allItems
                    }
                    when {
                        loading && items.isEmpty() -> ListRowSkeleton(
                            count = 6,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                        activeError != null && items.isEmpty() -> ErrorView(activeError, onRetry = { scope.launch { app.inbox.refresh(activeTab) } })
                        items.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            ExpressiveEmptyState(
                                icon = Icons.Rounded.Notifications,
                                title = "Nothing here yet",
                                subtitle = "Replies, mentions, likes, and reposts will show up here.",
                                actionLabel = "Refresh",
                                onAction = { scope.launch { app.inbox.refresh(activeTab) } },
                                actionTestTag = "inbox_notif_empty_refresh",
                            )
                        }
                        else -> LazyColumn(
                            state = listState,
                            contentPadding = listPad,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            itemsIndexed(
                                items = items,
                                key = { _, item -> item.id },
                                contentType = { _, _ -> "notification" },
                            ) { _, item ->
                                Box(Modifier.animateItem()) {
                                    NotificationCard(item) {
                                        when {
                                            item.targetTweet != null -> nav.openTweet(item.targetTweet)
                                            !item.targetTweetId.isNullOrBlank() -> nav.openTweetId(item.targetTweetId)
                                            item.actors.isNotEmpty() -> nav.openUser(item.actors.first())
                                        }
                                    }
                                }
                            }
                            if (loadingMore) {
                                item(key = "_notif_loading_more", contentType = "loading_more") {
                                    Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                                        Loading(Modifier.size(32.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (pushed) {
        Scaffold(topBar = { BloomTopBar("Inbox") }) { pad -> body(Modifier.padding(pad)) }
    } else {
        body(Modifier)
    }
}

@Composable
private fun NotificationCard(item: XNotification, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val (icon, tint) = when (item.type) {
        NotificationType.LIKE -> Icons.Rounded.Favorite to actions.like
        NotificationType.REPOST, NotificationType.QUOTE -> Icons.Rounded.Repeat to actions.repost
        NotificationType.FOLLOW -> Icons.Rounded.PersonAdd to cs.primary
        NotificationType.REPLY, NotificationType.MENTION -> Icons.Rounded.AlternateEmail to cs.primary
        NotificationType.SYSTEM -> Icons.Rounded.Notifications to cs.secondary
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = if (item.unread) cs.surfaceContainer else cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("notif_${item.id}"),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            Icon(icon, null, Modifier.padding(top = 2.dp).size(22.dp), tint = tint)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (item.actors.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.actors.take(4).forEach { actor -> XAvatar(actor, size = 28.dp) }
                    }
                }
                Text(
                    item.message,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (item.unread) FontWeight.SemiBold else FontWeight.Normal,
                )
                if (!item.previewText.isNullOrBlank()) {
                    Text(
                        formatSnippetUrls(item.previewText),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.timestampMs > 0L) {
                    Text(
                        relativeTime(item.timestampMs / 1000.0),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Returns the navigable 1:1 contact for a direct DM conversation, or null for group chats. */
internal fun resolveDirectDmPeer(convo: DmConversation, selfHandle: String): com.bennybar.luli_for_reddit.model.XUser? {
    if (convo.isGroup) return null
    val other = convo.participants.firstOrNull { !it.handle.equals(selfHandle, ignoreCase = true) }
        ?: convo.participants.firstOrNull()
    return other?.takeIf { it.handle.isNotBlank() }
}

@Composable
private fun DmConversationCard(
    convo: DmConversation,
    peer: com.bennybar.luli_for_reddit.model.XUser?,
    onAvatarClick: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val displayPeer = peer ?: convo.participants.firstOrNull { !it.handle.equals(app.session.handle, ignoreCase = true) }
        ?: convo.participants.firstOrNull()
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = if (convo.unread) cs.surfaceContainer else cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("dm_convo_${convo.id}"),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (displayPeer != null) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("dm_inbox_avatar_${displayPeer.handle}"),
                    contentAlignment = Alignment.Center,
                ) {
                    XAvatar(displayPeer, size = 46.dp, onClick = onAvatarClick)
                }
            } else {
                Icon(Icons.Rounded.Mail, null, Modifier.size(36.dp), tint = cs.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        convo.title.ifBlank { peer?.displayName ?: "Direct Message" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (convo.unread) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (convo.lastTimestampMs > 0L) {
                        Text(
                            relativeTime(convo.lastTimestampMs / 1000.0),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    formatSnippetUrls(convo.lastMessagePreview.ifBlank { "Open conversation" }),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private val SNIPPET_URL_REGEX = Regex("""(?:https?://|www\.)[^\s<>"]+""", RegexOption.IGNORE_CASE)

private fun formatSnippetUrls(text: String): String =
    SNIPPET_URL_REGEX.replace(text) { m ->
        val (url, trail) = LinkUtils.trimUrlTrailingPunctuation(m.value)
        LinkUtils.formatDisplayUrl(url, maxLength = 30) + trail
    }
