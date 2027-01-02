package com.bennybar.luli_for_reddit

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.OneShotPreDrawListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.bennybar.luli_for_reddit.auth.SessionState
import com.bennybar.luli_for_reddit.core.Analytics
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.core.LauncherShortcuts
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.isSafeExternalUri
import com.bennybar.luli_for_reddit.core.isTcoLink
import com.bennybar.luli_for_reddit.core.resolveTcoLink
import com.bennybar.luli_for_reddit.core.routeForXUrl
import com.bennybar.luli_for_reddit.core.xUrlInText
import com.bennybar.luli_for_reddit.feature.about.InAppUpdateSheetHost
import com.bennybar.luli_for_reddit.feature.auth.LoginScreen
import com.bennybar.luli_for_reddit.feature.auth.WebLoginScreen
import com.bennybar.luli_for_reddit.feature.compose.ComposerScreen
import com.bennybar.luli_for_reddit.feature.compose.DraftsScreen
import com.bennybar.luli_for_reddit.feature.digest.DigestScreen
import com.bennybar.luli_for_reddit.feature.feed.BookmarksScreen
import com.bennybar.luli_for_reddit.feature.feed.CommunitiesScreen
import com.bennybar.luli_for_reddit.feature.feed.CommunityFeedScreen
import com.bennybar.luli_for_reddit.feature.feed.FollowListScreen
import com.bennybar.luli_for_reddit.feature.feed.HistoryScreen
import com.bennybar.luli_for_reddit.feature.feed.MediaBrowserScreen
import com.bennybar.luli_for_reddit.feature.feed.ListFeedScreen
import com.bennybar.luli_for_reddit.feature.feed.ListsScreen
import com.bennybar.luli_for_reddit.feature.feed.OfflineScreen
import com.bennybar.luli_for_reddit.feature.feed.SearchScreen
import com.bennybar.luli_for_reddit.feature.feed.UserProfileScreen
import com.bennybar.luli_for_reddit.feature.foryou.ManageForYouScreen
import com.bennybar.luli_for_reddit.feature.home.HomeScreen
import com.bennybar.luli_for_reddit.feature.home.SideBarPage
import com.bennybar.luli_for_reddit.feature.inbox.DmThreadScreen
import com.bennybar.luli_for_reddit.feature.inbox.InboxScreen
import com.bennybar.luli_for_reddit.feature.media.MediaViewerHost
import com.bennybar.luli_for_reddit.feature.media.Unmetered
import com.bennybar.luli_for_reddit.feature.media.keepStatusBarSpace
import com.bennybar.luli_for_reddit.feature.post.ArticleReaderScreen
import com.bennybar.luli_for_reddit.feature.post.SummariesScreen
import com.bennybar.luli_for_reddit.feature.post.ThreadDetailScreen
import com.bennybar.luli_for_reddit.feature.settings.ContentFiltersScreen
import com.bennybar.luli_for_reddit.feature.settings.SettingsScreen
import com.bennybar.luli_for_reddit.feature.settings.ThemeColorsScreen
import com.bennybar.luli_for_reddit.feature.web.XWebScreen
import com.bennybar.luli_for_reddit.nav.AppNavigator
import com.bennybar.luli_for_reddit.nav.FROM_LINK
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.LocalScreenTransition
import com.bennybar.luli_for_reddit.nav.LocalSearchOpenedFrom
import com.bennybar.luli_for_reddit.nav.LocalSharedTransition
import com.bennybar.luli_for_reddit.nav.Route
import com.bennybar.luli_for_reddit.nav.SIDE_BAR_PAGE
import com.bennybar.luli_for_reddit.nav.ScreenTransition
import com.bennybar.luli_for_reddit.nav.ViewerStack
import com.bennybar.luli_for_reddit.ui.OverlayHost
import com.bennybar.luli_for_reddit.ui.theme.IlayTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private var activityCreatedInProcess = false

