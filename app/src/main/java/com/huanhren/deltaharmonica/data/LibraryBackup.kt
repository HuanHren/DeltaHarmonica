package com.huanhren.deltaharmonica.data

import com.huanhren.deltaharmonica.midi.ScriptCodec
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable internal data class BackupSettings(
    val calibration: String? = null,
    val previousLayout: String? = null,
    val preferences: Map<String, Map<String, PreferenceValue>> = emptyMap(),
    val automaticUpdates: Boolean = true,
)

@Serializable internal data class PreferenceValue(val kind: String, val values: List<String>)

/** Version 1 is a bounded stream with no executable or user-selected paths. Each block has a 32-bit length. */
internal object LibraryBackup {
    private const val MAGIC = 0x4448424B
    const val SCHEMA_VERSION = 1
    private const val MAX_SONGS = 50_000
    private const val MAX_SETTINGS = 32 * 1024 * 1024
    private const val MAX_META = 8 * 1024 * 1024
    private const val MAX_SOURCE = 2_000_000
    private const val MAX_SCRIPT = 32 * 1024 * 1024
    private const val MAX_TOTAL = 8L * 1024 * 1024 * 1024

    private fun DataOutputStream.block(bytes: ByteArray, limit: Int) {
        require(bytes.size in 1..limit)
        writeInt(bytes.size)
        write(bytes)
    }

    suspend fun write(output: OutputStream, songs: SongLibraryRepository, settings: BackupSettings): Int {
        songs.openIndex()
        val (protected, items) = songs.items.value.partition { it.protectedSong }
        val excluded = protected.mapTo(mutableSetOf()) { it.id }
        require(items.size <= MAX_SONGS && songs.problems.value.keys.all { it.removePrefix("transaction:") in excluded })
        val digest = MessageDigest.getInstance("SHA-256")
        val stream = DigestOutputStream(output.buffered(), digest)
        val data = DataOutputStream(stream)
        data.writeInt(MAGIC)
        data.writeInt(SCHEMA_VERSION)
        data.block(Json.encodeToString(settings).toByteArray(), MAX_SETTINGS)
        data.writeInt(items.size)
        var total = 0L
        for (item in items) {
            currentCoroutineContext().ensureActive()
            val metadata = Json.encodeToString(item).toByteArray()
            val (original, script) = songs.backupFiles(item)
            total += metadata.size + original.size + (script?.size ?: 0)
            require(total <= MAX_TOTAL)
            data.block(metadata, MAX_META)
            data.block(original, MAX_SOURCE)
            if (script != null) data.block(script, MAX_SCRIPT)
        }
        stream.on(false)
        data.write(digest.digest())
        data.flush()
        return items.size
    }

    suspend fun stage(input: InputStream, staging: File): Pair<BackupSettings, List<SongLibraryItem>> {
        val digest = MessageDigest.getInstance("SHA-256")
        val stream = DigestInputStream(input.buffered(), digest)
        val data = DataInputStream(stream)
        var total = 0L
        fun block(limit: Int): ByteArray {
            val size = data.readInt()
            require(size in 1..limit)
            total += size
            require(total <= MAX_TOTAL + MAX_SETTINGS)
            return ByteArray(size).also(data::readFully)
        }
        require(data.readInt() == MAGIC && data.readInt() == SCHEMA_VERSION)
        val settings = Json.decodeFromString<BackupSettings>(block(MAX_SETTINGS).decodeToString())
        settings.calibration?.let(LayoutCodec::decode)
        settings.previousLayout?.let(LayoutCodec::decode)
        val count = data.readInt()
        require(count in 0..MAX_SONGS)
        val entries = ArrayList<SongLibraryItem>(count)
        repeat(count) {
            currentCoroutineContext().ensureActive()
            val metadata = block(MAX_META)
            val item = Json.decodeFromString<SongLibraryItem>(metadata.decodeToString())
            require(!item.protectedSong && item.online?.remoteId?.startsWith("az.") != true)
            require(UUID.fromString(item.id).toString() == item.id && item.schemaVersion == 1)
            require(item.originalArtifact == "original" && item.playbackScriptArtifact ==
                (if (item.sourceType == SongSourceType.JSON) "original" else "script.json"))
            val dir = staging.resolve(item.id)
            require(dir.mkdir())
            val original = block(MAX_SOURCE)
            val script = if (item.sourceType == SongSourceType.JSON) original else block(MAX_SCRIPT)
            require(RealImportFileOperations.sha256(original) == item.contentHash)
            require(RealImportFileOperations.sha256(script) == item.scriptHash)
            val decoded = ScriptCodec.decode(script.decodeToString())
            require(decoded.events.isNotEmpty() && decoded.events.size == item.eventCount &&
                (item.scriptVersion == null || decoded.schemaVersion == item.scriptVersion))
            dir.resolve("metadata.json").writeBytes(metadata)
            dir.resolve("original").writeBytes(original)
            if (script !== original) dir.resolve("script.json").writeBytes(script)
            entries.add(item)
        }
        stream.on(false)
        val expected = ByteArray(32).also(data::readFully)
        require(MessageDigest.isEqual(digest.digest(), expected) && data.read() == -1)
        return settings to entries
    }
}
