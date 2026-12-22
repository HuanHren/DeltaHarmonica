package com.huanhren.deltaharmonica.online

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink

internal enum class HydraStage { INSTALLATION, SESSION, CATALOG, DETAIL, CONTENT }

// Only fixed operation names, durations and protocol/status are retained, never URLs or headers.
internal data class HydraTiming(
    val stage: HydraStage, val status: Int, val protocol: String, val reused: Boolean,
    val dnsMs: Long, val connectMs: Long, val tlsMs: Long, val waitMs: Long,
    val downloadMs: Long, val totalMs: Long,
)

private class TransferTimer(private val stage: HydraStage) : EventListener() {
    private val start = System.nanoTime()
    private fun elapsed() = (System.nanoTime() - start) / 1_000_000
    private var dnsStart = 0L
    private var dns = 0L
    private var connectStart = 0L
    private var tlsStart = 0L
    private var tls = 0L
    private var acquired: Long? = null
    private var first: Long? = null
    private var protocol = ""
    private var connected = false
    private var status = 0

    override fun dnsStart(call: Call, domainName: String) { dnsStart = elapsed() }
    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) { dns = elapsed() - dnsStart }
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        connected = true
        connectStart = elapsed()
    }
    override fun secureConnectStart(call: Call) { tlsStart = elapsed() }
    override fun secureConnectEnd(call: Call, handshake: Handshake?) { tls = elapsed() - tlsStart }
    override fun connectionAcquired(call: Call, connection: Connection) {
        acquired = elapsed()
        protocol = connection.protocol().toString()
    }
    override fun responseHeadersEnd(call: Call, response: Response) {
        first = elapsed()
        status = response.code
    }

    fun finish(): HydraTiming {
        val end = elapsed()
        val connect = if (connected) ((acquired ?: end) - connectStart - tls).coerceAtLeast(0) else 0
        return HydraTiming(stage, status, protocol, !connected && acquired != null, dns, connect, tls,
            acquired?.let { (first ?: end) - it } ?: 0, first?.let { end - it } ?: 0, end)
    }
}

internal class HydraHttp(
    config: OnlineLibraryConfig,
    private val timings: MutableStateFlow<List<HydraTiming>>,
) {
    private val pool = OkHttpClient.Builder()
        .connectTimeout(minOf(config.connectTimeoutMs, 5_000).toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(minOf(config.readTimeoutMs, 8_000).toLong(), TimeUnit.MILLISECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .eventListenerFactory { checkNotNull(it.request().tag(TransferTimer::class.java)) }
        .build()

    suspend fun request(
        stage: HydraStage, address: String, headers: Map<String, String>, json: String?,
        force: Boolean, limit: Int, progress: ((Long, Long?) -> Unit)?,
        statusFailure: (Int, String?) -> Exception, oversized: () -> Exception,
    ): OnlineLibraryClient.Response = suspendCancellableCoroutine { continuation ->
        val timer = TransferTimer(stage)
        val request = Request.Builder().url(address).tag(TransferTimer::class.java, timer)
        headers.forEach { (key, value) -> request.header(key, value) }
        if (force) request.header("Cache-Control", "no-cache")
        if (json != null) request.post(object : RequestBody() {
            private val bytes = json.toByteArray()
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = bytes.size.toLong()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) { sink.write(bytes) }
        })
        val call = pool.newCall(request.build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            private fun record() {
                val timing = timer.finish()
                timings.update { (it + timing).takeLast(6) }
            }

            override fun onFailure(call: Call, e: IOException) {
                record()
                continuation.resumeWithException(if (e is InterruptedIOException) SocketTimeoutException() else e)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (it.code != 200) throw statusFailure(it.code, it.header("Retry-After"))
                        val size = it.body.contentLength().takeIf { n -> n >= 0 }
                        if (size != null && size > limit) throw oversized()
                        val input = it.body.byteStream()
                        val out = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        progress?.invoke(0, size)
                        while (continuation.isActive) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count > limit - out.size()) throw oversized()
                            out.write(buffer, 0, count)
                            progress?.invoke(out.size().toLong(), size)
                        }
                        if (size != null && out.size().toLong() != size) throw IOException("Incomplete body")
                        Result.success(OnlineLibraryClient.Response(out.toByteArray(), null))
                    }
                } catch (e: Exception) {
                    Result.failure(if (e is InterruptedIOException) SocketTimeoutException() else e)
                }
                record()
                continuation.resumeWith(result)
            }
        })
    }
}
