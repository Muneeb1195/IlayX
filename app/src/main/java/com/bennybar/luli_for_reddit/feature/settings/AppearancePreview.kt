package com.bennybar.luli_for_reddit.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.R
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.Haptics
import com.bennybar.luli_for_reddit.feature.feed.TweetCard
import com.bennybar.luli_for_reddit.feature.feed.rememberView
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.settings.PostDisplay

/**
 * Collapsible live Appearance Preview stage at the top of Settings › Appearance.
 * Displays live style metadata alongside an inert, compactly proportioned [TweetCard]
 * that updates instantaneously as Appearance controls change, with a Hide / Show toggle
 * so settings underneath stay easy to browse.
 */
@Composable
fun AppearancePreview(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val view = rememberView()
    var expanded by rememberSaveable { mutableStateOf(true) }
    val sampleUrl = remember { "android.resource://${context.packageName}/${R.drawable.appearance_preview_photo}" }
    val sample = remember(sampleUrl) {
        Tweet(
            id = "__appearance_preview__",
            author = XUser(
                id = "__preview_user__",
                handle = "ilayforx",
                displayName = "Ilay for X",
                verifiedType = VerifiedType.BLUE,
            ),
            text = "Preview #Bloom colors, fonts & card styles live — github.com/Muneeb1195/IlayX",
            createdAtEpochMs = System.currentTimeMillis() - 42 * 60_000L,
            media = listOf(
                MediaAttachment(
                    id = "prev_0",
                    type = MediaType.PHOTO,
                    url = sampleUrl,
                    thumbnailUrl = sampleUrl,
                    width = 1600,
                    height = 820,
                ),
            ),
            metrics = TweetMetrics(replies = 14, reposts = 38, likes = 284, bookmarks = 42, views = 12_400),
            viewerState = ViewerState(isLiked = true),
        )
    }

    val settings = app.settings.state.collectAsStateWithLifecycle().value
    val cs = MaterialTheme.colorScheme
    val isCompact = settings.postDisplay == PostDisplay.COMPACT
    val borderAlpha = if (cs.surface.luminance() < 0.5f) 0.26f else 0.14f

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("appearance_live_preview_card"),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (expanded) "Hide live preview" else "Show live preview",
                    ) {
                        Haptics.selection(view)
                        expanded = !expanded
                    }
                    .padding(start = 6.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Live preview",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        maxLines = 1,
                    )
                    PreviewMetaPill(
                        "${settings.postDisplay.label} · ${settings.cornerRoundness.label}",
                    )
                }

                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("appearance_preview_toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (expanded) cs.surfaceContainerLow else cs.primaryContainer,
                        border = BorderStroke(
                            0.5.dp,
                            if (expanded) cs.outlineVariant.copy(alpha = 0.35f) else cs.primary.copy(alpha = 0.25f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (expanded) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (expanded) "Hide preview" else "Show preview",
                                tint = if (expanded) cs.onSurfaceVariant else cs.onPrimaryContainer,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = if (expanded) "Hide" else "Show",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (expanded) cs.onSurfaceVariant else cs.onPrimaryContainer,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                ) + fadeIn(tween(150)),
                exit = shrinkVertically(
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMedium,
                    ),
                ) + fadeOut(tween(120)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(cs.surface)
                        .clearAndSetSemantics {
                            contentDescription = "Live preview of a post with your appearance settings"
                        }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                }
                            }
                        }
                        .padding(horizontal = if (isCompact) 0.dp else 6.dp, vertical = if (isCompact) 2.dp else 6.dp),
                ) {
                    TweetCard(
                        tweet = sample,
                        settingsOverride = settings,
                        effectiveTweetOverride = sample,
                        isSeenOverride = false,
                        onClick = {},
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewMetaPill(text: String) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.25f)),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
