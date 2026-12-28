package com.bennybar.luli_for_reddit.feature.inbox

import android.content.Intent
import com.bennybar.luli_for_reddit.AppContainer
import com.bennybar.luli_for_reddit.model.DmConversation
import com.bennybar.luli_for_reddit.model.XNotification
import com.bennybar.luli_for_reddit.state.UserScoped
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Owns X notifications + Direct Messages inbox state and background polling lifecycle. */
class InboxModule(private val app: AppContainer) : UserScoped {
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

    private val _error = MutableStateFlow<Throwable?>(null)
    val error: StateFlow<Throwable?> = _error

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

    suspend fun refresh(tab: Int = 0) {
        if (!app.session.isSignedIn) return
        _loading.value = true
        _error.value = null
        try {
            when (tab) {
                0 -> {
                    val items = app.repository.notifications("all")
                    _notifications.value = items
                    _unreadCount.value = items.count { it.unread }
                }
                1 -> _mentions.value = app.repository.notifications("mentions")
                2 -> _verified.value = app.repository.notifications("verified")
                3 -> _conversations.value = app.repository.dmInbox()
            }
        } catch (e: Throwable) {
            _error.value = e
        } finally {
            _loading.value = false
        }
    }

    suspend fun refreshBadge() {
        runCatching {
            val items = app.repository.notifications("all")
            _notifications.value = items
            _unreadCount.value = items.count { it.unread }
        }
    }

    fun clearBadge() {
        _unreadCount.value = 0
    }

    override fun onUserChanged(username: String) {
        _unreadCount.value = 0
        _notifications.value = emptyList()
        _mentions.value = emptyList()
        _verified.value = emptyList()
        _conversations.value = emptyList()
        _error.value = null
    }

    companion object {
        const val EXTRA_OPEN_INBOX = "com.bennybar.ilay_x.OPEN_INBOX"
    }
}
