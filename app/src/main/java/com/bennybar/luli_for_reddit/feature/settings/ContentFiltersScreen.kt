package com.bennybar.luli_for_reddit.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar

/** Manage muted keywords, muted @accounts, blocked @accounts, muted #hashtags, and promoted-post filtering. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ContentFiltersScreen() {
    val filters by app.contentFilters.state.collectAsStateWithLifecycle()
    val settings by app.settings.state.collectAsStateWithLifecycle()

    var wordInput by remember { mutableStateOf("") }
    var accountInput by remember { mutableStateOf("") }
    var blockedInput by remember { mutableStateOf("") }
    var hashtagInput by remember { mutableStateOf("") }

    Scaffold(topBar = { BloomTopBar("Content Filters") }) { pad ->
        Box(
            modifier = Modifier.fillMaxSize().padding(pad),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
            ) {
            item(key = "hide_promoted") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Hide promoted posts", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                "Filter sponsored ad entries out of X timelines",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.hidePromoted,
                            onCheckedChange = { v -> app.settings.update { copy(hidePromoted = v) } },
                            modifier = Modifier.testTag("filter_hide_promoted_switch"),
                        )
                    }
                }
            }

            item(key = "muted_words") {
                FilterChipSection(
                    title = "Muted words",
                    placeholder = "Add keyword to mute…",
                    input = wordInput,
                    onInputChange = { wordInput = it },
                    items = filters.mutedWords,
                    onAdd = {
                        app.contentFilters.muteWord(wordInput)
                        wordInput = ""
                    },
                    onRemove = { app.contentFilters.unmuteWord(it) },
                )
            }

            item(key = "muted_accounts") {
                FilterChipSection(
                    title = "Muted @accounts",
                    placeholder = "Add handle (e.g. spamaccount)…",
                    input = accountInput,
                    onInputChange = { accountInput = it },
                    items = filters.mutedAccounts.map { "@$it" },
                    onAdd = {
                        app.contentFilters.muteAccount(accountInput)
                        accountInput = ""
                    },
                    onRemove = { app.contentFilters.unmuteAccount(it.removePrefix("@")) },
                )
            }

            item(key = "blocked_accounts") {
                FilterChipSection(
                    title = "Blocked @accounts",
                    placeholder = "Add handle to block locally…",
                    input = blockedInput,
                    onInputChange = { blockedInput = it },
                    items = filters.blockedHandles.map { "@$it" },
                    onAdd = {
                        app.contentFilters.add("blocked", blockedInput)
                        blockedInput = ""
                    },
                    onRemove = { app.contentFilters.remove("blocked", it.removePrefix("@")) },
                )
            }

            item(key = "muted_hashtags") {
                FilterChipSection(
                    title = "Muted #hashtags",
                    placeholder = "Add hashtag…",
                    input = hashtagInput,
                    onInputChange = { hashtagInput = it },
                    items = filters.mutedHashtags.map { "#$it" },
                    onAdd = {
                        app.contentFilters.muteHashtag(hashtagInput)
                        hashtagInput = ""
                    },
                    onRemove = { app.contentFilters.unmuteHashtag(it.removePrefix("#")) },
                )
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterChipSection(
    title: String,
    placeholder: String,
    input: String,
    onInputChange: (String) -> Unit,
    items: List<String>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
) {
    val slug = remember(title) { title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_') }
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    placeholder = { Text(placeholder) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (input.isNotBlank()) onAdd() }),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f).testTag("filter_input_$slug"),
                )
                IconButton(
                    enabled = input.isNotBlank(),
                    onClick = onAdd,
                    modifier = Modifier.testTag("filter_add_$slug"),
                ) {
                    Icon(Icons.Rounded.Add, "Add to $title")
                }
            }
            if (items.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items.forEach { item ->
                        InputChip(
                            selected = false,
                            onClick = { onRemove(item) },
                            label = { Text(item) },
                            trailingIcon = { Icon(Icons.Rounded.Close, "Remove $item", Modifier.size(16.dp)) },
                        )
                    }
                }
            }
        }
    }
}
