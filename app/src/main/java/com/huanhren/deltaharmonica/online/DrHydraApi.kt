package com.huanhren.deltaharmonica.online

import java.net.URLEncoder
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The v1 service returns JSON metadata and a separate raw Deflate DFHS1 stream. */
internal class DrHydraApi(
    private val config: OnlineLibraryConfig,
    private val client: OnlineLibraryClient,
) {
    private val base = config.baseUrl.trimEnd('/')
    private val store = config.installationFile?.let(::DrHydraInstallation)
    private val auth = Mutex()
    private var installation: String? = null
    private var access: String? = null

    private suspend fun post(path: String, body: String): JsonObject {
        val result = client.readUrl("$base/$path", "session", 32 * 1024, 0, true,
            attempts = 1, jsonBody = body)
        return parse { Json.parseToJsonElement(result.text).jsonObject }
    }

    private suspend fun session(rejected: String? = null): String = auth.withLock {
        access?.takeIf { it != rejected }?.let { return@withLock it }
        access = null
        val identity = installation ?: store?.read() ?: run {
            val response = post("installations", "{}")
            val token = parse { response.token("installationToken") }
            store?.write(token)
            token
        }
        installation = identity
        val result = post("sessions/exchange", buildJsonObject { put("installationToken", identity) }.toString())
        parse { result.token("accessToken") }.also { access = it }
    }

    private suspend fun get(
        path: String,
        force: Boolean,
        progress: ((Long, Long?) -> Unit)? = null,
    ): OnlineLibraryClient.Response {
        val content = path.endsWith("/content")
        suspend fun read(token: String) = client.readUrl(
            "$base/$path", if (content) "score/content" else "catalog",
            if (content) OnlineLibraryProtocol.MAX_PAYLOAD_CHARS * 3 / 4 else 512 * 1024,
            0, force, progress, headers = mapOf(
                "Authorization" to "Bearer $token",
                "Accept" to if (content) "application/octet-stream" else "application/json",
            ),
        )
        val token = session()
        return try {
            read(token)
        } catch (error: OnlineLibraryException) {
            if (error.kind != OnlineLibraryException.Kind.UNAUTHORIZED) throw error
            read(session(rejected = token))
        }
    }

    suspend fun catalog(force: Boolean): OnlineCatalog {
        val entries = mutableListOf<OnlineEntry>()
        val cursors = mutableSetOf<String>()
        var cursor = ""
        do {
            val encoded = URLEncoder.encode(cursor, "UTF-8")
            val response = get("scores?limit=50&q=&cursor=$encoded", force)
            cursor = parse {
                val page = Json.parseToJsonElement(response.text).jsonObject
                val rows = requireNotNull(page["scores"]).jsonArray
                require(rows.size <= 50 && entries.size + rows.size <= OnlineLibraryProtocol.MAX_ENTRIES)
                rows.forEach { entries.add(OnlineLibraryProtocol.apiEntry(it.jsonObject)) }
                val next = page["nextCursor"]?.takeUnless { it is JsonNull }?.jsonPrimitive
                require(next == null || next.isString)
                val value = next?.content.orEmpty()
                require(value.isEmpty() || (rows.isNotEmpty() && value.length <= 2048 && cursors.add(value)))
                value
            }
        } while (cursor.isNotEmpty())
        val sorted = entries.distinctBy { it.id }.sortedByDescending { it.updatedAt }
        val index = OnlineIndex(1, sorted.size, sorted.firstOrNull()?.updatedAt ?: 0L, emptyMap())
        return OnlineCatalog(sorted, stale = false, index)
    }

    suspend fun detail(id: String, force: Boolean, progress: ((Long, Long?) -> Unit)?): OnlineScore {
        require(OnlineLibraryProtocol.validId(id))
        val metadata = get("scores/$id", force)
        val entry = parse {
            val json = Json.parseToJsonElement(metadata.text).jsonObject
            OnlineLibraryProtocol.apiEntry(requireNotNull(json["score"]).jsonObject).also { require(it.id == id) }
        }
        val bytes = get("scores/$id/content", force, progress).bytes
        if (bytes.isEmpty()) throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲谱内容为空")
        return OnlineScore(entry, Base64.getUrlEncoder().withoutPadding().encodeToString(bytes), stale = false)
    }

    private fun JsonObject.token(name: String): String {
        val value = requireNotNull(get(name)).jsonPrimitive
        require(value.isString && value.content.length in 1..8192 && value.content.all { it in '!'..'~' })
        return value.content
    }

    private inline fun <T> parse(block: () -> T): T = try {
        block()
    } catch (_: IllegalArgumentException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库响应格式无效")
    } catch (_: ClassCastException) {
        throw OnlineLibraryException(OnlineLibraryException.Kind.PROTOCOL, "曲库响应格式无效")
    }
}
