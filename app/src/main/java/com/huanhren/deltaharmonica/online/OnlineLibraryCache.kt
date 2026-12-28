package com.huanhren.deltaharmonica.online

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal class OnlineLibraryCache(private val root: File) {
    data class Record(val text: String, val expiresAt: Long) {
        fun isFresh(now: Long) = now < expiresAt
    }

    // Registration must never wait for a disk write. clear() still serializes with read/write.
    @Volatile private var generation = 0L

    fun generation(): Long = generation

    @Synchronized
    fun read(name: String, limit: Int): Record? {
        val file = File(root, name)
        if (!file.isFile) return null
        return try {
            if (file.length() !in HEADER_BYTES.toLong()..(limit.toLong() + HEADER_BYTES)) {
                throw IOException("Invalid cache size")
            }
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != FORMAT_VERSION) throw IOException("Invalid cache version")
                val expiresAt = input.readLong()
                val length = input.readInt()
                if (length !in 1..limit) throw IOException("Invalid cache record length")
                val digest = ByteArray(DIGEST_BYTES).also(input::readFully)
                val bytes = ByteArray(length).also(input::readFully)
                if (input.read() != -1 || !MessageDigest.isEqual(digest, hash(expiresAt, bytes))) {
                    throw IOException("Cache checksum mismatch")
                }
                Record(bytes.toString(Charsets.UTF_8), expiresAt)
            }
        } catch (_: IOException) {
            file.delete()
            null
        }
    }

    suspend fun write(name: String, record: Record?, epoch: Long, limit: Int) {
        writeLocked(name, record, epoch, limit, currentCoroutineContext())
    }

    @Synchronized
    private fun writeLocked(name: String, record: Record?, epoch: Long, limit: Int, context: CoroutineContext) {
        // A cancelled worker may finish encoding after its replacement has updated this same key.
        context.ensureActive()
        if (generation != epoch) return
        val target = File(root, name)
        if (record == null) {
            target.delete()
            return
        }
        val data = record.text.toByteArray(Charsets.UTF_8)
        if (data.size !in 1..limit) return
        val temp = File(root, ".pending-${UUID.randomUUID()}")
        try {
            if (!root.isDirectory && !root.mkdirs()) return
            FileOutputStream(temp).use { stream ->
                val output = DataOutputStream(stream.buffered())
                output.writeInt(FORMAT_VERSION)
                output.writeLong(record.expiresAt)
                output.writeInt(data.size)
                output.write(hash(record.expiresAt, data))
                output.write(data)
                output.flush()
                stream.fd.sync()
            }
            context.ensureActive()
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            pruneDetails()
        } catch (_: IOException) {
            // The remote result remains usable when local storage is full or unavailable.
        } finally {
            temp.delete()
        }
    }

    @Synchronized
    fun clear() {
        generation++
        root.listFiles().orEmpty().filter { it.isFile && isCacheFile(it.name) }.forEach { file ->
            if (!file.delete() && file.exists()) throw IOException("无法清理在线曲库缓存")
        }
    }

    private fun pruneDetails() {
        root.listFiles().orEmpty().filter { it.isFile && isDetailFile(it.name) }
            .sortedByDescending(File::lastModified).drop(MAX_CACHED_DETAILS).forEach(File::delete)
    }

    @Synchronized
    fun retireOldProviders() {
        root.listFiles().orEmpty().filter { it.isFile && retiredFile(it.name) }.forEach { it.delete() }
    }

    private fun retiredFile(name: String): Boolean {
        if (name.startsWith("score-") && name.endsWith(".cache")) {
            val id = name.removePrefix("score-").removeSuffix(".cache")
            return OnlineSource.storedSourceKey(id) in OnlineSource.retired.values
        }
        return OnlineSource.retired.values.any { key ->
            val prefix = "page-$key-"
            name == "catalog-$key.cache" || name.startsWith(prefix) && name.endsWith(".cache") &&
                name.removePrefix(prefix).removeSuffix(".cache").toIntOrNull() in 0..500
        }
    }

    private fun isCacheFile(name: String): Boolean = retiredFile(name) ||
        name == "catalog.cache" || OnlineSource.entries.any { name == "catalog-${it.key}.cache" } ||
            OnlineSource.entries.any { source ->
                val prefix = "page-${source.key}-"
                name.startsWith(prefix) && name.endsWith(".cache") &&
                    name.removePrefix(prefix).removeSuffix(".cache").toIntOrNull() in 0..500
            } || HYDRA_PAGE.matches(name) || isDetailFile(name) || PENDING_FILE.matches(name)

    @Synchronized
    fun clearHydraPages(epoch: Long) {
        if (generation != epoch) return
        root.listFiles().orEmpty().filter { HYDRA_PAGE.matches(it.name) }.forEach { it.delete() }
    }

    private fun isDetailFile(name: String): Boolean =
        name.startsWith("score-") && name.endsWith(".cache") &&
            OnlineSource.fromId(name.removePrefix("score-").removeSuffix(".cache")) != null

    private fun hash(expiresAt: Long, data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run {
            update(ByteBuffer.allocate(Long.SIZE_BYTES).putLong(expiresAt).array())
            digest(data)
        }

    private companion object {
        const val DIGEST_BYTES = 32
        const val HEADER_BYTES = Int.SIZE_BYTES + Long.SIZE_BYTES + Int.SIZE_BYTES + DIGEST_BYTES
        const val FORMAT_VERSION = 1
        const val MAX_CACHED_DETAILS = 24
        val HYDRA_PAGE = Regex("hydra-[a-f0-9]{64}[.]cache")
        val PENDING_FILE = Regex("\\.pending-[a-f0-9-]{36}")
    }
}
