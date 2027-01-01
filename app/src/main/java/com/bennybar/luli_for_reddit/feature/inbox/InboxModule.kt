package com.bennybar.luli_for_reddit.feature.inbox

import android.content.Intent
import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.state.UserScoped
import com.bennybar.luli_for_reddit.state.userScopedKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Owns X notifications (with pagination + unread tracking) + Direct Messages inbox state. */
class InboxModule(private val app: AppContainer) : UserScoped {
    @Volatile private var lastSeenKey = "x_inbox_last_seen_id"
    @Volatile private var lastSeenNotifId: String? = null

    private val _unreadCount = MutableStateFlow(0)
    val unreadCount: StateFlow<Int> = _unreadCount

    private val _notifications = MutableStateFlow<List<XNotification>>(emptyList())
    val notifications: StateFlow<List<XNotification>> = _notifications

    private val _mentions = MutableStateFlow<List<XNotification>>(emptyList())
    val mentions: StateFlow<List<XNotification>> = _mentions

    private val _verified = MutableStateFlow<List<XNotification>>(emptyList())
    val verified: StateFlow<List<XNotification>> = _verified

    private val _conversations = MutableStateFlow<List<DmConversation>>(emptyList())
    val conversations: StateFlow<List<DmConversation>> = _conversations

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading

    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore

    private val _error = MutableStateFlow<Throwable?>(null)
    val error: StateFlow<Throwable?> = _error

    private val cursors = ConcurrentHashMap<Int, String>()
    private val refreshGen = AtomicInteger(0)
    private val accountGen = AtomicInteger(0)

    private fun setCursor(tab: Int, cursor: String?) {
        if (cursor.isNullOrBlank()) cursors.remove(tab) else cursors[tab] = cursor
    }

    fun onAppStart() {
        InboxNotifications.syncSchedule(app.context, app.settings.value)
    }

    fun onAppResumed() {
        if (!app.session.isSignedIn) return
        app.scope.launch { refreshBadge() }
    }

    fun handleLaunchIntent(intent: Intent): Boolean {
        if (intent.getBooleanExtra(EXTRA_OPEN_INBOX, false)) {
            app.feed.openTab.value = 2
            return true
        }
        return false
    }

    fun canLoadMore(tab: Int): Boolean = tab in 0..2 && !cursors[tab].isNullOrBlank() && !_loadingMore.value && !_loading.value

