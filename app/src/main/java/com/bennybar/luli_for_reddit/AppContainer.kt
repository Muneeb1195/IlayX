package com.bennybar.luli_for_reddit

import android.content.Context
import coil3.SingletonImageLoader
import com.bennybar.luli_for_reddit.auth.AuthRepository
import com.bennybar.luli_for_reddit.auth.SessionManager
import com.bennybar.luli_for_reddit.auth.SessionState
import com.bennybar.luli_for_reddit.core.LauncherShortcuts
import com.bennybar.luli_for_reddit.core.Translate
import com.bennybar.luli_for_reddit.core.net.Http
import com.bennybar.luli_for_reddit.core.net.LinkPreviewResolver
import com.bennybar.luli_for_reddit.core.net.RateLimit
import com.bennybar.luli_for_reddit.core.net.ResponseCache
import com.bennybar.luli_for_reddit.core.net.XBrowserIdentity
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.net.XClientTransactionIdProvider
import com.bennybar.luli_for_reddit.core.net.XEndpointRegistry
import com.bennybar.luli_for_reddit.core.net.XHiddenBrowser
import com.bennybar.luli_for_reddit.core.net.XMediaUploader
import com.bennybar.luli_for_reddit.core.net.XRateLimitTracker
import com.bennybar.luli_for_reddit.core.net.XRequestPacer
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.core.storage.SecureStore
import com.bennybar.luli_for_reddit.data.XRepository
import com.bennybar.luli_for_reddit.feature.about.InAppUpdateManager
import com.bennybar.luli_for_reddit.feature.digest.DigestModule
import com.bennybar.luli_for_reddit.feature.feed.FeedModule
import com.bennybar.luli_for_reddit.feature.foryou.ForYouModule
import com.bennybar.luli_for_reddit.feature.inbox.InboxModule
import com.bennybar.luli_for_reddit.feature.inbox.InboxNotifications
import com.bennybar.luli_for_reddit.feature.media.MediaModule
import com.bennybar.luli_for_reddit.feature.media.clearVideoCache
import com.bennybar.luli_for_reddit.nav.AppNavigator
import com.bennybar.luli_for_reddit.nav.NavCache
import com.bennybar.luli_for_reddit.settings.SettingsStore
import com.bennybar.luli_for_reddit.state.ContentFiltersStore
import com.bennybar.luli_for_reddit.state.Drafts
import com.bennybar.luli_for_reddit.state.HistoryStore
import com.bennybar.luli_for_reddit.state.OfflineStore
import com.bennybar.luli_for_reddit.state.RecentProfiles
import com.bennybar.luli_for_reddit.state.SavedSearches
import com.bennybar.luli_for_reddit.state.ScreenStateStore
import com.bennybar.luli_for_reddit.state.SummaryStore
import com.bennybar.luli_for_reddit.state.TweetOverrides
import com.bennybar.luli_for_reddit.state.UserColors
import com.bennybar.luli_for_reddit.state.UserScoped
import com.bennybar.luli_for_reddit.state.XActionCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Application-wide singleton graph (manual DI) for Ilay for X. */
class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile var restoredProcess = false
    @Volatile var linkScreenOpened = false

    val prefs = Prefs(context)
    val secureStore = SecureStore(context)
    val settings = SettingsStore(prefs)

    /** Latest X API rate-limit snapshot. */
    val rateLimit = MutableStateFlow<RateLimit?>(null)

    /** Device-aligned Chromium browser identity shared across OkHttp & headless WebView. */
    val browserIdentity = XBrowserIdentity.fromContext(context)
    /** Adaptive rate-limit-aware request pacer for account safety and concurrency control. */
    val requestPacer = XRequestPacer()

    /** On-demand headless Chromium self-healer for DOM + live GraphQL queryId/feature sniffing. */
    val hiddenBrowser = XHiddenBrowser(context)
    val endpointRegistry = XEndpointRegistry(prefs, Http.client, hiddenBrowser, scope, browserIdentity)
    val txIdProvider = XClientTransactionIdProvider(Http.client, hiddenBrowser, prefs, browserIdentity)
    val rateLimitTracker = XRateLimitTracker()
    val mediaUploader = XMediaUploader(Http.client, txIdProvider)
    val linkPreviewResolver = LinkPreviewResolver(Http.client)
    val responseCache = ResponseCache(context.cacheDir)
    val updater = InAppUpdateManager(context, prefs, scope)

    val client = XClient(
        httpClient = Http.client,
        secureStore = secureStore,
        registry = endpointRegistry,
        txIdProvider = txIdProvider,
        rateLimitTracker = rateLimitTracker,
        mediaUploader = mediaUploader,
        browserIdentity = browserIdentity,
        pacer = requestPacer,
        onRateLimitUpdate = { rateLimit.value = it },
    )
    val authRepository = AuthRepository(secureStore, client)
    val session = SessionManager(
        store = secureStore,
        repo = authRepository,
        xClient = client,
        hiddenBrowser = hiddenBrowser,
        prefs = prefs,
        scope = scope,
        onSignedOut = {
            InboxNotifications.cancel(context)
            withContext(Dispatchers.IO) {
                runCatching { responseCache.clear() }
                runCatching { Translate.cache.clear() }
                runCatching {
                    val loader = SingletonImageLoader.get(context)
                    loader.memoryCache?.clear()
                    loader.diskCache?.clear()
                }
                runCatching { clearVideoCache(context) }
            }
        },
    )
    val repository = XRepository(client, session, responseCache)

    // Per-account local state stores
    val tweetOverrides = TweetOverrides()
    val recentProfiles = RecentProfiles(prefs)
    val contentFilters = ContentFiltersStore(prefs)
    val history = HistoryStore(prefs, scope)
    val offline = OfflineStore(context, prefs, repository)
    val summaries = SummaryStore(context)
    val drafts = Drafts(prefs) { session.handle }
    val userColors = UserColors(prefs)
    val savedSearches = SavedSearches(prefs) { session.handle }
    val screenState = ScreenStateStore()
    val actions = XActionCoordinator(this)

    @Volatile private var currentUserHandle: String = ""

    // Feature modules (truly lazy — hydrated with currentUserHandle on first access)
    private val feedLazy = lazy { FeedModule(this).also { it.onUserChanged(currentUserHandle) } }
    private val forYouLazy = lazy { ForYouModule(this).also { it.onUserChanged(currentUserHandle) } }
    private val inboxLazy = lazy { InboxModule(this).also { it.onUserChanged(currentUserHandle) } }
    private val mediaLazy = lazy { MediaModule(this).also { it.onUserChanged(currentUserHandle) } }
    private val digestLazy = lazy { DigestModule(this).also { it.onUserChanged(currentUserHandle) } }

    val feed: FeedModule get() = feedLazy.value
    val forYou: ForYouModule get() = forYouLazy.value
    val inbox: InboxModule get() = inboxLazy.value
    val media: MediaModule get() = mediaLazy.value
    val digest: DigestModule get() = digestLazy.value

    val loadedIdentity = MutableStateFlow<String?>(null)

    @Volatile var navigatorOrNull: AppNavigator? = null
    val navigator: AppNavigator get() = navigatorOrNull ?: error("No active activity")

    private fun eagerUserScoped(): List<UserScoped> = listOf(
        repository,
        tweetOverrides,
        recentProfiles,
        contentFilters,
        history,
        offline,
        summaries,
        savedSearches,
        screenState,
        actions,
    )

    private fun notifyUserChanged(handle: String) {
        currentUserHandle = handle
        NavCache.clear()
        eagerUserScoped().forEach { it.onUserChanged(handle) }
        if (feedLazy.isInitialized()) feedLazy.value.onUserChanged(handle)
        if (forYouLazy.isInitialized()) forYouLazy.value.onUserChanged(handle)
        if (inboxLazy.isInitialized()) inboxLazy.value.onUserChanged(handle)
        if (mediaLazy.isInitialized()) mediaLazy.value.onUserChanged(handle)
        if (digestLazy.isInitialized()) digestLazy.value.onUserChanged(handle)
    }

    /** Re-hydrates all preference-backed stores and reconciles side effects immediately after a backup restore. */
    fun reloadAfterBackupRestore() {
        settings.reload()
        userColors.reload()
        val handle = currentUserHandle
        recentProfiles.onUserChanged(handle)
        contentFilters.onUserChanged(handle)
        history.reloadFromPrefs(handle)
        offline.onUserChanged(handle)
        summaries.onUserChanged(handle)
        savedSearches.onUserChanged(handle)
        if (forYouLazy.isInitialized()) forYouLazy.value.onUserChanged(handle)
        runCatching { InboxNotifications.syncSchedule(context, settings.value) }
        runCatching {
            val desired = com.bennybar.luli_for_reddit.core.AppIcon.parse(settings.value.appIcon)
            com.bennybar.luli_for_reddit.core.AppIcon.apply(context, desired)
        }
    }

    /** Flushes pending local history, analytics, and For You telemetry (only if initialized) on activity stop. */
    fun flushOnStop() {
        history.flush()
        if (forYouLazy.isInitialized()) forYouLazy.value.flush()
        com.bennybar.luli_for_reddit.core.Analytics.flushPostsOpened()
    }

    /** Trims non-essential in-memory caches and releases idle video decoders under OS memory pressure. */
    fun onTrimMemory(level: Int) {
        @Suppress("DEPRECATION")
        val backgroundOrModerate = level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (backgroundOrModerate) {
            if (mediaLazy.isInitialized()) mediaLazy.value.releaseIdlePlayer()
            NavCache.clear()
            if (feedLazy.isInitialized()) feedLazy.value.trimNonCoreCaches()
            repository.clearCaches()
        }
    }

    fun start() {
        notifyUserChanged("")
        LauncherShortcuts.start(context, scope, recentProfiles.favorites)

        endpointRegistry.setDomSnapshotListener { dom ->
            txIdProvider.hydrateFromDomSnapshot(dom)
        }

        // Pre-warm DNS/TLS only before sign-in; authenticated txId + Webpack manifest sync runs on LoggedIn
        // so it hits responsive-web x.com/home instead of the logged-out x-web landing page.
        scope.launch(Dispatchers.IO) {
            runCatching { Http.prewarmDns() }
        }
        updater.checkOnStartup()

        // Reload per-account stores & bump XClient generation strictly on account switches / sign-out
        scope.launch {
            var previous: String? = null
            session.state.collect { s ->
                val identity = when (s) {
                    is SessionState.LoggedIn -> s.session.identity
                    SessionState.LoggedOut -> if (session.hasAccount) return@collect else ""
                    SessionState.Loading -> return@collect
                }
                if (identity != previous) {
                    val first = previous == null
                    previous = identity
                    client.invalidateSession()
                    val handle = (s as? SessionState.LoggedIn)?.session?.handle ?: ""
                    if (!(first && identity.isEmpty())) {
                        notifyUserChanged(handle)
                        if (identity.isEmpty()) {
                            scope.launch(Dispatchers.IO) { repository.clearAllDiskCaches() }
                        }
                    }
                    if (s is SessionState.LoggedIn) {
                        val cookies = session.account?.cookieHeader
                        scope.launch(Dispatchers.IO) {
                            runCatching { txIdProvider.ensureInitialized(cookieHeader = cookies, allowBrowserFallback = false) }
                            if (endpointRegistry.needsLaunchSync()) {
                                runCatching { endpointRegistry.refreshFromWebBundles(cookieHeader = cookies, force = false, allowBrowserFallback = false) }
                            }
                        }
                    }
                }
                loadedIdentity.value = identity
            }
        }
        scope.launch { session.accountsVersion.drop(1).collect { client.invalidateSession() } }
    }
}

lateinit var appInstance: AppContainer
val app: AppContainer get() = appInstance
