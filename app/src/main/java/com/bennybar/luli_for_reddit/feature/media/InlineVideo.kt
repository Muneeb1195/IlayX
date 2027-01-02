package com.bennybar.luli_for_reddit.feature.media

import com.bennybar.luli_for_reddit.ui.Loading
import androidx.media3.common.C
import androidx.media3.common.AudioAttributes
import android.content.Context
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.Analytics
import com.bennybar.luli_for_reddit.feature.home.LocalTabActive
import androidx.media3.common.PlaybackException
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import com.bennybar.luli_for_reddit.settings.Settings
import com.bennybar.luli_for_reddit.settings.autoplayAllowed
import com.bennybar.luli_for_reddit.settings.autoplayMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Whether the current network is unmetered (Wi-Fi), for Autoplay "On Wi-Fi
 * only". Compose state, so feeds recompose when it changes; true until known.
 */
object Unmetered {
    var now by mutableStateOf(true)
        private set
    private var watching = false

    fun watch(context: Context) {
        if (watching) return
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        fun of(caps: android.net.NetworkCapabilities?) = caps == null ||
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED)
        now = of(cm.getNetworkCapabilities(cm.activeNetwork))
        val registered = runCatching {
            cm.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                        now = of(caps)
                    }

                    override fun onLost(network: android.net.Network) {
                        now = of(cm.getNetworkCapabilities(cm.activeNetwork))
                    }
                },
                android.os.Handler(android.os.Looper.getMainLooper()),
            )
        }.isSuccess
        if (registered) watching = true
    }
}

/** Whether feed videos autoplay right now (Settings › Autoplay videos, and the network). */
fun autoplayNow(s: Settings) = autoplayAllowed(autoplayMode(s.autoplayMedia, s.autoplayWifiOnly), Unmetered.now)

/** True under a cover (e.g. an unrevealed NSFW blur): inline videos don't autoplay there. */
val LocalMediaCovered = compositionLocalOf { false }

/** A card counts as on screen (and may play) once this much of it is visible. */
internal const val INLINE_VIDEO_VISIBLE_THRESHOLD = 0.6f
internal const val INLINE_VIDEO_HYSTERESIS = 0.05f

/**
 * Pure, zero-allocation winner selector for inline feed video playback.
 * - Picks the most visible candidate above [visibleThreshold].
 * - Applies [hysteresis] to avoid jitter between equally visible adjacent videos.
 * - While [isFlinging] is true, defers starting or switching to a new decoder (preventing
 *   mid-fling ExoPlayer prepare/TextureView stalls), while still allowing an off-screen active
 *   card to stop immediately once its visibility drops to 0.
 */
internal fun <K> selectInlineVideoWinner(
    candidates: Map<K, Float>,
    currentActive: K?,
    isFlinging: Boolean,
    visibleThreshold: Float = INLINE_VIDEO_VISIBLE_THRESHOLD,
    hysteresis: Float = INLINE_VIDEO_HYSTERESIS,
): K? {
    val currentFraction = if (currentActive != null) candidates[currentActive] ?: 0f else 0f
    if (isFlinging) {
        return if (currentActive != null && currentFraction > 0f) currentActive else null
    }
    var bestKey: K? = null
    var bestFraction = -1f
    for ((key, fraction) in candidates) {
        if (fraction > visibleThreshold && fraction > bestFraction) {
            bestKey = key
            bestFraction = fraction
        }
    }
    if (currentActive != null &&
        bestKey != null &&
        currentFraction > visibleThreshold &&
        currentFraction >= bestFraction - hysteresis
    ) {
        return currentActive
    }
    return bestKey
}

/**
 * One ExoPlayer shared by every inline feed video. Each [InlineVideo] reports
 * how much of it is on screen; the most visible one past the threshold gets
 * the player, every other card shows its poster. One decoder for the whole
 * feed — instead of one per nearby card competing while scrolling, which is
 * what made long feeds stutter. Positions are remembered per URL, so a clip
 * scrolled away and back resumes where it was. Main thread only.
 */
class InlineVideoPool(private val context: Context) {
    private class Candidate(var url: String, var fraction: Float, var muted: Boolean, var page: String?, var silent: Boolean = false)

