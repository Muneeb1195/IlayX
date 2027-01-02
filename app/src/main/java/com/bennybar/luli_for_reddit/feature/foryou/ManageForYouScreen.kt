package com.bennybar.luli_for_reddit.feature.foryou

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.nav.LocalNavigator

@Composable
fun ManageForYouScreen() {
    val nav = LocalNavigator.current
    var revision by remember { mutableIntStateOf(0) }
    var confirmReset by remember { mutableStateOf(false) }

    val topAuthors = remember(revision) {
        app.forYou.authorInterest.snapshot().entries.sortedByDescending { it.value }.take(20)
    }
    val topKeywords = remember(revision) {
        app.forYou.keywordInterest.snapshot().entries.sortedByDescending { it.value }.take(25)
    }
    val explicitAuthors = remember(revision) {
        app.forYou.explicit.value.authors.entries.sortedBy { it.key }
    }
    val explicitKeywords = remember(revision) {
        app.forYou.explicit.value.keywords.entries.sortedBy { it.key }
    }
    val hasAnySignals = explicitAuthors.isNotEmpty() ||
        explicitKeywords.isNotEmpty() ||
        topAuthors.isNotEmpty() ||
        topKeywords.isNotEmpty()

    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset Ilay Mix?") },
            text = {
                Text("This clears all on-device learned interests and explicit More/Less preferences for this account.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        app.forYou.clearLearned()
                        app.forYou.explicit.clear()
                        revision++
                        nav.showSnackbar("Cleared all on-device For You data")
                    },
                    modifier = Modifier.testTag("manage_foryou_confirm_reset"),
                ) {
                    Text("Reset all", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmReset = false },
                    modifier = Modifier.testTag("manage_foryou_cancel_reset"),
                ) {
                    Text("Cancel")
                }
            },
        )
    }

    Scaffold(
        topBar = {
            BloomTopBar(
                title = "Manage Ilay Mix",
                actions = {
                    if (hasAnySignals) {
                        IconButton(
                            onClick = { confirmReset = true },
                            modifier = Modifier.testTag("manage_foryou_reset_button"),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, "Reset all")
                        }
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            item(key = "intro_card", contentType = "intro_card") {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("100% On-Device Ranking", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Ilay Mix learns solely on this device from your likes, replies, bookmarks, and reading time. Nothing is ever sent to any server.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (explicitAuthors.isNotEmpty()) {
                item(key = "hdr_explicit_authors", contentType = "section_header") {
                    Text(
                        "Explicit Accounts",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(
                    explicitAuthors,
                    key = { "exp_auth_${it.key}" },
                    contentType = { "explicit_row" },
                ) { (handle, pref) ->
                    ExplicitPrefRow(
                        label = "@$handle",
                        boosted = pref > 0,
                        removeDescription = "Remove preference for @$handle",
                        removeTag = "remove_explicit_author_$handle",
                        onRemove = {
                            app.forYou.explicit.setAuthor(handle, 0)
                            revision++
                        },
                    )
                }
            }

            if (explicitKeywords.isNotEmpty()) {
                item(key = "hdr_explicit_keywords", contentType = "section_header") {
                    Text(
                        "Explicit Topics",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(
                    explicitKeywords,
                    key = { "exp_kw_${it.key}" },
                    contentType = { "explicit_row" },
                ) { (kw, pref) ->
                    ExplicitPrefRow(
                        label = kw,
                        boosted = pref > 0,
                        removeDescription = "Remove preference for topic $kw",
                        removeTag = "remove_explicit_keyword_$kw",
                        onRemove = {
                            app.forYou.explicit.setKeyword(kw, 0)
                            revision++
                        },
                    )
                }
            }

            if (topAuthors.isNotEmpty()) {
                item(key = "hdr_learned_authors", contentType = "section_header") {
                    Text(
                        "Top Learned Accounts",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(
                    topAuthors,
                    key = { "auth_${it.key}" },
                    contentType = { "learned_row" },
                ) { (handle, score) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "@$handle",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("%.1f".format(score), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (topKeywords.isNotEmpty()) {
                item(key = "hdr_learned_keywords", contentType = "section_header") {
                    Text(
                        "Top Learned Topics",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                items(
                    topKeywords,
                    key = { "kw_${it.key}" },
                    contentType = { "learned_row" },
                ) { (kw, score) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                kw,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("%.1f".format(score), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (!hasAnySignals) {
                item(key = "empty_state", contentType = "empty_state") {
                    Text(
                        "No learned signals yet. Use Ilay for X normally and your interests will appear here.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExplicitPrefRow(
    label: String,
    boosted: Boolean,
    removeDescription: String,
    removeTag: String,
    onRemove: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = label,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (boosted) "More" else "Less",
                style = MaterialTheme.typography.labelMedium,
                color = if (boosted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag(removeTag),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = removeDescription,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
