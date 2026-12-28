package com.bennybar.luli_for_reddit.feature.post

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.TweetCard
import com.bennybar.luli_for_reddit.model.ReplyBranch
import com.bennybar.luli_for_reddit.model.SearchTab
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.ui.ErrorView
import kotlinx.coroutines.launch

/**
 * Threaded Tweet Detail screen: ancestor chain → focal post → Replies / Quotes tabs,
 * AI Summarize / Ask actions, and a quick inline reply bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThreadDetailScreen(tweetId: String, authorHandle: String = "") {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val cached = remember(tweetId) { NavCache.getTweet(tweetId) }

    var thread by remember(tweetId) {
        mutableStateOf(
            cached?.let { ThreadConversation(focalTweet = it) },
        )
    }
    var quotes by remember(tweetId) { mutableStateOf<List<Tweet>>(emptyList()) }
    var activeTab by remember(tweetId) { mutableIntStateOf(0) } // 0 = Replies, 1 = Quotes
    var loading by remember(tweetId) { mutableStateOf(true) }
    var refreshing by remember(tweetId) { mutableStateOf(false) }
    var loadingMore by remember(tweetId) { mutableStateOf(false) }
    var error by remember(tweetId) { mutableStateOf<Throwable?>(null) }

    var quickReply by remember(tweetId) { mutableStateOf("") }
    var sendingReply by remember(tweetId) { mutableStateOf(false) }

    fun load(isRefresh: Boolean = false) {
        scope.launch {
            if (isRefresh) refreshing = true else loading = thread == null
            error = null
            runCatching { app.repository.tweetDetail(tweetId) }
                .onSuccess { conv ->
                    thread = conv
                    conv.focalTweet?.let { app.history.record(it) }
                }
                .onFailure { err ->
                    // Fallback to offline cache if saved
                    val offline = app.offline.getThread(tweetId)
                    if (offline != null) thread = offline else error = err
                }
            loading = false
            refreshing = false
        }
    }

    fun loadQuotes() {
        if (quotes.isNotEmpty()) return
        scope.launch {
            runCatching { app.repository.searchTweets("quoted_tweet_id:$tweetId", SearchTab.TOP).getOrThrow() }
                .onSuccess { quotes = it.tweets }
        }
    }

    fun loadMoreReplies(cursor: String) {
        if (loadingMore) return
        scope.launch {
            loadingMore = true
            runCatching { app.repository.tweetDetail(tweetId, cursor = cursor) }
                .onSuccess { more ->
                    val current = thread ?: return@onSuccess
                    val existing = current.replyBranches.flatMap { it.tweets }.mapTo(HashSet()) { it.id }
                    val added = more.replyBranches.filter { br -> br.tweets.any { it.id !in existing } }
                    thread = current.copy(
                        replyBranches = current.replyBranches + added,
                        bottomCursor = more.bottomCursor,
                    )
                }
            loadingMore = false
        }
    }

    LaunchedEffect(tweetId) { load() }
    LaunchedEffect(activeTab) { if (activeTab == 1) loadQuotes() }

    val focal = thread?.focalTweet
    Scaffold(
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
        bottomBar = {
            if (focal != null && app.session.isSignedIn) {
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
                                    runCatching {
                                        app.repository.createTweet(
                                            text = text,
                                            replyToTweetId = focal.id,
                                        ).getOrThrow()
                                    }.onSuccess { posted ->
                                        quickReply = ""
                                        nav.showSnackbar("Reply posted")
                                        val cur = thread
                                        if (cur != null && posted != null) {
                                            thread = cur.copy(
                                                replyBranches = listOf(ReplyBranch(listOf(posted))) + cur.replyBranches,
                                            )
                                        } else {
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
                loading && thread == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && thread == null -> ErrorView(error, onRetry = { load() })
                thread != null -> {
                    val conv = thread!!
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        // Ancestor chain above focal post
                        items(conv.ancestors, key = { "anc_${it.id}" }) { anc ->
                            Column {
                                TweetCard(tweet = anc, showThreadRailBelow = true)
                                Box(
                                    Modifier
                                        .padding(start = 34.dp)
                                        .width(2.dp)
                                        .height(12.dp)
                                        .background(MaterialTheme.colorScheme.outlineVariant),
                                )
                            }
                        }

                        // Focal tweet
                        conv.focalTweet?.let { focalTweet ->
                            item(key = "focal_${focalTweet.id}") {
                                TweetCard(
                                    tweet = focalTweet,
                                    isFocal = true,
                                    onClick = {},
                                )
                            }
                        }

                        // Replies / Quotes tab switch
                        item(key = "thread_tabs") {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
                        }

                        if (activeTab == 0) {
                            if (conv.replyBranches.isEmpty() && !loading) {
                                item(key = "no_replies") {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text("No replies yet.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            } else {
                                items(conv.replyBranches, key = { "br_${it.tweets.firstOrNull()?.id ?: it.hashCode()}" }) { branch ->
                                    ReplyBranchBlock(branch = branch)
                                }
                                conv.bottomCursor?.let { cursor ->
                                    item(key = "more_replies") {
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
                            if (quotes.isEmpty()) {
                                item(key = "no_quotes") {
                                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                                        Text("No quote posts found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            } else {
                                items(quotes, key = { "q_${it.id}" }) { q ->
                                    TweetCard(tweet = q)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyBranchBlock(branch: ReplyBranch) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        branch.tweets.forEachIndexed { idx, reply ->
            TweetCard(
                tweet = reply,
                modifier = Modifier.padding(start = if (idx > 0) 14.dp else 0.dp),
            )
        }
        if (!branch.showMoreCursor.isNullOrBlank()) {
            Text(
                branch.showMoreLabel.ifBlank { "Show more replies" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(start = 16.dp, top = 4.dp, bottom = 4.dp)
                    .clickable {
                        branch.tweets.lastOrNull()?.let { last ->
                            app.navigatorOrNull?.openTweet(last)
                        }
                    },
            )
        }
    }
}
