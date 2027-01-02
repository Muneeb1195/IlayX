package com.bennybar.luli_for_reddit.feature.post

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.TweetRichText
import com.bennybar.luli_for_reddit.feature.markdown.RedditMarkdownParser
import com.bennybar.luli_for_reddit.model.ArticleBlock
import com.bennybar.luli_for_reddit.model.ArticleBlockType
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState

/**
 * Computes 1-based ordinal numbers for consecutive [ArticleBlockType.ORDERED_LIST_ITEM] blocks,
 * resetting the counter whenever another block type intervenes. Non-ordered blocks map to 0.
 */
internal fun computeOrderedListNumbers(blocks: List<ArticleBlock>): IntArray {
    val result = IntArray(blocks.size)
    var counter = 0
    for (i in blocks.indices) {
        if (blocks[i].blockType == ArticleBlockType.ORDERED_LIST_ITEM) {
            counter++
            result[i] = counter
        } else {
            counter = 0
        }
    }
    return result
}

/** Distraction-free Bloom reader for long-form X Articles (Draft.js blocks). */
@Composable
fun ArticleReaderScreen(tweetId: String, initialTitle: String = "") {
    val nav = LocalNavigator.current
    var article by remember(tweetId) { mutableStateOf(NavCache.getArticle(tweetId)) }
    var loading by remember(tweetId) { mutableStateOf(article == null) }
    var error by remember(tweetId) { mutableStateOf<Throwable?>(null) }
    var reloadNonce by remember(tweetId) { mutableIntStateOf(0) }

    LaunchedEffect(tweetId, reloadNonce) {
        if (reloadNonce == 0 && article != null && article!!.blocks.isNotEmpty()) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        error = null
        runCatchingCancellable { app.repository.tweetDetail(tweetId, forceRefresh = reloadNonce > 0) }
            .onSuccess { conv ->
                val resolved = conv.focalTweet?.article
                article = resolved
                if (resolved == null) error = IllegalStateException("Article content is unavailable for this post.")
            }
            .onFailure { error = it }
        loading = false
    }

    val url = "${XConstants.BASE_URL}/i/status/$tweetId"
    Scaffold(
        topBar = {
            BloomTopBar(
                title = article?.title?.ifBlank { initialTitle } ?: initialTitle.ifBlank { "X Article" },
                actions = {
                    IconButton(
                        onClick = { nav.share(url, article?.title) },
                        modifier = Modifier.testTag("article_share_button"),
                    ) {
                        Icon(Icons.Rounded.Share, "Share article")
                    }
                    IconButton(
                        onClick = { nav.openXWeb(url, "X Article") },
                        modifier = Modifier.testTag("article_open_web_button"),
                    ) {
                        Icon(Icons.Rounded.OpenInBrowser, "Open on x.com")
                    }
                },
            )
        },
    ) { pad ->
        when {
            loading -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            error != null -> ErrorView(
                error,
                Modifier.padding(pad),
                onRetry = { reloadNonce++ },
            )
            article != null -> {
                val a = article!!
                val orderedNumbers = remember(a.blocks) { computeOrderedListNumbers(a.blocks) }
                val listState = rememberPersistentLazyListState(
                    key = "article:$tweetId",
                    itemCount = a.blocks.size + 3,
                )
                Box(
                    Modifier.fillMaxSize().padding(pad),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier.fillMaxSize().widthIn(max = 700.dp),
                    ) {
                        val coverUrl = a.coverImageUrl?.takeIf { RedditMarkdownParser.isSafeMarkdownImageUrl(it) }
                        if (coverUrl != null) {
                            item(key = "cover", contentType = "cover") {
                                AsyncImage(
                                    model = coverUrl,
                                    contentDescription = a.title.ifBlank { "Article cover image" },
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(210.dp)
                                        .clip(RoundedCornerShape(20.dp))
                                        .clickable(role = Role.Image, onClickLabel = "Open cover image") {
                                            nav.openImage(coverUrl, a.title)
                                        }
                                        .testTag("article_cover_image"),
                                )
                            }
                        }
                        item(key = "title", contentType = "title") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    a.title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (!a.subtitle.isNullOrBlank()) {
                                    Text(
                                        a.subtitle,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                HorizontalDivider(Modifier.padding(top = 8.dp))
                            }
                        }
                        when {
                            a.blocks.isNotEmpty() -> {
                                itemsIndexed(
                                    items = a.blocks,
                                    key = { idx, b -> "block_${idx}_${b.blockType.name}" },
                                    contentType = { _, b -> b.blockType.name },
                                ) { idx, block ->
                                    ArticleBlockView(
                                        block = block,
                                        orderNumber = orderedNumbers.getOrElse(idx) { 0 },
                                    )
                                }
                            }
                            !a.previewText.isNullOrBlank() -> {
                                item(key = "preview", contentType = "preview") {
                                    TweetRichText(
                                        text = a.previewText,
                                        style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                                        onMentionClick = { nav.openUser(it) },
                                        onHashtagClick = { nav.openSearch(it) },
                                        onUrlClick = { nav.openLink(it) },
                                        onUrlLongClick = { nav.showLinkActionsSheet(it) },
                                    )
                                }
                            }
                            else -> {
                                item(key = "empty_fallback", contentType = "empty_fallback") {
                                    Surface(
                                        shape = RoundedCornerShape(20.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        modifier = Modifier.fillMaxWidth().testTag("article_empty_fallback"),
                                    ) {
                                        Column(
                                            Modifier.padding(20.dp),
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Text(
                                                "Full article text couldn't be loaded here.",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                "You can try reloading the article or read it directly on x.com.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                FilledTonalButton(
                                                    onClick = { reloadNonce++ },
                                                    modifier = Modifier.testTag("article_fallback_retry"),
                                                ) { Text("Retry") }
                                                OutlinedButton(
                                                    onClick = { nav.openXWeb(url, a.title.ifBlank { "X Article" }) },
                                                    modifier = Modifier.testTag("article_fallback_open_web"),
                                                ) { Text("Open on x.com") }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item(key = "spacer", contentType = "spacer") { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArticleBlockView(block: ArticleBlock, orderNumber: Int = 0) {
    val cs = MaterialTheme.colorScheme
    val nav = LocalNavigator.current
    when (block.blockType) {
        ArticleBlockType.HEADER_ONE -> TweetRichText(
            text = block.text,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            explicitLinks = block.links,
            onMentionClick = { nav.openUser(it) },
            onHashtagClick = { nav.openSearch(it) },
            onUrlClick = { nav.openLink(it) },
            onUrlLongClick = { nav.showLinkActionsSheet(it) },
        )
        ArticleBlockType.HEADER_TWO -> TweetRichText(
            text = block.text,
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            explicitLinks = block.links,
            onMentionClick = { nav.openUser(it) },
            onHashtagClick = { nav.openSearch(it) },
            onUrlClick = { nav.openLink(it) },
            onUrlLongClick = { nav.showLinkActionsSheet(it) },
        )
        ArticleBlockType.HEADER_THREE -> TweetRichText(
            text = block.text,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            explicitLinks = block.links,
            onMentionClick = { nav.openUser(it) },
            onHashtagClick = { nav.openSearch(it) },
            onUrlClick = { nav.openLink(it) },
            onUrlLongClick = { nav.showLinkActionsSheet(it) },
        )
        ArticleBlockType.BLOCKQUOTE -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            Box(Modifier.width(4.dp).fillMaxHeight().background(cs.primary, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(12.dp))
            TweetRichText(
                text = block.text,
                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic, lineHeight = 25.sp),
                color = cs.onSurfaceVariant,
                explicitLinks = block.links,
                onMentionClick = { nav.openUser(it) },
                onHashtagClick = { nav.openSearch(it) },
                onUrlClick = { nav.openLink(it) },
                onUrlLongClick = { nav.showLinkActionsSheet(it) },
                modifier = Modifier.weight(1f),
            )
        }
        ArticleBlockType.CODE_BLOCK -> Surface(
            shape = RoundedCornerShape(12.dp),
            color = cs.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            SelectionContainer {
                Box(Modifier.horizontalScroll(rememberScrollState()).padding(14.dp)) {
                    Text(
                        block.text,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        softWrap = false,
                    )
                }
            }
        }
        ArticleBlockType.UNORDERED_LIST_ITEM -> Row(Modifier.padding(start = 8.dp)) {
            Text("•  ", style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp))
            TweetRichText(
                text = block.text,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                explicitLinks = block.links,
                onMentionClick = { nav.openUser(it) },
                onHashtagClick = { nav.openSearch(it) },
                onUrlClick = { nav.openLink(it) },
                onUrlLongClick = { nav.showLinkActionsSheet(it) },
                modifier = Modifier.weight(1f),
            )
        }
        ArticleBlockType.ORDERED_LIST_ITEM -> Row(Modifier.padding(start = 8.dp)) {
            Text(
                if (orderNumber > 0) "$orderNumber.  " else "–  ",
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp, fontWeight = FontWeight.Medium),
                color = cs.onSurfaceVariant,
            )
            TweetRichText(
                text = block.text,
                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
                explicitLinks = block.links,
                onMentionClick = { nav.openUser(it) },
                onHashtagClick = { nav.openSearch(it) },
                onUrlClick = { nav.openLink(it) },
                onUrlLongClick = { nav.showLinkActionsSheet(it) },
                modifier = Modifier.weight(1f),
            )
        }
        ArticleBlockType.IMAGE -> {
            val safeImageUrl = block.imageUrl?.takeIf { RedditMarkdownParser.isSafeMarkdownImageUrl(it) }
            if (safeImageUrl != null) {
                AsyncImage(
                    model = safeImageUrl,
                    contentDescription = block.text.ifBlank { "Article image" },
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable(role = Role.Image, onClickLabel = "Open image") {
                            nav.openImage(safeImageUrl, block.text.ifBlank { "Article image" })
                        },
                )
            }
        }
        ArticleBlockType.PARAGRAPH -> TweetRichText(
            text = block.text,
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
            explicitLinks = block.links,
            onMentionClick = { nav.openUser(it) },
            onHashtagClick = { nav.openSearch(it) },
            onUrlClick = { nav.openLink(it) },
            onUrlLongClick = { nav.showLinkActionsSheet(it) },
        )
    }
}
