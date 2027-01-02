package com.bennybar.luli_for_reddit.nav

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.externalViewIntent
import com.bennybar.luli_for_reddit.core.isImageUrl
import com.bennybar.luli_for_reddit.core.isSafeExternalUri
import com.bennybar.luli_for_reddit.core.isTcoLink
import com.bennybar.luli_for_reddit.core.isVideoUrl
import com.bennybar.luli_for_reddit.core.resolveAndCleanUrl
import com.bennybar.luli_for_reddit.core.routeForXUrl
import com.bennybar.luli_for_reddit.feature.media.GalleryImage
import com.bennybar.luli_for_reddit.feature.media.openTweetVideo
import com.bennybar.luli_for_reddit.feature.media.toGalleryImage
import com.bennybar.luli_for_reddit.model.MediaType
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.XArticle
import com.bennybar.luli_for_reddit.ui.Overlays
import com.bennybar.luli_for_reddit.ui.friendlyError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Collections

val LocalNavigator = staticCompositionLocalOf<AppNavigator> { error("No navigator") }

const val SIDE_BAR_PAGE = "sideBarPage"
const val FROM_LINK = "fromLink"

/**
 * App-wide navigation & feedback for Ilay for X: type-safe routes, media viewers,
 * deep-link routing (x.com, twitter.com, t.co, fxtwitter/fixupx/vxtwitter), sharing,
 * and snackbars.
 */