    suspend fun refresh(tab: Int = 0) {
        if (!app.session.isSignedIn) return
        val myAcctGen = accountGen.get()
        val myGen = refreshGen.incrementAndGet()
        _loading.value = true
        _error.value = null
        try {
            when (tab) {
                0 -> {
                    val (raw, cursor) = app.repository.loadNotifications("all").getOrThrow()
                    if (accountGen.get() != myAcctGen || refreshGen.get() != myGen) return
                    val marked = markUnread(raw)
                    _notifications.value = marked
                    setCursor(0, cursor)
                    recomputeUnread()
                }
                1 -> {
                    val (raw, cursor) = app.repository.loadNotifications("mentions").getOrThrow()
                    if (accountGen.get() != myAcctGen || refreshGen.get() != myGen) return
                    _mentions.value = markUnread(raw)
                    setCursor(1, cursor)
                }
                2 -> {
                    val (raw, cursor) = app.repository.loadNotifications("verified").getOrThrow()
                    if (accountGen.get() != myAcctGen || refreshGen.get() != myGen) return
                    _verified.value = markUnread(raw)
                    setCursor(2, cursor)
                }
                3 -> {
                    val convos = app.repository.dmInbox()
                    if (accountGen.get() != myAcctGen || refreshGen.get() != myGen) return
                    _conversations.value = convos
                    recomputeUnread()
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            if (accountGen.get() == myAcctGen && refreshGen.get() == myGen) _error.value = e
        } finally {
            if (accountGen.get() == myAcctGen && refreshGen.get() == myGen) _loading.value = false
        }
    }

    suspend fun loadMore(tab: Int) {
        if (!app.session.isSignedIn || tab !in 0..2) return
        val cursor = cursors[tab]?.takeIf { it.isNotBlank() } ?: return
        if (_loadingMore.value || _loading.value) return
        val myAcctGen = accountGen.get()
        val myRefreshGen = refreshGen.get()
        _loadingMore.value = true
        try {
            val tabName = when (tab) {
                1 -> "mentions"
                2 -> "verified"
                else -> "all"
            }
            val (raw, nextCursor) = app.repository.loadNotifications(tabName, cursor).getOrThrow()
            if (accountGen.get() != myAcctGen || refreshGen.get() != myRefreshGen) return
            val targetFlow = when (tab) {
                1 -> _mentions
                2 -> _verified
                else -> _notifications
            }
            var addedCount = 0
            targetFlow.update { current ->
                val seenIds = current.mapTo(HashSet()) { it.id }
                val added = raw.filter { it.id !in seenIds }
                addedCount = added.size
                if (added.isNotEmpty()) current + added else current
            }
            setCursor(tab, if (addedCount == 0) null else nextCursor)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            // Keep existing items; next scroll or refresh can retry
        } finally {
            if (accountGen.get() == myAcctGen) _loadingMore.value = false
        }
    }

    suspend fun refreshBadge() {
        val myAcctGen = accountGen.get()
        runCatchingCancellable {
            val (raw, cursor) = app.repository.loadNotifications("all").getOrThrow()
            if (accountGen.get() != myAcctGen) return@runCatchingCancellable
            _notifications.value = markUnread(raw)
            setCursor(0, cursor)
        }
        runCatchingCancellable {
            val convos = app.repository.dmInbox()
            if (accountGen.get() != myAcctGen) return@runCatchingCancellable
            _conversations.value = convos
        }
        if (accountGen.get() == myAcctGen) {
            recomputeUnread()
        }
    }

    fun markConversationRead(conversationId: String) {
        val current = _conversations.value
        if (current.none { it.id == conversationId && it.unread }) return
        _conversations.value = current.map { convo ->
            if (convo.id == conversationId) convo.copy(isUnread = false) else convo
        }
        recomputeUnread()
    }

    fun clearBadge() {
        val newest = _notifications.value.firstOrNull()?.id
        if (!newest.isNullOrBlank()) {
            lastSeenNotifId = newest
            app.prefs.setString(lastSeenKey, newest)
        }
        _notifications.value = _notifications.value.map { it.copy(isUnread = false) }
        recomputeUnread()
    }

    private fun markUnread(items: List<XNotification>): List<XNotification> {
        val seen = lastSeenNotifId
        if (seen.isNullOrBlank()) return items
        var foundSeen = false
        return items.map { item ->
            if (item.id == seen) foundSeen = true
            item.copy(isUnread = !foundSeen)
        }
    }

    private fun recomputeUnread() {
        val notifUnread = _notifications.value.count { it.unread }
        val dmUnread = _conversations.value.count { it.unread }
        _unreadCount.value = notifUnread + dmUnread
    }

    override fun onUserChanged(username: String) {
        accountGen.incrementAndGet()
        refreshGen.incrementAndGet()
        lastSeenKey = userScopedKey(app.prefs, username, "x_inbox_last_seen_id")
        lastSeenNotifId = app.prefs.getString(lastSeenKey)
        _unreadCount.value = 0
        _notifications.value = emptyList()
        _mentions.value = emptyList()
        _verified.value = emptyList()
        _conversations.value = emptyList()
        cursors.clear()
        _loading.value = false
        _loadingMore.value = false
        _error.value = null
    }

    companion object {
        const val EXTRA_OPEN_INBOX = "com.bennybar.ilay_x.OPEN_INBOX"
    }
}