class IlayActivity : ComponentActivity() {
    private val pendingLink = MutableStateFlow<Uri?>(null)
    private val pendingMessage = MutableStateFlow<String?>(null)
    private val lockGateActive = MutableStateFlow(false)
    private var lastLink: String? = null
    private var lastLinkAt = 0L
    private var lastInboxSync = SystemClock.elapsedRealtime()

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        Unmetered.watch(applicationContext)
        splash.setKeepOnScreenCondition { app.session.state.value == SessionState.Loading }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        if (savedInstanceState != null && !activityCreatedInProcess) app.restoredProcess = true
        activityCreatedInProcess = true
        lockGateActive.value = AppLock.locked
        if (savedInstanceState == null) {
            if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handleIntent(intent)
        }
        setContent {
            val settings by app.settings.state.collectAsStateWithLifecycle()
            LaunchedEffect(settings.appLock) { setRecentsScreenshotEnabled(!settings.appLock) }
            IlayTheme(settings) { AppRoot(pendingLink, pendingMessage, lockGateActive) }
        }
        keepStatusBarSpace(findViewById(android.R.id.content))
        OneShotPreDrawListener.add(window.decorView) { Analytics.firstFrameDrawn() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        if (app.inbox.handleLaunchIntent(intent)) return
        if (intent.action == LauncherShortcuts.ACTION_HOME) {
            pendingLink.value = HOME_SHORTCUT
            return
        }
        if (intent.action == LauncherShortcuts.ACTION_COMPOSE) {
            pendingLink.value = COMPOSE_SHORTCUT
            return
        }
        val shared = intent.action == Intent.ACTION_SEND
        val rawUri = if (shared) {
            val extracted = xUrlInText(intent.getStringExtra(Intent.EXTRA_TEXT))
                ?: xUrlInText(intent.getStringExtra(Intent.EXTRA_SUBJECT))
            extracted?.let(Uri::parse)
        } else {
            intent.data
        }
        if (rawUri == null) {
            if (shared) pendingMessage.value = "No X link found in shared text"
            return
        }
        if (!shared && intent.action != Intent.ACTION_VIEW) return
        if (!XDeepLinks.isAllowedIncomingXIntentUri(rawUri.scheme, rawUri.host)) return
        val uri = if (rawUri.scheme.equals("http", ignoreCase = true)) {
            rawUri.buildUpon().scheme("https").build()
        } else {
            rawUri
        }
        val now = SystemClock.elapsedRealtime()
        if (uri.toString() == lastLink && now - lastLinkAt < 2_000L) return
        lastLink = uri.toString()
        lastLinkAt = now
        pendingLink.value = uri
    }

