package com.huanhren.deltaharmonica.online

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DrHydraLiveTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test(timeout = 180_000)
    fun publicCatalogAndScoreDecode() = runBlocking {
        assumeTrue(System.getenv("DH_LIVE_DR_HYDRA") == "1")
        val directory = temporary.newFolder()
        val repo = OnlineLibraryRepository(directory)
        val reopened = OnlineLibraryRepository(directory)
        suspend fun checkPage(request: CatalogRequest): OnlineCatalog {
            val start = System.nanoTime()
            val page = repo.page(OnlineSource.ORIGINAL, request, false)
            val fetched = System.nanoTime()
            val saved = reopened.page(OnlineSource.ORIGINAL, request, false)
            val restored = System.nanoTime()
            assertTrue(reopened.timings.value.isEmpty())
            assertEquals(page.entries.map { it.id }, saved.entries.map { it.id })
            assertEquals(page.nextCursor, saved.nextCursor)
            assertEquals(page.chart, saved.chart)
            println("${request.feed} rows=${page.entries.size} networkMs=${(fetched - start) / 1_000_000} localMs=${(restored - fetched) / 1_000_000} localRequests=0")
            return page
        }
        val catalog = checkPage(CatalogRequest())
        assertFalse(catalog.stale)
        assertTrue(catalog.entries.isNotEmpty())
        println("Dr-hydra catalog size: ${catalog.entries.size}")
        assertTrue(catalog.entries.size <= 50)
        catalog.nextCursor?.let {
            val more = checkPage(CatalogRequest(cursor = it))
            assertTrue(more.entries.size in 1..50)
            assertTrue(more.entries.first().id != catalog.entries.first().id)
            println("Second page: ${more.entries.size}")
        }
        for (feed in listOf(HydraFeed.DAY, HydraFeed.WEEK)) {
            val ranking = checkPage(CatalogRequest(feed))
            assertEquals(ranking.entries.size, ranking.chart.size)
            assertEquals(null, ranking.nextCursor)
            println("$feed: ${ranking.entries.size}, first=${ranking.entries.firstOrNull()?.title}")
        }
        val entry = catalog.entries.first()
        val score = repo.detail(entry, force = true)
        repo.timings.value.forEach { println(it) }
        assertEquals(entry.id, score.entry.id)
        assertFalse(score.stale)
        val snapshot = DfhsDecoder.decode(DfhsDecoder.decodeBase64(score.payload))
        assertTrue(snapshot.notes.isNotEmpty())
        assertEquals(score.entry.noteCount, snapshot.notes.size)
        println("Decoded ${score.entry.title}, ${snapshot.notes.size} notes")
    }
}
