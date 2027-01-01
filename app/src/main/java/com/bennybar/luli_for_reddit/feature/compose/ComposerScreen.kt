package com.bennybar.luli_for_reddit.feature.compose

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MAX_TWEET_CHARS = 280

private enum class ReplyAudience(val label: String, val apiValue: String?) {
    EVERYONE("Everyone can reply", null),
    FOLLOWING("Accounts you follow", "Community"),
    VERIFIED("Verified accounts", "Verified"),
    MENTIONED("Only mentioned", "ByInvitation"),
}

/**
 * X Post / Reply / Quote / Community Composer with zero-permission Android Photo Picker,
 * chunked upload via `XMediaUploader`, reply audience selector, and automatic local drafts.
 */
@Composable
fun ComposerScreen(
    replyToTweetId: String? = null,
    replyToHandle: String? = null,
    quoteTweetId: String? = null,
    quoteTweetUrl: String? = null,
    quotePreviewText: String? = null,
    communityId: String? = null,
    communityName: String? = null,
    draftKey: String? = null,
) {
    val nav = LocalNavigator.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme

    val effectiveDraftKey = remember(replyToTweetId, quoteTweetId, communityId, draftKey) {
        draftKey ?: when {
            replyToTweetId != null -> "reply_$replyToTweetId"
            quoteTweetId != null -> "quote_$quoteTweetId"
            communityId != null -> "community_$communityId"
            else -> "compose_post"
        }
    }

    val initialDraftText = remember(effectiveDraftKey) { app.drafts.get(effectiveDraftKey).orEmpty() }
    val hadSavedDraftOnOpen = initialDraftText.isNotEmpty()
    var text by rememberSaveable(effectiveDraftKey) { mutableStateOf(initialDraftText) }
    var audience by remember { mutableStateOf(ReplyAudience.EVERYONE) }
    var audienceMenu by remember { mutableStateOf(false) }
    var posting by remember { mutableStateOf(false) }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    val pickedUris = remember { mutableStateListOf<Uri>() }

    fun buildDraftInfo(body: String) = buildJsonObject {
        replyToTweetId?.let { put("replyToTweetId", it) }
        replyToHandle?.let {
            val clean = it.trim().removePrefix("@")
            put("replyTo", "@$clean")
            put("replyToHandle", clean)
        }
        quoteTweetId?.let { put("quoteTweetId", it) }
        quoteTweetUrl?.let { put("quoteTweetUrl", it) }
        quotePreviewText?.let { put("quotePreviewText", it) }
        communityId?.let { put("communityId", it) }
        communityName?.let {
            put("community", it)
            put("communityName", it)
        }
        put("preview", body.take(80))
    }

    // Prevent accidental back dismissal mid-upload/publish so posts aren't orphaned on X.
    BackHandler(enabled = posting) {
        nav.showSnackbar("Publishing in progress…")
    }

    // Auto-save draft when leaving composer without posting, or clear a previously saved draft if emptied.
    var submitted by remember { mutableStateOf(false) }
    DisposableEffect(effectiveDraftKey) {
        onDispose {
            if (!submitted) {
                if (text.isNotBlank()) {
                    app.drafts.save(effectiveDraftKey, text, buildDraftInfo(text))
                } else if (hadSavedDraftOnOpen) {
                    app.drafts.clear(effectiveDraftKey)
                }
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = 4),
    ) { uris ->
        if (uris.isNotEmpty()) {
            val remaining = (4 - pickedUris.size).coerceAtLeast(0)
            pickedUris.addAll(uris.filterNot { it in pickedUris }.take(remaining))
        }
    }

    val remainingChars = MAX_TWEET_CHARS - text.length
    val canPost = !posting && (text.isNotBlank() || pickedUris.isNotEmpty())

    Scaffold(
        topBar = {
            BloomTopBar(
                title = when {
                    replyToHandle != null -> "Reply to @$replyToHandle"
                    quoteTweetId != null -> "Quote post"
                    communityName != null -> communityName
                    else -> "New Post"
                },
                navigation = {
                    IconButton(
                        onClick = {
                            if (posting) nav.showSnackbar("Publishing in progress…")
                            else nav.pop()
                        },
                        modifier = Modifier.testTag("composer_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
                actions = {
                    if (text.isNotBlank()) {
                        IconButton(
                            enabled = !posting,
                            onClick = {
                                app.drafts.save(effectiveDraftKey, text, buildDraftInfo(text))
                                nav.showSnackbar("Draft saved")
                            },
                            modifier = Modifier.testTag("composer_save_draft"),
                        ) {
                            Icon(Icons.Rounded.Save, "Save draft")
                        }
                    }
                    Button(
                        enabled = canPost,
                        onClick = {
                            scope.launch {
                                posting = true
                                try {
                                    val mediaIds = ArrayList<String>(pickedUris.size)
                                    pickedUris.forEachIndexed { idx, uri ->
                                        uploadStatus = "Uploading media ${idx + 1}/${pickedUris.size}…"
                                        val mediaId = app.repository.uploadMediaUri(
                                            resolver = ctx.contentResolver,
                                            uri = uri,
                                            forDm = false,
                                        ).getOrThrow()
                                        mediaIds += mediaId
                                    }
                                    uploadStatus = "Posting…"
                                    val created = app.repository.createTweet(
                                        text = text.trim(),
                                        replyToTweetId = replyToTweetId,
                                        quoteTweetUrl = quoteTweetUrl,
                                        mediaIds = mediaIds,
                                        communityId = communityId,
                                        conversationControl = audience.apiValue,
                                    ).getOrThrow()
                                    submitted = true
                                    app.drafts.clear(effectiveDraftKey)
                                    if (replyToTweetId != null) {
                                        app.screenState.invalidateThread(replyToTweetId)
                                    } else if (created != null) {
                                        if (!communityId.isNullOrBlank()) {
                                            app.feed.existingController("community:$communityId")?.prependTweet(created)
                                        } else {
                                            app.feed.following().prependTweet(created)
                                        }
                                    }
                                    nav.showSnackbar(if (replyToTweetId != null) "Reply posted" else "Post published")
                                    nav.pop()
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (e: Throwable) {
                                    nav.showActionError("publish post", e)
                                } finally {
                                    posting = false
                                    uploadStatus = null
                                }
                            }
                        },
                        modifier = Modifier.padding(end = 8.dp).testTag("composer_post_button"),
                    ) {
                        if (posting) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                        } else {
                            Text(if (replyToTweetId != null) "Reply" else "Post")
                        }
                    }
                },
            )
        },
        bottomBar = {
            Surface(
                tonalElevation = 2.dp,
                color = cs.surfaceContainer,
                modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            enabled = !posting && pickedUris.size < 4,
                            onClick = {
                                mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            },
                            modifier = Modifier.testTag("composer_pick_media"),
                        ) {
                            Icon(Icons.Rounded.Image, "Attach photos or video", tint = cs.primary)
                        }
                        Box {
                            FilterChip(
                                selected = false,
                                onClick = { audienceMenu = true },
                                leadingIcon = { Icon(Icons.Rounded.Public, null, Modifier.size(16.dp)) },
                                label = { Text(audience.label, style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.testTag("composer_audience_chip"),
                            )
                            DropdownMenu(expanded = audienceMenu, onDismissRequest = { audienceMenu = false }) {
                                ReplyAudience.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        trailingIcon = if (option == audience) {
                                            { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                                        } else null,
                                        onClick = {
                                            audience = option
                                            audienceMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        "$remainingChars",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            remainingChars < 0 -> cs.error
                            remainingChars < 30 -> cs.tertiary
                            else -> cs.onSurfaceVariant
                        },
                    )
                }
            }
        },
    ) { pad ->
        Box(
            Modifier.fillMaxSize().padding(pad),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .widthIn(max = 700.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
            if (!uploadStatus.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = cs.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(uploadStatus!!, style = MaterialTheme.typography.bodySmall, color = cs.onPrimaryContainer)
                    }
                }
            }

            TextField(
                value = text,
                onValueChange = { text = it },
                placeholder = {
                    Text(
                        when {
                            replyToHandle != null -> "Post your reply to @$replyToHandle…"
                            quoteTweetId != null -> "Add your thoughts…"
                            else -> "What's happening?"
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                textStyle = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 160.dp)
                    .receiveKeyboardMedia { uri ->
                        if (pickedUris.size < 4 && uri !in pickedUris) pickedUris.add(uri)
                    }
                    .testTag("composer_text_input"),
            )

            if (pickedUris.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(
                        items = pickedUris,
                        key = { _, uri -> uri.toString() },
                        contentType = { _, _ -> "attachment" },
                    ) { idx, uri ->
                        Box(
                            Modifier
                                .size(116.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(cs.surfaceContainerHighest),
                        ) {
                            AsyncImage(
                                model = uri,
                                contentDescription = "Selected media ${idx + 1}",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                            IconButton(
                                enabled = !posting,
                                onClick = { pickedUris.remove(uri) },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .testTag("composer_remove_attachment_$idx"),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.65f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Close, "Remove attachment", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            if (!quotePreviewText.isNullOrBlank()) {
                HorizontalDivider()
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cs.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        quotePreviewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }
        }
    }
}
