package com.huanhren.deltaharmonica.data

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.zip.CRC32
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Rebuildable append log. Only metadata.json is authoritative. Call under the repository lock. */
internal class SongMetadataIndex(private val root: File) {
    private val log = File(root, ".songs-v1")
    private val dirty = File(root, ".songs-dirty")
    private var records = 0
    private var length = -1L

    @Serializable private data class Change(val id: String, val item: SongLibraryItem? = null)

    fun current() = length >= 0 && log.length() == length && !dirty.exists()

    fun invalidate() {
        root.mkdirs()
        if (!dirty.exists()) check(dirty.createNewFile())
    }

    fun read(): List<SongLibraryItem>? {
        if (dirty.exists() || !log.isFile) return null
        return try {
            val rows = HashMap<String, SongLibraryItem>()
            records = 0
            DataInputStream(log.inputStream().buffered()).use { input ->
                require(input.readInt() == MAGIC)
                while (input.available() > 0) {
                    val size = input.readInt()
                    require(size in 1..MAX_ROW)
                    val bytes = ByteArray(size).also(input::readFully)
                    require(input.readLong() == CRC32().apply { update(bytes) }.value)
                    val row = Json.decodeFromString<Change>(bytes.decodeToString())
                    require(UUID.fromString(row.id).toString() == row.id)
                    if (row.item == null) rows.remove(row.id) else {
                        require(row.id == row.item.id)
                        rows[row.id] = row.item
                    }
                    records++
                }
            }
            length = log.length()
            rows.values.sortedWith(order)
        } catch (_: Exception) {
            length = -1
            null
        }
    }

    private fun DataOutputStream.record(change: Change) {
        val bytes = Json.encodeToString(change).toByteArray()
        require(bytes.size <= MAX_ROW)
        writeInt(bytes.size)
        write(bytes)
        writeLong(CRC32().apply { update(bytes) }.value)
    }

    fun update(items: List<SongLibraryItem>, id: String? = null, item: SongLibraryItem? = null) {
        val replace = id == null || length < 0 || log.length() != length || records >= 2 * items.size + 256
        val target = if (replace) File(root, ".index-${UUID.randomUUID()}") else log
        try {
            FileOutputStream(target, !replace).use { stream ->
                val output = DataOutputStream(stream.buffered())
                if (replace) {
                    output.writeInt(MAGIC)
                    items.forEach { output.record(Change(it.id, it)) }
                    records = items.size
                } else {
                    output.record(Change(requireNotNull(id), item))
                    records++
                }
                output.flush()
                stream.fd.sync()
            }
            if (replace) Files.move(target.toPath(), log.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            length = log.length()
            dirty.delete()
        } catch (_: Exception) {
            // Index failure never rolls back a committed song. Rebuild on the next read.
            length = -1
            if (replace) target.delete()
            log.delete()
        }
    }

    companion object {
        private const val MAGIC = 0x44484901
        private const val MAX_ROW = 8 * 1024 * 1024
        val order = compareByDescending<SongLibraryItem> { it.createdAt }.thenBy { it.id }
    }
}
