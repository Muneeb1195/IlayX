package com.bennybar.luli_for_reddit.feature.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.R
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.TweetCard
import com.bennybar.luli_for_reddit.model.MediaAttachment
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.TweetMetrics
import com.bennybar.luli_for_reddit.model.VerifiedType
import com.bennybar.luli_for_reddit.model.ViewerState
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.settings.PostDisplay

/**
 * Richer live Appearance Preview stage pinned at the top of Settings › Appearance.
 * Displays live style metadata chips (layout, font, corner radius) alongside an inert
 * real [TweetCard] that updates instantaneously as any Appearance control changes.
 */
@Composable
fun AppearancePreview(modifier: Modifier = Modifier) {
    val context = LocalContext.current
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
            text = "Preview how posts, #Bloom colors, typography, and multi-photo galleries look across Calm, Cards, and Compact modes — visit www.github.com/Muneeb1195/IlayX",
            createdAtEpochMs = System.currentTimeMillis() - 42 * 60_000L,
            media = List(3) { idx ->
                MediaAttachment(
                    id = "prev_$idx",
                    type = MediaType.PHOTO,
                    url = sampleUrl,
                    thumbnailUrl = sampleUrl,
                    width = 1200,
                    height = 800,
                )
            },
            metrics = TweetMetrics(replies = 14, reposts = 38, likes = 284, bookmarks = 42, views = 12_400),
            viewerState = ViewerState(isLiked = true),
        )
    }

    val settings = app.settings.state.collectAsStateWithLifecycle().value
    val cs = MaterialTheme.colorScheme
    val isCompact = settings.postDisplay == PostDisplay.COMPACT
    val borderAlpha = if (cs.surface.luminance() < 0.5f) 0.26f else 0.14f

    Surface(
        shape = RoundedCornerShape(26.dp),
        color = cs.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = borderAlpha)),
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy))
            .testTag("appearance_live_preview_card"),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = "Live preview",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    PreviewMetaPill(settings.postDisplay.label)
                    PreviewMetaPill(settings.appFont.label)
                    PreviewMetaPill(settings.cornerRoundness.label)
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(cs.surface)
                    .clearAndSetSemantics { contentDescription = "Live preview of a post with your appearance settings" }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                            }
                        }
                    }
                    .padding(horizontal = if (isCompact) 0.dp else 6.dp, vertical = if (isCompact) 4.dp else 8.dp),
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
