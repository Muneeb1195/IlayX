package com.bennybar.luli_for_reddit.feature.compose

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Drafts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.get
import com.bennybar.luli_for_reddit.core.relativeTime
import com.bennybar.luli_for_reddit.core.str
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.ExpressiveEmptyState
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.state.Draft

internal data class DraftComposeTarget(
    val draftKey: String,
    val replyToTweetId: String? = null,
    val replyToHandle: String? = null,
    val quoteTweetId: String? = null,
    val quoteTweetUrl: String? = null,
    val quotePreviewText: String? = null,
    val communityId: String? = null,
    val communityName: String? = null,
    val label: String? = null,
)

/**
 * Reconstructs the composer destination (reply, quote, community, or standalone post) from a
 * saved [Draft]'s metadata JSON and key prefix so reopening a draft never posts a reply or
 * community post to the wrong destination.
 */
internal fun resolveDraftComposeTarget(draft: Draft): DraftComposeTarget {
    val info = draft.info
    val replyToTweetId = info["replyToTweetId"].str()?.takeIf { it.isNotBlank() }
        ?: draft.key.takeIf { it.startsWith("reply_") }?.removePrefix("reply_")?.takeIf { it.isNotBlank() }
    val replyToHandle = (info["replyToHandle"].str() ?: info["replyTo"].str())
        ?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() }
    val quoteTweetId = info["quoteTweetId"].str()?.takeIf { it.isNotBlank() }
        ?: draft.key.takeIf { it.startsWith("quote_") }?.removePrefix("quote_")?.takeIf { it.isNotBlank() }
    val quoteTweetUrl = info["quoteTweetUrl"].str()?.takeIf { it.isNotBlank() }
    val quotePreviewText = info["quotePreviewText"].str()?.takeIf { it.isNotBlank() }
    val communityId = info["communityId"].str()?.takeIf { it.isNotBlank() }
        ?: draft.key.takeIf { it.startsWith("community_") }?.removePrefix("community_")?.takeIf { it.isNotBlank() }
    val communityName = (info["communityName"].str() ?: info["community"].str())?.takeIf { it.isNotBlank() }

    val label = when {
        replyToHandle != null -> "Reply to @$replyToHandle"
        replyToTweetId != null -> "Reply"
        quoteTweetId != null -> "Quote post"
        communityName != null -> "Community: $communityName"
        communityId != null -> "Community post"
        else -> null
    }
    return DraftComposeTarget(
        draftKey = draft.key,
        replyToTweetId = replyToTweetId,
        replyToHandle = replyToHandle,
        quoteTweetId = quoteTweetId,
        quoteTweetUrl = quoteTweetUrl,
        quotePreviewText = quotePreviewText,
        communityId = communityId,
        communityName = communityName,
        label = label,
    )
}

@Composable
fun DraftsScreen() {
    val nav = LocalNavigator.current
    val tick by app.drafts.changes.collectAsStateWithLifecycle()
    val identity by app.loadedIdentity.collectAsStateWithLifecycle()
    val drafts = remember(tick, identity) { app.drafts.list() }
    var pendingDeleteDraft by remember { mutableStateOf<Draft?>(null) }

    Scaffold(topBar = { BloomTopBar("Drafts") }) { pad ->
        if (drafts.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                ExpressiveEmptyState(
                    icon = Icons.Rounded.Drafts,
                    title = "No saved drafts",
                    subtitle = "Unfinished posts and replies are automatically saved here when you leave the composer.",
                    actionLabel = "New Post",
                    onAction = { nav.openComposer() },
                    actionTestTag = "drafts_empty_compose",
                )
            }
        } else {
            Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    contentPadding = PaddingValues(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
                ) {
                    items(drafts, key = { it.key }, contentType = { "draft_card" }) { draft ->
                        val target = remember(draft.key, draft.info) { resolveDraftComposeTarget(draft) }
                        Box(Modifier.animateItem()) {
                            Surface(
                                onClick = {
                                    nav.openComposer(
                                        replyToTweetId = target.replyToTweetId,
                                        replyToHandle = target.replyToHandle,
                                        quoteTweetId = target.quoteTweetId,
                                        quoteTweetUrl = target.quoteTweetUrl,
                                        quotePreviewText = target.quotePreviewText,
                                        communityId = target.communityId,
                                        communityName = target.communityName,
                                        draftKey = target.draftKey,
                                    )
                                },
                                shape = RoundedCornerShape(22.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth().testTag("draft_${draft.key}"),
                            ) {
                                Row(
                                    Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        if (!target.label.isNullOrBlank()) {
                                            Text(
                                                target.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Spacer(Modifier.height(2.dp))
                                        }
                                        Text(
                                            draft.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (draft.savedAt > 0L) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                "Saved ${relativeTime(draft.savedAt / 1000.0)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { pendingDeleteDraft = draft },
                                        modifier = Modifier.testTag("delete_draft_${draft.key}"),
                                    ) {
                                        Icon(Icons.Rounded.Delete, "Delete draft", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteDraft?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteDraft = null },
            title = { Text("Delete draft?") },
            text = { Text("This permanently deletes this saved draft from your device.") },
            confirmButton = {
                Button(
                    onClick = {
                        pendingDeleteDraft = null
                        app.drafts.clear(target.key)
                        nav.showSnackbar("Draft deleted")
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.testTag("confirm_delete_draft"),
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDraft = null }) { Text("Cancel") }
            },
        )
    }
}
