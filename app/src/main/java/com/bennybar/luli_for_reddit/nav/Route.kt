package com.bennybar.luli_for_reddit.nav

import com.bennybar.luli_for_reddit.core.XConstants
import kotlinx.serialization.Serializable

/** Every screen in Ilay for X — type-safe Navigation Compose keys. */
@Serializable
sealed interface Route {
    @Serializable data object Login : Route
    @Serializable data class WebLogin(val clearFirst: Boolean = false, val startOnImport: Boolean = false) : Route
    @Serializable data object Home : Route

    /** Full threaded Tweet detail view (ancestors + focal post + replies/quotes). */
    @Serializable data class Thread(val tweetId: String, val authorHandle: String = "") : Route

    /** Dedicated distraction-free X Articles reader. */
    @Serializable data class Article(val tweetId: String, val title: String = "") : Route

    /** Composer for new post, reply, quote, or community post. */
    @Serializable data class Compose(
        val replyToTweetId: String? = null,
        val replyToHandle: String? = null,
        val quoteTweetId: String? = null,
        val quoteTweetUrl: String? = null,
        val quotePreviewText: String? = null,
        val communityId: String? = null,
        val communityName: String? = null,
        val draftKey: String? = null,
    ) : Route

    /** X User Profile screen (`@handle`) and Following / Followers directory. */
    @Serializable data class User(val handle: String) : Route
    @Serializable data class FollowList(
        val userId: String,
        val handle: String,
        val displayName: String = "",
        val initialTab: Int = 0,
    ) : Route

    /** Universal X Search (Top / Latest / People / Media) with optional initial query or profile scope. */
    @Serializable data class Search(val query: String = "", val fromHandle: String? = null) : Route

    /** X Lists directory and single List feed. */
    @Serializable data object Lists : Route
    @Serializable data class ListFeed(val listId: String, val listName: String) : Route

    /** X Communities directory and single Community feed. */
    @Serializable data object Communities : Route
    @Serializable data class CommunityFeed(val communityId: String, val communityName: String) : Route

    /** Notifications & Direct Messages Inbox + individual DM chat thread. */
    @Serializable data class Inbox(val initialTab: Int = 0) : Route
    @Serializable data class DmThread(
        val conversationId: String,
        val title: String,
        val peerHandle: String = "",
    ) : Route

    /** Bookmarks, Reading History, Offline Read Later, Drafts, Daily Digest, AI Summaries, Browse Media. */
    @Serializable data object Bookmarks : Route
    @Serializable data object History : Route
    @Serializable data object Offline : Route
    @Serializable data object Drafts : Route
    @Serializable data object Digest : Route
    @Serializable data object Summaries : Route
    @Serializable data class MediaBrowser(val feedKey: String = "home_mix") : Route

    /** Settings & sub-screens. */
    @Serializable data object Settings : Route
    @Serializable data object ThemeColors : Route
    @Serializable data object ContentFilters : Route
    @Serializable data object ManageForYou : Route

    /** Signed-in X web utility (Account Settings & Code 326 verification unlock). */
    @Serializable data class XWeb(
        val url: String = XConstants.ACCOUNT_SETTINGS_URL,
        val title: String = "X Web",
    ) : Route
}
