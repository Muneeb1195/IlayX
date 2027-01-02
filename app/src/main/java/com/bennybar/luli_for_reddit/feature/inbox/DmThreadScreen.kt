package com.bennybar.luli_for_reddit.feature.inbox

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Gif
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Videocam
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.SubcomposeAsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.feed.TweetLinkPreviewCard
import com.bennybar.luli_for_reddit.feature.feed.TweetRichText
import com.bennybar.luli_for_reddit.feature.feed.XAvatar
import com.bennybar.luli_for_reddit.feature.media.playableVideoUrl
import com.bennybar.luli_for_reddit.model.DmMessage
import com.bennybar.luli_for_reddit.model.LinkPreview
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.launch

internal fun dmTailScrollIndex(messageCount: Int, hasLoadOlderHeader: Boolean): Int =
    if (messageCount <= 0) 0 else if (hasLoadOlderHeader) messageCount else messageCount - 1

/** Pure Data Saver decision for inline DM media: auto-loads unless Data Saver is on and user hasn't tapped. */
internal fun shouldAutoLoadDmMedia(dataSaver: Boolean, userRevealed: Boolean): Boolean =
    !dataSaver || userRevealed

/** Freshness window for cached DM threads when returning from a profile screen. */
internal const val DM_THREAD_FRESH_TTL_MS = 60_000L

