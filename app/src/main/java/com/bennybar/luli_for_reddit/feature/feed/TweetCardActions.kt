package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.feature.media.canShareAsMedia
import com.bennybar.luli_for_reddit.feature.media.downloadTweetMedia
import com.bennybar.luli_for_reddit.feature.media.shareAsMedia
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.pickUserColor
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun TweetActionBar(
    tweet: Tweet,
    showViews: Boolean,
    onReply: () -> Unit,
    onRepost: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onShare: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val view = rememberView()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ActionMetricButton(
            icon = Icons.Outlined.ChatBubbleOutline,
            contentDescription = "Reply",
            count = tweet.metrics.replies,
            isSelected = false,
            tint = cs.onSurfaceVariant,
            tag = "tweet_reply_${tweet.id}",
            onClick = {
                Haptics.selection(view)
                onReply()
            },
        )
        ActionMetricButton(
            icon = Icons.Rounded.Repeat,
            contentDescription = "Repost or quote",
            count = tweet.metrics.reposts,
            isSelected = tweet.viewerState.reposted,
            tint = if (tweet.viewerState.reposted) actions.repost else cs.onSurfaceVariant,
            tag = "tweet_repost_${tweet.id}",
            onClick = {
                Haptics.medium(view)
                onRepost()
            },
        )
        ActionMetricButton(
            icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            contentDescription = if (tweet.viewerState.liked) "Unlike" else "Like",
            count = tweet.metrics.likes,
            isSelected = tweet.viewerState.liked,
            tint = if (tweet.viewerState.liked) actions.like else cs.onSurfaceVariant,
            tag = "tweet_like_${tweet.id}",
            onClick = {
                Haptics.medium(view)
                onLike()
            },
        )
        ActionMetricButton(
            icon = if (tweet.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = if (tweet.viewerState.bookmarked) "Remove bookmark" else "Bookmark",
            count = 0,
            isSelected = tweet.viewerState.bookmarked,
            tint = if (tweet.viewerState.bookmarked) actions.bookmark else cs.onSurfaceVariant,
            tag = "tweet_bookmark_${tweet.id}",
            onClick = {
                Haptics.medium(view)
                onBookmark()
            },
        )
        if (showViews) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Rounded.Visibility, null, Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                Text(
                    formatCount(tweet.metrics.views),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
        IconButton(
            onClick = {
                Haptics.selection(view)
                onShare()
            },
            modifier = Modifier.testTag("tweet_share_${tweet.id}"),
        ) {
            Icon(Icons.Rounded.Share, "Share post", Modifier.size(18.dp), tint = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun ActionMetricButton(
    icon: ImageVector,
    contentDescription: String,
    count: Long,
    isSelected: Boolean,
    tint: Color,
    tag: String,
    onClick: () -> Unit,
) {
    val animatedTint by animateColorAsState(
        targetValue = tint,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 520f),
        label = "metricTint_$tag",
    )
    val pop = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(isSelected) {
        if (!initialized) {
            initialized = true
        } else if (isSelected) {
            pop.snapTo(0.84f)
            pop.animateTo(1.32f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 900f))
            pop.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 520f))
        }
    }
    Row(
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            icon,
            contentDescription,
            Modifier.size(19.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value },
            tint = animatedTint,
        )
        if (count > 0) {
            RollingMetricCount(
                count = count,
                color = animatedTint,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun RollingMetricCount(
    count: Long,
    color: Color,
    style: androidx.compose.ui.text.TextStyle,
    fontWeight: FontWeight,
) {
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            val up = targetState > initialState
            (slideInVertically(tween(170)) { if (up) it / 2 else -it / 2 } + fadeIn(tween(150))) togetherWith
                (slideOutVertically(tween(140)) { if (up) -it / 2 else it / 2 } + fadeOut(tween(120)))
        },
        label = "rollingCount",
    ) { value ->
        Text(
            text = formatCount(value),
            style = style,
            color = color,
            fontWeight = fontWeight,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
internal fun showRepostOrQuoteSheet(tweet: Tweet) {
    val nav = app.navigatorOrNull ?: return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = sheetState) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
                    val already = tweet.viewerState.reposted
                    ListItem(
                        headlineContent = { Text(if (already) "Undo repost" else "Repost") },
                        leadingContent = { Icon(Icons.Rounded.Repeat, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            app.actions.toggleRepost(tweet, nav)
                        },
                    )
                    ListItem(
                        headlineContent = { Text("Quote post") },
                        leadingContent = { Icon(Icons.Rounded.FormatQuote, null) },
                        modifier = Modifier.clickable {
                            done(null)
                            nav.openComposer(
                                quoteTweetId = tweet.id,
                                quoteTweetUrl = tweet.permalink,
                                quotePreviewText = "@${tweet.author.handle}: ${tweet.text.take(140)}",
                            )
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
internal fun showTweetActionsSheet(
    tweet: Tweet,
    onTranslate: () -> Unit,
    onTuneForYou: (() -> Unit)? = null,
) {
    val nav = app.navigatorOrNull ?: return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = sheetState) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 14.dp)) {
                    MenuGroup {
                        if (onTuneForYou != null) {
                            item("Tune For You", Icons.Rounded.Tune, subtitle = "See why this appeared & adjust interests") {
                                done(null)
                                onTuneForYou()
                            }
                        }
                        item("Translate post", Icons.Rounded.Translate) {
                            done(null)
                            onTranslate()
                        }
                        item("Summarize thread with AI", Icons.Rounded.AutoAwesome) {
                            done(null)
                            com.bennybar.luli_for_reddit.feature.post.showSummarySheet(tweet)
                        }
                        item("Save for offline reading", Icons.Rounded.OfflinePin) {
                            done(null)
                            app.scope.launch {
                                app.offline.saveTweet(tweet)
                                nav.showSnackbar("Saved for offline reading")
                            }
                        }
                        item("Remind me later", Icons.Rounded.Schedule) {
                            done(null)
                            com.bennybar.luli_for_reddit.feature.reminders.showReminderPickerSheet(tweet)
                        }
                        item("Colour @${tweet.author.handle}", Icons.Rounded.Palette) {
                            done(null)
                            app.scope.launch { pickUserColor(tweet.author.handle) }
                        }
                    }
                    MenuGroup {
                        item("Share as image", Icons.Rounded.Share) {
                            done(null)
                            com.bennybar.luli_for_reddit.feature.post.shareTweetAsImage(tweet)
                        }
                        if (tweet.media.isNotEmpty()) {
                            item("Download media", Icons.Rounded.Download) {
                                done(null)
                                app.scope.launch { downloadTweetMedia(tweet) }
                            }
                            if (canShareAsMedia(tweet)) {
                                item("Share as media", Icons.Rounded.Share) {
                                    done(null)
                                    shareAsMedia(tweet)
                                }
                            }
                        }
                        item("Copy link", Icons.Rounded.ContentCopy) {
                            done(null)
                            nav.copyToClipboard(tweet.permalink, "Post link copied")
                        }
                        item("Open on x.com", Icons.Rounded.OpenInBrowser) {
                            done(null)
                            nav.openXWeb(tweet.permalink, "@${tweet.author.handle}")
                        }
                    }
                    MenuGroup {
                        val isOwnPost = tweet.author.handle.equals(app.session.handle, ignoreCase = true)
                        if (!isOwnPost) {
                            val normalizedHandle = tweet.author.handle.trim().removePrefix("@").lowercase(Locale.US)
                            val filters = app.contentFilters.value
                            val isMuted = normalizedHandle in filters.mutedHandles
                            val isBlocked = normalizedHandle in filters.blockedHandles
                            item(
                                title = if (isMuted) "Unmute @${tweet.author.handle}" else "Mute @${tweet.author.handle}",
                                icon = if (isMuted) Icons.AutoMirrored.Rounded.VolumeUp else Icons.AutoMirrored.Rounded.VolumeOff,
                            ) {
                                done(null)
                                app.actions.setMuteUser(tweet.author.id, tweet.author.handle, mute = !isMuted, nav = nav)
                            }
                            item(
                                title = if (isBlocked) "Unblock @${tweet.author.handle}" else "Block @${tweet.author.handle}",
                                icon = Icons.Rounded.Block,
                                danger = !isBlocked,
                            ) {
                                done(null)
                                app.actions.setBlockUser(tweet.author.id, tweet.author.handle, block = !isBlocked, nav = nav)
                            }
                        } else {
                            item("Delete post", Icons.Rounded.Delete, danger = true) {
                                done(null)
                                app.actions.deleteTweet(tweet, nav = nav)
                            }
                        }
                    }
                }
            }
        }
    }
}
