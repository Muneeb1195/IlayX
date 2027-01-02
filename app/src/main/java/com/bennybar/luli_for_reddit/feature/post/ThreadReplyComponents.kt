package com.bennybar.luli_for_reddit.feature.post

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.QuestionAnswer
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.formatCount
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.feature.feed.QuotedTweetCard
import com.bennybar.luli_for_reddit.feature.feed.SwipeActions
import com.bennybar.luli_for_reddit.feature.feed.SwipeSpec
import com.bennybar.luli_for_reddit.feature.feed.TweetLinkPreviewCard
import com.bennybar.luli_for_reddit.feature.feed.TweetMediaBlock
import com.bennybar.luli_for_reddit.feature.feed.TweetPollCard
import com.bennybar.luli_for_reddit.feature.feed.TweetRichText
import com.bennybar.luli_for_reddit.feature.feed.VerifiedBadge
import com.bennybar.luli_for_reddit.feature.feed.XAvatar
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.SwipeAction
import com.bennybar.luli_for_reddit.settings.commentsCalm
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.rememberIlaySheetState
import com.bennybar.luli_for_reddit.ui.theme.LocalActionColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConnectedReplyRow(
    node: ReplyNode,
    tweet: Tweet,
    settings: Settings,
    railColors: List<Color>,
    isOp: Boolean,
    isExpanding: Boolean,
    onToggleCollapse: () -> Unit,
    onShowMore: (String) -> Unit,
) {
    val nav = LocalNavigator.current
    val cs = MaterialTheme.colorScheme
    val actions = LocalActionColors.current
    val view = rememberView()

    val commentCornerFactor = settings.commentCornerRoundness.factor
    val outerRadius = (20f * commentCornerFactor).dp
    val calmComments = settings.commentsCalm
    val shape = remember(node.isFirstInBranch, node.isLastInBranch, outerRadius) {
        RoundedCornerShape(
            topStart = if (node.isFirstInBranch) outerRadius else 0.dp,
            topEnd = if (node.isFirstInBranch) outerRadius else 0.dp,
            bottomStart = if (node.isLastInBranch) outerRadius else 0.dp,
            bottomEnd = if (node.isLastInBranch) outerRadius else 0.dp,
        )
    }
    val railColor = railColors[node.depth % railColors.size].copy(alpha = 0.62f)
    val rowBg = if (calmComments) cs.surface else cs.surfaceContainerLow

    val openReplyMenu: () -> Unit = {
        app.scope.launch {
            Overlays.show<Unit> { done ->
                ModalBottomSheet(onDismissRequest = { done(null) }, sheetState = rememberIlaySheetState(skipPartiallyExpanded = true)) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp)) {
                        MenuGroup {
                            item("Reply", Icons.AutoMirrored.Rounded.Reply) {
                                done(null)
                                nav.openComposer(replyToTweetId = tweet.id, replyToHandle = tweet.author.handle)
                            }
                            item(if (node.isCollapsed) "Expand replies" else "Collapse replies", Icons.Rounded.UnfoldLess) {
                                done(null)
                                onToggleCollapse()
                            }
                            item("Share as image", Icons.Rounded.Share) {
                                done(null)
                                shareTweetAsImage(tweet)
                            }
                            item("Open reply as thread", Icons.Rounded.QuestionAnswer) {
                                done(null)
                                nav.openTweet(tweet)
                            }
                            if (tweet.author.handle.equals(app.session.handle, ignoreCase = true)) {
                                item("Delete reply", Icons.Rounded.Delete, danger = true) {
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

    val rowContent: @Composable () -> Unit = {
        Surface(
            shape = shape,
            color = rowBg,
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(spring(dampingRatio = 0.82f, stiffness = 480f))
                .combinedClickable(
                    onClick = { if (settings.tapToCollapse) onToggleCollapse() else nav.openTweet(tweet) },
                    onLongClick = openReplyMenu,
                )
                .testTag("reply_node_${tweet.id}"),
        ) {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                        .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = if (node.isLastInBranch) 12.dp else 6.dp),
                ) {
                    if (settings.commentAvatars) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.width(34.dp).fillMaxHeight(),
                        ) {
                            XAvatar(
                                user = tweet.author,
                                size = 32.dp,
                                onClick = { nav.openUser(tweet.author) },
                            )
                            if (!node.isLastInBranch || node.hiddenChildCount > 0) {
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    Modifier
                                        .width(2.dp)
                                        .weight(1f)
                                        .background(railColor),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                    } else if (!node.isLastInBranch || node.hiddenChildCount > 0) {
                        Box(
                            Modifier
                                .width(2.dp)
                                .fillMaxHeight()
                                .background(railColor),
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                tweet.author.displayName.ifBlank { tweet.author.handle },
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            VerifiedBadge(tweet.author.verifiedType, tweet.author.isProtected)
                            if (isOp) {
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Author",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    fontWeight = FontWeight.Bold,
                                    color = cs.onPrimaryContainer,
                                    modifier = Modifier
                                        .background(cs.primaryContainer, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                            Text(
                                " @${tweet.author.handle} · ${relativeTime(tweet.createdAtMs / 1000.0)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (node.isCollapsed) {
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Rounded.ExpandMore, "Expand", Modifier.size(16.dp), tint = cs.primary)
                            }
                        }
                        if (node.isCollapsed) {
                            Text(
                                if (node.hiddenChildCount > 0) "+${node.hiddenChildCount} replies collapsed · tap to expand"
                                else "Collapsed · tap to expand",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.primary,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        } else {
                            val replyPreview = tweet.linkPreview?.takeIf { tweet.article == null }
                            val replyBody = remember(tweet.text, replyPreview?.url) {
                                LinkUtils.stripTrailingDuplicateUrl(tweet.text, replyPreview?.url, shouldStrip = replyPreview != null)
                            }
                            if (replyBody.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                TweetRichText(
                                    text = replyBody,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = (14.5f * settings.commentTextScale).sp,
                                        lineHeight = (20f * settings.commentTextScale).sp,
                                    ),
                                    onMentionClick = { nav.openUser(it) },
                                    onHashtagClick = { nav.openSearch(it) },
                                    onUrlClick = { nav.openLink(it) },
                                    onUrlLongClick = { nav.showLinkActionsSheet(it) },
                                    onBodyClick = { nav.openTweet(tweet) },
                                )
                            }
                            if (tweet.media.isNotEmpty()) {
                                Spacer(Modifier.height(8.dp))
                                TweetMediaBlock(
                                    effective = tweet,
                                    settings = settings,
                                    mediaRadius = 14.dp,
                                    mediaHeightCap = 220.dp,
                                    onOpenMedia = { idx ->
                                        app.forYou.learner.viewMedia(tweet)
                                        nav.openTweetMedia(tweet, idx)
                                    },
                                )
                            }
                            tweet.poll?.let { poll ->
                                Spacer(Modifier.height(8.dp))
                                TweetPollCard(
                                    tweetId = tweet.id,
                                    poll = poll,
                                    onVote = { choiceIdx -> app.actions.votePoll(tweet.id, poll, choiceIdx, nav) },
                                )
                            }
                            if (replyPreview != null) {
                                Spacer(Modifier.height(6.dp))
                                TweetLinkPreviewCard(
                                    preview = replyPreview,
                                    compact = true,
                                    onClick = { nav.openLink(it) },
                                    onLongClick = { nav.showLinkActionsSheet(it) },
                                )
                            }
                            tweet.quotedTweet?.let { quoted ->
                                Spacer(Modifier.height(8.dp))
                                QuotedTweetCard(quoted, dataSaver = settings.dataSaver) {
                                    if (quoted.id.isNotBlank()) nav.openQuotedTweet(quoted)
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ReplyActionChip(
                                    icon = Icons.Outlined.ChatBubbleOutline,
                                    contentDescription = "Reply",
                                    count = tweet.metrics.replies,
                                    isSelected = false,
                                    tint = cs.onSurfaceVariant,
                                    onClick = {
                                        Haptics.selection(view)
                                        nav.openComposer(replyToTweetId = tweet.id, replyToHandle = tweet.author.handle)
                                    },
                                )
                                ReplyActionChip(
                                    icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                                    contentDescription = if (tweet.viewerState.liked) "Unlike reply" else "Like reply",
                                    count = tweet.metrics.likes,
                                    isSelected = tweet.viewerState.liked,
                                    selectedStateLabel = if (tweet.viewerState.liked) "Liked" else "Not liked",
                                    tint = if (tweet.viewerState.liked) actions.like else cs.onSurfaceVariant,
                                    onClick = {
                                        Haptics.medium(view)
                                        app.actions.toggleLike(tweet, nav, targetLabel = "reply")
                                    },
                                )
                                ReplyActionChip(
                                    icon = Icons.Rounded.Repeat,
                                    contentDescription = if (tweet.viewerState.reposted) "Undo repost" else "Repost reply",
                                    count = tweet.metrics.reposts,
                                    isSelected = tweet.viewerState.reposted,
                                    selectedStateLabel = if (tweet.viewerState.reposted) "Reposted" else "Not reposted",
                                    tint = if (tweet.viewerState.reposted) actions.repost else cs.onSurfaceVariant,
                                    onClick = {
                                        Haptics.medium(view)
                                        app.actions.toggleRepost(tweet, nav, targetLabel = "reply")
                                    },
                                )
                                ReplyActionChip(
                                    icon = if (tweet.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
                                    contentDescription = if (tweet.viewerState.bookmarked) "Remove bookmark" else "Bookmark reply",
                                    count = tweet.metrics.bookmarks,
                                    isSelected = tweet.viewerState.bookmarked,
                                    selectedStateLabel = if (tweet.viewerState.bookmarked) "Bookmarked" else "Not bookmarked",
                                    tint = if (tweet.viewerState.bookmarked) actions.bookmark else cs.onSurfaceVariant,
                                    onClick = {
                                        Haptics.medium(view)
                                        app.actions.toggleBookmark(tweet, nav)
                                    },
                                )
                            }
                            if (!node.showMoreCursor.isNullOrBlank()) {
                                Spacer(Modifier.height(6.dp))
                                if (isExpanding) {
                                    Loading(Modifier.size(22.dp))
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onShowMore(node.showMoreCursor) }
                                            .padding(vertical = 4.dp),
                                        contentAlignment = Alignment.CenterStart,
                                    ) {
                                        Text(
                                            node.showMoreLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cs.primary,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (!node.isLastInBranch) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 56.dp, end = 12.dp),
                        color = cs.outlineVariant.copy(alpha = 0.25f),
                    )
                }
            }
        }
    }

    fun swipeSpecFor(action: SwipeAction): SwipeSpec? = when (action) {
        SwipeAction.NONE -> null
        SwipeAction.LIKE -> SwipeSpec(
            icon = if (tweet.viewerState.liked) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
            color = actions.like,
            onTrigger = { app.actions.toggleLike(tweet, nav, targetLabel = "reply") },
        )
        SwipeAction.REPOST -> SwipeSpec(
            icon = Icons.Rounded.Repeat,
            color = actions.repost,
            onTrigger = { app.actions.toggleRepost(tweet, nav, targetLabel = "reply") },
        )
        SwipeAction.BOOKMARK -> SwipeSpec(
            icon = if (tweet.viewerState.bookmarked) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            color = actions.bookmark,
            onTrigger = { app.actions.toggleBookmark(tweet, nav) },
        )
        SwipeAction.REPLY -> SwipeSpec(
            icon = Icons.AutoMirrored.Rounded.Reply,
            color = cs.primary,
            onTrigger = { nav.openComposer(replyToTweetId = tweet.id, replyToHandle = tweet.author.handle) },
        )
        SwipeAction.COLLAPSE -> SwipeSpec(
            icon = Icons.Rounded.UnfoldLess,
            color = cs.secondary,
            onTrigger = onToggleCollapse,
        )
        SwipeAction.TRANSLATE -> SwipeSpec(
            icon = Icons.Rounded.Translate,
            color = cs.tertiary,
            onTrigger = openReplyMenu,
        )
    }

    if (!settings.swipeActionsEnabled) {
        rowContent()
    } else {
        SwipeActions(
            start = swipeSpecFor(settings.swipeCommentStart),
            end = swipeSpecFor(settings.swipeCommentEnd),
            corner = if (node.isFirstInBranch && node.isLastInBranch) outerRadius else 0.dp,
        ) {
            rowContent()
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReplyActionChip(
    icon: ImageVector,
    contentDescription: String,
    count: Long,
    isSelected: Boolean = false,
    selectedStateLabel: String? = null,
    tint: Color,
    onClick: () -> Unit,
) {
    val animatedTint by animateColorAsState(
        targetValue = tint,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "replyChipTint",
    )
    val pop = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(isSelected) {
        if (!initialized) {
            initialized = true
        } else if (isSelected) {
            pop.snapTo(0.84f)
            pop.animateTo(1.28f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = 900f))
            pop.animateTo(1f, spring(dampingRatio = 0.65f, stiffness = 520f))
        }
    }
    Row(
        Modifier
            .minimumInteractiveComponentSize()
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                if (selectedStateLabel != null) stateDescription = selectedStateLabel
            }
            .padding(vertical = 6.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            icon,
            contentDescription,
            Modifier.size(16.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value },
            tint = animatedTint,
        )
        if (count > 0) {
            Text(formatCount(count), style = MaterialTheme.typography.labelSmall, color = animatedTint)
        }
    }
}
