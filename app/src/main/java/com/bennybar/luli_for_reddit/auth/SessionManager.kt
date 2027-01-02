package com.bennybar.luli_for_reddit.auth

import com.bennybar.luli_for_reddit.core.net.WebSessionCookies
import com.bennybar.luli_for_reddit.core.net.XClient
import com.bennybar.luli_for_reddit.core.net.XHiddenBrowser
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.core.storage.Prefs
import com.bennybar.luli_for_reddit.core.storage.SecureStore
import com.bennybar.luli_for_reddit.core.storage.XAccountSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The signed-in X session. */
data class AuthSession(
    val account: XAccountSession,
) {
    val username: String get() = account.handle
    val handle: String get() = account.handle
    val userId: String get() = account.userId
    val displayName: String get() = account.displayName
    val avatarUrl: String get() = account.avatarUrl
    val anonymous: Boolean get() = false
    val identity: String get() = account.handle.lowercase()
}

sealed interface SessionState {
    data object Loading : SessionState
    data object LoggedOut : SessionState
    data class LoggedIn(val session: AuthSession) : SessionState
}

/**
 * Owns the active X authentication state, multi-account switching, Keystore cold-start retry,
 * and synchronization with [XClient] and [WebSessionCookies].
 */
class SessionManager(
    private val store: SecureStore,
    private val repo: AuthRepository,
    private val xClient: XClient,
    private val hiddenBrowser: XHiddenBrowser,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    private val onSignedOut: (suspend () -> Unit)? = null,
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state

    private val _accountsVersion = MutableStateFlow(0)
    val accountsVersion: StateFlow<Int> = _accountsVersion

    @Volatile private var cachedAccounts: List<XAccountSession> = emptyList()

    private val lock = Mutex()

    val session: AuthSession? get() = (_state.value as? SessionState.LoggedIn)?.session
    val username: String get() = session?.username ?: ""
    val handle: String get() = username
    val account: XAccountSession? get() = session?.account
    val isSignedIn: Boolean get() = session != null

    val hasAccount: Boolean get() = prefs.getBool(HAS_ACCOUNT) ?: false
    private fun setHasAccount(v: Boolean) = prefs.setBool(HAS_ACCOUNT, v)

    private suspend fun refreshSavedAccountsCache() {
        cachedAccounts = runCatchingCancellable { store.accounts() }.getOrDefault(emptyList())
    }

    fun savedAccounts(): List<XAccountSession> = cachedAccounts

    /**
     * Lightweight resume check: skips redundant Keystore decryption and endpoint sync when a valid
     * session is already active, while still retrying if cold start saw a transient Keystore failure.
     */
    fun reloadIfNeeded() {
        if (_state.value is SessionState.LoggedIn) return
        reload()
    }

    fun reload() {
        scope.launch {
            lock.withLock {
                val prev = (_state.value as? SessionState.LoggedIn)?.session?.account
                val next = load()
                refreshSavedAccountsCache()
                _state.value = next
                val acct = (next as? SessionState.LoggedIn)?.session?.account
                if (acct == null || !acct.handle.equals(prev?.handle, ignoreCase = true)) {
                    xClient.setActiveAccount(acct)
                } else if (acct.cookieHeader != prev?.cookieHeader) {
                    xClient.refreshActiveCookies(acct)
                }
                if (acct != null && prev == null) {
                    xClient.registry.scheduleLaunchSync(acct.cookieHeader)
                    scope.launch(Dispatchers.IO) {
                        runCatchingCancellable { xClient.txIdProvider.ensureInitialized(acct.cookieHeader, allowBrowserFallback = true) }
                    }
                }
            }
        }
    }

    private suspend fun <T> readRetry(read: suspend () -> T?): T? {
        repeat(3) {
            runCatchingCancellable { read() }.getOrNull()?.let { return it }
            delay(150)
        }
        return runCatchingCancellable { read() }.getOrNull()
    }

    private suspend fun load(): SessionState {
        return try {
            val active = readRetry { store.activeAccount() }
            if (active == null) {
                try {
                    if (!store.hasActiveAccount()) setHasAccount(false)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) { /* transient keystore error */ }
                SessionState.LoggedOut
            } else {
                setHasAccount(true)
                SessionState.LoggedIn(AuthSession(active))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SessionState.LoggedOut
        }
    }

    init {
        xClient.setOnAccountCookiesUpdated { updated ->
            val cur = _state.value
            if (cur is SessionState.LoggedIn && cur.session.handle.equals(updated.handle, ignoreCase = true)) {
                _state.value = SessionState.LoggedIn(AuthSession(updated))
            }
        }
    }

    suspend fun loginWithWebSession(cookieHeader: String): XAccountSession {
        val verified = repo.completeWebLogin(cookieHeader)
        lock.withLock {
            store.saveActiveAccount(verified)
            xClient.setActiveAccount(verified)
            WebSessionCookies.loadIntoWebView(verified.cookieHeader)
            setHasAccount(true)
            refreshSavedAccountsCache()
            _state.value = SessionState.LoggedIn(AuthSession(verified))
            _accountsVersion.value++
            xClient.registry.scheduleLaunchSync(verified.cookieHeader)
            scope.launch(Dispatchers.IO) {
                runCatchingCancellable { xClient.txIdProvider.ensureInitialized(verified.cookieHeader, allowBrowserFallback = true) }
            }
        }
        return verified
    }

    suspend fun importCookies(rawHeader: String, authToken: String = "", ct0: String = ""): XAccountSession {
        val normalized = WebSessionCookies.normalizeImportedCookies(rawHeader, authToken, ct0)
        return loginWithWebSession(normalized)
    }

    suspend fun updateCurrentCookiesFromWebView() = lock.withLock {
        val latest = account ?: return@withLock
        val jarCookies = WebSessionCookies.readWebViewCookies()
        if (jarCookies.isBlank() || jarCookies == latest.cookieHeader) return@withLock
        val jarAuth = WebSessionCookies.cookieValue(jarCookies, "auth_token")
        val jarCt0 = WebSessionCookies.cookieValue(jarCookies, "ct0")
        if (jarAuth.isNullOrBlank() || jarCt0.isNullOrBlank()) return@withLock
        val jarTwid = WebSessionCookies.extractTwidUserId(jarCookies)
        if (!jarTwid.isNullOrBlank() && latest.userId.isNotBlank() && jarTwid != latest.userId) {
            return@withLock
        }
        val updated = latest.copy(cookieHeader = jarCookies, authToken = jarAuth, ct0 = jarCt0)
        store.updateAccountCookie(latest.handle, jarCookies)
        refreshSavedAccountsCache()
        xClient.refreshActiveCookies(updated)
        _state.value = SessionState.LoggedIn(AuthSession(updated))
    }

    suspend fun switchAccount(handle: String) = lock.withLock {
        if (handle.equals(session?.username, ignoreCase = true)) return@withLock
        val next = store.activateAccount(handle) ?: return@withLock
        hiddenBrowser.clearAccountState()
        xClient.setActiveAccount(next)
        WebSessionCookies.loadIntoWebView(next.cookieHeader)
        refreshSavedAccountsCache()
        _state.value = SessionState.LoggedIn(AuthSession(next))
        _accountsVersion.value++
    }

    suspend fun removeAccount(handle: String) = lock.withLock {
        store.removeAccountEntry(handle)
        if (!handle.equals(session?.username, ignoreCase = true)) {
            refreshSavedAccountsCache()
            _accountsVersion.value++
            return@withLock
        }
        val remaining = store.accounts()
        if (remaining.isEmpty()) {
            store.clearAccounts()
            WebSessionCookies.clearAll()
            hiddenBrowser.destroy()
            xClient.setActiveAccount(null)
            setHasAccount(false)
            runCatchingCancellable { onSignedOut?.invoke() }
            _state.value = SessionState.LoggedOut
        } else {
            val next = store.activateAccount(remaining.first().handle)
            if (next != null) {
                xClient.setActiveAccount(next)
                WebSessionCookies.loadIntoWebView(next.cookieHeader)
                _state.value = SessionState.LoggedIn(AuthSession(next))
            } else {
                xClient.setActiveAccount(null)
                setHasAccount(false)
                runCatchingCancellable { onSignedOut?.invoke() }
                _state.value = SessionState.LoggedOut
            }
        }
        refreshSavedAccountsCache()
        _accountsVersion.value++
    }

    suspend fun logout() = lock.withLock {
        store.clearAccounts()
        WebSessionCookies.clearAll()
        hiddenBrowser.destroy()
        xClient.setActiveAccount(null)
        setHasAccount(false)
        cachedAccounts = emptyList()
        runCatchingCancellable { onSignedOut?.invoke() }
        _state.value = SessionState.LoggedOut
        _accountsVersion.value++
    }

    suspend fun accounts(): List<String> = runCatchingCancellable { store.accountHandles() }.getOrDefault(emptyList())
    suspend fun accountSessions(): List<XAccountSession> = runCatchingCancellable { store.accounts() }.getOrDefault(emptyList())

    companion object {
        const val HAS_ACCOUNT = "has_x_account"
    }
}