    override fun onStart() {
        super.onStart()
        val locked = AppLock.locked
        lockGateActive.value = locked
        findViewById<View>(android.R.id.content).visibility = if (locked) View.INVISIBLE else View.VISIBLE
        if (locked) startActivity(Intent(this, LockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
    }

    override fun onStop() {
        super.onStop()
        app.flushOnStop()
    }

    override fun onResume() {
        super.onResume()
        // Restore content visibility after LockActivity unlocks even in multi-window / foldable
        // modes where onStop/onStart may not run on the underlying activity.
        val locked = AppLock.locked
        lockGateActive.value = locked
        findViewById<View>(android.R.id.content).visibility = if (locked) View.INVISIBLE else View.VISIBLE
        app.session.reloadIfNeeded()
        app.updater.onResumeRecheckPermission()
        val now = SystemClock.elapsedRealtime()
        if (now - lastInboxSync > 2 * 60_000L) {
            lastInboxSync = now
            app.inbox.onAppResumed()
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AppRoot(
    pendingLink: MutableStateFlow<Uri?>,
    pendingMessage: MutableStateFlow<String?>,
    lockGateActive: MutableStateFlow<Boolean>,
) {
    val context = LocalContext.current
    val controller = rememberNavController()
    val scope = rememberCoroutineScope()
    val viewers = rememberSaveable(saver = ViewerStack.Saver) { ViewerStack() }
    val navigator = remember(controller) { AppNavigator(context, controller, scope, viewers) }

    DisposableEffect(navigator) {
        app.navigatorOrNull = navigator
        onDispose { if (app.navigatorOrNull === navigator) app.navigatorOrNull = null }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { app.navigatorOrNull = navigator }

    val session by app.session.state.collectAsStateWithLifecycle()
    val link by pendingLink.collectAsStateWithLifecycle()
    val message by pendingMessage.collectAsStateWithLifecycle()
    val locked by lockGateActive.collectAsStateWithLifecycle()
    val unlockTick by AppLock.unlockEvents.collectAsStateWithLifecycle()

    if (session == SessionState.Loading) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface))
        return
    }
    val loggedIn = session is SessionState.LoggedIn
    val showHome = loggedIn || app.session.hasAccount
    val start: Route = remember { if (showHome) Route.Home else Route.Login }

    LaunchedEffect(showHome) {
        val dest = controller.currentDestination
        val atLogin = dest?.hasRoute<Route.Login>() == true || dest?.hasRoute<Route.WebLogin>() == true
        if (showHome && atLogin) navigator.resetTo(Route.Home)
        if (!showHome && !atLogin) navigator.resetTo(Route.Login)
    }

    LaunchedEffect(message, locked, unlockTick) {
        val text = message ?: return@LaunchedEffect
        if (locked || AppLock.locked) return@LaunchedEffect
        pendingMessage.value = null
        navigator.showSnackbar(text)
    }

    LaunchedEffect(link, showHome, locked, unlockTick) {
        val uri = link ?: return@LaunchedEffect
        if (!showHome || locked || AppLock.locked) return@LaunchedEffect
        pendingLink.value = null
        if (uri == HOME_SHORTCUT) {
            navigator.resetTo(Route.Home)
            return@LaunchedEffect
        }
        if (uri == COMPOSE_SHORTCUT) {
            navigator.push(Route.Compose())
            return@LaunchedEffect
        }
        val target = if (isTcoLink(uri)) resolveTcoLink(uri) ?: uri else uri
        val route = routeForXUrl(target)
        if (route != null) {
            navigator.pushFromLink(route)
        } else if (isSafeExternalUri(target)) {
            navigator.openInBrowser(target)
        }
    }

    CompositionLocalProvider(LocalNavigator provides navigator) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Box(Modifier.fillMaxSize()) {
                SharedTransitionLayout {
                    CompositionLocalProvider(LocalSharedTransition provides this) {
                        NavHost(
                            navController = controller,
                            startDestination = start,
                            enterTransition = {
                                if (targetState.isSideBarPage()) EnterTransition.None
                                else if (targetState.destination.hasRoute<Route.Search>()) searchIn(Emphasized)
                                else slideInHorizontally(tween(280, easing = Emphasized)) { it }
                            },
                            exitTransition = {
                                if (targetState.isSideBarPage()) ExitTransition.None
                                else if (targetState.destination.hasRoute<Route.Search>()) ExitTransition.KeepUntilTransitionsFinished
                                else slideOutHorizontally(tween(280, easing = Emphasized)) { -it / 4 }
                            },
                            popEnterTransition = {
                                if (initialState.isSideBarPage() || initialState.destination.hasRoute<Route.Search>()) EnterTransition.None
                                else slideInHorizontally(tween(280, easing = Emphasized)) { -it / 4 }
                            },
                            popExitTransition = {
                                if (initialState.isSideBarPage()) ExitTransition.None
                                else if (initialState.destination.hasRoute<Route.Search>()) searchOut(Emphasized)
                                else slideOutHorizontally(tween(280, easing = Emphasized)) { it }
                            },
                            predictivePopEnterTransition = {
                                if (initialState.isSideBarPage() || initialState.destination.hasRoute<Route.Search>()) EnterTransition.None
                                else slideInHorizontally(tween(280, easing = LinearEasing)) { -it / 4 }
                            },
                            predictivePopExitTransition = {
                                if (initialState.isSideBarPage()) ExitTransition.None
                                else if (initialState.destination.hasRoute<Route.Search>()) searchOut(LinearEasing)
                                else slideOutHorizontally(tween(280, easing = LinearEasing)) { it }
                            },
                        ) {
                            screen<Route.Login> { LoginScreen() }
                            screen<Route.WebLogin> {
                                val r = it.toRoute<Route.WebLogin>()
                                WebLoginScreen(clearFirst = r.clearFirst, startOnImport = r.startOnImport)
                            }
                            screen<Route.Home> { HomeScreen() }
                            screen<Route.Thread> {
                                val r = it.toRoute<Route.Thread>()
                                ThreadDetailScreen(r.tweetId, r.authorHandle)
                            }
                            screen<Route.Article> {
                                val r = it.toRoute<Route.Article>()
                                ArticleReaderScreen(r.tweetId, r.title)
                            }
                            screen<Route.Compose> {
                                val r = it.toRoute<Route.Compose>()
                                ComposerScreen(
                                    replyToTweetId = r.replyToTweetId,
                                    replyToHandle = r.replyToHandle,
                                    quoteTweetId = r.quoteTweetId,
                                    quoteTweetUrl = r.quoteTweetUrl,
                                    quotePreviewText = r.quotePreviewText,
                                    communityId = r.communityId,
                                    communityName = r.communityName,
                                    draftKey = r.draftKey,
                                )
                            }
                            screen<Route.User> { UserProfileScreen(it.toRoute<Route.User>().handle) }
                            screen<Route.FollowList> {
                                val r = it.toRoute<Route.FollowList>()
                                FollowListScreen(
                                    userId = r.userId,
                                    handle = r.handle,
                                    displayName = r.displayName,
                                    initialTab = r.initialTab,
                                )
                            }
                            screen<Route.Search> {
                                val r = it.toRoute<Route.Search>()
                                val from = remember {
                                    val stack = controller.currentBackStack.value
                                    stack.getOrNull(stack.indexOfFirst { e -> e.id == it.id } - 1)?.id
                                }
                                CompositionLocalProvider(LocalSearchOpenedFrom provides from) {
                                    SearchScreen(initialQuery = r.query, fromHandle = r.fromHandle)
                                }
                            }
                            screen<Route.Lists> { ListsScreen() }
                            screen<Route.ListFeed> {
                                val r = it.toRoute<Route.ListFeed>()
                                ListFeedScreen(r.listId, r.listName)
                            }
                            screen<Route.Communities> { CommunitiesScreen() }
                            screen<Route.CommunityFeed> {
                                val r = it.toRoute<Route.CommunityFeed>()
                                CommunityFeedScreen(r.communityId, r.communityName)
                            }
                            screen<Route.Inbox> {
                                InboxScreen(initialTab = it.toRoute<Route.Inbox>().initialTab, pushed = true)
                            }
                            screen<Route.DmThread> {
                                val r = it.toRoute<Route.DmThread>()
                                DmThreadScreen(r.conversationId, r.title, r.peerHandle)
                            }
                            screen<Route.Bookmarks> { BookmarksScreen() }
                            screen<Route.History> { HistoryScreen() }
                            screen<Route.Offline> { OfflineScreen() }
                            screen<Route.Drafts> { DraftsScreen() }
                            screen<Route.Digest> { DigestScreen() }
                            screen<Route.Summaries> { SummariesScreen() }
                            screen<Route.MediaBrowser> {
                                MediaBrowserScreen(it.toRoute<Route.MediaBrowser>().feedKey)
                            }
                            screen<Route.Settings> { SettingsScreen() }
                            screen<Route.ThemeColors> { ThemeColorsScreen() }
                            screen<Route.ContentFilters> { ContentFiltersScreen() }
                            screen<Route.ManageForYou> { ManageForYouScreen() }
                            screen<Route.XWeb> {
                                val r = it.toRoute<Route.XWeb>()
                                XWebScreen(r.url, r.title)
                            }
                        }
                    }
                }
                BackWhileOpening(controller, navigator)
                MediaViewerHost(viewers)
                OverlayHost()
                InAppUpdateSheetHost()
                SnackbarHost(
                    navigator.snackbar,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = navigator.snackbarBottomPadding),
                )
            }
        }
    }
}

