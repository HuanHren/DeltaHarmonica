package com.huanhren.deltaharmonica.online

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class OnlineLibraryConfig(
    val baseUrl: String = "https://api.03250799.xyz/v1",
    val connectTimeoutMs: Int = 8_000,
    val readTimeoutMs: Int = 12_000,
    val retryDelayMs: Long = 400,
    val catalogTtlMs: Long = 60_000,
    val detailTtlMs: Long = 300_000,
    val legacyJsonp: Boolean = false,
    val installationFile: java.io.File? = null,
    val azureBaseUrl: String = AZURE_BASE_URL,
) {
    init {
        val uri = URI(baseUrl)
        require(uri.host != null && uri.userInfo == null && uri.query == null && uri.fragment == null)
        require(uri.scheme == "https" || (uri.scheme == "http" && uri.host == "127.0.0.1"))
        require(connectTimeoutMs > 0 && readTimeoutMs > 0 && retryDelayMs >= 0)
        require(catalogTtlMs > 0 && detailTtlMs > 0)
    }

    companion object {
        const val INDEX_KEY = "index"
        const val MAX_INDEX_BYTES = 8 * 1024
        const val MAX_SHARD_BYTES = 2 * 1024 * 1024
        const val MAX_DETAIL_BYTES = 320 * 1024
        const val MAX_CONCURRENT_REQUESTS = 4

        fun shardKey(id: String) = "catalog/$id"
        fun scoreKey(id: String) = "score/$id"
    }
}

