package com.bennybar.luli_for_reddit

import android.app.Application
import android.content.Context
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.video.VideoFrameDecoder
import com.bennybar.luli_for_reddit.core.Analytics
import com.bennybar.luli_for_reddit.core.AppLock
import com.bennybar.luli_for_reddit.core.XDeepLinks
import com.bennybar.luli_for_reddit.core.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class IlayApp : Application(), SingletonImageLoader.Factory {
    @Volatile private var containerReady = false

    override fun onCreate() {
        super.onCreate()
        appInstance = AppContainer(this)
        containerReady = true
        app.settings.reload()
        app.start()
        app.session.reload()
        AppLock.start()
        Analytics.init(this)
        app.inbox.onAppStart()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (containerReady) {
            app.onTrimMemory(level)
        }
    }

    override fun newImageLoader(context: Context): ImageLoader {
        // Reuse Http.client's shared HTTP/2 ConnectionPool & Dispatcher while sending real browser
        // image headers so pbs.twimg.com and link-preview CDNs never throttle bare okhttp User-Agents.
        val imageHttpClient = Http.client.newBuilder()
            .addInterceptor { chain ->
                val orig = chain.request()
                val host = orig.url.host.lowercase()
                val ua = runCatching { app.browserIdentity.userAgent }
                    .getOrDefault(com.bennybar.luli_for_reddit.core.XConstants.DESKTOP_USER_AGENT)
                val builder = orig.newBuilder()
                if (orig.header("User-Agent").isNullOrBlank()) {
                    builder.header("User-Agent", ua)
                }
                if (orig.header("Accept").isNullOrBlank()) {
                    builder.header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
                }
                if (orig.header("Referer").isNullOrBlank() &&
                    XDeepLinks.isXMediaOrWebHost(host)
                ) {
                    builder.header("Referer", "https://x.com/")
                }
                if (com.bennybar.luli_for_reddit.core.net.XMediaAuth.isAuthenticatedDmMediaHost(host)) {
                    val acct = runCatching { app.session.account }.getOrNull()
                    if (acct != null) {
                        com.bennybar.luli_for_reddit.core.net.XMediaAuth.applyHeadersIfScoped(
                            builder = builder,
                            request = orig,
                            cookieHeader = acct.cookieHeader,
                            ct0 = acct.ct0,
                        )
                    }
                }
                chain.proceed(builder.build())
            }
            .build()

        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { imageHttpClient }))
                add(AnimatedImageDecoder.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("image_cache"))
                    .maxSizeBytes(app.settings.value.imageCacheMb.toLong() shl 20)
                    .build()
            }
            .crossfade(120)
            .eventListener(object : EventListener() {
                override fun onError(request: ImageRequest, result: ErrorResult) {
                    val url = request.data as? String ?: return
                    if (result.throwable is java.util.concurrent.CancellationException) return
                    Analytics.mediaError(url.toHttpUrlOrNull()?.host, "image")
                }
            })
            .build()
    }
}
