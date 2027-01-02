package com.bennybar.luli_for_reddit.core

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.transformations
import coil3.toBitmap
import coil3.transform.CircleCropTransformation
import com.bennybar.luli_for_reddit.IlayActivity
import com.bennybar.luli_for_reddit.R
import com.bennybar.luli_for_reddit.state.RecentProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Dynamic Android launcher shortcuts: Home, Compose, and most-visited X profiles.
 */
object LauncherShortcuts {
    const val ACTION_HOME = "com.bennybar.luli_for_reddit.SHORTCUT_HOME"
    const val ACTION_COMPOSE = "com.bennybar.luli_for_reddit.SHORTCUT_COMPOSE"
    private const val MAX_PROFILES = 2

    private val HANDLE_REGEX = Regex("""^[A-Za-z0-9_]{1,15}$""")

    /** Sanitizes, validates, and case-insensitively deduplicates profile shortcut candidates. */
    internal fun sanitizeProfileShortcuts(
        profiles: List<Pair<String, String>>,
        maxProfiles: Int = MAX_PROFILES,
    ): List<Pair<String, String>> {
        if (maxProfiles <= 0) return emptyList()
        val seen = HashSet<String>()
        val out = ArrayList<Pair<String, String>>(maxProfiles)
        for ((rawHandle, avatar) in profiles) {
            val clean = rawHandle.trim().removePrefix("@")
            if (!HANDLE_REGEX.matches(clean)) continue
            val key = clean.lowercase(java.util.Locale.US)
            if (seen.add(key)) {
                out += clean to avatar.trim()
                if (out.size >= maxProfiles) break
            }
        }
        return out
    }

    fun start(context: Context, scope: CoroutineScope, recentProfiles: Flow<List<RecentProfile>>) {
        scope.launch {
            recentProfiles.map { list ->
                sanitizeProfileShortcuts(list.map { it.handle to it.avatarUrl })
            }
                .distinctUntilChanged()
                .collectLatest { publish(context, it) }
        }
    }

    private suspend fun publish(context: Context, profiles: List<Pair<String, String>>) {
        val activity = ComponentName(context, IlayActivity::class.java)
        val home = ShortcutInfoCompat.Builder(context, "home")
            .setShortLabel("Home")
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_home))
            .setIntent(Intent(ACTION_HOME).setComponent(activity))
            .setRank(0)
            .build()
        val compose = ShortcutInfoCompat.Builder(context, "compose")
            .setShortLabel("New Post")
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_compose))
            .setIntent(Intent(ACTION_COMPOSE).setComponent(activity))
            .setRank(1)
            .build()
        val safeProfiles = sanitizeProfileShortcuts(profiles)
        val profileShortcuts = safeProfiles.mapIndexed { i, (handle, avatar) ->
            ShortcutInfoCompat.Builder(context, "x_${handle.lowercase(java.util.Locale.US)}")
                .setShortLabel("@$handle")
                .setLongLabel("@$handle on X")
                .setIcon(
                    avatar.takeIf { it.isNotBlank() }?.let { iconBitmap(context, it) }?.let(IconCompat::createWithBitmap)
                        ?: IconCompat.createWithResource(context, R.drawable.ic_shortcut_profile),
                )
                .setIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://x.com/$handle")).setComponent(activity))
                .setRank(i + 2)
                .build()
        }
        runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, listOf(home, compose) + profileShortcuts) }
    }

    private suspend fun iconBitmap(context: Context, url: String): Bitmap? = runCatching {
        val request = ImageRequest.Builder(context).data(url).size(192).allowHardware(false)
            .transformations(CircleCropTransformation()).build()
        (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
    }.getOrNull()
}