class AppNavigator(
    val context: Context,
    val controller: NavHostController,
    val scope: CoroutineScope,
    val viewers: ViewerStack = ViewerStack(),
) {
    val snackbar = SnackbarHostState()
    var snackbarBottomPadding: Dp by mutableStateOf(0.dp)
    private var snackbarJob: Job? = null
    private val resolvingLinks = Collections.synchronizedSet(HashSet<String>())

    fun push(route: Route) {
        viewers.clear()
        controller.navigate(route) { launchSingleTop = route is Route.Home }
    }

    fun pop(): Boolean = controller.popBackStack()

    fun pushFromLink(route: Route) {
        push(route)
        controller.currentBackStackEntry?.savedStateHandle?.set(FROM_LINK, true)
        app.linkScreenOpened = true
    }

    fun openFromSideBar(route: Route) {
        viewers.clear()
        app.feed.openTab.value = 0
        controller.navigate(route) { popUpTo<Route.Home>() }
        controller.currentBackStackEntry?.savedStateHandle?.set(SIDE_BAR_PAGE, true)
    }

    fun openTabFromSideBar(index: Int) {
        viewers.clear()
        app.feed.openTab.value = index
        controller.popBackStack<Route.Home>(inclusive = false)
    }

    fun resetTo(route: Route) {
        viewers.clear()
        controller.navigate(route) {
            popUpTo(0) { inclusive = true }
            launchSingleTop = true
        }
    }

    fun closeViewer(): Boolean = viewers.closeTop()

    // ── X domain navigation shortcuts ────────────────────────────────────────────

    fun openTweet(tweet: Tweet) {
        NavCache.putTweet(tweet)
        app.repository.rememberTweetSnapshot(tweet)
        app.history.record(tweet)
        push(Route.Thread(tweet.id, tweet.author.handle))
    }

    fun openQuotedTweet(quoted: com.bennybar.luli_for_reddit.model.QuotedTweet) {
        if (quoted.id.isBlank()) return
        val asTweet = quoted.toTweet()
        if (asTweet != null) {
            NavCache.putTweet(asTweet)
            app.repository.rememberTweetSnapshot(asTweet)
            app.history.record(asTweet)
        }
        push(Route.Thread(quoted.id, quoted.author?.handle.orEmpty()))
    }

    fun openTweetId(tweetId: String, authorHandle: String = "") = push(Route.Thread(tweetId, authorHandle))

    fun openUser(user: com.bennybar.luli_for_reddit.model.XUser) {
        val clean = user.handle.trim().removePrefix("@")
        if (clean.isNotEmpty()) {
            NavCache.putUser(user)
            app.repository.rememberUserSnapshot(user)
            push(Route.User(clean))
        }
    }

    fun openUser(handle: String) {
        val clean = handle.trim().removePrefix("@")
        if (clean.isNotEmpty()) push(Route.User(clean))
    }

    fun openFollowList(userId: String, handle: String, displayName: String = "", initialTab: Int = 0) {
        val clean = handle.trim().removePrefix("@")
        if (userId.isNotBlank() && clean.isNotBlank()) {
            push(Route.FollowList(userId = userId, handle = clean, displayName = displayName, initialTab = initialTab))
        }
    }

    fun openSearch(query: String = "", fromHandle: String? = null) =
        push(Route.Search(query = query, fromHandle = fromHandle))

    fun openList(listId: String, name: String = "") = push(Route.ListFeed(listId, name))

    fun openCommunity(communityId: String, name: String = "") = push(Route.CommunityFeed(communityId, name))

    fun openArticle(tweetId: String, article: XArticle? = null) {
        if (article != null) NavCache.putArticle(tweetId, article)
        push(Route.Article(tweetId, article?.title.orEmpty()))
    }

    fun openDm(conversationId: String, title: String = "", peerHandle: String = "") =
        push(Route.DmThread(conversationId, title, peerHandle.trim().removePrefix("@")))

    fun openComposer(
        replyToTweetId: String? = null,
        replyToHandle: String? = null,
        quoteTweetId: String? = null,
        quoteTweetUrl: String? = null,
        quotePreviewText: String? = null,
        communityId: String? = null,
        communityName: String? = null,
        draftKey: String? = null,
    ) = push(
        Route.Compose(
            replyToTweetId = replyToTweetId,
            replyToHandle = replyToHandle,
            quoteTweetId = quoteTweetId,
            quoteTweetUrl = quoteTweetUrl,
            quotePreviewText = quotePreviewText,
            communityId = communityId,
            communityName = communityName,
            draftKey = draftKey,
        ),
    )

    fun openXWeb(url: String = XConstants.ACCOUNT_SETTINGS_URL, title: String = "X Web") =
        push(Route.XWeb(url, title))

    // ── Media viewers ────────────────────────────────────────────────────────────

    fun openImage(url: String, title: String? = null, thumb: String? = null, source: String? = null, aspect: Float = 0f) =
        viewers.open(MediaViewer.Image(url, title, thumb = thumb, source = source, aspect = aspect))

    fun openPicture(url: String, name: String, from: Rect? = null) {
        val full = url.replace("_normal.", "_400x400.").replace("_bigger.", "_400x400.")
        viewers.open(
            MediaViewer.Image(
                full,
                name,
                thumb = url,
                from = from?.let { listOf(it.left, it.top, it.width, it.height) }.orEmpty(),
            ),
        )
    }

    fun openGallery(images: List<GalleryImage>, title: String? = null, initialIndex: Int = 0, source: String? = null) {
        if (images.isEmpty()) return
        val safeIndex = initialIndex.coerceIn(0, images.lastIndex)
        viewers.open(
            MediaViewer.Gallery(
                urls = images.map { it.url },
                widths = images.map { it.width ?: 0 },
                heights = images.map { it.height ?: 0 },
                title = title,
                initialIndex = safeIndex,
                source = source,
            ),
        )
    }

    fun openVideo(
        url: String,
        title: String? = null,
        downloadUrl: String? = null,
        externalUrl: String? = null,
        gif: Boolean = false,
        source: String? = null,
        aspect: Float = 0f,
        thumb: String? = null,
    ) = viewers.open(MediaViewer.Video(url, title, downloadUrl, externalUrl, gif, source, aspect, thumb))

    fun openTweetMedia(tweet: Tweet, index: Int = 0) {
        val media = tweet.media
        if (media.isEmpty()) return
        val item = media.getOrNull(index) ?: media.first()
        when (item.type) {
            MediaType.VIDEO, MediaType.GIF -> openTweetVideo(this, tweet, item)
            MediaType.PHOTO -> {
                val photos = media.filter { it.type == MediaType.PHOTO }
                val dataSaver = app.settings.value.dataSaver
                if (photos.size <= 1) {
                    val cachedFeedThumb = com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.imageUrlFor(
                        item.url,
                        fullScreen = false,
                        dataSaver = dataSaver,
                    )
                    openImage(
                        url = item.toGalleryImage(fullScreen = true, dataSaver = dataSaver).url,
                        title = "@${tweet.author.handle}",
                        thumb = cachedFeedThumb,
                        source = "${tweet.id}:${item.id}",
                        aspect = item.aspectRatio,
                    )
                } else {
                    val photoIdx = photos.indexOfFirst { it.id == item.id }.coerceAtLeast(0)
                    openGallery(
                        images = photos.map { it.toGalleryImage(fullScreen = true, dataSaver = dataSaver) },
                        title = "@${tweet.author.handle}",
                        initialIndex = photoIdx,
                        source = tweet.id,
                    )
                }
            }
        }
    }

    // ── Links, sharing, copy & snackbars ─────────────────────────────────────────

    fun openLink(href: String?) = openLinkInternal(href, depth = 0)

    private fun openLinkInternal(href: String?, depth: Int) {
        if (href.isNullOrBlank()) return
        var raw = href.trim()
        if (raw.startsWith("@")) {
            openUser(raw.removePrefix("@"))
            return
        }
        if (raw.startsWith("#") || raw.startsWith("$")) {
            openSearch(raw)
            return
        }
        if (raw.startsWith("/")) raw = "${XConstants.BASE_URL}$raw"
        val cleaned = LinkUtils.cleanUrl(raw)
        if (!XDeepLinks.isSafeExternalUrl(cleaned)) {
            showSnackbar("Unsupported or unsafe link.")
            return
        }
        val uri = runCatching { Uri.parse(cleaned) }.getOrNull() ?: return
        if (isTcoLink(uri) && depth < MAX_LINK_RESOLVE_DEPTH) {
            if (!resolvingLinks.add(cleaned)) return
            scope.launch {
                try {
                    val resolved = resolveAndCleanUrl(cleaned)
                    if (resolved.isNotBlank() && resolved != cleaned && !isTcoLink(resolved)) {
                        openLinkInternal(resolved, depth + 1)
                    } else {
                        openInBrowser(Uri.parse(resolved.ifBlank { cleaned }))
                    }
                } finally {
                    resolvingLinks.remove(cleaned)
                }
            }
            return
        }
        when {
            isVideoUrl(uri) -> openVideo(cleaned, downloadUrl = cleaned, externalUrl = cleaned)
            isImageUrl(uri) -> openImage(cleaned)
            else -> routeForXUrl(uri)?.let(::push) ?: openInBrowser(uri)
        }
    }

    fun showLinkActionsSheet(href: String) {
        val raw = href.trim().let { if (it.startsWith("/")) "${XConstants.BASE_URL}$it" else it }
        val initialClean = LinkUtils.cleanUrl(raw)
        if (initialClean.isBlank() || !XDeepLinks.isSafeExternalUrl(initialClean)) {
            showSnackbar("Unsupported or unsafe link.")
            return
        }
        scope.launch {
            Overlays.show<Unit> { done ->
                LinkActionsBottomSheet(
                    initialCleanUrl = initialClean,
                    navigator = this@AppNavigator,
                    onDismiss = { done(null) },
                )
            }
        }
    }

    fun copyToClipboard(text: String, toast: String = "Copied to clipboard") {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("Ilay for X", text))
        showSnackbar(toast)
    }

    fun openInAppBrowser(url: String) {
        val cleaned = LinkUtils.cleanUrl(url)
        val uri = runCatching { Uri.parse(cleaned) }.getOrNull()
        if (!isSafeExternalUri(uri)) {
            showSnackbar("Unsupported or unsafe link.")
            return
        }
        val safeUri = uri ?: return
        launchBrowser(safeUri, preferCustomTabs = true)
    }

    fun openInBrowser(uri: Uri) {
        val cleaned = LinkUtils.cleanUrl(uri.toString())
        val safeUri = runCatching { Uri.parse(cleaned) }.getOrNull()
        if (!isSafeExternalUri(safeUri)) {
            showSnackbar("Unsupported or unsafe link.")
            return
        }
        val target = safeUri ?: return
        launchBrowser(target, preferCustomTabs = app.settings.value.inAppBrowser)
    }

    fun openInBrowser(url: String) {
        val cleaned = LinkUtils.cleanUrl(url)
        val uri = runCatching { Uri.parse(cleaned) }.getOrNull()
        if (uri == null || !isSafeExternalUri(uri)) {
            showSnackbar("Unsupported or unsafe link.")
            return
        }
        openInBrowser(uri)
    }

    fun openExternal(url: String) {
        val cleaned = LinkUtils.cleanUrl(url)
        val uri = runCatching { Uri.parse(cleaned) }.getOrNull()
        if (!isSafeExternalUri(uri)) {
            showSnackbar("Unsupported or unsafe link.")
            return
        }
        val safeUri = uri ?: return
        launchBrowser(safeUri, preferCustomTabs = false)
    }

    private fun launchBrowser(target: Uri, preferCustomTabs: Boolean) {
        val scheme = target.scheme?.lowercase()
        val isHttp = scheme == "https" || scheme == "http"
        if (preferCustomTabs && isHttp) {
            try {
                val tab = CustomTabsIntent.Builder().setShowTitle(true).build()
                externalViewIntent(context, target).`package`?.let(tab.intent::setPackage)
                tab.launchUrl(context, target)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall back to standard external VIEW intent below
            } catch (_: SecurityException) {
                showSnackbar("Couldn't open this link.")
                return
            } catch (_: IllegalArgumentException) {
                showSnackbar("Unsupported or unsafe link.")
                return
            }
        }
        try {
            context.startActivity(externalViewIntent(context, target))
        } catch (_: ActivityNotFoundException) {
            showSnackbar("No app can open this link.")
        } catch (_: SecurityException) {
            showSnackbar("Couldn't open this link.")
        } catch (_: IllegalArgumentException) {
            showSnackbar("Unsupported or unsafe link.")
        }
    }

    fun share(text: String, subject: String? = null) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            if (subject != null) putExtra(Intent.EXTRA_SUBJECT, subject)
        }
        try {
            context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            showSnackbar("No app available to share.")
        }
    }

    fun shareWithTitle(url: String, title: String) =
        share(if (title.isBlank()) url else "${title.trim()}\n$url", subject = title)

    fun showSnackbar(
        message: String,
        actionLabel: String? = null,
        duration: SnackbarDuration = SnackbarDuration.Short,
        onAction: (() -> Unit)? = null,
    ) {
        snackbarJob?.cancel()
        snackbarJob = scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar(message, actionLabel, withDismissAction = false, duration = duration)
            if (r == SnackbarResult.ActionPerformed) onAction?.invoke()
        }
    }

    fun showActionError(action: String, error: Throwable) {
        val signedOut = !app.session.isSignedIn
        showSnackbar(
            if (signedOut) "Sign in to $action."
            else "Couldn't $action: ${friendlyError(error)}",
        )
    }

    companion object {
        private const val MAX_LINK_RESOLVE_DEPTH = 2
    }
}