private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)

private fun NavBackStackEntry.isSideBarPage() = savedStateHandle.get<Boolean>(SIDE_BAR_PAGE) == true

private fun searchIn(easing: Easing) =
    fadeIn(tween(200)) + expandVertically(tween(280, easing = easing), Alignment.Top) { it / 6 }

private fun searchOut(easing: Easing) =
    fadeOut(tween(200)) + shrinkVertically(tween(280, easing = easing), Alignment.Top) { it / 6 }

private inline fun <reified T : Route> NavGraphBuilder.screen(
    noinline content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) = composable<T> { entry ->
    val screen = remember(this, entry) { ScreenTransition(this, entry.id) }
    CompositionLocalProvider(LocalScreenTransition provides screen) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)) {
            val fromLink = remember(entry) { entry.savedStateHandle.get<Boolean>(FROM_LINK) == true }
            if (fromLink) {
                val activity = LocalActivity.current
                val nav = LocalNavigator.current
                BackHandler {
                    if (activity?.isTaskRoot == true) activity.moveTaskToBack(true) else activity?.finish()
                    nav.pop()
                }
            }
            val sideBarRoute = remember(entry) {
                if (entry.savedStateHandle.get<Boolean>(SIDE_BAR_PAGE) == true) entry.toRoute<T>() else null
            }
            if (sideBarRoute != null) SideBarPage(sideBarRoute) { content(entry) } else content(entry)
        }
    }
}

@Composable
private fun BackWhileOpening(controller: NavController, navigator: AppNavigator) {
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return
    DisposableEffect(controller, dispatcher) {
        var top: NavBackStackEntry? = null
        val back = object : OnBackPressedCallback(false) {
            private var swiping = false
            fun update() {
                val settled = top?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true
                isEnabled = swiping || (!settled && controller.previousBackStackEntry != null)
            }
            override fun handleOnBackStarted(backEvent: BackEventCompat) { swiping = true }
            override fun handleOnBackCancelled() { swiping = false; update() }
            override fun handleOnBackPressed() { swiping = false; navigator.pop(); update() }
        }
        val settle = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) back.update() }
        val opened = NavController.OnDestinationChangedListener { _, _, _ ->
            top?.lifecycle?.removeObserver(settle)
            top = controller.currentBackStackEntry?.also { it.lifecycle.addObserver(settle) }
            back.update()
        }
        dispatcher.addCallback(back)
        controller.addOnDestinationChangedListener(opened)
        onDispose {
            controller.removeOnDestinationChangedListener(opened)
            top?.lifecycle?.removeObserver(settle)
            back.remove()
        }
    }
}

private val HOME_SHORTCUT: Uri = Uri.parse("ilay-shortcut://home")
private val COMPOSE_SHORTCUT: Uri = Uri.parse("ilay-shortcut://compose")