/** Direct Message conversation screen with tappable contact header, inline media, and conversation caching. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DmThreadScreen(
    conversationId: String,
    title: String,
    peerHandle: String = "",
) {
    val nav = LocalNavigator.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val myUserId = app.session.session?.userId.orEmpty()
    val selfHandle = app.session.handle
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val inboxConversations by app.inbox.conversations.collectAsStateWithLifecycle()

    val warmSnap = remember(conversationId) { app.screenState.getDmThread(conversationId) }
    val inboxConvo = remember(inboxConversations, conversationId) {
        inboxConversations.firstOrNull { it.id == conversationId }
    }
    val resolvedPeer: XUser? = remember(inboxConvo, peerHandle, warmSnap, selfHandle) {
        inboxConvo?.let { resolveDirectDmPeer(it, selfHandle) }
            ?: warmSnap?.peer
            ?: peerHandle.takeIf { it.isNotBlank() }?.let { h ->
                NavCache.getUser(h)
                    ?: app.repository.cachedUserSnapshot(h)
                    ?: XUser(id = "", handle = h.removePrefix("@"), displayName = title.ifBlank { h })
            }
    }
    val isGroup = inboxConvo?.isGroup == true
    val navigablePeer = if (isGroup) null else resolvedPeer?.takeIf { it.handle.isNotBlank() }

    val initialMessages = remember(conversationId) {
        warmSnap?.messages?.takeIf { it.isNotEmpty() }
            ?: app.repository.readCachedDmConversation(conversationId)
            ?: inboxConvo?.messages?.takeIf { it.isNotEmpty() }
            ?: emptyList()
    }
    var messages by remember(conversationId) { mutableStateOf(initialMessages) }
    var loading by remember(conversationId) { mutableStateOf(initialMessages.isEmpty()) }
    var refreshing by remember(conversationId) { mutableStateOf(false) }
    var loadingOlder by remember(conversationId) { mutableStateOf(false) }
    var canLoadOlder by remember(conversationId) { mutableStateOf(initialMessages.size >= 15 || initialMessages.isEmpty()) }
    var error by remember(conversationId) { mutableStateOf<Throwable?>(null) }
    var draft by rememberSaveable(conversationId) { mutableStateOf("") }
    var sending by remember(conversationId) { mutableStateOf(false) }
    var revealedMediaIds by rememberSaveable(conversationId) { mutableStateOf("") }
    val revealedSet = remember(revealedMediaIds) {
        if (revealedMediaIds.isBlank()) emptySet() else revealedMediaIds.split(',').toSet()
    }
    val hadSavedScroll = remember(conversationId) { app.screenState.getScroll("dm:$conversationId") != null }
    val listState = rememberPersistentLazyListState("dm:$conversationId", itemCount = messages.size)

    BackHandler(enabled = sending) {
        nav.showSnackbar("Sending message…")
    }

    fun load(isRefresh: Boolean = false) {
        scope.launch {
            if (isRefresh) refreshing = true else loading = messages.isEmpty()
            error = null
            runCatchingCancellable { app.repository.dmConversation(conversationId, forceRefresh = isRefresh) }
                .onSuccess { list ->
                    messages = list
                    canLoadOlder = list.size >= 15
                    app.screenState.putDmThread(conversationId, list, peer = navigablePeer)
                    app.inbox.markConversationRead(conversationId)
                    list.lastOrNull()?.id?.let { lastId ->
                        runCatchingCancellable { app.repository.markDmRead(conversationId, lastId) }
                    }
                }
                .onFailure { if (messages.isEmpty()) error = it }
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
                    else {
                        val merged = (fresh + messages).sortedBy { it.timestampMs }
                        messages = merged
                        app.screenState.putDmThread(conversationId, merged, peer = navigablePeer)
                    }
                }
                .onFailure { nav.showActionError("load older messages", it) }
            loadingOlder = false
        }
    }

    LaunchedEffect(conversationId) {
        val snap = app.screenState.getDmThread(conversationId)
        val isFresh = snap != null &&
            snap.messages.isNotEmpty() &&
            System.currentTimeMillis() - snap.fetchedAtMs < DM_THREAD_FRESH_TTL_MS
        if (isFresh) {
            messages = snap.messages
            loading = false
            return@LaunchedEffect
        }
        load()
    }

    var previousTailId by remember(conversationId) { mutableStateOf(initialMessages.lastOrNull()?.id) }
    val newestMessageId = messages.lastOrNull()?.id
    LaunchedEffect(newestMessageId, canLoadOlder) {
        if (newestMessageId == null || messages.isEmpty()) return@LaunchedEffect
        // Preserve saved scroll anchor when returning from a contact's profile; jump to tail on fresh open or new message.
        val tailChanged = newestMessageId != previousTailId
        if (tailChanged || !hadSavedScroll) {
            previousTailId = newestMessageId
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
                app.screenState.invalidateDmThread(conversationId)
                load(isRefresh = true)
            }.onFailure { nav.showActionError("send photo", it) }
            sending = false
        }
    }

    val displayTitle = title.ifBlank { navigablePeer?.displayName ?: navigablePeer?.handle ?: "Direct Message" }

    Scaffold(
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                navigationIcon = {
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
                title = {
                    if (navigablePeer != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .minimumInteractiveComponentSize()
                                .clickable(
                                    role = Role.Button,
                                    onClickLabel = "Open @${navigablePeer.handle} profile",
                                ) { nav.openUser(navigablePeer) }
                                .padding(horizontal = 4.dp, vertical = 4.dp)
                                .testTag("dm_header_profile"),
                        ) {
                            XAvatar(navigablePeer, size = 34.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(
                                    displayTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "@${navigablePeer.handle}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Text(
                            displayTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                                            app.screenState.invalidateDmThread(conversationId)
                                            load(isRefresh = true)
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
                error != null && messages.isEmpty() -> ErrorView(error, onRetry = { load(isRefresh = true) })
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
                                dataSaver = settings.dataSaver,
                                mediaRevealed = msg.id in revealedSet,
                                onRevealMedia = {
                                    revealedMediaIds = if (revealedMediaIds.isBlank()) msg.id else "$revealedMediaIds,${msg.id}"
                                },
                                onOpenMedia = { att ->
                                    when (att.type) {
                                        MediaType.VIDEO, MediaType.GIF -> {
                                            val playUrl = att.playableVideoUrl(settings.dataSaver).orEmpty()
                                            if (playUrl.isNotBlank()) {
                                                nav.openVideo(
                                                    url = playUrl,
                                                    title = displayTitle,
                                                    downloadUrl = att.videoUrl.ifBlank { playUrl },
                                                    gif = att.type == MediaType.GIF,
                                                    aspect = att.aspectRatio,
                                                    thumb = att.previewUrl.ifBlank { null },
                                                )
                                            } else if (att.previewUrl.isNotBlank()) {
                                                nav.openImage(att.previewUrl, displayTitle, aspect = att.aspectRatio)
                                            }
                                        }
                                        MediaType.PHOTO -> {
                                            val url = att.url.ifBlank { att.previewUrl }
                                            if (url.isNotBlank()) nav.openImage(url, displayTitle, aspect = att.aspectRatio)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DmBubble(
    msg: DmMessage,
    mine: Boolean,
    dataSaver: Boolean,
    mediaRevealed: Boolean,
    onRevealMedia: () -> Unit,
    onOpenMedia: (MediaAttachment) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val nav = LocalNavigator.current
    val media = msg.resolvedMedia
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
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                if (media != null) {
                    DmMediaBlock(
                        msgId = msg.id,
                        media = media,
                        dataSaver = dataSaver,
                        revealed = mediaRevealed,
                        onReveal = onRevealMedia,
                        onOpen = { onOpenMedia(media) },
                    )
                    if (msg.text.isNotBlank() || msg.sharedTweetId.isNotBlank()) Spacer(Modifier.height(6.dp))
                }
                if (msg.sharedTweetId.isNotBlank()) {
                    Surface(
                        onClick = { nav.openTweetId(msg.sharedTweetId, msg.sharedTweetAuthorHandle) },
                        shape = RoundedCornerShape(14.dp),
                        color = cs.surface,
                        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth().testTag("dm_shared_tweet_${msg.sharedTweetId}"),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                if (msg.sharedTweetAuthorHandle.isNotBlank()) "@${msg.sharedTweetAuthorHandle}" else "Shared post",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.primary,
                            )
                            Text(
                                msg.sharedTweetText.ifBlank { "Tap to view post" },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (msg.text.isNotBlank()) Spacer(Modifier.height(6.dp))
                }
                val preview = remember(msg.linkPreview, msg.text, media, msg.sharedTweetId) {
                    if (media != null || msg.sharedTweetId.isNotBlank()) msg.linkPreview
                    else msg.linkPreview ?: LinkUtils.extractFirstExternalUrl(msg.text)?.let { url ->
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

@Composable
private fun DmMediaBlock(
    msgId: String,
    media: MediaAttachment,
    dataSaver: Boolean,
    revealed: Boolean,
    onReveal: () -> Unit,
    onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isVideo = media.type == MediaType.VIDEO
    val isGif = media.type == MediaType.GIF
    val autoLoad = shouldAutoLoadDmMedia(dataSaver = dataSaver, userRevealed = revealed)

    if (!autoLoad) {
        val label = when (media.type) {
            MediaType.VIDEO -> "Tap to load video"
            MediaType.GIF -> "Tap to load GIF"
            MediaType.PHOTO -> "Tap to load photo"
        }
        val icon = when (media.type) {
            MediaType.VIDEO -> Icons.Rounded.Videocam
            MediaType.GIF -> Icons.Rounded.Gif
            MediaType.PHOTO -> Icons.Rounded.Image
        }
        Surface(
            onClick = onReveal,
            shape = RoundedCornerShape(12.dp),
            color = cs.surfaceContainerLowest,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .testTag("dm_media_placeholder_$msgId"),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(icon, null, tint = cs.primary, modifier = Modifier.size(20.dp))
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
                    Text(
                        "Data Saver is on",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    val aspect = media.aspectRatio.coerceIn(0.65f, 1.9f)
    val previewModel = media.previewUrl.ifBlank { media.url }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .heightIn(min = 120.dp, max = 260.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(cs.surfaceContainerLowest)
            .clickable(
                role = Role.Image,
                onClickLabel = when (media.type) {
                    MediaType.VIDEO -> "Play video"
                    MediaType.GIF -> "Play GIF"
                    MediaType.PHOTO -> "Open photo"
                },
                onClick = onOpen,
            )
            .testTag("dm_media_$msgId"),
        contentAlignment = Alignment.Center,
    ) {
        SubcomposeAsyncImage(
            model = previewModel,
            contentDescription = media.altText.ifBlank { "Message attachment" },
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
            loading = {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            },
            error = {
                Column(
                    Modifier.fillMaxSize().padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        if (isVideo) Icons.Rounded.Videocam else Icons.Rounded.Image,
                        null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(26.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (isVideo || isGif) "Tap to open media" else "Tap to view photo",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            },
        )
        if (isVideo || isGif) {
            Box(
                Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.62f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.PlayArrow, if (isGif) "Play GIF" else "Play video", tint = Color.White, modifier = Modifier.size(26.dp))
            }
            if (isGif) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color.Black.copy(alpha = 0.68f),
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                ) {
                    Text(
                        "GIF",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}
