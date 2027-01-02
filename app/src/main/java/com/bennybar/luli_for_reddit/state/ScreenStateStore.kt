package com.bennybar.luli_for_reddit.state

import com.bennybar.luli_for_reddit.model.CommunitiesHubData
import com.bennybar.luli_for_reddit.model.ThreadConversation
import com.bennybar.luli_for_reddit.model.TrendItem
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.UniversalSearchSuggestions
import com.bennybar.luli_for_reddit.model.XList
import com.bennybar.luli_for_reddit.model.XUser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

import com.bennybar.luli_for_reddit.model.DmMessage
import com.bennybar.luli_for_reddit.model.TimelinePage

/** Saved vertical scroll anchor for any LazyColumn/LazyList. */
data class ScrollAnchor(
    val index: Int = 0,
    val offset: Int = 0,
) {
    val isAtTop: Boolean get() = index <= 0 && offset <= 0
}

/** In-memory profile metadata snapshot to eliminate 1-frame empty flashes on back navigation. */
data class ProfileSnapshot(
    val user: XUser,
    val following: Boolean,
    val fetchedAtMs: Long,
)

/** In-memory thread conversation & quotes snapshot for instant back restoration. */
data class ThreadSnapshot(
    val conversation: ThreadConversation,
    val quotes: List<Tweet> = emptyList(),
    val sortMode: String = "Relevance",
    val fetchedAtMs: Long = 0L,
)

/** In-memory per-query search side data (people header, People tab users, typeahead suggestions, tab feeds). */
data class SearchQuerySnapshot(
    val peopleHeader: List<XUser> = emptyList(),
    val peopleUsers: List<XUser> = emptyList(),
    val suggestions: UniversalSearchSuggestions = UniversalSearchSuggestions(),
    val suggestionsQuery: String = "",
    val tabPages: Map<String, TimelinePage> = emptyMap(),
)

/** In-memory DM conversation snapshot so returning from a contact profile restores messages instantly. */
data class DmThreadSnapshot(
    val messages: List<DmMessage> = emptyList(),
    val peer: XUser? = null,
    val fetchedAtMs: Long = 0L,
)

/**
 * Bounded LRU in-memory session state store scoped to the signed-in account ([UserScoped]).
 *
 * Paired with Compose `rememberSaveable` / `SaveableStateHolder`, this prevents:
 * - Scroll resets on `NavHost` push/pop and bottom/sub-tab switching
 * - 1-frame empty/spinner flashes that clamp `LazyListState` back to index 0
 * - Redundant GraphQL refetches when pressing Back from a tweet, profile, or community
 *
 * All entries are strictly bounded (LRU) and automatically cleared on account switch.
 */
