package com.bennybar.luli_for_reddit.feature.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
 * Live, local-only, inert card preview inside Settings › Appearance — mirrors Ilay for Reddit's
 * original AppearancePreview using the real [TweetCard] and bundled preview photo.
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
    val isCompact = settings.postDisplay == PostDisplay.COMPACT
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surface)
            .animateContentSize(tween(240))
            .clearAndSetSemantics { contentDescription = "Live preview of a post with your appearance settings" }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
            .padding(horizontal = if (isCompact) 0.dp else 8.dp, vertical = if (isCompact) 6.dp else 10.dp),
    ) {
        TweetCard(tweet = sample, onClick = {})
    }
}
