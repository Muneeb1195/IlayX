package com.bennybar.luli_for_reddit.nav

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.isTcoLink
import com.bennybar.luli_for_reddit.core.resolveAndCleanUrl
import com.bennybar.luli_for_reddit.core.routeForXUrl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LinkActionsBottomSheet(
    initialCleanUrl: String,
    navigator: AppNavigator,
    onDismiss: () -> Unit,
) {
    var resolvedUrl by remember(initialCleanUrl) { mutableStateOf(initialCleanUrl) }
    var resolving by remember(initialCleanUrl) { mutableStateOf(isTcoLink(initialCleanUrl)) }

    LaunchedEffect(initialCleanUrl) {
        if (isTcoLink(initialCleanUrl)) {
            resolving = true
            val unwrapped = resolveAndCleanUrl(initialCleanUrl)
            if (unwrapped.isNotBlank() && XDeepLinks.isSafeExternalUrl(unwrapped)) {
                resolvedUrl = unwrapped
            }
            resolving = false
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            val host = LinkUtils.extractHost(resolvedUrl)
            if (host.isNotBlank()) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = host,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (resolving) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    }
                }
            }
            Text(
                text = resolvedUrl,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )
            ListItem(
                headlineContent = { Text("Open in app") },
                leadingContent = { Icon(Icons.Rounded.OpenInBrowser, contentDescription = null) },
                modifier = Modifier
                    .clickable {
                        onDismiss()
                        val target = resolvedUrl
                        val uri = runCatching { Uri.parse(target) }.getOrNull()
                        val route = uri?.let { routeForXUrl(it) }
                        if (route != null) navigator.push(route) else navigator.openInAppBrowser(target)
                    }
                    .testTag("link_action_open_in_app"),
            )
            ListItem(
                headlineContent = { Text("Open in external browser") },
                leadingContent = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
                modifier = Modifier
                    .clickable {
                        onDismiss()
                        navigator.openExternal(resolvedUrl)
                    }
                    .testTag("link_action_open_external"),
            )
            ListItem(
                headlineContent = { Text("Copy link") },
                leadingContent = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                modifier = Modifier
                    .clickable {
                        onDismiss()
                        navigator.copyToClipboard(resolvedUrl, "Link copied")
                    }
                    .testTag("link_action_copy"),
            )
            ListItem(
                headlineContent = { Text("Share link") },
                leadingContent = { Icon(Icons.Rounded.Share, contentDescription = null) },
                modifier = Modifier
                    .clickable {
                        onDismiss()
                        navigator.share(resolvedUrl)
                    }
                    .testTag("link_action_share"),
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}