internal class OnlineLibraryClient(
    private val config: OnlineLibraryConfig,
    private val now: () -> Long,
) {
    data class Response(
        val bytes: ByteArray,
        val ttlMs: Long?,
        val moreBytes: Boolean = false,
        val validator: String? = null,
    ) {
        val text: String get() = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (error: CharacterCodingException) {
            throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库返回的文字编码有误", error)
        }
    }

    private val requests = Semaphore(OnlineLibraryConfig.MAX_CONCURRENT_REQUESTS)
    private val samples = MutableStateFlow<List<HydraTiming>>(emptyList())
    val timings = samples.asStateFlow()
    private val hydra by lazy { HydraHttp(config, samples) }
    fun nowMs() = now()

    suspend fun read(
        key: String,
        maxBytes: Int,
        appTtlMs: Long,
        force: Boolean,
        onProgress: ((Long, Long?) -> Unit)? = null,
    ): Response = readUrl("${config.baseUrl.trimEnd('/')}/$key.js", key, maxBytes, appTtlMs, force, onProgress)

    suspend fun readUrl(
        address: String,
        key: String,
        maxBytes: Int,
        appTtlMs: Long,
        force: Boolean,
        onProgress: ((Long, Long?) -> Unit)? = null,
        attempts: Int = MAX_ATTEMPTS,
        headers: Map<String, String> = emptyMap(),
        jsonBody: String? = null,
        stage: HydraStage? = null,
    ): Response {
        require(attempts in 1..MAX_ATTEMPTS)
        // Never replay a registration POST after a lost response.
        require(jsonBody == null || attempts == 1)
        val uri = URI(address)
        require(uri.scheme == "https" || (uri.scheme == "http" && uri.host == "127.0.0.1"))
        repeat(attempts) { attempt ->
            try {
                return requests.withPermit {
                    if (stage != null) return@withPermit hydra.request(
                        stage, address, headers, jsonBody, force, maxBytes, onProgress,
                        { code, retry -> statusFailure(key, code, retry) }, { oversizedBody(key) },
                    )
                    withTimeoutOrNull(
                        (config.connectTimeoutMs.toLong() + config.readTimeoutMs) * 2,
                    ) { request(uri, key, maxBytes, appTtlMs, force, onProgress, headers, jsonBody) }
                        ?: throw OnlineLibraryException(OnlineLibraryException.Kind.TIMEOUT, "曲库连接超时，请重试")
                }
            } catch (error: HttpFailure) {
                val retry = error.kind == OnlineLibraryException.Kind.SERVER ||
                    error.kind == OnlineLibraryException.Kind.RATE_LIMITED
                val wait = error.retryAfterMs ?: retryDelay(attempt)
                if (stage != null && (error.kind == OnlineLibraryException.Kind.RATE_LIMITED || wait > 1_000)) {
                    throw OnlineLibraryException(error.kind, error.message)
                }
                if (!retry || attempt == attempts - 1 || wait > MAX_RETRY_AFTER_MS) {
                    throw OnlineLibraryException(error.kind, error.message)
                }
                delay(wait)
            } catch (error: SocketTimeoutException) {
                if (attempt == attempts - 1) {
                    throw OnlineLibraryException(OnlineLibraryException.Kind.TIMEOUT, "曲库连接超时，请重试", error)
                }
                delay(retryDelay(attempt))
            } catch (error: IOException) {
                if (attempt == attempts - 1) {
                    throw OnlineLibraryException(OnlineLibraryException.Kind.NETWORK, "无法连接曲库，请检查网络后重试", error)
                }
                delay(retryDelay(attempt))
            } catch (error: OnlineLibraryException) {
                if (error.kind != OnlineLibraryException.Kind.TIMEOUT || attempt == attempts - 1) throw error
                delay(retryDelay(attempt))
            }
        }
        error("Retry limit")
    }

    private fun retryDelay(attempt: Int) = config.retryDelayMs * (1L shl attempt)

    private suspend fun request(
        uri: URI,
        key: String,
        limit: Int,
        appTtlMs: Long,
        force: Boolean,
        onProgress: ((Long, Long?) -> Unit)?,
        headers: Map<String, String>,
        jsonBody: String?,
    ): Response = withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            val connection = uri.toURL().openConnection() as HttpURLConnection
            continuation.invokeOnCancellation {
                // Some URLConnection implementations lock while reading. Disconnect on
                // I/O so a blocked socket can't hold up cancellation on the UI thread.
                Dispatchers.IO.dispatch(EmptyCoroutineContext, Runnable {
                    val _ = runCatching { connection.disconnect() }
                })
            }
            try {
                continuation.context.ensureActive()
                connection.connectTimeout = config.connectTimeoutMs
                connection.readTimeout = config.readTimeoutMs
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.setRequestProperty("Accept-Encoding", "identity")
                connection.setRequestProperty("Accept", "application/json, application/javascript, audio/midi, */*")
                headers.forEach(connection::setRequestProperty)
                if (force) connection.setRequestProperty("Cache-Control", "no-cache")
                if (jsonBody != null) {
                    val body = jsonBody.toByteArray()
                    connection.requestMethod = "POST"
                    connection.doOutput = true
                    connection.setFixedLengthStreamingMode(body.size)
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body) }
                }

                val status = connection.responseCode
                val range = headers["Range"]
                val partial = status == HttpURLConnection.HTTP_PARTIAL && range != null
                if (!partial && status != HttpURLConnection.HTTP_OK) {
                    throw statusFailure(key, status, connection.getHeaderField("Retry-After"))
                }
                if (range != null && !partial && !range.startsWith("bytes=0-")) {
                    throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库不支持续读，请刷新")
                }
                val advertisedLength = connection.contentLengthLong.takeIf { it >= 0 }
                if (advertisedLength != null && advertisedLength > limit) throw oversizedBody(key)
                val bytes = connection.inputStream.use { input ->
                    val result = ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    onProgress?.invoke(0, advertisedLength)
                    while (true) {
                        continuation.context.ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        if (count > limit - result.size()) throw oversizedBody(key)
                        result.write(buffer, 0, count)
                        onProgress?.invoke(result.size().toLong(), advertisedLength)
                    }
                    if (advertisedLength != null && result.size().toLong() != advertisedLength) {
                        throw IOException("Incomplete HTTP response")
                    }
                    result.toByteArray()
                }
                val more = if (partial) {
                    val start = requireNotNull(range).substringAfter('=').substringBefore('-').toLong()
                    val end = start + bytes.size - 1
                    val header = connection.getHeaderField("Content-Range").orEmpty()
                    val total = header.substringAfter('/')
                    if (bytes.isEmpty() || header != "bytes $start-$end/$total" ||
                        end > range.substringAfter('-').toLong() || (total != "*" && (total.toLongOrNull() ?: 0) <= end)
                    ) throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库分段响应异常，请刷新")
                    if (total == "*") bytes.size == limit else end + 1 < total.toLong()
                } else false
                continuation.resume(Response(bytes, cacheTtl(connection, appTtlMs), more,
                    connection.getHeaderField("ETag") ?: connection.getHeaderField("Last-Modified")))
            } catch (error: Exception) {
                continuation.resumeWithException(error)
            } finally {
                connection.disconnect()
            }
        }
    }

    private fun oversizedBody(key: String) = OnlineLibraryException(
        OnlineLibraryException.Kind.PROTOCOL,
        if (key.startsWith("score/")) "曲谱文件过大" else "曲库目录过大",
    )

    private fun statusFailure(key: String, status: Int, retryHeader: String?): HttpFailure {
        val retryAfter = retryAfter(retryHeader)
        return when (status) {
            401 -> HttpFailure(OnlineLibraryException.Kind.UNAUTHORIZED, "曲库身份验证失败，请稍后刷新", null)
            404, 410 -> HttpFailure(
                OnlineLibraryException.Kind.NOT_FOUND,
                if (key.startsWith("score/")) "曲谱不存在或已下架" else "曲库目录暂时不可用",
                null,
            )
            418 -> HttpFailure(OnlineLibraryException.Kind.REFUSED, "当前曲库拒绝了访问请求（HTTP 418）", null)
            429 -> HttpFailure(OnlineLibraryException.Kind.RATE_LIMITED, "曲库请求过于频繁，请稍后重试", retryAfter)
            in 500..599 -> HttpFailure(OnlineLibraryException.Kind.SERVER, "曲库服务暂时不可用（$status）", retryAfter)
            else -> HttpFailure(OnlineLibraryException.Kind.PROTOCOL, "曲库请求失败（$status）", null)
        }
    }

    private fun retryAfter(value: String?): Long? {
        if (value.isNullOrBlank()) return null
        val text = value.trim()
        text.toLongOrNull()?.takeIf { it >= 0 }?.let { seconds ->
            return seconds.coerceAtMost(Long.MAX_VALUE / 1000) * 1000
        }
        return runCatching {
            val then = ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            (then - now()).coerceAtLeast(0)
        }.getOrNull()
    }

    private fun cacheTtl(connection: HttpURLConnection, appTtlMs: Long): Long? {
        val directives = connection.getHeaderField("Cache-Control").orEmpty().split(',')
            .associate { directive ->
                directive.substringBefore('=').trim().lowercase() to
                    directive.substringAfter('=', "").trim().trim('"')
            }
        if ("no-store" in directives || "private" in directives || "no-cache" in directives ||
            "must-revalidate" in directives
        ) return null
        val maxAge = directives["max-age"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return appTtlMs
        val age = connection.getHeaderField("Age")?.trim()?.toLongOrNull()?.takeIf { it >= 0 } ?: 0
        val remaining = (maxAge - age).coerceIn(0, Long.MAX_VALUE / 1000)
        return minOf(appTtlMs, remaining * 1000)
    }

    private class HttpFailure(
        val kind: OnlineLibraryException.Kind,
        override val message: String,
        val retryAfterMs: Long?,
    ) : Exception(message)

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val MAX_RETRY_AFTER_MS = 30_000L
    }
}