    private var player: ExoPlayer? = null
    private val candidates = LinkedHashMap<Any, Candidate>()
    private val visibilityMap = LinkedHashMap<Any, Float>()
    private var listScrolling = false
    private val positions = object : LinkedHashMap<String, Long>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 64
    }
    private var activeUrl: String? = null
    // The address actually playing: a fallback of [activeUrl]'s when Reddit refused it (#371).
    private var activeSrc: String? = null
    private var activeSilent: Boolean = false
    private var foreground = true

    /** A full-screen viewer is open over the feed (it stays composed beneath). */
    private var covered = false

    private val _active = MutableStateFlow<Any?>(null)

    /** The key of the card currently holding the player. */
    val active: StateFlow<Any?> = _active
    private val _firstFrame = MutableStateFlow(false)

    /** The active clip has drawn its first frame (until then the surface is blank). */
    val firstFrame: StateFlow<Boolean> = _firstFrame
    private val _videoSize = MutableStateFlow(VideoSize.UNKNOWN)
    val videoSize: StateFlow<VideoSize> = _videoSize
    private val _ready = MutableStateFlow(false)

    /** The active clip is prepared (the mute toggle shows from here). */
    val ready: StateFlow<Boolean> = _ready
    private val _failed = MutableStateFlow(false)

    /** The active clip can't be played here: its card goes back to the poster, with a play button. */
    val failed: StateFlow<Boolean> = _failed
    private val _ended = MutableStateFlow(false)

    /** The active non-looping clip finished playing and is paused on its final frame. */
    val ended: StateFlow<Boolean> = _ended

    init {
        // Pause with the app; resume the active clip on return.
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                foreground = false
                player?.pause()
            }

            override fun onStart(owner: LifecycleOwner) {
                foreground = true
                // Not under App lock's screen: [appUnlocked] resumes it.
                if (_active.value != null && !covered && !com.bennybar.luli_for_reddit.core.AppLock.locked && !_ended.value) player?.play()
            }
        })
        // Keep active player's repeat mode synced if the user toggles Settings › Loop videos.
        app.scope.launch(Dispatchers.Main.immediate) {
            app.settings.state.collect { s ->
                player?.repeatMode = resolveRepeatMode(activeSilent, s.loopVideos)
            }
        }
    }

    fun appUnlocked() {
        if (_active.value != null && !covered && !_ended.value) player?.play()
    }

    /** Pauses the feed clip while a media viewer covers it; resumes after. */
    fun setCovered(value: Boolean) {
        if (covered == value) return
        covered = value
        if (value) player?.pause() else if (foreground && _active.value != null && !_ended.value) player?.play()
    }

    fun replay(key: Any) {
        if (_active.value != key) return
        val pl = player ?: return
        _ended.value = false
        pl.seekTo(0L)
        pl.play()
    }

    /** Releases the pooled ExoPlayer decoder under memory pressure or sign-out; recreated on demand. */
    fun releasePlayer(clearPositions: Boolean = false) {
        val p = player ?: run {
            if (clearPositions) positions.clear()
            return
        }
        activeUrl?.let { url ->
            positions[url] = if (_ended.value || p.playbackState == Player.STATE_ENDED) 0L else p.currentPosition
        }
        if (clearPositions) positions.clear()
        sound(p, muted = true)
        p.stop()
        p.clearMediaItems()
        p.release()
        player = null
        _active.value = null
        activeUrl = null
        activeSrc = null
        activeSilent = false
        _ready.value = false
        _firstFrame.value = false
        _ended.value = false
        _failed.value = false
    }

    private fun player(): ExoPlayer = player ?: buildPlayer(context, audioFocus = false).also { p ->
        p.repeatMode = resolveRepeatMode(activeSilent, app.settings.value.loopVideos)
        p.volume = 0f
        p.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                _firstFrame.value = true
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                _videoSize.value = videoSize
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    _ready.value = true
                    _ended.value = false
                } else if (state == Player.STATE_ENDED) {
                    _ended.value = true
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Analytics.mediaError(p.currentMediaItem?.localConfiguration?.uri?.host, "video")
                // Reddit refused this address (#371): its next one for the same video.
                val url = activeUrl ?: return
                VideoFallbacks.next(url, activeSrc ?: url)?.let {
                    start(p, it, url)
                    return
                }
                // Nothing left to try: the poster again, rather than a spinner for good.
                _firstFrame.value = false
                _ready.value = false
                _ended.value = false
                _failed.value = true
            }
        })
        player = p
    }

    fun setListScrolling(scrolling: Boolean) {
        if (listScrolling == scrolling) return
        listScrolling = scrolling
        if (!scrolling) recompute()
    }

    fun report(key: Any, url: String, fraction: Float, muted: Boolean, page: String? = null, silent: Boolean = false) {
        val safeFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
        val c = candidates[key]
        if (c == null) {
            candidates[key] = Candidate(url, safeFraction, muted, page, silent)
            visibilityMap[key] = safeFraction
        } else {
            val muteChanged = c.muted != muted
            if (c.url == url && c.fraction == safeFraction && c.silent == silent && !muteChanged) return
            c.url = url
            c.fraction = safeFraction
            c.muted = muted
            c.silent = silent
            visibilityMap[key] = safeFraction
            if (muteChanged && _active.value == key) {
                player?.let { sound(it, muted) }
            }
        }
        recompute()
    }

    fun remove(key: Any) {
        visibilityMap.remove(key)
        if (candidates.remove(key) != null) recompute()
    }

    fun setMuted(key: Any, muted: Boolean) {
        candidates[key]?.muted = muted
        if (_active.value == key) player?.let { sound(it, muted) }
    }

    /**
     * Muted clips play silently alongside your music; one with sound takes
     * audio focus like any player (pauses for a call, stops other audio).
     */
    private fun sound(p: ExoPlayer, muted: Boolean) {
        p.volume = if (muted) 0f else 1f
        p.setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            !muted,
        )
    }

    /** Where the feed's clip for [url] is (or was left), for the full-screen viewer to continue. */
    fun position(url: String): Long? = if (url == activeUrl) {
        val p = player
        if (_ended.value || p?.playbackState == Player.STATE_ENDED) 0L else p?.currentPosition
    } else {
        positions[url]
    }

    fun attach(view: TextureView) = player().setVideoTextureView(view)
    fun detach(view: TextureView) {
        player?.clearVideoTextureView(view)
    }

    private fun recompute() {
        val current = _active.value
        val bestKey = selectInlineVideoWinner(
            candidates = visibilityMap,
            currentActive = current,
            isFlinging = listScrolling,
        )
        val best = bestKey?.let { candidates[it] }
        if (bestKey == current && best?.url == activeUrl) return

        val p = player
        activeUrl?.let { url ->
            p?.let {
                positions[url] = if (_ended.value || it.playbackState == Player.STATE_ENDED) 0L else it.currentPosition
            }
        }
        if (best == null) {
            _active.value = null
            activeUrl = null
            activeSilent = false
            _ready.value = false
            _firstFrame.value = false
            _ended.value = false
            _failed.value = false
            // Nothing on screen: release audio focus & free the decoder, keep the player for the next card.
            if (p != null) {
                sound(p, muted = true)
                p.stop()
                p.clearMediaItems()
            }
            return
        }
        val c = best
        val pl = player()
        _ready.value = false
        _firstFrame.value = false
        _ended.value = false
        _failed.value = false
        _videoSize.value = VideoSize.UNKNOWN
        activeUrl = c.url
        activeSilent = c.silent
        _active.value = bestKey
        pl.repeatMode = resolveRepeatMode(c.silent, app.settings.value.loopVideos)
        sound(pl, c.muted)
        start(pl, c.url, c.url)
    }

    private fun start(pl: ExoPlayer, src: String, url: String) {
        activeSrc = src
        _ended.value = false
        pl.repeatMode = resolveRepeatMode(activeSilent, app.settings.value.loopVideos)
        pl.setMediaItem(mediaItemFor(src), positions[url] ?: 0L)
        pl.prepare()
        pl.playWhenReady = foreground && !covered && !com.bennybar.luli_for_reddit.core.AppLock.locked
    }
}

