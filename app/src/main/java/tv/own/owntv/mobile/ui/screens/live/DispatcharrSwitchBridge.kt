package tv.own.owntv.mobile.ui.screens.live

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Temporary reader of the verified same-origin proxy TS channel, not of an upstream URL. */
internal class DispatcharrSwitchBridge(http: OkHttpClient, url: String, userAgent: String = "VLC/3.0.20 LibVLC/3.0.20") : Closeable {
    val ready = CompletableDeferred<Boolean>()
    private val active = AtomicBoolean(false)
    val isActive: Boolean get() = active.get()
    private val call = http.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .callTimeout(25, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        .newCall(Request.Builder().url(url).header("User-Agent", userAgent).build())

    init {
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { ready.complete(false) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use {
                        val type = it.header("Content-Type").orEmpty().substringBefore(';').trim()
                        val body = it.body
                        if (!it.isSuccessful || !type.equals("video/mp2t", ignoreCase = true) || body == null) return
                        val input = body.byteStream()
                        val bytes = ByteArray(32 * 1024)
                        if (input.read(bytes) <= 0) return
                        active.set(true)
                        ready.complete(true)
                        while (!call.isCanceled() && input.read(bytes) >= 0) { /* discard */ }
                    }
                } catch (_: IOException) {
                    // A rejected bridge must not tear down the original player.
                } finally {
                    active.set(false)
                    ready.complete(false)
                }
            }
        })
    }

    override fun close() {
        call.cancel()
        active.set(false)
        ready.complete(false)
    }
}
