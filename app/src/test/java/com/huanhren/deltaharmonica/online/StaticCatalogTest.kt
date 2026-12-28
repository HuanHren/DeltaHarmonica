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
        for (source in listOf(OnlineSource.TDHP)) {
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
        val file = (1..111).joinToString(",", """{"sha":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","tree":[""", "]}") {
            """{"type":"blob","path":"src/DeltaHarmonica/scores/乐曲$it.txt"}"""
        }.toByteArray()
        val offsets = mutableListOf<Int>()
        var etag = "v1"
        val repo = OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(), { 1L },
            CommunityTransport { url, _, _, _, headers ->
                run {
                    val offset = headers.getValue("Range").substringAfter('=').substringBefore('-').toInt()
                    offsets += offset
                    val end = minOf(file.size, offset + 433)
                    OnlineLibraryClient.Response(file.copyOfRange(offset, end), 1000L, end < file.size, etag)
                }
            })
        val first = repo.catalog(OnlineSource.TDHP)
        assertEquals("乐曲50", first.entries.last().title)
        assertTrue(offsets.last() + 433 < file.size)
        val request = CatalogRequest(cursor = first.nextCursor)
        etag = "v2"
        assertTrue(runCatching { repo.page(OnlineSource.TDHP, request, false) }.exceptionOrNull() is OnlineLibraryException)
        val failedOffset = offsets.removeAt(offsets.lastIndex)
        etag = "v1"
        val second = repo.page(OnlineSource.TDHP, request, false)
        assertTrue(failedOffset in offsets)
        assertEquals("乐曲51", second.entries.first().title)
        assertEquals("乐曲100", second.entries.last().title)
        assertEquals(offsets.indices.map { it * 433 }, offsets)
        val size = offsets.size
        assertEquals(second, repo.page(OnlineSource.TDHP, request, false))
        assertEquals(size, offsets.size)
    }

}
