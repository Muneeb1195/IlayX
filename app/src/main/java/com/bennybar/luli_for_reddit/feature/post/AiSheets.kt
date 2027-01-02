package com.bennybar.luli_for_reddit.feature.post

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.markdown.RedditMarkdown
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.rememberIlaySheetState
import kotlinx.coroutines.launch

/** Opens the Bloom AI summary bottom sheet for a tweet/thread. */
@OptIn(ExperimentalMaterial3Api::class)
fun showSummarySheet(tweet: Tweet, initialThread: ThreadConversation? = null) {
    if (app.navigatorOrNull == null) return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = rememberIlaySheetState(skipPartiallyExpanded = true)) {
                SummarySheetContent(
                    tweet = tweet,
                    initialThread = initialThread,
                    onConfigure = {
                        done(null)
                        app.navigatorOrNull?.push(Route.Settings)
                    },
                    onCopy = { app.navigatorOrNull?.copyToClipboard(it, "Summary copied") },
                )
            }
        }
    }
}

@Composable
private fun SummarySheetContent(
    tweet: Tweet,
    initialThread: ThreadConversation?,
    onConfigure: () -> Unit,
    onCopy: (String) -> Unit,
) {
    val settings = app.settings.value
    var apiKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { apiKey = app.secureStore.getOpenAiApiKey().orEmpty() }
    val prompt = remember(settings) {
        val custom = SummaryPrompts.parse(app.prefs.getString(SummaryPrompts.PREFS_KEY))
        val selected = app.prefs.getString(SummaryPrompts.SELECTED_KEY).orEmpty()
        SummaryPrompts.resolve(settings.aiSummaryStyle, selected, custom)
    }
    val scope = rememberCoroutineScope()
    var summary by remember(tweet.id) { mutableStateOf(app.summaries.get(tweet.id)?.summary) }
    var loading by remember(tweet.id) { mutableStateOf(false) }
    var error by remember(tweet.id) { mutableStateOf<String?>(null) }
    var generation by remember(tweet.id) { mutableIntStateOf(0) }

    fun generate() {
        val key = apiKey.orEmpty()
        if (key.isBlank() || loading) return
        val myGen = ++generation
        scope.launch {
            loading = true
            error = null
            runCatchingCancellable {
                val thread = initialThread ?: runCatchingCancellable { app.repository.tweetDetail(tweet.id) }.getOrNull()
                val text = AiService.buildThreadText(tweet, thread, settings.aiMaxChars)
                val out = AiService.summarize(
                    baseUrl = settings.aiBaseUrl,
                    apiKey = key,
                    model = settings.aiModel,
                    style = prompt,
                    threadText = text,
                    language = settings.aiSummaryLanguage,
                )
                app.summaries.save(tweet, prompt.name, out)
                out
            }.onSuccess {
                if (generation == myGen) summary = it
            }.onFailure {
                if (generation == myGen) error = it.message ?: "Failed to summarize"
            }
            if (generation == myGen) loading = false
        }
    }

    LaunchedEffect(tweet.id, apiKey) {
        if (summary == null && !apiKey.isNullOrBlank()) generate()
    }

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary)
                Text("AI Summary · ${prompt.name}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (!summary.isNullOrBlank()) {
                Row {
                    IconButton(
                        onClick = { onCopy(summary!!) },
                        modifier = Modifier.testTag("ai_summary_copy"),
                    ) { Icon(Icons.Rounded.ContentCopy, "Copy summary") }
                    IconButton(
                        enabled = !loading,
                        onClick = { generate() },
                        modifier = Modifier.testTag("ai_summary_regenerate"),
                    ) { Icon(Icons.Rounded.Refresh, "Regenerate summary") }
                }
            }
        }

        when {
            apiKey == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Loading()
            }
            apiKey!!.isBlank() -> {
                Text(
                    "Add your OpenAI-compatible API key in Settings › AI to summarize X threads.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onConfigure) { Text("Open AI Settings") }
            }
            loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Loading()
            }
            error != null -> {
                Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = { generate() }) { Text("Try again") }
            }
            !summary.isNullOrBlank() -> {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    RedditMarkdown(summary!!, onLinkClick = { app.navigatorOrNull?.openLink(it) })
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Opens the interactive "Ask about this X thread" chat sheet. */
@OptIn(ExperimentalMaterial3Api::class)
fun showAskSheet(tweet: Tweet, thread: ThreadConversation?) {
    if (app.navigatorOrNull == null) return
    app.scope.launch {
        val apiKey = app.secureStore.getOpenAiApiKey().orEmpty()
        if (apiKey.isBlank()) {
            app.navigatorOrNull?.showSnackbar("Add an AI API key in Settings first", actionLabel = "Settings") {
                app.navigatorOrNull?.push(Route.Settings)
            }
            return@launch
        }
        val settings = app.settings.value
        val cited = AiService.buildCitedThread(tweet, thread, settings.aiMaxChars)

        Overlays.show<Unit> { done ->
            val messages = remember { mutableStateListOf<AiMessage>() }
            val listState = rememberLazyListState()
            var question by remember { mutableStateOf("") }
            var asking by remember { mutableStateOf(false) }
            val scope = rememberCoroutineScope()

            LaunchedEffect(messages.size) {
                if (messages.isNotEmpty()) {
                    listState.animateScrollToItem(messages.lastIndex)
                }
            }

            ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = rememberIlaySheetState(skipPartiallyExpanded = true)) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .imePadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Ask about @${tweet.author.handle}'s thread", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Reads ${cited.included} of ${cited.loaded} replies",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(
                            items = messages,
                            key = { idx, msg -> "${idx}_${msg.fromUser}" },
                            contentType = { _, msg -> if (msg.fromUser) "user" else "assistant" },
                        ) { _, msg ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = if (msg.fromUser) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Box(Modifier.padding(12.dp)) {
                                    if (msg.fromUser) {
                                        Text(msg.text, color = MaterialTheme.colorScheme.onPrimaryContainer)
                                    } else {
                                        RedditMarkdown(
                                            msg.text,
                                            onLinkClick = { url ->
                                                if (url.startsWith(AiService.TWEET_LINK)) {
                                                    done(null)
                                                    app.navigatorOrNull?.openTweetId(url.removePrefix(AiService.TWEET_LINK))
                                                } else {
                                                    app.navigatorOrNull?.openLink(url)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = question,
                            onValueChange = { question = it },
                            placeholder = { Text("Ask a question…") },
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.weight(1f).testTag("ai_ask_input"),
                        )
                        IconButton(
                            enabled = question.isNotBlank() && !asking,
                            onClick = {
                                val q = question.trim()
                                question = ""
                                val history = messages.toList()
                                messages += AiMessage(true, q)
                                scope.launch {
                                    asking = true
                                    runCatchingCancellable {
                                        val raw = AiService.ask(
                                            baseUrl = settings.aiBaseUrl,
                                            apiKey = apiKey,
                                            model = settings.aiModel,
                                            threadText = cited.text,
                                            history = history,
                                            question = q,
                                        )
                                        AiService.linkCitations(raw, cited.refs)
                                    }.onSuccess { messages += AiMessage(false, it) }
                                        .onFailure { messages += AiMessage(false, "Error: ${it.message}") }
                                    asking = false
                                }
                            },
                            modifier = Modifier.testTag("ai_ask_send"),
                        ) {
                            if (asking) Loading(Modifier.size(20.dp))
                            else Icon(Icons.AutoMirrored.Rounded.Send, "Send question")
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

/** Share-sheet "Summarize with Ilay" modal launched from SummarizeActivity. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedSummarySheet(
    link: String?,
    onOpen: (Tweet) -> Unit,
    done: () -> Unit,
) {
    val ctx = LocalContext.current
    var tweet by remember { mutableStateOf<Tweet?>(null) }
    var thread by remember { mutableStateOf<ThreadConversation?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(link) {
        loading = true
        error = null
        tweet = null
        thread = null
        val raw = link?.trim().orEmpty()
        val resolved = if (raw.isNotEmpty() && XDeepLinks.isTcoShortLink(raw)) {
            com.bennybar.luli_for_reddit.core.resolveAndCleanUrl(raw)
        } else {
            raw
        }
        val route = resolved.takeIf { it.isNotBlank() }?.let { XDeepLinks.routeForUrlString(it) }
        val id = (route as? Route.Thread)?.tweetId
        if (id == null) {
            error = "No X post link found in the shared text."
            loading = false
            return@LaunchedEffect
        }
        runCatchingCancellable { app.repository.tweetDetail(id) }
            .onSuccess { conv ->
                thread = conv
                tweet = conv.focalTweet
                if (conv.focalTweet == null) {
                    error = "This post is unavailable or has been deleted."
                }
            }
            .onFailure { error = it.message ?: "Could not load X post." }
        loading = false
    }

    ModalBottomSheet(onDismissRequest = done, sheetState = rememberIlaySheetState(skipPartiallyExpanded = true)) {
        when {
            loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                Loading()
            }
            error != null -> Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(error!!, color = MaterialTheme.colorScheme.error)
                Button(onClick = done, modifier = Modifier.testTag("shared_summary_close")) { Text("Close") }
            }
            tweet != null -> Column {
                SummarySheetContent(
                    tweet = tweet!!,
                    initialThread = thread,
                    onConfigure = done,
                    onCopy = { summaryText ->
                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("Ilay for X", summaryText))
                        Toast.makeText(ctx, "Summary copied", Toast.LENGTH_SHORT).show()
                    },
                )
                Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                    OutlinedButton(
                        onClick = { onOpen(tweet!!) },
                        modifier = Modifier.fillMaxWidth().testTag("shared_summary_open_thread"),
                    ) {
                        Text("Open thread in Ilay for X")
                    }
                }
            }
        }
    }
}
