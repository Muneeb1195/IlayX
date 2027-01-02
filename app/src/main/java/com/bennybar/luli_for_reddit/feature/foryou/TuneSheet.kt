package com.bennybar.luli_for_reddit.feature.foryou

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.model.Tweet
import com.bennybar.luli_for_reddit.ui.Overlays
import kotlinx.coroutines.launch

/** Bottom sheet letting the user inspect why a post appeared and tune Ilay Mix locally. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
fun showTuneSheet(tweet: Tweet) {
    val nav = app.navigatorOrNull ?: return
    app.scope.launch {
        Overlays.show<Unit> { done ->
            ModalBottomSheet(onDismissRequest = { done(null) }) {
                val meta = remember(tweet.id) { app.forYou.metaFor(tweet.id) }
                val handle = tweet.author.handle.lowercase()
                var authorPref by remember { mutableIntStateOf(app.forYou.explicit.value.authors[handle] ?: 0) }
                val keywords = remember(tweet.text) { XKeywords.extract(tweet.text, limit = 8) }
                var kwPrefs by remember { mutableStateOf(app.forYou.explicit.value.keywords) }

                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Tune Ilay Mix", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (meta != null) {
                        Text(
                            buildString {
                                append(meta.reason)
                                if (meta.why.isNotEmpty()) {
                                    append(" · ")
                                    append(meta.why.joinToString(", "))
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    } else {
                        Text(
                            "Adjust how often @${tweet.author.handle} and these topics show up in your on-device Ilay Mix.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        if (authorPref > 0) {
                            FilledTonalButton(
                                onClick = {
                                    authorPref = 0
                                    app.forYou.explicit.setAuthor(handle, 0)
                                    nav.showSnackbar("Reset @${tweet.author.handle}")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("tune_author_more"),
                            ) {
                                Icon(Icons.Rounded.ThumbUp, null)
                                Text(
                                    " More from @${tweet.author.handle}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    authorPref = 1
                                    app.forYou.explicit.setAuthor(handle, 1)
                                    nav.showSnackbar("More from @${tweet.author.handle} in Ilay Mix")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("tune_author_more"),
                            ) {
                                Icon(Icons.Rounded.ThumbUp, null)
                                Text(" More", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        if (authorPref < 0) {
                            FilledTonalButton(
                                onClick = {
                                    authorPref = 0
                                    app.forYou.explicit.setAuthor(handle, 0)
                                    nav.showSnackbar("Reset @${tweet.author.handle}")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("tune_author_less"),
                            ) {
                                Icon(Icons.Rounded.ThumbDown, null)
                                Text(" Less", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        } else {
                            OutlinedButton(
                                onClick = {
                                    authorPref = -1
                                    app.forYou.explicit.setAuthor(handle, -1)
                                    nav.showSnackbar("Less from @${tweet.author.handle} in Ilay Mix")
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("tune_author_less"),
                            ) {
                                Icon(Icons.Rounded.ThumbDown, null)
                                Text(" Less", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    if (keywords.isNotEmpty()) {
                        Text(
                            "Topics (tap to boost, tap again to lower)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            keywords.forEach { kw ->
                                val state = kwPrefs[kw] ?: 0
                                FilterChip(
                                    selected = state != 0,
                                    onClick = {
                                        val next = when (state) {
                                            0 -> 1
                                            1 -> -1
                                            else -> 0
                                        }
                                        app.forYou.explicit.setKeyword(kw, next)
                                        kwPrefs = app.forYou.explicit.value.keywords
                                    },
                                    label = {
                                        Text(
                                            when (state) {
                                                1 -> "+ $kw"
                                                -1 -> "− $kw"
                                                else -> kw
                                            },
                                        )
                                    },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("tune_keyword_$kw"),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}
