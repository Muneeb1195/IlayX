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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.feature.feed.MenuLabel
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.rememberIlaySheetState
import com.bennybar.luli_for_reddit.ui.sendingButtonColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Locale

private const val MAX_TWEET_CHARS = 280
internal const val MAX_COMPOSER_IMAGES = 4

internal enum class ComposerMediaKind { IMAGE, GIF, VIDEO }

internal data class ComposerAttachmentCandidate(
    val uriString: String,
    val kind: ComposerMediaKind,
)

internal data class ComposerAttachmentMergeResult(
    val merged: List<ComposerAttachmentCandidate>,
    val rejectedReason: String? = null,
)

/** Classifies a MIME type into X's attachment categories (`IMAGE`, `GIF`, or `VIDEO`). */
internal fun classifyComposerMediaMime(mimeType: String?): ComposerMediaKind {
    val norm = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
    return when {
        norm.startsWith("video/") -> ComposerMediaKind.VIDEO
        norm == "image/gif" -> ComposerMediaKind.GIF
        else -> ComposerMediaKind.IMAGE
    }
}

/**
 * Enforces X's native attachment rules:
 * - Up to 4 static images, OR
 * - Exactly 1 video or animated GIF (never mixed with photos or another video/GIF).
 */
internal fun mergeComposerAttachments(
    existing: List<ComposerAttachmentCandidate>,
    incoming: List<ComposerAttachmentCandidate>,
): ComposerAttachmentMergeResult {
    val out = existing.toMutableList()
    val seen = existing.mapTo(HashSet()) { it.uriString }
    var rejectedReason: String? = null

    for (item in incoming) {
        if (item.uriString.isBlank() || !seen.add(item.uriString)) continue
        val hasSingleSlotMedia = out.any { it.kind == ComposerMediaKind.VIDEO || it.kind == ComposerMediaKind.GIF }
        val isSingleSlotIncoming = item.kind == ComposerMediaKind.VIDEO || item.kind == ComposerMediaKind.GIF

        when {
            hasSingleSlotMedia -> {
                rejectedReason = "X allows either 1 video/GIF or up to 4 photos per post."
            }
            isSingleSlotIncoming && out.isNotEmpty() -> {
                rejectedReason = "You can't mix videos or GIFs with photos in the same post."
            }
            out.size >= MAX_COMPOSER_IMAGES -> {
                rejectedReason = "You can attach up to $MAX_COMPOSER_IMAGES photos per post."
            }
            else -> out += item
        }
    }
    return ComposerAttachmentMergeResult(merged = out, rejectedReason = rejectedReason)
}

/** Normalizes an optional reply handle so composer headers/placeholders never render `@@handle`. */
internal fun normalizeComposerReplyHandle(raw: String?): String? =
    raw?.trim()?.removePrefix("@")?.takeIf { it.isNotBlank() }

/** Pure character progress-ring state for the composer limit indicator. */
internal data class CharRingState(
    val progress: Float,
    val remaining: Int,
    val showNumber: Boolean,
    val isWarning: Boolean,
    val isOverLimit: Boolean,
)

internal fun computeComposerCharRing(length: Int, limit: Int = MAX_TWEET_CHARS): CharRingState {
    val safeLimit = limit.coerceAtLeast(1)
    val safeLen = length.coerceAtLeast(0)
    val rem = safeLimit - safeLen
    return CharRingState(
        progress = (safeLen.toFloat() / safeLimit.toFloat()).coerceIn(0f, 1f),
        remaining = rem,
        showNumber = rem <= 30,
        isWarning = rem in 0..30,
        isOverLimit = rem < 0,
    )
}

private enum class ReplyAudience(val label: String, val apiValue: String?) {
    EVERYONE("Everyone can reply", null),
    FOLLOWING("Accounts you follow", "Community"),
    VERIFIED("Verified accounts", "Verified"),
    MENTIONED("Only mentioned", "ByInvitation"),
}

private val UriListSaver = listSaver<SnapshotStateList<Uri>, String>(
    save = { list -> list.map { it.toString() } },
    restore = { saved ->
        mutableStateListOf<Uri>().apply {
            saved.forEach { raw ->
                runCatching { Uri.parse(raw) }.getOrNull()?.let { add(it) }
            }
        }
    },
)

/**
 * X Post / Reply / Quote / Community Composer with zero-permission Android Photo Picker,
 * chunked upload via `XMediaUploader`, reply audience selector, and automatic local drafts.
 */
