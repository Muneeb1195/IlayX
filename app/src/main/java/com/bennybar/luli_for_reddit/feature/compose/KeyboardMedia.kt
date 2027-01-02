package com.bennybar.luli_for_reddit.feature.compose

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed

/** Only Android `content://` URIs from IMEs are accepted into the composer attachment list. */
internal fun isSafeKeyboardMediaScheme(scheme: String?): Boolean =
    scheme.equals("content", ignoreCase = true)

/**
 * Lets Gboard / system keyboards insert GIFs and images directly into the Composer.
 * Validates incoming URIs to `content://` and avoids listener churn via [rememberUpdatedState].
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.receiveKeyboardMedia(onUri: (Uri) -> Unit): Modifier = composed {
    val latestOnUri by rememberUpdatedState(onUri)
    val listener = remember {
        ReceiveContentListener { transferable: TransferableContent ->
            if (!transferable.hasMediaType(MediaType.Image)) {
                transferable
            } else {
                transferable.consume { item ->
                    val uri = item.uri
                    if (uri != null && isSafeKeyboardMediaScheme(uri.scheme)) {
                        latestOnUri(uri)
                        true
                    } else {
                        false
                    }
                }
            }
        }
    }
    this.contentReceiver(listener)
}
