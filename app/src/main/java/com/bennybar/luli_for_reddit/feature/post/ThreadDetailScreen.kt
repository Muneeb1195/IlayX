package com.bennybar.luli_for_reddit.feature.post

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.relativeTime
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material3.FabPosition
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Forum
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.ExpressiveEmptyState
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.feature.feed.SwipeActions
import com.bennybar.luli_for_reddit.feature.feed.SwipeSpec
import com.bennybar.luli_for_reddit.feature.feed.ThreadDetailSkeleton
import com.bennybar.luli_for_reddit.feature.feed.TweetCard
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.feature.feed.tweetContentType
import com.bennybar.luli_for_reddit.model.ReplyBranch
import com.bennybar.luli_for_reddit.model.SearchTab
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.SwipeAction
import com.bennybar.luli_for_reddit.settings.ThreadFabPosition
import com.bennybar.luli_for_reddit.settings.commentsCalm
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import com.bennybar.luli_for_reddit.ui.theme.corner
import kotlinx.coroutines.launch

private enum class ReplySort(val label: String, val mode: String) {
    RELEVANCE("Relevant", "Relevance"),
    RECENCY("Recent", "Recency"),
    LIKES("Likes", "Likes"),
}

@Composable
private fun rememberDepthRailColors(): List<Color> {
    val cs = MaterialTheme.colorScheme
    return remember(cs.primary, cs.tertiary, cs.secondary, cs.outline) {
        listOf(
            cs.primary,
            cs.tertiary,
            cs.secondary,
            lerp(cs.primary, cs.tertiary, 0.5f),
            lerp(cs.secondary, cs.outline, 0.35f),
        )
    }
}

/**
 * Connected Bloom Threaded Tweet Detail screen:
 * - Continuous vertical thread wires connecting Ancestors → Focal Tweet → Reply turns
 * - Contiguous collapsible reply branch containers with depth-colored accent rails & "Author" badge
 * - Relevance / Recent / Likes reply sort modes
 * - In-place "Show more replies" expansion via [ReplyTree]
 * - Floating quick-jump toolbar (Prev ↑ / Next ↓ / Top)
 * - AI Summarize / Ask actions + inline quick-reply bar + on-device For You dwell/bounce learning
 */
