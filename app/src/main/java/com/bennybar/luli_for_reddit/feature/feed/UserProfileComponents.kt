package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PersonRemove
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.rememberIlaySheetState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToListsSheet(
    targetUser: XUser,
    onDismiss: () -> Unit,
    onOpenLists: () -> Unit,
) {
    val nav = LocalNavigator.current
    val sheetState = rememberIlaySheetState(skipPartiallyExpanded = true)
    val allMemberships by app.screenState.listMembershipsFlow.collectAsStateWithLifecycle()
    val addedIds = allMemberships[targetUser.id].orEmpty()
    var lists by remember { mutableStateOf<List<XList>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var busyIds by remember { mutableStateOf(emptySet<String>()) }
    var reloadNonce by remember(targetUser.id) { mutableIntStateOf(0) }

    LaunchedEffect(targetUser.id, reloadNonce) {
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
                    Loading()
                }
                error != null -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledTonalButton(
                            onClick = { reloadNonce++ },
                            modifier = Modifier.testTag("add_to_lists_retry_button"),
                        ) { Text("Retry") }
                        OutlinedButton(
                            onClick = onOpenLists,
                            modifier = Modifier.testTag("add_to_lists_open_button"),
                        ) { Text("Open Lists") }
                    }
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
                    items(lists, key = { it.id }, contentType = { "list_member_row" }) { list ->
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
                                        Loading(Modifier.size(24.dp))
                                    }
                                } else {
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

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ProfileHeaderCard(
    user: XUser,
    listState: LazyListState,
    isSelf: Boolean,
    following: Boolean,
    onToggleFollow: () -> Unit,
    onMessage: (() -> Unit)?,
    onOpenWebsite: (String) -> Unit,
    onOpenAvatar: (String) -> Unit,
    onOpenFollowing: (() -> Unit)? = null,
    onOpenFollowers: (() -> Unit)? = null,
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
                                ) { Text(if (user.followsViewer) "Follow back" else "Follow") }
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "@${user.handle}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    if (user.followsViewer) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = cs.surfaceContainerHighest,
                        ) {
                            Text(
                                "Follows you",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                val nav = LocalNavigator.current
                val haptic = LocalHapticFeedback.current
                if (user.bio.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    TweetRichText(
                        text = user.bio,
                        style = MaterialTheme.typography.bodyMedium,
                        explicitLinks = user.bioLinks,
                        onMentionClick = { nav.openUser(it) },
                        onHashtagClick = { nav.openSearch(it) },
                        onUrlClick = { nav.openLink(it) },
                        onUrlLongClick = { nav.showLinkActionsSheet(it) },
                    )
                }
                if (!user.location.isNullOrBlank() || !user.website.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (!user.location.isNullOrBlank()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                                modifier = Modifier.align(Alignment.CenterVertically),
                            ) {
                                Icon(Icons.Rounded.LocationOn, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                                Text(
                                    user.location,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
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
                }
                if (!user.joinedDate.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.CalendarMonth, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant)
                        Text(user.joinedDate, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "${formatCount(user.followingCount)} Following",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .then(
                                if (onOpenFollowing != null) Modifier.minimumInteractiveComponentSize().clickable(onClick = onOpenFollowing)
                                else Modifier
                            )
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("profile_following_count"),
                    )
                    Text(
                        "${formatCount(user.followersCount)} Followers",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .then(
                                if (onOpenFollowers != null) Modifier.minimumInteractiveComponentSize().clickable(onClick = onOpenFollowers)
                                else Modifier
                            )
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("profile_followers_count"),
                    )
                }
            }
        }
    }
}
