package com.bennybar.luli_for_reddit.core.net

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * The one shared OkHttp client (connection pool, HTTP/2, dispatcher) for
 * Reddit, images (Coil) and video (Media3), so every request reuses warm
 * connections. Derive per-use clients with `newBuilder()`.
 */
object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            // Tuned HTTP/2 pool shared across X GraphQL, Coil media, and ExoPlayer video so
            // multiplexed streams reuse already-negotiated TLS 1.3 sockets cleanly.
            .connectionPool(ConnectionPool(16, 120, TimeUnit.SECONDS))
            .pingInterval(45, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
            .also {
                it.dispatcher.maxRequests = 48
                it.dispatcher.maxRequestsPerHost = 12
            }
    }

    /**
     * Quietly warms DNS resolution for X API and media CDNs on cold start without firing extra
     * authenticated HTTP requests (zero API quota impact).
     */
    fun prewarmDns(hosts: List<String> = listOf("x.com", "abs.twimg.com", "pbs.twimg.com", "video.twimg.com")) {
        for (host in hosts) {
            runCatching { client.dns.lookup(host) }
        }
    }
}

/** Suspends on an OkHttp call, cancelling it with the coroutine. */
suspend fun OkHttpClient.await(request: Request): Response = suspendCancellableCoroutine { cont ->
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, _, _ -> response.close() }
        }
    })
}
