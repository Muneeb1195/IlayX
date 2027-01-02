package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Single shared shimmer clock so a full list of skeleton cards animates in lockstep
 * without allocating one InfiniteTransition per placeholder row.
 */
@Composable
fun rememberShimmerProgress(): State<Float> {
    val transition = rememberInfiniteTransition(label = "ilay_shimmer")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1350, easing = LinearEasing), RepeatMode.Restart),
        label = "ilay_shimmer_progress",
    )
}

@Composable
private fun ShimmerBar(
    width: Dp?,
    height: Dp,
    progress: () -> Float,
    base: Color,
    highlight: Color,
    shape: Shape = RoundedCornerShape(8.dp),
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .then(if (width == null) Modifier.fillMaxWidth() else Modifier.width(width))
            .height(height)
            .clip(shape)
            .drawBehind {
                val p = progress()
                val w = size.width.coerceAtLeast(1f)
                val band = (w * 1.4f).coerceAtLeast(180f)
                val startX = -band + (w + band * 2f) * p
                drawRect(
                    Brush.linearGradient(
                        0f to base,
                        0.45f to highlight,
                        0.55f to highlight,
                        1f to base,
                        start = Offset(startX, 0f),
                        end = Offset(startX + band, size.height * 0.4f),
                    ),
                )
            },
    )
}

/**
 * Lightweight 120fps shimmering placeholder card shown while a feed loads.
 * Draws the gradient directly in the draw phase without offscreen FBO blending.
 */
@Composable
fun PostSkeleton(
    modifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    showMedia: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val fallback = if (progress == null) rememberShimmerProgress() else null
    val readProgress: () -> Float = progress ?: { fallback!!.value }
    val base = cs.surfaceContainerHigh
    val highlight = cs.surfaceContainerHighest

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = BloomCardShape,
        color = cs.surfaceContainerLow,
        border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.22f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ShimmerBar(34.dp, 34.dp, readProgress, base, highlight, CircleShape)
                Spacer(Modifier.width(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    ShimmerBar(118.dp, 12.dp, readProgress, base, highlight)
                    ShimmerBar(76.dp, 10.dp, readProgress, base, highlight)
                }
            }
            Spacer(Modifier.height(12.dp))
            ShimmerBar(null, 14.dp, readProgress, base, highlight)
            Spacer(Modifier.height(6.dp))
            ShimmerBar(230.dp, 14.dp, readProgress, base, highlight)
            if (showMedia) {
                Spacer(Modifier.height(12.dp))
                ShimmerBar(null, 168.dp, readProgress, base, highlight, RoundedCornerShape(16.dp))
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ShimmerBar(54.dp, 22.dp, readProgress, base, highlight, CircleShape)
                ShimmerBar(54.dp, 22.dp, readProgress, base, highlight, CircleShape)
                ShimmerBar(54.dp, 22.dp, readProgress, base, highlight, CircleShape)
                ShimmerBar(32.dp, 22.dp, readProgress, base, highlight, CircleShape)
            }
        }
    }
}

/**
 * Focal tweet + nested reply thread shimmer shown while ThreadDetailScreen loads.
 */
@Composable
fun ThreadDetailSkeleton(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val shimmer = rememberShimmerProgress()
    val readProgress: () -> Float = { shimmer.value }
    val base = cs.surfaceContainerHigh
    val highlight = cs.surfaceContainerHighest

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Focal post skeleton
        PostSkeleton(progress = readProgress, showMedia = true)

        // Nested reply skeletons with subtle depth rails
        val replyDepths = listOf(0, 1, 0)
        replyDepths.forEachIndexed { idx, depth ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = (depth * 18).dp, end = 4.dp),
            ) {
                if (depth > 0) {
                    Box(
                        Modifier
                            .padding(end = 10.dp, top = 4.dp, bottom = 4.dp)
                            .width(2.5.dp)
                            .height(68.dp)
                            .clip(CircleShape)
                            .background(cs.primary.copy(alpha = 0.28f)),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerLow,
                    border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.18f)),
                    modifier = Modifier.weight(1f),
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ShimmerBar(26.dp, 26.dp, readProgress, base, highlight, CircleShape)
                            Spacer(Modifier.width(8.dp))
                            ShimmerBar(if (idx == 1) 96.dp else 128.dp, 11.dp, readProgress, base, highlight)
                        }
                        ShimmerBar(null, 13.dp, readProgress, base, highlight)
                        ShimmerBar(if (idx == 0) 190.dp else 145.dp, 13.dp, readProgress, base, highlight)
                    }
                }
            }
        }
    }
}

/**
 * Shimmer skeleton matching a UserProfileScreen header (banner, avatar, bio, stats) + feed cards.
 */
@Composable
fun ProfileSkeleton(modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val shimmer = rememberShimmerProgress()
    val readProgress: () -> Float = { shimmer.value }
    val base = cs.surfaceContainerHigh
    val highlight = cs.surfaceContainerHighest

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = cs.surfaceContainerLow,
            border = BorderStroke(0.75.dp, cs.outlineVariant.copy(alpha = 0.22f)),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(bottom = 16.dp)) {
                ShimmerBar(null, 130.dp, readProgress, base, highlight, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ShimmerBar(68.dp, 68.dp, readProgress, base, highlight, CircleShape)
                        Spacer(Modifier.weight(1f))
                        ShimmerBar(92.dp, 36.dp, readProgress, base, highlight, CircleShape)
                    }
                    ShimmerBar(150.dp, 16.dp, readProgress, base, highlight)
                    ShimmerBar(96.dp, 12.dp, readProgress, base, highlight)
                    ShimmerBar(null, 13.dp, readProgress, base, highlight)
                    ShimmerBar(210.dp, 13.dp, readProgress, base, highlight)
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ShimmerBar(86.dp, 12.dp, readProgress, base, highlight)
                        ShimmerBar(86.dp, 12.dp, readProgress, base, highlight)
                    }
                }
            }
        }
        PostSkeleton(progress = readProgress, showMedia = false)
        PostSkeleton(progress = readProgress, showMedia = true)
    }
}

/**
 * Compact shimmering row stack for Explore trends or Inbox notifications/DMs.
 */
@Composable
fun ListRowSkeleton(
    count: Int = 5,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val shimmer = rememberShimmerProgress()
    val readProgress: () -> Float = { shimmer.value }
    val base = cs.surfaceContainerHigh
    val highlight = cs.surfaceContainerHighest

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        repeat(count) { idx ->
            val top = if (idx == 0) 24.dp else 4.dp
            val bottom = if (idx == count - 1) 24.dp else 4.dp
            Surface(
                shape = RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom),
                color = cs.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ShimmerBar(32.dp, 32.dp, readProgress, base, highlight, CircleShape)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ShimmerBar(if (idx % 2 == 0) 168.dp else 132.dp, 13.dp, readProgress, base, highlight)
                        ShimmerBar(if (idx % 2 == 0) 104.dp else 148.dp, 10.dp, readProgress, base, highlight)
                    }
                }
            }
        }
    }
}

/**
 * M3 Expressive empty state with tonal icon medallion, hierarchy typography, and optional action.
 */
@Composable
fun ExpressiveEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionTestTag: String = "empty_state_action",
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = cs.surfaceContainerHigh,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.28f)),
            modifier = Modifier.size(64.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(
                onClick = onAction,
                shape = CircleShape,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag(actionTestTag),
            ) {
                Text(actionLabel, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
