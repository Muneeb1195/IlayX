package com.bennybar.luli_for_reddit.feature.feed

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.net.runCatchingCancellable
import com.bennybar.luli_for_reddit.model.SearchTab
import com.bennybar.luli_for_reddit.model.TimelinePage
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.model.UniversalSearchSuggestions
import com.bennybar.luli_for_reddit.model.XUser
import com.bennybar.luli_for_reddit.nav.LocalNavigator
import com.bennybar.luli_for_reddit.nav.LocalScreenTransition
import com.bennybar.luli_for_reddit.ui.ErrorView
import com.bennybar.luli_for_reddit.ui.rememberPersistentLazyListState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(initialQuery: String = "", fromHandle: String? = null) {
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val savedSearches by app.savedSearches.items.collectAsStateWithLifecycle()
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current

    val prefix = remember(fromHandle) {
        if (!fromHandle.isNullOrBlank()) "from:${fromHandle.removePrefix("@")} " else ""
    }
    val initialText = remember(initialQuery, prefix) {
        if (initialQuery.isNotBlank()) initialQuery else prefix
    }
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(text = initialText, selection = TextRange(initialText.length)))
    }
    var submittedQuery by rememberSaveable { mutableStateOf(initialQuery.trim()) }
    var activeTabName by rememberSaveable { mutableStateOf(SearchTab.TOP.name) }
    val activeTab = SearchTab.entries.firstOrNull { it.name == activeTabName } ?: SearchTab.TOP
    var hasAutoFocused by rememberSaveable { mutableStateOf(false) }
    var hasInitializedRouteQuery by rememberSaveable { mutableStateOf(false) }

    val cachedSide = remember(submittedQuery) {
        if (submittedQuery.isBlank()) null else app.screenState.getSearch(submittedQuery)
    }
    var suggestions by remember { mutableStateOf(cachedSide?.suggestions ?: UniversalSearchSuggestions()) }
    var suggestionsQuery by remember { mutableStateOf(cachedSide?.suggestionsQuery.orEmpty()) }
    var peopleHeader by remember(submittedQuery) { mutableStateOf(cachedSide?.peopleHeader.orEmpty()) }
    var users by remember(submittedQuery) { mutableStateOf(cachedSide?.peopleUsers.orEmpty()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Throwable?>(null) }
    var peopleJob by remember { mutableStateOf<Job?>(null) }
    var topHeaderJob by remember { mutableStateOf<Job?>(null) }

    val entryKey = LocalScreenTransition.current?.entryId ?: "search_default"
    val searchController = remember(submittedQuery, activeTab) {
        if (submittedQuery.isBlank() || activeTab == SearchTab.PEOPLE) null
        else app.feed.searchFeed(submittedQuery, activeTab)
    }

    // Keep accumulated search pages + pagination cursor in ScreenStateStore so returning from a tweet
    // restores all loaded results immediately without re-fetching even after background memory trims.
    androidx.compose.runtime.DisposableEffect(submittedQuery, activeTab) {
        val clean = submittedQuery.trim()
        if (clean.isNotEmpty() && activeTab != SearchTab.PEOPLE) {
            app.feed.pinSearchFeed(clean, activeTab)
        }
        onDispose {
            if (clean.isNotEmpty() && activeTab != SearchTab.PEOPLE) {
                app.feed.unpinSearchFeed(clean, activeTab)
            }
        }
    }

    LaunchedEffect(searchController, submittedQuery, activeTab) {
        val ctrl = searchController ?: return@LaunchedEffect
        val clean = submittedQuery.trim()
        if (clean.isEmpty()) return@LaunchedEffect
        ctrl.state.collect { feedState ->
            if (feedState.tweets.isNotEmpty()) {
                app.screenState.updateSearch(clean) { prev ->
                    prev.copy(
                        tabPages = prev.tabPages + (activeTab.name to TimelinePage(feedState.tweets, feedState.cursorBottom)),
                    )
                }
            }
        }
    }

    fun loadPeopleTab(clean: String, force: Boolean = false, isNewQuery: Boolean = false) {
        peopleJob?.cancel()
        val existing = app.screenState.getSearch(clean)?.peopleUsers.orEmpty()
        if (!force && existing.isNotEmpty()) {
            users = existing
            loading = false
            error = null
            return
        }
        peopleJob = scope.launch {
            loading = isNewQuery || users.isEmpty()
            error = null
            runCatchingCancellable { app.repository.searchPeople(clean) }
                .onSuccess { fresh ->
                    if (submittedQuery.equals(clean, ignoreCase = true)) {
                        users = fresh
                    }
                    app.screenState.updateSearch(clean) { it.copy(peopleUsers = fresh) }
                }
                .onFailure {
                    if (submittedQuery.equals(clean, ignoreCase = true) && users.isEmpty()) error = it
                }
            if (submittedQuery.equals(clean, ignoreCase = true)) {
                loading = false
            }
        }
    }

    fun loadTopPeopleHeader(clean: String) {
        topHeaderJob?.cancel()
        val cached = app.screenState.getSearch(clean)?.peopleHeader.orEmpty()
        if (cached.isNotEmpty()) {
            peopleHeader = cached
            return
        }
        if (suggestionsQuery.equals(clean, ignoreCase = true) && suggestions.users.isNotEmpty()) {
            val top3 = suggestions.users.take(3)
            peopleHeader = top3
            app.screenState.updateSearch(clean) { it.copy(peopleHeader = top3) }
            return
        }
        peopleHeader = emptyList()
        topHeaderJob = scope.launch {
            val fastUsers = runCatchingCancellable { app.repository.searchTypeahead(clean).users.take(3) }
                .getOrDefault(emptyList())
            if (submittedQuery.equals(clean, ignoreCase = true)) {
                peopleHeader = fastUsers
                if (fastUsers.isNotEmpty()) {
                    app.screenState.updateSearch(clean) { it.copy(peopleHeader = fastUsers) }
                }
            }
        }
    }

    fun executeSearch(q: String, tab: SearchTab = activeTab, forcePeople: Boolean = false) {
        val clean = q.trim()
        if (clean.isEmpty()) return
        focusManager.clearFocus()
        keyboard?.hide()
        val isNewQuery = !submittedQuery.equals(clean, ignoreCase = true)
        submittedQuery = clean
        activeTabName = tab.name
        if (tab == SearchTab.PEOPLE) {
            loadPeopleTab(clean, force = forcePeople, isNewQuery = isNewQuery)
        } else if (tab == SearchTab.TOP) {
            loadTopPeopleHeader(clean)
        } else {
            peopleHeader = emptyList()
        }
    }

    // Auto-focus & pop keyboard ONLY on fresh entry when opening empty Search (never when returning via Back).
    LaunchedEffect(Unit) {
        if (initialQuery.isBlank() && submittedQuery.isBlank() && !hasAutoFocused) {
            hasAutoFocused = true
            delay(120L)
            runCatching {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
    }

    // Live typeahead while typing
    LaunchedEffect(input.text) {
        val q = input.text.trim()
        if (q.length < 2 || q == submittedQuery) {
            if (q.isEmpty()) {
                suggestions = UniversalSearchSuggestions()
                suggestionsQuery = ""
            }
            return@LaunchedEffect
        }
        delay(220)
        runCatchingCancellable { app.repository.searchTypeahead(q) }
            .onSuccess {
                suggestions = it
                suggestionsQuery = q
                app.screenState.updateSearch(q) { prev ->
                    prev.copy(suggestions = it, suggestionsQuery = q)
                }
            }
    }

    // Only auto-execute route initialQuery once so returning via Back preserves the user's chosen tab.
    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank() && !hasInitializedRouteQuery) {
            hasInitializedRouteQuery = true
            executeSearch(initialQuery, activeTab)
        } else if (submittedQuery.isNotBlank()) {
            // Hydrate People/Top side data cleanly after background process recreation.
            if (activeTab == SearchTab.PEOPLE && users.isEmpty()) {
                loadPeopleTab(submittedQuery)
            } else if (activeTab == SearchTab.TOP && peopleHeader.isEmpty()) {
                loadTopPeopleHeader(submittedQuery)
            }
        }
    }

    Scaffold(
        topBar = {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = {
                        keyboard?.hide()
                        nav.pop()
                    }, modifier = Modifier.testTag("search_back")) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        placeholder = { Text(if (fromHandle != null) "Search @$fromHandle's posts" else "Search X") },
                        singleLine = true,
                        shape = RoundedCornerShape(28.dp),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .testTag("search_input"),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { executeSearch(input.text) }),
                        trailingIcon = {
                            if (input.text.isNotEmpty()) {
                                IconButton(onClick = {
                                    peopleJob?.cancel()
                                    topHeaderJob?.cancel()
                                    input = TextFieldValue("")
                                    submittedQuery = ""
                                    loading = false
                                    error = null
                                    suggestions = UniversalSearchSuggestions()
                                    suggestionsQuery = ""
                                    peopleHeader = emptyList()
                                    users = emptyList()
                                    runCatching {
                                        focusRequester.requestFocus()
                                        keyboard?.show()
                                    }
                                }) {
                                    Icon(Icons.Rounded.Close, "Clear query")
                                }
                            }
                        },
                    )
                    if (input.text.isNotBlank()) {
                        IconButton(
                            onClick = { executeSearch(input.text, activeTab) },
                            modifier = Modifier.testTag("search_submit_button"),
                        ) {
                            Icon(Icons.Rounded.Search, "Search")
                        }
                    }
                    if (submittedQuery.isNotBlank()) {
                        IconButton(
                            onClick = {
                                app.savedSearches.save(submittedQuery)
                                nav.showSnackbar("Saved search \"$submittedQuery\"")
                            },
                            modifier = Modifier.testTag("save_search_button"),
                        ) {
                            Icon(Icons.Rounded.BookmarkAdd, "Save search")
                        }
                    }
                }
                if (submittedQuery.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SearchTab.entries.forEach { tab ->
                            FilterChip(
                                selected = activeTab == tab,
                                onClick = { executeSearch(submittedQuery, tab) },
                                label = { Text(tab.label, maxLines = 1) },
                                modifier = Modifier.testTag("search_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }
            }
        },
    ) { pad ->
        when {
            submittedQuery.isBlank() -> {
                if (suggestions.users.isEmpty() && suggestions.topics.isEmpty() && savedSearches.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                        ExpressiveEmptyState(
                            icon = Icons.Rounded.Search,
                            title = if (fromHandle != null) "Search @$fromHandle" else "Search X",
                            subtitle = "Find posts, accounts, #hashtags, or use operators like from:handle.",
                        )
                    }
                } else {
                    val suggestionsListState = rememberLazyListState()
                    LazyColumn(
                        state = suggestionsListState,
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize().padding(pad),
                    ) {
                        if (suggestions.users.isNotEmpty()) {
                            item(key = "_hdr_accounts", contentType = "section_header") {
                                Text(
                                    "Accounts",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                            items(
                                suggestions.users,
                                key = { "u_${it.id}_${it.handle}" },
                                contentType = { "user_row" },
                            ) { user ->
                                UserRowCard(user) {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    nav.openUser(user)
                                }
                            }
                        }
                        if (suggestions.topics.isNotEmpty()) {
                            item(key = "_hdr_topics", contentType = "section_header") {
                                Text(
                                    "Topics",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                            items(
                                suggestions.topics,
                                key = { "t_$it" },
                                contentType = { "topic_row" },
                            ) { topic ->
                                ListItem(
                                    headlineContent = { Text(topic) },
                                    leadingContent = { Icon(Icons.Rounded.Search, null) },
                                    modifier = Modifier.clickable {
                                        input = TextFieldValue(topic, selection = TextRange(topic.length))
                                        executeSearch(topic)
                                    },
                                )
                            }
                        }
                        if (savedSearches.isNotEmpty()) {
                            item(key = "_hdr_saved", contentType = "section_header") {
                                Text(
                                    "Saved Searches",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                )
                            }
                            items(
                                savedSearches,
                                key = { "s_${it.key}" },
                                contentType = { "saved_search_row" },
                            ) { saved ->
                                ListItem(
                                    headlineContent = { Text(saved.query) },
                                    leadingContent = { Icon(Icons.Rounded.History, null) },
                                    trailingContent = {
                                        IconButton(onClick = {
                                            app.savedSearches.remove(saved)
                                            nav.showSnackbar("Removed saved search")
                                        }) {
                                            Icon(Icons.Rounded.Close, "Remove saved search")
                                        }
                                    },
                                    modifier = Modifier.clickable {
                                        input = TextFieldValue(saved.query, selection = TextRange(saved.query.length))
                                        executeSearch(saved.query)
                                    },
                                )
                            }
                        }
                    }
                }
            }

            loading && activeTab == SearchTab.PEOPLE -> Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }

            error != null && activeTab == SearchTab.PEOPLE -> ErrorView(
                error,
                Modifier.padding(pad),
                onRetry = { executeSearch(submittedQuery, activeTab, forcePeople = true) },
            )

            activeTab == SearchTab.PEOPLE -> {
                if (users.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.Center) {
                        Text("No matching accounts found.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    val peopleListState = key(entryKey, submittedQuery) {
                        rememberPersistentLazyListState(
                            key = "search:$entryKey:PEOPLE:${submittedQuery.lowercase()}",
                            itemCount = users.size,
                        )
                    }
                    LazyColumn(
                        state = peopleListState,
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize().padding(pad),
                    ) {
                        items(
                            users,
                            key = { "${it.id}_${it.handle}" },
                            contentType = { "user_row" },
                        ) { user ->
                            UserRowCard(user) { nav.openUser(user) }
                        }
                    }
                }
            }

            searchController != null -> {
                val searchFeedState by searchController.state.collectAsStateWithLifecycle()
                val headerCount = if (activeTab == SearchTab.TOP && peopleHeader.isNotEmpty()) 1 else 0
                val searchListState = key(entryKey, submittedQuery, activeTab) {
                    rememberPersistentLazyListState(
                        key = "search:$entryKey:${activeTab.name}:${submittedQuery.lowercase()}",
                        itemCount = searchFeedState.tweets.size + headerCount,
                    )
                }
                TweetListView(
                    controller = searchController,
                    listState = searchListState,
                    modifier = Modifier.padding(pad),
                    emptyMessage = "No posts found for \"$submittedQuery\".",
                    header = if (activeTab == SearchTab.TOP && peopleHeader.isNotEmpty()) {
                        {
                            Column(
                                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    "People",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 4.dp),
                                )
                                peopleHeader.forEach { person ->
                                    UserRowCard(person) { nav.openUser(person) }
                                }
                            }
                        }
                    } else null,
                )
            }
        }
    }
}

@Composable
fun UserRowCard(user: XUser, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("user_row_${user.handle}"),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            XAvatar(user, size = 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        user.displayName.ifBlank { user.handle },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    VerifiedBadge(user.verifiedType, user.isProtected)
                }
                Text("@${user.handle}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                if (user.bio.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(user.bio, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