/**
 * Feed video: autoplays (muted, unless Autoplay with sound) + looping while visible, pauses off-screen;
 * tap = viewer. The player is attached only once the card is mostly on
 * screen (not when it's built: the list composes cards ahead of the
 * viewport). Respects Settings › autoplay media.
 */
@Composable
internal fun InlineVideoImpl(url: String, height: Dp, onTap: () -> Unit, modifier: Modifier, poster: String?, page: String?, silent: Boolean = false) {
    val settings by remember { app.settings.state }.collectAsStateWithLifecycle()
    val covered = LocalMediaCovered.current
    val tabActive = LocalTabActive.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val screenResumed = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val canPlay = autoplayNow(settings) && !covered && tabActive && screenResumed
    val pool = remember { app.media.inlinePlayer }
    val key = remember { Any() }
    // Muted unless Settings › Autoplay with sound (re-syncs if user toggles the setting).
    var muted by remember(settings.autoplaySound) { mutableStateOf(!settings.autoplaySound) }
    val currentUrl by rememberUpdatedState(url)
    val isActive by remember(pool, key) {
        pool.active.map { it === key }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = pool.active.value === key)
    val listScrolling = LocalListScrolling.current
    LaunchedEffect(pool, listScrolling, canPlay) {
        if (!canPlay) return@LaunchedEffect
        snapshotFlow { listScrolling() }
            .distinctUntilChanged()
            .collect { scrolling -> pool.setListScrolling(scrolling) }
    }
    LaunchedEffect(muted, isActive) {
        if (isActive) pool.setMuted(key, muted)
    }
    // Only observe failure state when this card actually owns the shared ExoPlayer.
    val failed = if (isActive) {
        pool.failed.collectAsStateWithLifecycle().value
    } else {
        false
    }

    DisposableEffect(pool, key) { onDispose { pool.remove(key) } }
    LaunchedEffect(canPlay) { if (!canPlay) pool.remove(key) }

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clipToBounds()
            .clickable(role = Role.Button, onClickLabel = "Open video", onClick = onTap)
            .then(
                if (canPlay) {
                    Modifier.onGloballyPositioned { coords ->
                        val h = coords.size.height
                        val raw = if (h > 0 && coords.isAttached) coords.boundsInWindow().height / h else 0f
                        val visible = if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
                        // Quantized, so scrolling doesn't recompute on every pixel.
                        pool.report(key, currentUrl, (visible * 20).roundToInt() / 20f, muted, page, silent)
                    }
                } else Modifier,
            ),
    ) {
        // The poster stays underneath; the video fades in on top once it has a frame.
        ReliableThumbnail(
            primaryUrl = poster?.takeIf { it.isNotBlank() },
            videoFallbackUrl = currentUrl,
            contentDescription = null,
            usage = com.bennybar.luli_for_reddit.core.net.AdaptiveImageQualitySelector.Usage.FEED_CARD,
            dataSaver = settings.dataSaver,
            contentScale = ContentScale.Crop,
            isVideo = true,
            baseColor = Color.Black.copy(alpha = 0.08f),
            modifier = Modifier.fillMaxSize(),
        )
        if (!canPlay || failed) {
            Box(
                Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PlayArrow, "Play", Modifier.size(34.dp), tint = Color.White) }
        }
        if (isActive) {
            val firstFrame by pool.firstFrame.collectAsStateWithLifecycle()
            val ready by pool.ready.collectAsStateWithLifecycle()
            val ended by pool.ended.collectAsStateWithLifecycle()
            val size by pool.videoSize.collectAsStateWithLifecycle()
            val alphaState = animateFloatAsState(if (firstFrame) 1f else 0f, tween(150), label = "inlineFade")
            AndroidView(
                factory = { ctx -> TextureView(ctx).also(pool::attach) },
                onRelease = pool::detach,
                modifier = Modifier
                    .coverLayout(size)
                    .graphicsLayer { alpha = alphaState.value },
            )
            if (!firstFrame && !failed) {
                // White, as in the full-screen player (#272).
                Loading(Modifier.align(Alignment.Center).size(40.dp), color = Color.White)
            }
            if (ended && !failed) {
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .clickable(role = Role.Button, onClickLabel = "Replay video") { pool.replay(key) }
                        .testTag("inline_video_replay_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Replay, "Replay video", Modifier.size(28.dp), tint = Color.White)
                }
            }
            // Mute / unmute toggle; a GIF has no sound to turn on.
            if (ready && !silent) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .size(48.dp)
                        .clickable(
                            role = Role.Button,
                            onClickLabel = if (muted) "Unmute video" else "Mute video",
                        ) {
                            muted = !muted
                            pool.setMuted(key, muted)
                        }
                        .testTag("inline_video_mute_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                            .padding(7.dp),
                    ) {
                        Icon(
                            if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            if (muted) "Unmute" else "Mute",
                            Modifier.size(18.dp),
                            tint = Color.White,
                        )
                    }
                }
            }
        }
    }
}

/** Sizes the video to cover the slot (like BoxFit.cover), centred and cropped by the parent. */
private fun Modifier.coverLayout(video: VideoSize): Modifier = layout { measurable, constraints ->
    val cw = constraints.maxWidth
    val ch = constraints.maxHeight
    val aspect = safeVideoAspect(video.width, video.height, video.pixelWidthHeightRatio)
    val (w, h) = when {
        aspect <= 0f || cw == Constraints.Infinity || ch == Constraints.Infinity || cw <= 0 || ch <= 0 -> cw to ch
        cw.toFloat() / ch > aspect -> cw to (cw / aspect).roundToInt().coerceAtLeast(1)
        else -> (ch * aspect).roundToInt().coerceAtLeast(1) to ch
    }
    val placeable = measurable.measure(Constraints.fixed(w, h))
    layout(cw, ch) { placeable.place((cw - w) / 2, (ch - h) / 2) }
}
