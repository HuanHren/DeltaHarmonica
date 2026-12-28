package com.huanhren.deltaharmonica.data

import com.huanhren.deltaharmonica.midi.MonophonyPolicy
import com.huanhren.deltaharmonica.midi.PerformanceScript
import com.huanhren.deltaharmonica.midi.ScriptEvent
import com.huanhren.deltaharmonica.model.Region
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.model.DefaultLayouts
import com.huanhren.deltaharmonica.ui.MidiWorkspace
import com.huanhren.deltaharmonica.ui.OnlineConversionOptions
import com.huanhren.deltaharmonica.ui.loadLibrarySong
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class OnlineSongPersistenceTest {
    @get:Rule val temporary = TemporaryFolder()
    // Synthetic single note, 480 PPQ, 120 BPM, pitch 60 for one beat.
    private val original = Base64.getUrlDecoder().decode("c3HzCGZ8wMzAyPAglpGBhQXEYLYBAA")
    private val script = PerformanceScript(1, "profile", "fingerprint", "song.dfhs", 0,
        MonophonyPolicy.HIGHEST_NOTE, false, listOf(ScriptEvent(0, 500, 60, "NOTE_1", Region.NATURAL, false)))
    private val source = OnlineSongOrigin("public1", 42)

    @Test fun sameBytesDifferentSources() = runBlocking {
        val az = OnlineSongOrigin("az.public1", 42, source = "azure")
        for (order in listOf(listOf(source, az), listOf(az, source))) {
            val dir = temporary.newFolder()
            val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
            val storage = AzureSongStorage { key }
            val repo = SongLibraryRepository(dir, protectedFiles = storage)
            val items = order.map { repo.addOnline("Track", original, script, emptyList(), it) }
            assertNotEquals(items[0].id, items[1].id)
            val item = items[order.indexOf(az)]
            assertFalse(dir.resolve(item.id).resolve("original").readBytes().contentEquals(original))
            assertFalse(dir.resolve(item.id).resolve("script.json").readText().contains("NOTE_1"))
            assertEquals(1, LibraryBackup.write(java.io.ByteArrayOutputStream(), repo, BackupSettings()))
            assertEquals(script, repo.readScript(item.id))
            val reopened = SongLibraryRepository(dir, protectedFiles = storage)
            assertArrayEquals(original, reopened.readOriginal(item.id))
            assertEquals(script, reopened.readScript(item.id))
            val file = dir.resolve(item.id).resolve("original")
            file.writeBytes(file.readBytes().apply { this[lastIndex]++ })
            assertTrue(runCatching { reopened.readOriginal(item.id) }.isFailure)
        }
    }

    @Test fun schemaBackupIncludesExternalDownloadsFavoritesAndSettingsAndChecksBeforeRestore() = runBlocking {
        val docs = Documents()
        val from = SongLibraryRepository(temporary.newFolder(), documents = docs)
        from.changeDownloadDirectory("music", move = false)
        val song = from.addOnline("歌曲", original, script, emptyList(), source)
        val local = from.add("local", SongSourceType.JSON,
            com.huanhren.deltaharmonica.midi.ScriptCodec.encode(script).toByteArray(), script, emptyList())
        from.toggleLocalFavorite(local.id)
        val settings = BackupSettings(calibration = LayoutCodec.encode(DefaultLayouts.create()), preferences = mapOf(
            "overlay_music" to mapOf("favorites" to PreferenceValue("text", listOf("[]"))),
            "player_ui" to mapOf("studio_scale" to PreferenceValue("float", listOf("1.2")))))
        val stream = java.io.ByteArrayOutputStream()
        assertEquals(2, LibraryBackup.write(stream, from, settings))
        val good = stream.toByteArray()
        val to = SongLibraryRepository(temporary.newFolder())
        for (invalid in listOf(good.copyOf().apply { this[7] = 9 }, good.copyOf(good.size - 4),
            good.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }, good + 1.toByte())) {
            assertTrue(runCatching { to.restoreBackup(invalid.inputStream()) { fail("Unverified settings") } }.isFailure)
            assertTrue(to.items.value.isEmpty())
        }
        assertTrue(runCatching { to.restoreBackup(good.inputStream()) { error("injected settings failure") } }.isFailure)
        assertTrue(to.items.value.isEmpty())
        assertEquals(2, to.restoreBackup(good.inputStream()) { assertEquals(settings, it) })
        assertArrayEquals(original, to.readOriginal(song.id))
        assertTrue(to.get(local.id)!!.favorite)
        assertEquals(script, to.readScript(song.id))
        assertEquals(2, to.restoreBackup(good.inputStream()) {})
        assertEquals(2, to.items.value.size)
    }

    private class Documents : DownloadDocuments {
        val files = mutableMapOf<String, ByteArray>()
        var corrupt = false
        override fun connect(tree: String) = Unit
        override fun create(tree: String, name: String, bytes: ByteArray): String {
            val path = "$tree/$name"
            check(path !in files)
            files[path] = if (corrupt) byteArrayOf(1) else bytes
            return path
        }
        override fun read(document: String) = files.getValue(document)
        override fun remove(document: String) { check(files.remove(document) != null) }
    }

    @Test fun changingFolderCanMoveVerifiedDownloadsAndKeepPlaybackAcrossRestarts() = runBlocking {
        val root = temporary.newFolder()
        val docs = Documents()
        val library = SongLibraryRepository(root, documents = docs)
        val saved = library.addOnline("歌曲", original, script, emptyList(), source)
        val local = File(root, "${saved.id}/original")
        val other = File(root, "unrelated").apply { writeText("keep") }
        library.changeDownloadDirectory("music", move = false)
        assertTrue(local.isFile)
        assertTrue(docs.files.isEmpty())
        library.changeDownloadDirectory("music", move = true)
        assertFalse(local.exists())
        assertTrue(docs.files.keys.single().endsWith(".dfhs"))
        val reopened = SongLibraryRepository(root, documents = docs)
        reopened.refresh()
        assertEquals("music", reopened.downloadDirectory())
        assertEquals(saved, reopened.findOnline(source.remoteId))
        assertEquals(script, reopened.readScript(saved.id))
        assertTrue(reopened.problems.value.isEmpty())
        docs.files["music/unrelated"] = byteArrayOf(3)
        docs.corrupt = true
        assertTrue(runCatching { reopened.changeDownloadDirectory("broken", move = true) }.isFailure)
        assertEquals("music", reopened.downloadDirectory())
        assertArrayEquals(original, reopened.readOriginal(saved.id))
        assertEquals(2, docs.files.size)
        reopened.changeDownloadDirectory(null, move = true)
        assertArrayEquals(original, local.readBytes())
        assertEquals(setOf("music/unrelated"), docs.files.keys)
        assertEquals("keep", other.readText())
    }

    @Test fun newDownloadsUseChosenFolderAndChangedFilesAreProtected() = runBlocking {
        val root = temporary.newFolder()
        val docs = Documents()
        val library = SongLibraryRepository(root, documents = docs)
        library.changeDownloadDirectory("music", move = false)
        val saved = library.addOnline("A/B", original, script, emptyList(), source)
        val path = docs.files.keys.single()
        assertEquals("music", path.substringBeforeLast('/'))
        assertFalse(File(root, "${saved.id}/original").exists())
        assertArrayEquals(original, library.readOriginal(saved.id))
        docs.files[path] = byteArrayOf(7)
        assertTrue(runCatching { library.changeDownloadDirectory(null, move = true) }.isFailure)
        assertTrue(runCatching { library.delete(saved.id) }.isFailure)
        assertArrayEquals(byteArrayOf(7), docs.files[path])
        docs.files[path] = original
        assertTrue(library.delete(saved.id))
        assertTrue(docs.files.isEmpty())
    }

    @Test fun roundTripsAndActivatesWithoutAnyNetworkDependency() = runBlocking {
        val root = temporary.newFolder()
        val item = SongLibraryRepository(root).addOnline("歌曲", original, script, listOf("warning"), source)
        val reopened = SongLibraryRepository(root)
        reopened.refresh()
        assertEquals(item, reopened.findOnline(source.remoteId))
        assertEquals(SongSourceType.ONLINE_DFHS, item.sourceType)
        assertEquals("歌曲.dfhs", item.originalFileName)
        assertEquals(RealImportFileOperations.sha256(original), item.contentHash)
        assertArrayEquals(original, reopened.readOriginal(item.id))
        assertEquals(script, reopened.readScript(item.id))
        val workspace = MidiWorkspace()
        loadLibrarySong(reopened, item.id, workspace)
        assertEquals(item.id, workspace.songId)
        assertEquals(script, workspace.report?.script)
        assertEquals(listOf("warning"), workspace.report?.warnings)
    }

    @Test fun communityDownloadsRoundTripAndLegacyAliasesStillOpen() = runBlocking {
        val root = temporary.newFolder()
        val library = SongLibraryRepository(root)
        val game = OnlineSongOrigin("mg.song-01", 0, source = "midicn-game")
        val saved = library.addOnline("Game", original, script, emptyList(), game)
        val legacy = library.addOnline("Legacy", original, script, emptyList(), source)
        assertEquals(saved.id, legacy.id)
        val reopened = SongLibraryRepository(root)
        reopened.refresh()
        assertEquals("midicn-game", reopened.findOnline(game.remoteId)?.online?.source)
        assertEquals(saved.id, reopened.findOnline(source.remoteId)?.id)
        assertEquals(script, reopened.readScript(saved.id))
        try {
            library.addOnline("Bad source", original, script, emptyList(), game.copy(source = "midicn-british"))
            fail("A mismatched source must be rejected")
        } catch (_: IllegalArgumentException) {
            assertEquals(1, reopened.items.value.size)
        }
    }

    @Test fun deduplicatesConcurrentWritesAndPersistsAnAliasWithoutChangingLocalName() = runBlocking {
        val root = temporary.newFolder()
        val library = SongLibraryRepository(root)
        val first = async { library.addOnline("歌曲", original, script, emptyList(), source) }
        val second = async { SongLibraryRepository(root).addOnline("歌曲", original, script, emptyList(), source) }
        val item = first.await()
        assertEquals(item.id, second.await().id)
        library.rename(item.id, "我的歌曲")
        val alias = source.copy(remoteId = "public2", revisions = mapOf("public2" to 45L), updatedAt = 45)
        assertEquals(item.id, library.addOnline("另一标题", original, script, emptyList(), alias).id)
        val reopened = SongLibraryRepository(root)
        reopened.refresh()
        assertEquals(1, reopened.items.value.size)
        assertEquals("我的歌曲", reopened.findOnline("public2")?.displayName)
        assertEquals(45L, reopened.findOnline("public2")?.online?.revision("public2"))
    }

    @Test fun anExplicitRevisionKeepsTheRenamedOriginalAndDamagedFilesCanBeReplaced() = runBlocking {
        val root = temporary.newFolder()
        val library = SongLibraryRepository(root)
        val first = library.addOnline("歌曲", original, script, emptyList(), source)
        library.rename(first.id, "我改过的曲名")
        val replacement = original + 0.toByte()
        val revision = OnlineSongOrigin("public1", 50)
        val updated = library.addOnline("歌曲", replacement, script, emptyList(), revision, allowNewRevision = true)
        assertNotEquals(first.id, updated.id)
        assertEquals("我改过的曲名", library.get(first.id)?.displayName)
        assertEquals(updated.id, library.findOnline("public1")?.id)
        root.resolve(updated.id).resolve("original").writeText("damaged")
        library.refresh()
        assertTrue(library.problems.value.containsKey(updated.id))
        assertEquals(first.id, library.findOnline("public1")?.id)
        val recovered = library.addOnline("歌曲", replacement, script, emptyList(), revision, allowNewRevision = true)
        assertNotEquals(updated.id, recovered.id)
        assertArrayEquals(replacement, library.readOriginal(recovered.id))
    }

    @Test fun writeFailureLeavesNoPartialSong() = runBlocking {
        val root = temporary.newFolder()
        val operations = object : ImportFileOperations by RealImportFileOperations {
            override fun openScriptOutput(file: File): java.io.OutputStream = throw IOException("script write failure")
        }
        assertThrows(IOException::class.java) {
            runBlocking {
                SongLibraryRepository(root, operations).addOnline("歌曲", original, script, emptyList(), source)
            }
        }
        val reopened = SongLibraryRepository(root)
        reopened.refresh()
        assertNull(reopened.findOnline(source.remoteId))
        assertTrue(reopened.items.value.isEmpty())
        assertTrue(root.listFiles().orEmpty().none { it.name.startsWith(".pending-") })
    }

    @Test fun cancelledAfterPublicationStillUpdatesTheLocalLibrary() = runBlocking {
        val root = temporary.newFolder()
        val published = CountDownLatch(1)
        val release = CountDownLatch(1)
        val operations = object : ImportFileOperations by RealImportFileOperations {
            override fun publishDirectory(source: File, target: File) {
                RealImportFileOperations.publishDirectory(source, target)
                published.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
        }
        val library = SongLibraryRepository(root, operations)
        val task = launch { library.addOnline("歌曲", original, script, emptyList(), source) }
        try {
            assertTrue(withContext(Dispatchers.IO) { published.await(10, TimeUnit.SECONDS) })
            task.cancel()
        } finally {
            release.countDown()
        }
        task.join()
        val item = library.items.value.single()
        assertEquals(source.remoteId, item.online?.remoteId)
        assertEquals(script, library.readScript(item.id))
    }

    @Test fun malformedMetadataIsReportedAndAValidDownloadCanBeSaved() = runBlocking {
        val root = temporary.newFolder()
        val library = SongLibraryRepository(root)
        val first = library.addOnline("歌曲", original, script, emptyList(), source)
        root.resolve(first.id).resolve("metadata.json").writeText("{invalid")
        library.refresh()
        assertTrue(library.problems.value.containsKey(first.id))
        assertNull(library.findOnline(source.remoteId))
        val saved = library.addOnline("歌曲", original, script, emptyList(), source)
        assertNotEquals(first.id, saved.id)
        assertArrayEquals(original, library.readOriginal(saved.id))
    }

    @Test fun adjustsTheCurrentPlaybackFromTheOfflineOriginalWithoutReplacingItsScript() = runBlocking {
        val root = temporary.newFolder()
        val library = SongLibraryRepository(root)
        val item = library.addOnline("歌曲", original, script, emptyList(), source)
        val workspace = MidiWorkspace()
        val options = OnlineConversionOptions(MonophonyPolicy.LOWEST_NOTE, 1)
        loadLibrarySong(library, item.id, workspace, DefaultLayouts.create(), options)
        val current = requireNotNull(workspace.report).script
        assertEquals(61, current.events.single().midiNote)
        assertEquals(1, current.transpose)
        assertEquals(MonophonyPolicy.LOWEST_NOTE, current.monophonyPolicy)
        assertEquals(script, library.readScript(item.id))
        assertEquals(source, library.get(item.id)?.online)
    }
}
