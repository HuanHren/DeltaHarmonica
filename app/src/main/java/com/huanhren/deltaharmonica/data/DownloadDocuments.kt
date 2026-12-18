package com.huanhren.deltaharmonica.data

import android.content.ContentResolver
import android.content.Intent
import android.provider.DocumentsContract
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface DownloadDocuments {
    fun connect(tree: String)
    fun create(tree: String, name: String, bytes: ByteArray): String
    fun read(document: String): ByteArray
    fun remove(document: String)
}

internal class AndroidDownloadDocuments(private val resolver: ContentResolver) : DownloadDocuments {
    override fun connect(tree: String) {
        val uri = tree.toUri()
        require(uri.scheme == ContentResolver.SCHEME_CONTENT && DocumentsContract.isTreeUri(uri))
        resolver.takePersistableUriPermission(uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        val directory = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        val flags = DocumentsContract.Document.COLUMN_FLAGS
        check(resolver.query(directory, arrayOf(flags), null, null, null)?.use {
            it.moveToFirst() && it.getInt(0) and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE != 0
        } == true)
    }

    override fun create(tree: String, name: String, bytes: ByteArray): String {
        val uri = tree.toUri()
        val directory = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
        val file = checkNotNull(DocumentsContract.createDocument(resolver, directory, "application/octet-stream", name))
        try {
            checkNotNull(resolver.openOutputStream(file, "w")).use { it.write(bytes) }
            return file.toString()
        } catch (e: Exception) {
            runCatching { remove(file.toString()) }.exceptionOrNull()?.let(e::addSuppressed)
            throw e
        }
    }

    override fun read(document: String): ByteArray =
        checkNotNull(resolver.openInputStream(document.toUri())).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val size = input.read(buffer)
                if (size < 0) break
                require(size <= 2_000_000 - output.size())
                output.write(buffer, 0, size)
            }
            output.toByteArray()
        }

    override fun remove(document: String) {
        check(DocumentsContract.deleteDocument(resolver, document.toUri()))
    }
}

@Serializable
internal data class DownloadFile(val tree: String, val document: String)

@Serializable
internal data class DownloadLocations(
    val directory: String? = null,
    val files: Map<String, DownloadFile> = emptyMap(),
)

/** The library lock protects the index. Paths to existing files survive a change of default folder. */
internal class DownloadStorage(private val root: File, private val documents: DownloadDocuments?) {
    private val index = File(root, ".downloads.json")
    private var current: DownloadLocations? = null
    val locations: DownloadLocations
        get() = current ?: (if (index.exists()) Json.decodeFromString<DownloadLocations>(index.readText())
            else DownloadLocations()).also { current = it }

    private fun commit(next: DownloadLocations) {
        root.mkdirs()
        val temporary = File(root, ".downloads-${UUID.randomUUID()}")
        try {
            FileOutputStream(temporary).use {
                it.write(Json.encodeToString(next).toByteArray())
                it.fd.sync()
            }
            Files.move(temporary.toPath(), index.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            current = next
        } finally {
            temporary.delete()
        }
    }

    private fun local(item: SongLibraryItem) = File(root, "${item.id}/original")

    fun read(item: SongLibraryItem, localRead: (File) -> ByteArray): ByteArray {
        val link = if (item.online == null) null else locations.files[item.id]
        return if (link == null) localRead(local(item)) else checkNotNull(documents).read(link.document)
    }

    private fun checked(item: SongLibraryItem, file: DownloadFile?): ByteArray {
        val bytes = if (file == null) {
            val path = local(item)
            check(!Files.isSymbolicLink(path.toPath()) && path.isFile)
            path.readBytes()
        } else checkNotNull(documents).read(file.document)
        check(RealImportFileOperations.sha256(bytes) == item.contentHash) { "曲谱校验失败，已保留原文件" }
        return bytes
    }

    private fun remove(item: SongLibraryItem, file: DownloadFile?) {
        if (file == null) check(local(item).delete()) else checkNotNull(documents).remove(file.document)
    }

    fun delete(item: SongLibraryItem) {
        val link = locations.files[item.id] ?: return
        checked(item, link)
        remove(item, link)
        commit(locations.copy(files = locations.files - item.id))
    }

    private fun copy(item: SongLibraryItem, target: String?, bytes: ByteArray): DownloadFile? {
        if (target == null) {
            val path = local(item)
            check(path.createNewFile())
            try {
                FileOutputStream(path).use { it.write(bytes); it.fd.sync() }
            } catch (e: Exception) {
                path.delete()
                throw e
            }
            return null
        }
        val title = item.displayName.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_").trim().take(60)
        val name = "$title-${item.id.take(8)}.dfhs"
        return DownloadFile(target, checkNotNull(documents).create(target, name, bytes))
    }

    // Until the whole batch is verified and the index atomically replaced, every old file remains live.
    fun change(target: String?, items: List<SongLibraryItem>, context: kotlin.coroutines.CoroutineContext): Int {
        if (target != null) checkNotNull(documents).connect(target)
        val before = locations
        val changes = mutableMapOf<SongLibraryItem, DownloadFile?>()
        val next = before.files.toMutableMap()
        try {
            for (item in items) {
                context.ensureActive()
                val link = before.files[item.id]
                if (item.online == null || link?.tree == target) continue
                val fresh = copy(item, target, checked(item, link))
                changes[item] = fresh
                checked(item, fresh)
                if (fresh == null) next.remove(item.id) else next[item.id] = fresh
            }
            context.ensureActive()
            commit(DownloadLocations(target, next))
        } catch (e: Exception) {
            changes.forEach { (item, file) ->
                runCatching { remove(item, file) }.exceptionOrNull()?.let(e::addSuppressed)
            }
            throw e
        }
        return changes.keys.count { item ->
            val old = before.files[item.id]
            runCatching { checked(item, old); remove(item, old) }.isFailure
        }
    }

    fun <T> publish(item: SongLibraryItem, bytes: ByteArray, publishLocal: () -> T): T {
        val target = if (item.online != null) locations.directory else null
        if (target == null) return publishLocal()
        val before = locations
        val fresh = checkNotNull(copy(item, target, bytes))
        try {
            checked(item, fresh)
            commit(before.copy(files = before.files + (item.id to fresh)))
            return publishLocal()
        } catch (e: Exception) {
            if (!File(root, item.id).exists()) {
                if (locations != before) commit(before)
                runCatching { remove(item, fresh) }.exceptionOrNull()?.let(e::addSuppressed)
            }
            throw e
        }
    }
}