class ScreenStateStore(
    private val maxScrollAnchors: Int = 128,
    private val maxProfiles: Int = 40,
    private val maxThreads: Int = 24,
    private val maxSearchQueries: Int = 24,
) : UserScoped {
    private val lock = Any()

    private val scrollAnchors = lruMap<String, ScrollAnchor>(maxScrollAnchors)
    private val profiles = lruMap<String, ProfileSnapshot>(maxProfiles)
    private val threads = lruMap<String, ThreadSnapshot>(maxThreads)
    private val searchQueries = lruMap<String, SearchQuerySnapshot>(maxSearchQueries)
    private val dmThreads = lruMap<String, DmThreadSnapshot>(24)

    private var cachedTrends: List<TrendItem> = emptyList()
    private var trendsFetchedAtMs: Long = 0L

    private var cachedLists: List<XList> = emptyList()
    private var listsFetchedAtMs: Long = 0L

    private var cachedCommunitiesHub: CommunitiesHubData = CommunitiesHubData()
    private var communitiesFetchedAtMs: Long = 0L
    private val communityMemberships = lruMap<String, Boolean>(128)
    private val _communityMembershipsFlow = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val communityMembershipsFlow: StateFlow<Map<String, Boolean>> = _communityMembershipsFlow.asStateFlow()

    private val listMemberships = lruMap<String, LinkedHashSet<String>>(128)
    private val _listMembershipsFlow = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    val listMembershipsFlow: StateFlow<Map<String, Set<String>>> = _listMembershipsFlow.asStateFlow()

    // ── Scroll anchors ───────────────────────────────────────────────────────────

    fun getScroll(key: String): ScrollAnchor? = synchronized(lock) {
        scrollAnchors[key]
    }

    fun saveScroll(key: String, index: Int, offset: Int) = synchronized(lock) {
        scrollAnchors[key] = ScrollAnchor(index.coerceAtLeast(0), offset.coerceAtLeast(0))
    }

    fun clearScroll(key: String) = synchronized(lock) {
        scrollAnchors.remove(key)
    }

    // ── Profiles ─────────────────────────────────────────────────────────────────

    fun getProfile(handle: String): ProfileSnapshot? = synchronized(lock) {
        val k = handle.trim().removePrefix("@").lowercase()
        if (k.isEmpty()) null else profiles[k]
    }

    fun putProfile(handle: String, user: XUser, following: Boolean, nowMs: Long = System.currentTimeMillis()) =
        synchronized(lock) {
            val k = handle.trim().removePrefix("@").lowercase()
            if (k.isNotEmpty()) {
                profiles[k] = ProfileSnapshot(user = user, following = following, fetchedAtMs = nowMs)
            }
        }

    fun updateProfileFollowing(handle: String, following: Boolean) = synchronized(lock) {
        val k = handle.trim().removePrefix("@").lowercase()
        profiles[k]?.let { profiles[k] = it.copy(following = following) }
    }

    // ── Threads ──────────────────────────────────────────────────────────────────

    fun getThread(tweetId: String): ThreadSnapshot? = synchronized(lock) {
        if (tweetId.isBlank()) null else threads[tweetId]
    }

    fun putThread(
        tweetId: String,
        conversation: ThreadConversation,
        quotes: List<Tweet>? = null,
        sortMode: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) = synchronized(lock) {
        if (tweetId.isBlank()) return@synchronized
        val prev = threads[tweetId]
        threads[tweetId] = ThreadSnapshot(
            conversation = conversation,
            quotes = quotes ?: prev?.quotes.orEmpty(),
            sortMode = sortMode ?: prev?.sortMode ?: "Relevance",
            fetchedAtMs = nowMs,
        )
    }

    fun putThreadQuotes(tweetId: String, quotes: List<Tweet>) = synchronized(lock) {
        val prev = threads[tweetId] ?: return@synchronized
        threads[tweetId] = prev.copy(quotes = quotes)
    }

    fun invalidateThread(tweetId: String) = synchronized(lock) {
        if (tweetId.isNotBlank()) threads.remove(tweetId)
    }

    // ── Search side state (people header, People tab, suggestions) ───────────────

    fun getSearch(query: String): SearchQuerySnapshot? = synchronized(lock) {
        val k = query.trim().lowercase()
        if (k.isEmpty()) null else searchQueries[k]
    }

    fun updateSearch(query: String, transform: (SearchQuerySnapshot) -> SearchQuerySnapshot) = synchronized(lock) {
        val k = query.trim().lowercase()
        if (k.isEmpty()) return@synchronized
        val next = transform(searchQueries[k] ?: SearchQuerySnapshot())
        searchQueries[k] = next
    }

    // ── DM Conversations ─────────────────────────────────────────────────────────

    fun getDmThread(conversationId: String): DmThreadSnapshot? = synchronized(lock) {
        if (conversationId.isBlank()) null else dmThreads[conversationId]
    }

    fun putDmThread(
        conversationId: String,
        messages: List<DmMessage>,
        peer: XUser? = null,
        nowMs: Long = System.currentTimeMillis(),
    ) = synchronized(lock) {
        if (conversationId.isBlank()) return@synchronized
        val prev = dmThreads[conversationId]
        dmThreads[conversationId] = DmThreadSnapshot(
            messages = messages,
            peer = peer ?: prev?.peer,
            fetchedAtMs = nowMs,
        )
    }

    fun invalidateDmThread(conversationId: String) = synchronized(lock) {
        if (conversationId.isNotBlank()) dmThreads.remove(conversationId)
    }

    // ── Explore trends ───────────────────────────────────────────────────────────

    fun getTrends(): Pair<List<TrendItem>, Long> = synchronized(lock) {
        cachedTrends to trendsFetchedAtMs
    }

    fun putTrends(trends: List<TrendItem>, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        cachedTrends = trends
        trendsFetchedAtMs = nowMs
    }

    // ── Lists ────────────────────────────────────────────────────────────────────

    fun getLists(): Pair<List<XList>, Long> = synchronized(lock) {
        cachedLists to listsFetchedAtMs
    }

    fun putLists(lists: List<XList>, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        cachedLists = lists
        listsFetchedAtMs = nowMs
    }

    fun invalidateLists() = synchronized(lock) {
        listsFetchedAtMs = 0L
    }

    fun getListMemberships(userId: String): Set<String> = synchronized(lock) {
        listMemberships[userId]?.toSet().orEmpty()
    }

    fun setListMembership(userId: String, listId: String, isMember: Boolean) = synchronized(lock) {
        if (userId.isBlank() || listId.isBlank()) return@synchronized
        val set = listMemberships.getOrPut(userId) { LinkedHashSet() }
        if (isMember) set.add(listId) else set.remove(listId)
        _listMembershipsFlow.value = listMemberships.mapValues { it.value.toSet() }
    }

    // ── Communities hub ──────────────────────────────────────────────────────────

    fun getCommunitiesHub(): Pair<CommunitiesHubData, Long> = synchronized(lock) {
        cachedCommunitiesHub to communitiesFetchedAtMs
    }

    fun putCommunitiesHub(hub: CommunitiesHubData, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        cachedCommunitiesHub = hub
        communitiesFetchedAtMs = nowMs
    }

    fun getCommunityMemberships(): Map<String, Boolean> = synchronized(lock) {
        communityMemberships.toMap()
    }

    fun putCommunityMembership(communityId: String, joined: Boolean) = synchronized(lock) {
        if (communityId.isBlank()) return@synchronized
        communityMemberships[communityId] = joined
        _communityMembershipsFlow.value = communityMemberships.toMap()
    }

    // ── Account switch cleanup ───────────────────────────────────────────────────

    override fun onUserChanged(username: String) = synchronized(lock) {
        scrollAnchors.clear()
        profiles.clear()
        threads.clear()
        searchQueries.clear()
        dmThreads.clear()
        cachedTrends = emptyList()
        trendsFetchedAtMs = 0L
        cachedLists = emptyList()
        listsFetchedAtMs = 0L
        cachedCommunitiesHub = CommunitiesHubData()
        communitiesFetchedAtMs = 0L
        communityMemberships.clear()
        _communityMembershipsFlow.value = emptyMap()
        listMemberships.clear()
        _listMembershipsFlow.value = emptyMap()
    }

    private fun <K, V> lruMap(maxSize: Int): LinkedHashMap<K, V> =
        object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxSize
        }
}
