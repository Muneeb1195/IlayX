package com.bennybar.luli_for_reddit.core

import android.content.Context
import com.bennybar.luli_for_reddit.app
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner

/**
 * Privacy-first local no-op analytics stub.
 * Zero external telemetry is collected or sent; only flushes local history on app background.
 */
object Analytics {
    fun init(context: Context) {
        runCatching {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_STOP) {
                        runCatching { app.history.flush() }
                    }
                },
            )
        }
    }

    fun track(event: String, props: Map<String, Any?> = emptyMap()) = Unit
    fun setLoginMethod(method: String) = Unit
    suspend fun loginMethod(): String = if (app.session.session != null) "website" else "logged_out"
    fun apiError(url: String, status: Int) = Unit
    fun mediaError(host: String?, type: String) = Unit
    fun aiError(baseUrl: String, status: Int, feature: String) = Unit
    fun nonFatal(e: Throwable) = Unit
    fun firstFrameDrawn() = Unit
    fun feedShown() = Unit
    fun threadLoaded(ms: Long) = Unit
    fun route(name: String?) = Unit
    fun homeTab(name: String) = Unit
    fun viewer(name: String?) = Unit
    fun postOpened() = Unit
    fun flushPostsOpened() = Unit

    fun bucket(n: Int, vararg edges: Int): String {
        var low = 0
        for (e in edges) {
            if (n <= e) return if (low + 1 >= e) "$e" else "${low + 1}-$e"
            low = e
        }
        return "${low + 1}+"
    }
}
