package com.bennybar.luli_for_reddit

import android.content.Context
import com.bennybar.luli_for_reddit.auth.AuthRepository
import com.bennybar.luli_for_reddit.auth.SessionManager
import com.bennybar.luli_for_reddit.auth.SessionState
import com.bennybar.luli_for_reddit.core.LauncherShortcuts
import com.bennybar.luli_for_reddit.core.net.Http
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
import com.bennybar.luli_for_reddit.feature.media.MediaModule
import com.bennybar.luli_for_reddit.nav.AppNavigator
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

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
    val session = SessionManager(secureStore, authRepository, client, hiddenBrowser, prefs, scope)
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

    // Feature modules
    val feed by lazy { FeedModule(this) }
    val forYou by lazy { ForYouModule(this) }
    val inbox by lazy { InboxModule(this) }
    val media by lazy { MediaModule(this) }
    val digest by lazy { DigestModule(this) }

    val loadedIdentity = MutableStateFlow<String?>(null)

    @Volatile var navigatorOrNull: AppNavigator? = null
    val navigator: AppNavigator get() = navigatorOrNull ?: error("No active activity")

    private val userScoped: List<UserScoped>
        get() = listOf(
            repository,
            tweetOverrides,
            recentProfiles,
            contentFilters,
            history,
            offline,
            summaries,
            feed,
            forYou,
            inbox,
            media,
            digest,
            screenState,
        )

    fun start() {
        userScoped.forEach { it.onUserChanged("") }
        LauncherShortcuts.start(context, scope, recentProfiles.favorites)

        endpointRegistry.setDomSnapshotListener { dom ->
            txIdProvider.hydrateFromDomSnapshot(dom)
        }

        // Pre-warm DNS/TLS, persisted X GraphQL manifest, and genuine transaction IDs concurrently in the background.
        scope.launch(Dispatchers.IO) {
            val dnsWarm = async { runCatching { Http.prewarmDns() } }
            val txWarm = async { runCatching { txIdProvider.ensureInitialized(allowBrowserFallback = false) } }
            val manifestWarm = async {
                if (endpointRegistry.needsLaunchSync()) {
                    runCatching { endpointRegistry.refreshFromWebBundles(force = false, allowBrowserFallback = false) }
                }
            }
            dnsWarm.await()
            txWarm.await()
            manifestWarm.await()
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
                        userScoped.forEach { it.onUserChanged(handle) }
                        if (identity.isEmpty()) {
                            scope.launch(Dispatchers.IO) { repository.clearAllDiskCaches() }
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
