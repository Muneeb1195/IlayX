package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.model.XUser

/**
 * Parallax-collapsing profile banner & overlapping ringed avatar (ported from Ilay's
 * `UserBannerHeader.kt`), designed to live inside `TweetListView`'s header so
 * `PullToRefreshBox` continues to work smoothly.
 */
@Composable
fun UserBannerHeader(
    user: XUser,
    listState: LazyListState,
    onOpenAvatar: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Box(modifier.fillMaxWidth().height(152.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(124.dp)
                .background(cs.primaryContainer)
                .graphicsLayer {
                    val scroll = if (listState.firstVisibleItemIndex == 0) {
                        listState.firstVisibleItemScrollOffset.toFloat()
                    } else 400f
                    translationY = scroll * 0.42f
                    alpha = (1f - scroll / 320f).coerceIn(0.35f, 1f)
                },
        ) {
            if (!user.bannerUrl.isNullOrBlank()) {
                AsyncImage(
                    model = user.bannerUrl,
                    contentDescription = "Profile banner",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.22f)))),
            )
        }

        // Overlapping ringed avatar that gently scales down as you scroll
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp)
                .offset(y = (-4).dp)
                .graphicsLayer {
                    val scroll = if (listState.firstVisibleItemIndex == 0) {
                        listState.firstVisibleItemScrollOffset.toFloat()
                    } else 400f
                    val scale = (1f - scroll / 480f).coerceIn(0.72f, 1f)
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .border(3.dp, cs.surfaceContainerLow, CircleShape)
                .background(cs.surfaceContainerLow, CircleShape),
        ) {
            XAvatar(
                user = user,
                size = 72.dp,
                onClick = user.avatarUrl.takeIf { it.isNotBlank() }?.let { url -> { onOpenAvatar(url) } },
            )
        }
    }
}
