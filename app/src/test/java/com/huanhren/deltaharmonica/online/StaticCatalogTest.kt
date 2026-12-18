package com.huanhren.deltaharmonica.online

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StaticCatalogTest {
    @get:Rule val folder = TemporaryFolder()

    @Test(timeout = 120_000) fun liveRanges() = runBlocking {
        org.junit.Assume.assumeTrue(System.getenv("DH_LIVE_STATIC") == "1")
        val repo = OnlineLibraryRepository(folder.newFolder())
        val failures = mutableListOf<String>()
        for (source in listOf(OnlineSource.GAME, OnlineSource.FOLK, OnlineSource.CLASSICAL, OnlineSource.TDHP, OnlineSource.SKY)) {
            try {
                val first = repo.catalog(source)
                val second = first.nextCursor?.let { repo.page(source, CatalogRequest(cursor = it), false) }
                println("$source ${first.entries.size} then ${second?.entries?.size}")
                assertTrue(first.entries.size in 1..50)
                if (second != null) {
                    assertEquals(50, first.entries.size)
                    assertTrue(second.entries.size in 1..50)
                    assertTrue(second.entries.none { it in first.entries })
                }
            } catch (e: Exception) {
                e.printStackTrace()
                failures.add("$source $e")
            }
        }
        assertTrue(failures.toString(), failures.isEmpty())
    }

    @Test fun splitCharactersResumeAtTheNextByteAndChangesDoNotCorruptTheCursor() = runBlocking {
        val file = (1..111).joinToString(",", "[", "]") {
            """{"id":"s$it","t":"乐曲$it","f":"main/game/s$it.mid","nn":4,"du":10}"""
        }.toByteArray()
        val offsets = mutableListOf<Int>()
        var etag = "v1"
        val repo = OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(), { 1L },
            CommunityTransport { url, _, _, _, headers ->
                if (url.endsWith("summary.json")) {
                    val json = """{"categories":[{"id":"game","count":111,"chunks":1}]}"""
                    OnlineLibraryClient.Response(json.toByteArray(), 1000L)
                } else {
                    val offset = headers.getValue("Range").substringAfter('=').substringBefore('-').toInt()
                    offsets += offset
                    val end = minOf(file.size, offset + 433)
                    OnlineLibraryClient.Response(file.copyOfRange(offset, end), 1000L, end < file.size, etag)
                }
            })
        val first = repo.catalog(OnlineSource.GAME)
        assertEquals("乐曲50", first.entries.last().title)
        assertTrue(offsets.last() + 433 < file.size)
        val request = CatalogRequest(cursor = first.nextCursor)
        etag = "v2"
        assertTrue(runCatching { repo.page(OnlineSource.GAME, request, false) }.exceptionOrNull() is OnlineLibraryException)
        val failedOffset = offsets.removeAt(offsets.lastIndex)
        etag = "v1"
        val second = repo.page(OnlineSource.GAME, request, false)
        assertTrue(failedOffset in offsets)
        assertEquals("乐曲51", second.entries.first().title)
        assertEquals("乐曲100", second.entries.last().title)
        assertEquals(offsets.indices.map { it * 433 }, offsets)
        val size = offsets.size
        assertEquals(second, repo.page(OnlineSource.GAME, request, false))
        assertEquals(size, offsets.size)
    }

    @Test fun firstPageStopsBeforeNextChunkAndUsesRanges() = runBlocking {
        val files = mutableListOf<String>()
        val repo = OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(), { 1L },
            CommunityTransport { url, _, _, _, headers ->
                val bytes = if (url.endsWith("summary.json")) {
                    """{"categories":[{"id":"game","count":104,"chunks":2}]}""".toByteArray()
                } else {
                    files += url.substringAfterLast('/')
                    val ids = if (url.endsWith("-0.json")) 1..73 else 74..104
                    val data = ids.joinToString(",", "[", "]") { i ->
                        """{"id":"s$i","t":"练习 } [ \" $i","f":"main/game/s$i.mid","du":1,"nn":1}"""
                    }.toByteArray()
                    assertTrue(headers.getValue("Range").startsWith("bytes=0-"))
                    data
                }
                OnlineLibraryClient.Response(bytes, 1000L)
            })
        val page = repo.catalog(OnlineSource.GAME)
        assertEquals(50, page.entries.size)
        assertEquals(listOf("cat-game-0.json"), files)
        assertNotNull(page.nextCursor)
        val second = repo.page(OnlineSource.GAME, CatalogRequest(cursor = page.nextCursor), false)
        assertEquals(50, second.entries.size)
        val last = repo.page(OnlineSource.GAME, CatalogRequest(cursor = second.nextCursor), false)
        assertEquals(4, last.entries.size)
        assertNull(last.nextCursor)
        assertEquals((1..104).map { "mg.s$it" }, (page.entries + second.entries + last.entries).map { it.id })
        assertEquals(listOf("cat-game-0.json", "cat-game-1.json"), files)
    }
}