internal fun isThreadSnapshotFresh(
    fetchedAtMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    ttlMs: Long = 90_000L,
): Boolean = fetchedAtMs > 0L && (nowMs - fetchedAtMs) in 0L until ttlMs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadDetailScreen(tweetId: String, authorHandle: String = "") {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val warmSnap = remember(tweetId) { app.screenState.getThread(tweetId) }
    val cached = remember(tweetId) {
        warmSnap?.conversation?.focalTweet
            ?: NavCache.getTweet(tweetId)
            ?: app.repository.cachedTweetSnapshot(tweetId)
    }

    var thread by remember(tweetId) {
        mutableStateOf(warmSnap?.conversation ?: cached?.let { ThreadConversation(focalTweet = it) })
    }
    var quotes by remember(tweetId) { mutableStateOf(warmSnap?.quotes.orEmpty()) }
    var activeTab by rememberSaveable(tweetId) { mutableIntStateOf(0) } // 0 = Replies, 1 = Quotes
    var replySortName by rememberSaveable(tweetId) { mutableStateOf(warmSnap?.sortMode ?: ReplySort.RELEVANCE.name) }
    val replySort = ReplySort.entries.firstOrNull { it.name == replySortName || it.mode == replySortName } ?: ReplySort.RELEVANCE
    var collapsedCsv by rememberSaveable(tweetId) { mutableStateOf("") }
    val collapsedIds = remember(collapsedCsv) {
        if (collapsedCsv.isBlank()) emptySet() else collapsedCsv.split(',').filter { it.isNotBlank() }.toSet()
    }
    fun setCollapsedIds(next: Set<String>) {
        collapsedCsv = next.joinToString(",")
    }
    var loading by remember(tweetId) { mutableStateOf(warmSnap == null && thread == null) }
    var syncingReplies by remember(tweetId) { mutableStateOf(false) }
    var refreshing by remember(tweetId) { mutableStateOf(false) }
    var loadingMore by remember(tweetId) { mutableStateOf(false) }
    var expandingBranchIdx by remember(tweetId) { mutableStateOf<Int?>(null) }
    var error by remember(tweetId) { mutableStateOf<Throwable?>(null) }

    var quickReply by rememberSaveable(tweetId) { mutableStateOf("") }
    var sendingReply by remember(tweetId) { mutableStateOf(false) }

    val listState = key(tweetId, activeTab) {
        rememberPersistentLazyListState(
            key = "thread:$tweetId:$activeTab",
            itemCount = if (thread == null && loading) 0 else (thread?.replyBranches?.size ?: 0) + 2,
        )
    }

    // Dwell vs. bounce learning for on-device For You
    val enteredAt = remember(tweetId) { System.currentTimeMillis() }
    DisposableEffect(tweetId) {
        onDispose {
            val focalTweet = thread?.focalTweet ?: return@onDispose
            val sec = ((System.currentTimeMillis() - enteredAt) / 1000L).coerceIn(0L, 600L)
            if (sec < 3L) app.forYou.learner.bounce(focalTweet)
            else {
                app.forYou.learner.dwell(focalTweet)
                if (sec >= 25L) app.forYou.learner.read(focalTweet, long = sec >= 90L)
            }
        }
    }

    fun load(isRefresh: Boolean = false, sort: ReplySort = replySort) {
        scope.launch {
            if (isRefresh) {
                refreshing = true
            } else if (thread == null) {
                loading = true
            } else {
                syncingReplies = true
            }
            error = null
            runCatchingCancellable { app.repository.tweetDetail(tweetId, rankingMode = sort.mode, forceRefresh = isRefresh) }
                .onSuccess { conv ->
                    thread = conv
                    app.screenState.putThread(tweetId, conv, quotes = quotes, sortMode = sort.mode)
                    conv.focalTweet?.let { app.history.record(it) }
                }
                .onFailure { err ->
                    val offline = app.offline.getThread(tweetId)
                    if (offline != null) thread = offline else if (thread == null) error = err
                }
            loading = false
            syncingReplies = false
            refreshing = false
        }
    }

    fun loadQuotes() {
        if (quotes.isNotEmpty()) return
        scope.launch {
            runCatchingCancellable { app.repository.searchTweets("quoted_tweet_id:$tweetId", SearchTab.TOP).getOrThrow() }
                .onSuccess {
                    quotes = it.tweets
                    app.screenState.putThreadQuotes(tweetId, it.tweets)
                }
        }
    }

    fun loadMoreReplies(cursor: String) {
        if (loadingMore) return
        scope.launch {
            loadingMore = true
            runCatchingCancellable { app.repository.tweetDetail(tweetId, cursor = cursor, rankingMode = replySort.mode) }
                .onSuccess { more ->
                    val current = thread ?: return@onSuccess
                    val seenIds = current.replyBranches.flatMap { it.tweets }.mapTo(HashSet()) { it.id }
                    val added = more.replyBranches.mapNotNull { br ->
                        val fresh = br.tweets.filter { seenIds.add(it.id) }
                        if (fresh.isNotEmpty() || !br.showMoreCursor.isNullOrBlank()) br.copy(tweets = fresh)
                        else null
                    }
                    val updated = current.copy(
                        replyBranches = current.replyBranches + added,
                        bottomCursor = more.bottomCursor,
                    )
                    thread = updated
                    app.screenState.putThread(tweetId, updated, quotes = quotes, sortMode = replySort.mode)
                }
            loadingMore = false
        }
    }

    fun expandBranch(branchIndex: Int, cursor: String) {
        if (expandingBranchIdx != null) return
        scope.launch {
            expandingBranchIdx = branchIndex
            runCatchingCancellable { app.repository.tweetDetail(tweetId, cursor = cursor, rankingMode = replySort.mode) }
                .onSuccess { more ->
                    val current = thread ?: return@onSuccess
                    val updated = current.copy(
                        replyBranches = ReplyTree.spliceMoreReplies(current.replyBranches, branchIndex, more.replyBranches),
                    )
                    thread = updated
                    app.screenState.putThread(tweetId, updated, quotes = quotes, sortMode = replySort.mode)
                }
                .onFailure { nav.showActionError("load more replies", it) }
            expandingBranchIdx = null
        }
    }

    LaunchedEffect(tweetId) {
        val snap = app.screenState.getThread(tweetId)
        if (snap != null && snap.sortMode == replySort.mode) {
            thread = snap.conversation
            if (snap.quotes.isNotEmpty()) quotes = snap.quotes
            loading = false
            if (isThreadSnapshotFresh(snap.fetchedAtMs)) {
                return@LaunchedEffect
            }
        } else {
            val diskThread = runCatchingCancellable { app.repository.readCachedThread(tweetId, replySort.mode) }.getOrNull()
            if (diskThread != null) {
                thread = diskThread
                app.screenState.putThread(tweetId, diskThread, sortMode = replySort.mode, nowMs = 0L)
                loading = false
            }
        }
        load()
    }
    LaunchedEffect(activeTab) { if (activeTab == 1) loadQuotes() }

    val focal = thread?.focalTweet
    val conv = thread
    val settings by app.settings.state.collectAsStateWithLifecycle()
    val overrides by app.tweetOverrides.state.collectAsStateWithLifecycle()
    val flatNodes = remember(conv?.replyBranches, collapsedIds, overrides) {
        ReplyTree.flatten(conv?.replyBranches.orEmpty(), collapsedIds)
            .filter { overrides[it.tweet.id]?.deleted != true }
    }
    val visibleQuotes = remember(quotes, overrides) {
        quotes.filter { overrides[it.id]?.deleted != true }
    }

    LaunchedEffect(overrides[tweetId]?.deleted) {
        if (overrides[tweetId]?.deleted == true) {
            nav.pop()
        }
    }

    val ancestorCount = conv?.ancestors?.size ?: 0
    val firstReplyListIndex = ancestorCount + (if (focal != null) 1 else 0) + 1 // +1 for tabs row

    fun jumpBranch(forward: Boolean) {
        if (flatNodes.isEmpty()) return
        val top = listState.firstVisibleItemIndex
        val branchStarts = flatNodes.indices
            .filter { flatNodes[it].isFirstInBranch }
            .map { firstReplyListIndex + it }
        if (branchStarts.isEmpty()) return
        val target = if (forward) branchStarts.firstOrNull { it > top } ?: branchStarts.first()
        else branchStarts.lastOrNull { it < top } ?: 0
        scope.launch { listState.animateScrollToItem(target) }
    }

    val view = rememberView()
    val railColors = rememberDepthRailColors()
    val focusRequester = remember { FocusRequester() }
    val sessionState by app.session.state.collectAsStateWithLifecycle()
    val isSignedIn = sessionState is com.bennybar.luli_for_reddit.auth.SessionState.LoggedIn
    var initialCollapseApplied by remember(tweetId) { mutableStateOf(false) }
    LaunchedEffect(thread?.replyBranches) {
        if (settings.collapseTopLevel && !initialCollapseApplied && !thread?.replyBranches.isNullOrEmpty()) {
            val topIds = thread?.replyBranches.orEmpty().mapNotNull { it.tweets.firstOrNull()?.id }.toSet()
            if (topIds.isNotEmpty()) setCollapsedIds(topIds)
            initialCollapseApplied = true
        }
    }
    LaunchedEffect(settings.volumeKeyNavigation) {
        if (settings.volumeKeyNavigation) runCatching { focusRequester.requestFocus() }
    }

    val fabVisible = activeTab == 0 && flatNodes.size > 3 && quickReply.isEmpty() &&
        (!settings.threadButtonsHideOnScroll || !listState.isScrollInProgress)
    val fabPos = when (settings.threadFabPosition) {
        ThreadFabPosition.LEFT -> FabPosition.Start
        ThreadFabPosition.MIDDLE -> FabPosition.Center
        ThreadFabPosition.RIGHT -> FabPosition.End
    }

    Scaffold(
        modifier = Modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { ev ->
                if (!settings.volumeKeyNavigation || ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (ev.key) {
                    Key.VolumeDown -> { jumpBranch(forward = true); true }
                    Key.VolumeUp -> { jumpBranch(forward = false); true }
                    else -> false
                }
            },
        floatingActionButtonPosition = fabPos,
        topBar = {
            BloomTopBar(
                title = "Post",
                actions = {
                    if (focal != null) {
                        IconButton(
                            onClick = { showSummarySheet(focal, thread) },
                            modifier = Modifier.testTag("thread_summarize_button"),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, "Summarize thread")
                        }
                        IconButton(
                            onClick = { showAskSheet(focal, thread) },
                            modifier = Modifier.testTag("thread_ask_button"),
                        ) {
                            Icon(Icons.Rounded.QuestionAnswer, "Ask AI about thread")
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            AnimatedVisibility(
                visible = fabVisible,
                enter = scaleIn() + fadeIn(),
                exit = scaleOut() + fadeOut(),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shadowElevation = 4.dp,
                ) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            Haptics.selection(view)
                            jumpBranch(forward = false)
                        }) {
                            Icon(Icons.Rounded.KeyboardArrowUp, "Previous reply branch", Modifier.size(20.dp))
                        }
                        IconButton(onClick = {
                            Haptics.selection(view)
                            scope.launch { listState.animateScrollToItem(0) }
                        }) {
                            Icon(Icons.Rounded.VerticalAlignTop, "Scroll to top", Modifier.size(18.dp))
                        }
                        IconButton(onClick = {
                            Haptics.selection(view)
                            jumpBranch(forward = true)
                        }) {
                            Icon(Icons.Rounded.KeyboardArrowDown, "Next reply branch", Modifier.size(20.dp))
                        }
                    }
                }
            }
        },
        bottomBar = {
            if (focal != null && isSignedIn) {
                Surface(
                    tonalElevation = 3.dp,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = quickReply,
                            onValueChange = { quickReply = it },
                            placeholder = { Text("Reply to @${focal.author.handle}") },
                            maxLines = 3,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.weight(1f).testTag("thread_quick_reply_input"),
                        )
                        IconButton(
                            enabled = quickReply.isNotBlank() && !sendingReply,
                            onClick = {
                                val text = quickReply.trim()
                                scope.launch {
                                    sendingReply = true
                                    runCatchingCancellable {
                                        app.repository.createTweet(
                                            text = text,
                                            replyToTweetId = focal.id,
                                        ).getOrThrow()
                                    }.onSuccess { posted ->
                                        quickReply = ""
                                        app.forYou.learner.reply(focal)
                                        nav.showSnackbar("Reply posted")
                                        val cur = thread
                                        if (cur != null && posted != null) {
                                            val updated = cur.copy(
                                                replyBranches = listOf(ReplyBranch(listOf(posted))) + cur.replyBranches,
                                            )
                                            thread = updated
                                            app.screenState.putThread(tweetId, updated, quotes = quotes, sortMode = replySort.mode)
                                        } else {
                                            app.screenState.invalidateThread(tweetId)
                                            load(isRefresh = true)
                                        }
                                    }.onFailure {
                                        nav.showActionError("post reply", it)
                                    }
                                    sendingReply = false
                                }
                            },
                            modifier = Modifier.testTag("thread_quick_reply_send"),
                        ) {
                            if (sendingReply) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Icon(Icons.AutoMirrored.Rounded.Send, "Send reply")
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
                loading && thread == null -> ThreadDetailSkeleton(Modifier.fillMaxSize())
                error != null && thread == null -> ErrorView(error, onRetry = { load() })
                conv != null -> {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        // Ancestor chain with continuous vertical connecting wire
                        items(
                            items = conv.ancestors,
                            key = { "anc_${it.id}" },
                            contentType = { tweetContentType(it) },
                        ) { anc ->
                            val ancOverride = overrides[anc.id]
                            val effectiveAnc = remember(anc, ancOverride) { app.tweetOverrides.applySingle(anc, ancOverride) }
                            Column {
                                TweetCard(
                                    tweet = anc,
                                    showThreadRailBelow = true,
                                    settingsOverride = settings,
                                    effectiveTweetOverride = effectiveAnc,
                                )
                                Box(
                                    Modifier
                                        .padding(start = 35.dp)
                                        .width(2.dp)
                                        .height(14.dp)
                                        .background(MaterialTheme.colorScheme.outlineVariant),
                                )
                            }
                        }

                        // Focal tweet
                        conv.focalTweet?.let { focalTweet ->
                            item(key = "focal_${focalTweet.id}", contentType = "focal_tweet") {
                                val focalOverride = overrides[focalTweet.id]
                                val effectiveFocal = remember(focalTweet, focalOverride) {
                                    app.tweetOverrides.applySingle(focalTweet, focalOverride)
                                }
                                TweetCard(
                                    tweet = focalTweet,
                                    isFocal = true,
                                    onClick = {},
                                    settingsOverride = settings,
                                    effectiveTweetOverride = effectiveFocal,
                                )
                            }
                        }

                        // Replies / Quotes tab switch + Reply Sort selector
                        item(key = "thread_tabs", contentType = "thread_tabs") {
                            Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    FilterChip(
                                        selected = activeTab == 0,
                                        onClick = { activeTab = 0 },
                                        label = { Text("Replies (${conv.replyBranches.size})") },
                                        modifier = Modifier.testTag("thread_tab_replies"),
                                    )
                                    FilterChip(
                                        selected = activeTab == 1,
                                        onClick = { activeTab = 1 },
                                        label = { Text("Quotes") },
                                        modifier = Modifier.testTag("thread_tab_quotes"),
                                    )
                                }
                                if (activeTab == 0) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(top = 2.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        ReplySort.entries.forEach { sort ->
                                            FilterChip(
                                                selected = replySort == sort,
                                                onClick = {
                                                    if (replySort != sort) {
                                                        replySortName = sort.name
                                                        load(isRefresh = true, sort = sort)
                                                    }
                                                },
                                                label = { Text(sort.label, style = MaterialTheme.typography.labelSmall) },
                                                modifier = Modifier.testTag("reply_sort_${sort.name.lowercase()}"),
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (activeTab == 0) {
                            if (syncingReplies && flatNodes.isEmpty()) {
                                item(key = "replies_syncing", contentType = "loading") {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 8.dp)
                                            .height(2.dp),
                                    )
                                }
                            } else if (flatNodes.isEmpty() && !loading) {
                                item(key = "no_replies", contentType = "empty") {
                                    ExpressiveEmptyState(
                                        icon = Icons.Rounded.Forum,
                                        title = "No replies yet",
                                        subtitle = "Be the first to join the conversation.",
                                    )
                                }
                            } else {
                                itemsIndexed(
                                    items = flatNodes,
                                    key = { _, n -> "rn_${n.tweet.id}" },
                                    contentType = { _, n -> if (n.isCollapsed) "reply_collapsed" else "reply_node" },
                                ) { _, node ->
                                    val nodeOverride = overrides[node.tweet.id]
                                    val resolvedTweet = remember(node.tweet, nodeOverride) {
                                        app.tweetOverrides.applySingle(node.tweet, nodeOverride)
                                    }
                                    ConnectedReplyRow(
                                        node = node,
                                        tweet = resolvedTweet,
                                        settings = settings,
                                        railColors = railColors,
                                        isOp = focal != null && resolvedTweet.author.handle.equals(focal.author.handle, ignoreCase = true),
                                        isExpanding = expandingBranchIdx == node.branchIndex,
                                        onToggleCollapse = {
                                            Haptics.selection(view)
                                            setCollapsedIds(
                                                if (node.tweet.id in collapsedIds) collapsedIds - node.tweet.id
                                                else collapsedIds + node.tweet.id,
                                            )
                                        },
                                        onShowMore = { cursor -> expandBranch(node.branchIndex, cursor) },
                                    )
                                    if (node.isLastInBranch) Spacer(Modifier.height(10.dp))
                                }
                                conv.bottomCursor?.let { cursor ->
                                    item(key = "more_replies", contentType = "loading_more") {
                                        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                            if (loadingMore) {
                                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                            } else {
                                                TextButton(onClick = { loadMoreReplies(cursor) }) {
                                                    Text("Show more replies")
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            if (visibleQuotes.isEmpty()) {
                                item(key = "no_quotes", contentType = "empty") {
                                    ExpressiveEmptyState(
                                        icon = Icons.Rounded.FormatQuote,
                                        title = "No quote posts yet",
                                        subtitle = "Quote posts referencing this thread will appear here.",
                                    )
                                }
                            } else {
                                items(
                                    items = visibleQuotes,
                                    key = { "q_${it.id}" },
                                    contentType = { tweetContentType(it) },
                                ) { q ->
                                    val qOverride = overrides[q.id]
                                    val effectiveQ = remember(q, qOverride) { app.tweetOverrides.applySingle(q, qOverride) }
                                    Box(Modifier.padding(bottom = 8.dp)) {
                                        TweetCard(
                                            tweet = q,
                                            settingsOverride = settings,
                                            effectiveTweetOverride = effectiveQ,
                                        )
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


