package com.huanhren.deltaharmonica.online

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer

// Change only this URL once the direct Azure TLS endpoint is ready.
internal const val AZURE_BASE_URL = "http://68.221.78.45/v1"

internal class AzureResponse(val status: Int, val encryption: String?, val bytes: ByteArray, val retryAfter: String?) {
    fun json(): JsonObject = Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
    val error by lazy { runCatching { json() }.getOrNull() }
    val code get() = (error?.get("code") as? JsonPrimitive)?.content
}

internal class AzureHttp(baseUrl: String) {
    private val base = baseUrl.trimEnd('/').toHttpUrl()
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(12, TimeUnit.SECONDS)
        // OkHttp independently follows 503 + Retry-After: 0, even on quota-consuming GETs.
        .addNetworkInterceptor { chain ->
            val response = chain.proceed(chain.request())
            if (response.code == 503) response.newBuilder().removeHeader("Retry-After").build() else response
        }.build()

    suspend fun request(
        path: String, method: String = "GET", body: String = "{}", token: String? = null,
        limit: Int = 32 * 1024, progress: ((Long, Long?) -> Unit)? = null,
    ): AzureResponse {
        if (!base.isHttps && base.host != "127.0.0.1") {
            throw OnlineLibraryException(OnlineLibraryException.Kind.AZURE_UNAVAILABLE, "Azure HTTPS pending")
        }
        val request = Request.Builder().url("$base/$path").header("Cache-Control", "no-store")
            .header("Accept", if (path.endsWith("/content")) "application/octet-stream" else "application/json")
        if (token != null) request.header("Authorization", "Bearer $token")
        when (method) {
            "POST" -> request.post(body.toRequestBody("application/json".toMediaType()))
            "DELETE" -> request.delete()
            "GET" -> Unit
            else -> error("Unsupported operation")
        }
        val call = client.newCall(request.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching {
                        response.use {
                            val ok = it.code == 200
                            val max = if (ok) limit else 8192
                            val total = it.body.contentLength().takeIf { n -> n >= 0 }
                            require(!ok || total == null || total <= max)
                            val buffer = Buffer()
                            val input = it.body.source()
                            while (continuation.isActive && buffer.size <= max) {
                                val n = input.read(buffer, minOf(8192L, max + 1L - buffer.size))
                                if (n == -1L) break
                                if (ok) progress?.invoke(buffer.size, total)
                            }
                            if (ok) {
                                require(buffer.size <= max)
                                if (total != null && buffer.size != total) throw IOException("Incomplete response")
                            }
                            AzureResponse(it.code, it.header("x-dh-encryption"),
                                if (buffer.size > max) byteArrayOf() else buffer.readByteArray(), it.header("Retry-After"))
                        }
                    })
                }
            })
        }
    }
}
