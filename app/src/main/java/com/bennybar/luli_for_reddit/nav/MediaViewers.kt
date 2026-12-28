package com.bennybar.luli_for_reddit.nav

import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Full-screen media viewers drawn over the current screen. */
@Serializable
sealed interface MediaViewer {
    @Serializable data class Image(
        val url: String,
        val title: String? = null,
        val thumb: String? = null,
        val from: List<Float> = emptyList(),
        val source: String? = null,
        val aspect: Float = 0f,
    ) : MediaViewer

    @Serializable data class Gallery(
        val urls: List<String>,
        val widths: List<Int> = emptyList(),
        val heights: List<Int> = emptyList(),
        val title: String? = null,
        val initialIndex: Int = 0,
        val source: String? = null,
    ) : MediaViewer

    @Serializable data class Video(
        val url: String,
        val title: String? = null,
        val downloadUrl: String? = null,
        val externalUrl: String? = null,
        val gif: Boolean = false,
        val source: String? = null,
        val aspect: Float = 0f,
        val thumb: String? = null,
    ) : MediaViewer
}

class ViewerStack(restored: List<MediaViewer> = emptyList()) {
    class Entry(val viewer: MediaViewer, val id: Long, visible: Boolean) {
        val visibility = MutableTransitionState(visible).apply { targetState = true }
        val closing get() = !visibility.targetState
        var back by mutableFloatStateOf(0f)
    }

    private var nextId = 0L
    val entries = mutableStateListOf<Entry>().apply { restored.forEach { add(Entry(it, nextId++, visible = true)) } }
    val isOpen get() = entries.any { !it.closing }

    fun open(viewer: MediaViewer, visible: Boolean = false) {
        entries += Entry(viewer, nextId++, visible)
    }

    fun closeTop(): Boolean {
        val top = entries.lastOrNull { !it.closing } ?: return false
        top.visibility.targetState = false
        return true
    }

    fun clear() = entries.clear()

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val Saver: Saver<ViewerStack, Any> = listSaver(
            save = { s -> s.entries.filter { !it.closing }.map { json.encodeToString(MediaViewer.serializer(), it.viewer) } },
            restore = { list -> ViewerStack(list.mapNotNull { runCatching { json.decodeFromString(MediaViewer.serializer(), it) }.getOrNull() }) },
        )
    }
}
