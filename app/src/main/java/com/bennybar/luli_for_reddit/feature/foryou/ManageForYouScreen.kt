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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.feature.feed.BloomTopBar
import com.bennybar.luli_for_reddit.nav.LocalNavigator

@Composable
fun ManageForYouScreen() {
    val nav = LocalNavigator.current
    var revision by remember { mutableIntStateOf(0) }

    val topAuthors = remember(revision) {
        app.forYou.authorInterest.snapshot().entries.sortedByDescending { it.value }.take(20)
    }
    val topKeywords = remember(revision) {
        app.forYou.keywordInterest.snapshot().entries.sortedByDescending { it.value }.take(25)
    }
    val explicitAuthors = remember(revision) {
        app.forYou.explicit.value.authors.entries.toList()
    }

    Scaffold(
        topBar = {
            BloomTopBar(
                title = "Manage Ilay Mix",
                actions = {
                    IconButton(onClick = {
                        app.forYou.clearLearned()
                        app.forYou.explicit.clear()
                        revision++
                        nav.showSnackbar("Cleared all on-device For You data")
                    }) {
                        Icon(Icons.Rounded.DeleteSweep, "Reset all")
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
            item {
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
                item {
                    Text("Explicit Preferences", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                items(explicitAuthors, key = { "exp_${it.key}" }) { (handle, pref) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("@$handle", fontWeight = FontWeight.Medium)
                            Text(if (pref > 0) "More" else "Less", color = if (pref > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            if (topAuthors.isNotEmpty()) {
                item {
                    Text("Top Learned Accounts", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                items(topAuthors, key = { "auth_${it.key}" }) { (handle, score) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("@$handle")
                            Text("%.1f".format(score), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (topKeywords.isNotEmpty()) {
                item {
                    Text("Top Learned Topics", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                }
                items(topKeywords, key = { "kw_${it.key}" }) { (kw, score) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(kw)
                            Text("%.1f".format(score), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            if (explicitAuthors.isEmpty() && topAuthors.isEmpty() && topKeywords.isEmpty()) {
                item {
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
