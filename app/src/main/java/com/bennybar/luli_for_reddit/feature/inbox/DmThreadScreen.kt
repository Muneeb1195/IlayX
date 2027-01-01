package com.bennybar.luli_for_reddit.feature.inbox

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.TweetLinkPreviewCard
import com.bennybar.luli_for_reddit.feature.feed.TweetRichText
import com.bennybar.luli_for_reddit.model.DmMessage
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.launch

internal fun dmTailScrollIndex(messageCount: Int, hasLoadOlderHeader: Boolean): Int =
    if (messageCount <= 0) 0 else if (hasLoadOlderHeader) messageCount else messageCount - 1

/** Direct Message conversation screen with Bloom chat bubbles and photo upload support. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DmThreadScreen(conversationId: String, title: String) {
    val nav = LocalNavigator.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val myUserId = app.session.session?.userId.orEmpty()

    var messages by remember(conversationId) { mutableStateOf<List<DmMessage>>(emptyList()) }
    var loading by remember(conversationId) { mutableStateOf(true) }
    var refreshing by remember(conversationId) { mutableStateOf(false) }
    var loadingOlder by remember(conversationId) { mutableStateOf(false) }
    var canLoadOlder by remember(conversationId) { mutableStateOf(true) }
    var error by remember(conversationId) { mutableStateOf<Throwable?>(null) }
    var draft by androidx.compose.runtime.saveable.rememberSaveable(conversationId) { mutableStateOf("") }
    var sending by remember(conversationId) { mutableStateOf(false) }
    val listState = rememberPersistentLazyListState("dm:$conversationId", itemCount = messages.size)

    BackHandler(enabled = sending) {
        nav.showSnackbar("Sending message…")
    }

    fun load(isRefresh: Boolean = false) {
        scope.launch {
            if (isRefresh) refreshing = true else loading = messages.isEmpty()
            error = null
            runCatchingCancellable { app.repository.dmConversation(conversationId) }
                .onSuccess { list ->
                    messages = list
                    canLoadOlder = list.size >= 15
                    app.inbox.markConversationRead(conversationId)
                    list.lastOrNull()?.id?.let { lastId ->
                        runCatchingCancellable { app.repository.markDmRead(conversationId, lastId) }
                    }
                }
                .onFailure { error = it }
            loading = false
            refreshing = false
        }
    }

    fun loadOlder() {
        val oldestId = messages.firstOrNull()?.id ?: return
        if (loadingOlder || !canLoadOlder) return
        scope.launch {
            loadingOlder = true
            runCatchingCancellable { app.repository.dmConversation(conversationId, maxId = oldestId) }
                .onSuccess { older ->
                    val existing = messages.mapTo(HashSet()) { it.id }
                    val fresh = older.filter { it.id !in existing }
                    if (fresh.isEmpty()) canLoadOlder = false
                    else messages = (fresh + messages).sortedBy { it.timestampMs }
                }
                .onFailure { nav.showActionError("load older messages", it) }
            loadingOlder = false
        }
    }

    LaunchedEffect(conversationId) { load() }
    val newestMessageId = messages.lastOrNull()?.id
    LaunchedEffect(newestMessageId, canLoadOlder) {
        // Only jump to the bottom on initial load or when a newer tail message arrives,
        // never when prepending older messages via "Load older messages".
        if (newestMessageId != null && messages.isNotEmpty()) {
            listState.scrollToItem(dmTailScrollIndex(messages.size, hasLoadOlderHeader = canLoadOlder))
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            sending = true
            runCatchingCancellable {
                val mediaId = app.repository.uploadMediaUri(ctx.contentResolver, uri, forDm = true).getOrThrow()
                app.repository.sendDm(conversationId, text = draft.trim(), mediaId = mediaId)
                draft = ""
                load()
            }.onFailure { nav.showActionError("send photo", it) }
            sending = false
        }
    }

    Scaffold(
        topBar = {
            BloomTopBar(
                title = title.ifBlank { "Direct Message" },
                navigation = {
                    IconButton(
                        onClick = {
                            if (sending) nav.showSnackbar("Sending message…")
                            else nav.pop()
                        },
                        modifier = Modifier.testTag("dm_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 3.dp,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding(),
            ) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .widthIn(max = 720.dp)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        IconButton(
                            enabled = !sending,
                            onClick = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            modifier = Modifier.testTag("dm_pick_image"),
                        ) {
                            Icon(Icons.Rounded.Image, "Attach photo", tint = MaterialTheme.colorScheme.primary)
                        }
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = { Text("Start a message…") },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.weight(1f).testTag("dm_input"),
                        )
                        IconButton(
                            enabled = draft.isNotBlank() && !sending,
                            onClick = {
                                val text = draft.trim()
                                scope.launch {
                                    sending = true
                                    runCatchingCancellable { app.repository.sendDm(conversationId, text = text) }
                                        .onSuccess {
                                            draft = ""
                                            load()
                                        }
                                        .onFailure { nav.showActionError("send message", it) }
                                    sending = false
                                }
                            },
                            modifier = Modifier.testTag("dm_send_button"),
                        ) {
                            if (sending) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Icon(Icons.AutoMirrored.Rounded.Send, "Send message")
                        }
                    }
                }
            }
        },
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { load(isRefresh = true) },
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            when {
                loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && messages.isEmpty() -> ErrorView(error, onRetry = { load() })
                messages.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No messages in this conversation yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
                    ) {
                        if (canLoadOlder) {
                            item(key = "_load_older", contentType = "load_older") {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    if (loadingOlder) {
                                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    } else {
                                        TextButton(
                                            onClick = ::loadOlder,
                                            modifier = Modifier.testTag("dm_load_older_button"),
                                        ) { Text("Load older messages") }
                                    }
                                }
                            }
                        }
                        items(
                            messages,
                            key = { it.id },
                            contentType = { if (myUserId.isNotEmpty() && it.senderId == myUserId) "dm_mine" else "dm_other" },
                        ) { msg ->
                            val mine = myUserId.isNotEmpty() && msg.senderId == myUserId
                            DmBubble(
                                msg = msg,
                                mine = mine,
                                onOpenImage = { url -> nav.openImage(url, title) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DmBubble(msg: DmMessage, mine: Boolean, onOpenImage: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = if (mine) 20.dp else 6.dp,
                bottomEnd = if (mine) 6.dp else 20.dp,
            ),
            color = if (mine) cs.primaryContainer else cs.surfaceContainerHigh,
            modifier = Modifier.widthIn(max = 300.dp),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                if (!msg.mediaUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = msg.mediaUrl,
                        contentDescription = "Message attachment",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Image, onClickLabel = "Open image") { onOpenImage(msg.mediaUrl) },
                    )
                    if (msg.text.isNotBlank()) Spacer(Modifier.height(6.dp))
                }
                val nav = LocalNavigator.current
                val preview = remember(msg.linkPreview, msg.text) {
                    msg.linkPreview ?: LinkUtils.extractFirstExternalUrl(msg.text)?.let { url ->
                        LinkPreview(
                            url = url,
                            displayUrl = LinkUtils.formatDisplayUrl(url),
                            domain = LinkUtils.extractHost(url),
                        )
                    }
                }
                val displayText = remember(msg.text, preview?.url) {
                    LinkUtils.stripTrailingDuplicateUrl(msg.text, preview?.url, shouldStrip = preview != null)
                }
                if (displayText.isNotBlank()) {
                    TweetRichText(
                        text = displayText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (mine) cs.onPrimaryContainer else cs.onSurface,
                        linkColor = if (mine) cs.onPrimaryContainer else cs.primary,
                        underlineLinks = mine,
                        onMentionClick = { nav.openUser(it) },
                        onHashtagClick = { nav.openSearch(it) },
                        onUrlClick = { nav.openLink(it) },
                        onUrlLongClick = { nav.showLinkActionsSheet(it) },
                    )
                }
                if (preview != null) {
                    if (displayText.isNotBlank()) Spacer(Modifier.height(8.dp))
                    TweetLinkPreviewCard(
                        preview = preview,
                        compact = true,
                        onClick = { nav.openLink(it) },
                        onLongClick = { nav.showLinkActionsSheet(it) },
                    )
                }
            }
        }
        if (msg.timestampMs > 0L) {
            Text(
                relativeTime(msg.timestampMs / 1000.0),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
