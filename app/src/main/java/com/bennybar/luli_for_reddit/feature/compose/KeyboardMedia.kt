package com.bennybar.luli_for_reddit.feature.compose

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.TransferableContent
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed

/**
 * Lets Gboard / system keyboards insert GIFs and images directly into the Composer
 * (ported from Ilay for Reddit's `KeyboardMedia.kt`).
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.receiveKeyboardMedia(onUri: (Uri) -> Unit): Modifier = composed {
    val listener = remember(onUri) {
        ReceiveContentListener { transferable: TransferableContent ->
            if (!transferable.hasMediaType(MediaType.Image)) {
                transferable
            } else {
                transferable.consume { item ->
                    val uri = item.uri
                    if (uri != null) {
                        onUri(uri)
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
