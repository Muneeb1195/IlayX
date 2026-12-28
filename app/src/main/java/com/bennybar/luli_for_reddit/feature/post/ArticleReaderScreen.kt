package com.bennybar.luli_for_reddit.feature.post

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.model.ArticleBlock
import com.bennybar.luli_for_reddit.model.ArticleBlockType
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.ui.ErrorView

/** Distraction-free Bloom reader for long-form X Articles (Draft.js blocks). */
@Composable
fun ArticleReaderScreen(tweetId: String, initialTitle: String = "") {
    val nav = LocalNavigator.current
    var article by remember(tweetId) { mutableStateOf(NavCache.getArticle(tweetId)) }
    var loading by remember(tweetId) { mutableStateOf(article == null) }
    var error by remember(tweetId) { mutableStateOf<Throwable?>(null) }

    LaunchedEffect(tweetId) {
        if (article != null && article!!.blocks.isNotEmpty()) {
            loading = false
            return@LaunchedEffect
        }
        loading = true
        runCatching { app.repository.tweetDetail(tweetId) }
            .onSuccess { conv ->
                article = conv.focalTweet?.article
                if (article == null) error = IllegalStateException("Article content is unavailable for this post.")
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
                    IconButton(onClick = { nav.share(url, article?.title) }) {
                        Icon(Icons.Rounded.Share, "Share article")
                    }
                    IconButton(onClick = { nav.openXWeb(url, "X Article") }) {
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
            error != null -> ErrorView(error, Modifier.padding(pad))
            article != null -> {
                val a = article!!
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxSize().padding(pad),
                ) {
                    if (!a.coverImageUrl.isNullOrBlank()) {
                        item(key = "cover") {
                            AsyncImage(
                                model = a.coverImageUrl,
                                contentDescription = a.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().height(210.dp).clip(RoundedCornerShape(20.dp)),
                            )
                        }
                    }
                    item(key = "title") {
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
                    if (a.blocks.isEmpty() && !a.previewText.isNullOrBlank()) {
                        item(key = "preview") {
                            Text(
                                a.previewText,
                                style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                            )
                        }
                    } else {
                        items(a.blocks) { block ->
                            ArticleBlockView(block)
                        }
                    }
                    item { Spacer(Modifier.height(24.dp)) }
                }
            }
        }
    }
}

@Composable
private fun ArticleBlockView(block: ArticleBlock) {
    val cs = MaterialTheme.colorScheme
    when (block.blockType) {
        ArticleBlockType.HEADER_ONE -> Text(
            block.text,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        ArticleBlockType.HEADER_TWO -> Text(
            block.text,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
        )
        ArticleBlockType.HEADER_THREE -> Text(
            block.text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        ArticleBlockType.BLOCKQUOTE -> Row(Modifier.fillMaxWidth()) {
            Box(Modifier.width(4.dp).height(44.dp).background(cs.primary, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(12.dp))
            Text(
                block.text,
                style = MaterialTheme.typography.bodyLarge.copy(fontStyle = FontStyle.Italic, lineHeight = 25.sp),
                color = cs.onSurfaceVariant,
            )
        }
        ArticleBlockType.CODE_BLOCK -> Surface(
            shape = RoundedCornerShape(12.dp),
            color = cs.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                block.text,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.padding(14.dp),
            )
        }
        ArticleBlockType.UNORDERED_LIST_ITEM -> Text(
            "•  ${block.text}",
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
            modifier = Modifier.padding(start = 8.dp),
        )
        ArticleBlockType.ORDERED_LIST_ITEM -> Text(
            "–  ${block.text}",
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 25.sp),
            modifier = Modifier.padding(start = 8.dp),
        )
        ArticleBlockType.IMAGE -> if (!block.imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = block.imageUrl,
                contentDescription = block.text.ifBlank { "Article image" },
                contentScale = ContentScale.FillWidth,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)),
            )
        }
        ArticleBlockType.PARAGRAPH -> Text(
            block.text,
            style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
        )
    }
}
