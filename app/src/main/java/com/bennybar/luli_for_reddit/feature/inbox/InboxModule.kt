package com.bennybar.luli_for_reddit.feature.inbox

import android.content.Intent
import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.state.UserScoped
import com.bennybar.luli_for_reddit.state.userScopedKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Owns X notifications (with pagination + unread tracking) + Direct Messages inbox state. */
class InboxModule(private val app: AppContainer) : UserScoped {
    private var lastSeenKey = "x_inbox_last_seen_id"
    private var lastSeenNotifId: String? = null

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

    private val cursors = HashMap<Int, String?>()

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
        _loading.value = true
        _error.value = null
        try {
            when (tab) {
                0 -> {
                    val (raw, cursor) = app.repository.loadNotifications("all").getOrThrow()
                    val marked = markUnread(raw)
                    _notifications.value = marked
                    cursors[0] = cursor
                    recomputeUnread()
                }
                1 -> {
                    val (raw, cursor) = app.repository.loadNotifications("mentions").getOrThrow()
                    _mentions.value = markUnread(raw)
                    cursors[1] = cursor
                }
                2 -> {
                    val (raw, cursor) = app.repository.loadNotifications("verified").getOrThrow()
                    _verified.value = markUnread(raw)
                    cursors[2] = cursor
                }
                3 -> {
                    _conversations.value = app.repository.dmInbox()
                    recomputeUnread()
                }
            }
        } catch (e: Throwable) {
            _error.value = e
        } finally {
            _loading.value = false
        }
    }

    suspend fun loadMore(tab: Int) {
        if (!app.session.isSignedIn || tab !in 0..2) return
        val cursor = cursors[tab]?.takeIf { it.isNotBlank() } ?: return
        if (_loadingMore.value || _loading.value) return
        _loadingMore.value = true
        try {
            val tabName = when (tab) {
                1 -> "mentions"
                2 -> "verified"
                else -> "all"
            }
            val (raw, nextCursor) = app.repository.loadNotifications(tabName, cursor).getOrThrow()
            val targetFlow = when (tab) {
                1 -> _mentions
                2 -> _verified
                else -> _notifications
            }
            val seenIds = targetFlow.value.mapTo(HashSet()) { it.id }
            val added = raw.filter { it.id !in seenIds }
            if (added.isNotEmpty()) targetFlow.value = targetFlow.value + added
            cursors[tab] = if (added.isEmpty()) null else nextCursor
        } catch (_: Throwable) {
            // Keep existing items; next scroll or refresh can retry
        } finally {
            _loadingMore.value = false
        }
    }

    suspend fun refreshBadge() {
        runCatching {
            val (raw, cursor) = app.repository.loadNotifications("all").getOrThrow()
            _notifications.value = markUnread(raw)
            cursors[0] = cursor
            recomputeUnread()
        }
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
        lastSeenKey = userScopedKey(app.prefs, username, "x_inbox_last_seen_id")
        lastSeenNotifId = app.prefs.getString(lastSeenKey)
        _unreadCount.value = 0
        _notifications.value = emptyList()
        _mentions.value = emptyList()
        _verified.value = emptyList()
        _conversations.value = emptyList()
        cursors.clear()
        _error.value = null
    }

    companion object {
        const val EXTRA_OPEN_INBOX = "com.bennybar.ilay_x.OPEN_INBOX"
    }
}
