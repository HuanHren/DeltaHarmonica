package com.huanhren.deltaharmonica.online

import java.net.URI
import java.net.URLEncoder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CommunityLibraryTest {
    @get:Rule val folder = TemporaryFolder()
    private val midi = "4d546864000000060000000101e04d54726b0000000d00903c608360803c0000ff2f00"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private var time = 1000L
    private val requests = mutableListOf<String>()
    @Test fun tdhpLoadsOnlySelectedScoreAndPreservesRestsAccidentalsAndLengths() = runBlocking {
        val source = OnlineSource.entries.single { it.key == "tdhp" }
        val commit = "a".repeat(40)
        val tree = """{"sha":"$commit","truncated":false,"tree":[
            {"path":"src/DeltaHarmonica/scores/A B.txt","type":"blob"},
            {"path":"src/other.txt","type":"blob"}]}"""
        val text = "@format=DHScore/1\n@title=A B\n@bpm=120\n@gap=25\n\n1, 0_ #4_. 1'-"
        val repo = OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(), { time },
            CommunityTransport { url, _, _, _, _ ->
                requests += url
                val value = when {
                    url.endsWith("/git/trees/main?recursive=1") -> tree
                    url.endsWith("@$commit/src/DeltaHarmonica/scores/A%20B.txt") ->
                        throw OnlineLibraryException(OnlineLibraryException.Kind.NETWORK, "test timeout")
                    url.endsWith("/$commit/src/DeltaHarmonica/scores/A%20B.txt") -> text
                    else -> error("Unexpected request $url")
                }
                OnlineLibraryClient.Response(value.toByteArray(), 500L)
            })
        val entry = repo.catalog(source).entries.single()
        assertEquals(1, requests.size)
        assertEquals("A B", entry.title)
        assertEquals(source, OnlineSource.fromId(entry.id))
        val detail = repo.detail(entry.id)
        val notes = decode(detail)
        assertEquals(listOf(48, 66, 72), notes.map { it.pitch })
        assertEquals(listOf(0L, 750L, 1125L), notes.map { it.startMs })
        assertEquals(listOf(475L, 350L, 975L), notes.map { it.durationMs })
        assertEquals(detail, repo.detail(entry))
        assertEquals(3, requests.size)
    }

    @Test fun tdhpMirrorRejectsChangedFilesAndNonScorePaths() = runBlocking {
        val text = "@format=DHScore/1\n@title=练习\n@bpm=100\n@gap=25\n\n1 2 3"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
        val hash = java.util.Base64.getEncoder().encodeToString(digest)
        var path = "/src/DeltaHarmonica/scores/../A.txt"
        var response = text + " 4"
        val repo = OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(), { time },
            CommunityTransport { url, _, _, _, _ ->
                val body = when {
                    url.startsWith("https://api.github.com/") ->
                        throw OnlineLibraryException(OnlineLibraryException.Kind.NETWORK, "test timeout")
                    url.startsWith("https://data.jsdelivr.com/") -> """{"files":[{"name":"$path","hash":"$hash"}]}"""
                    url.endsWith("/scores/A.txt") -> response
                    else -> error("Unexpected URL $url")
                }
                OnlineLibraryClient.Response(body.toByteArray(), 500L)
            })
        expectFailure(OnlineLibraryException.Kind.PROTOCOL) { repo.catalog(OnlineSource.TDHP) }
        path = "/src/DeltaHarmonica/scores/A.txt"
        val song = repo.catalog(OnlineSource.TDHP).entries.single()
        expectFailure(OnlineLibraryException.Kind.PROTOCOL) { repo.detail(song) }
        response = text
        assertEquals(listOf(60, 62, 64), decode(repo.detail(song)).map { it.pitch })
    }

    @Test fun invalidTdhpBodyAndUnsafeFileNamesAreRejected() {
        val entry = OnlineEntry("td.test", "练习", "", "", emptyList(), 0, 0.0, 0, 0, 0)
        for (body in listOf("", "0 0", "#0", "1 2 8", "3'''", "1 foo", "7''")) {
            assertThrows(IllegalArgumentException::class.java) {
                TdhpLibrary.score(entry, "@format=DHScore/1\n@bpm=90\n@gap=10\n\n$body")
            }
        }
        assertThrows(IllegalArgumentException::class.java) { TdhpLibrary.scoreUrl("b".repeat(40), "../曲") }
    }
    @Test fun precisionLoadsSearchedScoreWithPerSongTokenAndUtf8FileName() = runBlocking {
        val remoteName = "A B-作者-三角洲行动.mid"
        val href = URI(null, null, "/song/$remoteName", null).toASCIIString()
        val pageUrl = URI("https", "precisionmidi.cloud", "/song/$remoteName", null).toASCIIString()
        val downloadUrl = "https://precisionmidi.cloud/deltamusic/get?name=" +
            URLEncoder.encode(remoteName, "UTF-8") + "&v=1.0.5"
        val catalog = """
            <a class="row" href="$href"><span class="no">1</span><span class="t">A &amp; B</span><span class="m"><span class="u">上传者</span><span>54 秒</span><span class="badge b2">普通</span></span></a>
        """.trimIndent()
        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        val repo = OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(), { time },
            CommunityTransport { url, limit, _, progress, headers ->
                calls += url to headers
                val bytes = when (url) {
                    "https://precisionmidi.cloud/game/deltaforce" -> catalog.toByteArray()
                    pageUrl -> "<script>var PUB=\"dm7f3a91c4e8b26d5a03f7c1e94b8d62\";</script>".toByteArray()
                    downloadUrl -> {
                        progress?.invoke(midi.size.toLong(), midi.size.toLong())
                        midi
                    }
                    else -> error("Unexpected URL $url")
                }
                check(bytes.size <= limit)
                OnlineLibraryClient.Response(bytes, 500L)
            })

        val entry = repo.catalog(OnlineSource.PRECISION).search("A & B").single()
        assertEquals("上传者", entry.uploader)
        assertEquals(54_000L, entry.durationMs)
        assertEquals(2, entry.difficulty)
        assertTrue(entry.id.matches(Regex("pm\\.[a-f0-9]{24}")))
        assertEquals(OnlineSource.PRECISION, OnlineSource.fromId(entry.id))
        assertEquals(entry, repo.catalog(OnlineSource.PRECISION).search("上传者").single())

        var read = 0L
        val score = repo.detail(entry) { count, _ -> read = count }
        assertEquals(midi.size.toLong(), read)
        assertEquals(60, decode(score).single().pitch)
        assertEquals(500L, decode(score).single().durationMs)
        assertEquals("dm7f3a91c4e8b26d5a03f7c1e94b8d62", calls.last().second["X-DM-Token"])
        assertEquals(downloadUrl, calls.last().first)
        assertEquals(score, repo.detail(entry))
        assertEquals(3, calls.size)
    }

    private fun decode(score: OnlineScore) = DfhsDecoder.decode(DfhsDecoder.decodeBase64(score.payload)).notes

    private suspend fun expectFailure(kind: OnlineLibraryException.Kind, action: suspend () -> Unit) {
        try {
            action()
            fail("Expected $kind")
        } catch (e: OnlineLibraryException) {
            assertEquals(kind, e.kind)
        }
    }
}
