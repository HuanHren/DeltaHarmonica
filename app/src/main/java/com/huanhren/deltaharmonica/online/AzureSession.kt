package com.huanhren.deltaharmonica.online

import java.io.IOException
import java.io.InterruptedIOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class AzureSession(
    val token: String, val id: String, val key: ByteArray, val refreshAt: Long,
    val installationId: String, val quota: Int,
)

internal suspend fun <T> azureOperation(block: suspend () -> T): T = withContext(Dispatchers.IO) {
    try {
        block()
    } catch (error: Exception) {
        ensureActive()
        val kind = when (error) {
            is CancellationException, is OnlineLibraryException -> throw error
            is InterruptedIOException -> OnlineLibraryException.Kind.TIMEOUT
            is IOException -> OnlineLibraryException.Kind.NETWORK
            is GeneralSecurityException, is IllegalArgumentException, is IllegalStateException,
            is NoSuchElementException, is ClassCastException -> OnlineLibraryException.Kind.PROTOCOL
            else -> throw error
        }
        throw OnlineLibraryException(kind, "Azure: $kind")
    }
}

internal fun JsonObject.requiredString(name: String): String = getValue(name).jsonPrimitive.let {
    require(it.isString && it.content.length in 1..8192 && it.content.all { c -> c in '!'..'~' })
    it.content
}

internal fun AzureResponse.checked(): AzureResponse {
    if (status == 200) return this
    val kind = when (status) {
        401 -> OnlineLibraryException.Kind.UNAUTHORIZED
        404, 410 -> OnlineLibraryException.Kind.NOT_FOUND
        429 -> OnlineLibraryException.Kind.RATE_LIMITED
        in 500..599 -> OnlineLibraryException.Kind.SERVER
        else -> OnlineLibraryException.Kind.PROTOCOL
    }
    throw OnlineLibraryException(kind, "Azure HTTP $status", retryAfter = retryAfter)
}

internal class AzureSessionStore(
    private val http: AzureHttp, private val store: InstallationStore?, private val now: () -> Long,
    private val onInstallation: (String) -> Unit = {},
) {
    private val lock = Mutex()
    private var current: AzureSession? = null
    private var identity: String? = null
    private var pending = false

    suspend fun acquire(rejected: AzureSession? = null): AzureSession = lock.withLock {
        val active = current
        if (active != null && active !== rejected && active.refreshAt > now()) {
            saveIfNeeded()
            return@withLock active
        }
        current = null
        val token = identity ?: store?.read() ?: http.request("installations", "POST").checked()
            .json().requiredString("installationToken").also { pending = true }
        identity = token
        val session = try {
            exchange(token)
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            delay(400)
            exchange(token)
        }
        onInstallation(session.installationId)
        current = session
        saveIfNeeded()
        session
    }

    private fun saveIfNeeded() {
        if (store == null || !pending && !store.needsRepair) return
        try {
            store.write(requireNotNull(identity))
            pending = false
        } catch (e: OnlineLibraryException) {
            if (e.kind != OnlineLibraryException.Kind.INSTALLATION_STORAGE) throw e
            pending = true
        }
    }

    private suspend fun exchange(token: String): AzureSession {
        val pair = AzureCrypto.Exchange()
        val body = buildJsonObject {
            put("installationToken", token)
            put("clientPublicKey", pair.encoded)
        }
        val start = now()
        val data = http.request("sessions/exchange", "POST", body.toString()).checked().json()
        require(data.requiredString("encryption") == AzureCrypto.VERSION)
        val lifetime = data.getValue("expiresIn").jsonPrimitive.long.also { require(it in 1..31_536_000) } * 1000
        val quota = data.getValue("dailyDownloadQuota").jsonPrimitive.int.also { require(it >= 0) }
        return AzureSession(data.requiredString("accessToken"), data.requiredString("sessionId"),
            pair.derive(data.requiredString("serverPublicKey")), start + lifetime - minOf(30_000L, lifetime / 10),
            data.requiredString("installationId"), quota)
    }
}
