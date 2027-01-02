package com.bennybar.luli_for_reddit.nav

import android.net.Uri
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
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.core.LinkUtils
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.isTcoLink
import com.bennybar.luli_for_reddit.core.resolveAndCleanUrl
import com.bennybar.luli_for_reddit.core.routeForXUrl
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.ui.Loading
import com.bennybar.luli_for_reddit.ui.rememberIlaySheetState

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

    val sheetState = rememberIlaySheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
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
                        Loading(Modifier.size(18.dp))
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
            MenuGroup {
                item(
                    title = "Open in app",
                    icon = Icons.Rounded.OpenInBrowser,
                    tag = "link_action_open_in_app",
                ) {
                    onDismiss()
                    val target = resolvedUrl
                    val uri = runCatching { Uri.parse(target) }.getOrNull()
                    val route = uri?.let { routeForXUrl(it) }
                    if (route != null) navigator.push(route) else navigator.openInAppBrowser(target)
                }
                item(
                    title = "Open in external browser",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    tag = "link_action_open_external",
                ) {
                    onDismiss()
                    navigator.openExternal(resolvedUrl)
                }
                item(
                    title = "Copy link",
                    icon = Icons.Rounded.ContentCopy,
                    tag = "link_action_copy",
                ) {
                    onDismiss()
                    navigator.copyToClipboard(resolvedUrl, "Link copied")
                }
                item(
                    title = "Share link",
                    icon = Icons.Rounded.Share,
                    tag = "link_action_share",
                ) {
                    onDismiss()
                    navigator.share(resolvedUrl)
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