@OptIn(ExperimentalMaterial3Api::class)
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
    val cleanReplyHandle = remember(replyToHandle) { normalizeComposerReplyHandle(replyToHandle) }

    val effectiveDraftKey = remember(replyToTweetId, quoteTweetId, communityId, draftKey) {
        draftKey ?: when {
            replyToTweetId != null -> "reply_$replyToTweetId"
            quoteTweetId != null -> "quote_$quoteTweetId"
            communityId != null -> "community_$communityId"
            else -> "compose_post"
        }
    }

    val initialDraftText = remember(effectiveDraftKey) { app.drafts.get(effectiveDraftKey).orEmpty() }
    var hasSavedDraft by rememberSaveable(effectiveDraftKey) { mutableStateOf(initialDraftText.isNotEmpty()) }
    var text by rememberSaveable(effectiveDraftKey) { mutableStateOf(initialDraftText) }
    var audience by remember { mutableStateOf(ReplyAudience.EVERYONE) }
    var audienceMenu by remember { mutableStateOf(false) }
    var posting by remember { mutableStateOf(false) }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    val pickedUris = rememberSaveable(effectiveDraftKey, saver = UriListSaver) { mutableStateListOf() }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var hasAutoFocused by rememberSaveable(effectiveDraftKey) { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (!hasAutoFocused) {
            hasAutoFocused = true
            delay(120L)
            runCatching {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
    }

    fun kindFor(uri: Uri): ComposerMediaKind =
        classifyComposerMediaMime(runCatching { ctx.contentResolver.getType(uri) }.getOrNull())

    fun appendAttachments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val current = pickedUris.map { ComposerAttachmentCandidate(it.toString(), kindFor(it)) }
        val incoming = uris.map { ComposerAttachmentCandidate(it.toString(), kindFor(it)) }
        val result = mergeComposerAttachments(current, incoming)
        val existingSet = pickedUris.mapTo(HashSet()) { it.toString() }
        result.merged.forEach { cand ->
            if (cand.uriString !in existingSet) {
                runCatching { Uri.parse(cand.uriString) }.getOrNull()?.let { pickedUris.add(it) }
            }
        }
        result.rejectedReason?.let { nav.showSnackbar(it) }
    }

    fun buildDraftInfo(body: String) = buildJsonObject {
        replyToTweetId?.let { put("replyToTweetId", it) }
        cleanReplyHandle?.let { clean ->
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
                } else if (hasSavedDraft) {
                    app.drafts.clear(effectiveDraftKey)
                }
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(maxItems = MAX_COMPOSER_IMAGES),
    ) { uris ->
        appendAttachments(uris)
    }

    val hasSingleSlotMedia = pickedUris.any {
        val k = kindFor(it)
        k == ComposerMediaKind.VIDEO || k == ComposerMediaKind.GIF
    }
    val canAttachMore = !posting && !hasSingleSlotMedia && pickedUris.size < MAX_COMPOSER_IMAGES
    val charRing = remember(text.length) { computeComposerCharRing(text.length, MAX_TWEET_CHARS) }
    val remainingChars = charRing.remaining
    val canPost = !posting && (text.isNotBlank() || pickedUris.isNotEmpty())

    Scaffold(
        topBar = {
            BloomTopBar(
                title = when {
                    cleanReplyHandle != null -> "Reply to @$cleanReplyHandle"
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
                                hasSavedDraft = true
                                nav.showSnackbar("Draft saved")
                            },
                            modifier = Modifier.testTag("composer_save_draft"),
                        ) {
                            Icon(Icons.Rounded.Save, "Save draft")
                        }
                    }
                    Button(
                        enabled = canPost,
                        colors = sendingButtonColors(posting),
                        onClick = {
                            if (!app.session.isSignedIn) {
                                nav.showSnackbar("Sign in to publish posts.")
                                return@Button
                            }
                            if (app.drafts.isSending(effectiveDraftKey)) {
                                nav.showSnackbar("Publishing in progress…")
                                return@Button
                            }
                            val sendingUser = app.session.handle
                            val urisSnapshot = pickedUris.toList()
                            scope.launch {
                                posting = true
                                app.drafts.setSending(effectiveDraftKey, sendingUser, true)
                                try {
                                    val mediaIds = ArrayList<String>(urisSnapshot.size)
                                    urisSnapshot.forEachIndexed { idx, uri ->
                                        uploadStatus = "Uploading media ${idx + 1}/${urisSnapshot.size}…"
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
                                    app.drafts.clear(effectiveDraftKey, sendingUser)
                                    if (replyToTweetId != null) {
                                        app.screenState.invalidateThread(replyToTweetId)
                                    } else if (created != null) {
                                        if (!communityId.isNullOrBlank()) {
                                            app.feed.existingController("community:$communityId")?.prependTweet(created)
                                        } else {
                                            app.feed.existingController("following")?.prependTweet(created)
                                        }
                                    }
                                    nav.showSnackbar(if (replyToTweetId != null) "Reply posted" else "Post published")
                                    nav.pop()
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (e: Throwable) {
                                    nav.showActionError("publish post", e)
                                } finally {
                                    app.drafts.setSending(effectiveDraftKey, sendingUser, false)
                                    posting = false
                                    uploadStatus = null
                                }
                            }
                        },
                        modifier = Modifier.padding(end = 8.dp).testTag("composer_post_button"),
                    ) {
                        if (posting) {
                            Loading(Modifier.size(18.dp), color = LocalContentColor.current)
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
                            enabled = canAttachMore,
                            onClick = {
                                mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                            },
                            modifier = Modifier.testTag("composer_pick_media"),
                        ) {
                            Icon(Icons.Rounded.Image, "Attach photos or video", tint = cs.primary)
                        }
                        FilterChip(
                            selected = false,
                            onClick = { audienceMenu = true },
                            leadingIcon = { Icon(Icons.Rounded.Public, null, Modifier.size(16.dp)) },
                            label = { Text(audience.label, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("composer_audience_chip"),
                        )
                    }
                    val counterDesc = if (remainingChars >= 0) {
                        "$remainingChars characters remaining"
                    } else {
                        "${-remainingChars} characters over 280-character standard limit"
                    }
                    val ringColor = when {
                        charRing.isOverLimit -> cs.error
                        charRing.isWarning -> cs.tertiary
                        else -> cs.primary
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .semantics { contentDescription = counterDesc }
                            .testTag("composer_char_counter"),
                    ) {
                        if (charRing.showNumber) {
                            Text(
                                "$remainingChars",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = ringColor,
                            )
                        }
                        CircularProgressIndicator(
                            progress = { charRing.progress },
                            modifier = Modifier.size(22.dp),
                            strokeWidth = 2.5.dp,
                            color = ringColor,
                            trackColor = cs.surfaceContainerHighest,
                        )
                    }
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
                            Loading(Modifier.size(20.dp))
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
                                cleanReplyHandle != null -> "Post your reply to @$cleanReplyHandle…"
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
                        .focusRequester(focusRequester)
                        .receiveKeyboardMedia { uri -> appendAttachments(listOf(uri)) }
                        .testTag("composer_text_input"),
                )

                if (pickedUris.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        itemsIndexed(
                            items = pickedUris,
                            key = { _, uri -> uri.toString() },
                            contentType = { _, _ -> "attachment" },
                        ) { idx, uri ->
                            val mediaKind = kindFor(uri)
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
                                if (mediaKind == ComposerMediaKind.VIDEO || mediaKind == ComposerMediaKind.GIF) {
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = Color.Black.copy(alpha = 0.72f),
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(6.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            if (mediaKind == ComposerMediaKind.VIDEO) {
                                                Icon(
                                                    Icons.Rounded.Videocam,
                                                    contentDescription = "Video",
                                                    tint = Color.White,
                                                    modifier = Modifier.size(12.dp),
                                                )
                                            }
                                            Text(
                                                if (mediaKind == ComposerMediaKind.VIDEO) "VIDEO" else "GIF",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                }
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
                                        Icon(
                                            Icons.Rounded.Close,
                                            "Remove attachment ${idx + 1}",
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp),
                                        )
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

    if (audienceMenu) {
        val audienceSheetState = rememberIlaySheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { audienceMenu = false },
            sheetState = audienceSheetState,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 14.dp)) {
                MenuLabel("Who can reply?")
                MenuGroup {
                    ReplyAudience.entries.forEach { option ->
                        item(
                            title = option.label,
                            icon = Icons.Rounded.Public,
                            selected = option == audience,
                        ) {
                            audience = option
                            audienceMenu = false
                        }
                    }
                }
            }
        }
    }
}
