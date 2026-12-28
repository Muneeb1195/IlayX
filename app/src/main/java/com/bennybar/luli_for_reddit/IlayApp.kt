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
import com.bennybar.luli_for_reddit.core.net.Http
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class IlayApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        appInstance = AppContainer(this)
        app.settings.reload()
        app.start()
        app.session.reload()
        AppLock.start()
        Analytics.init(this)
        app.inbox.onAppStart()
    }

    override fun newImageLoader(context: Context): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { Http.client }))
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
            .crossfade(true)
            .eventListener(object : EventListener() {
                override fun onError(request: ImageRequest, result: ErrorResult) {
                    val url = request.data as? String ?: return
                    if (result.throwable is java.util.concurrent.CancellationException) return
                    Analytics.mediaError(url.toHttpUrlOrNull()?.host, "image")
                }
            })
            .build()
}
