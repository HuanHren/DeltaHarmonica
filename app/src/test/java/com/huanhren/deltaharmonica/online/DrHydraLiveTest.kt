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
        val repo = OnlineLibraryRepository(temporary.newFolder())
        val catalog = repo.catalog(OnlineSource.ORIGINAL, force = true)
        assertFalse(catalog.stale)
        assertTrue(catalog.entries.isNotEmpty())
        println("Dr-hydra catalog size: ${catalog.entries.size}")
        assertTrue(catalog.entries.size <= 50)
        catalog.nextCursor?.let {
            val more = repo.hydraPage(CatalogRequest(cursor = it), false)
            assertTrue(more.entries.size in 1..50)
            assertTrue(more.entries.first().id != catalog.entries.first().id)
            println("Second page: ${more.entries.size}")
        }
        for (feed in listOf(HydraFeed.DAY, HydraFeed.WEEK)) {
            val ranking = repo.hydraPage(CatalogRequest(feed), false)
            assertEquals(ranking.entries.size, ranking.chart.size)
            assertEquals(null, ranking.nextCursor)
            println("$feed: ${ranking.entries.size}, first=${ranking.entries.firstOrNull()?.title}")
        }
        val entry = catalog.entries.first()
        val score = repo.detail(entry, force = true)
        assertEquals(entry.id, score.entry.id)
        assertFalse(score.stale)
        val snapshot = DfhsDecoder.decode(DfhsDecoder.decodeBase64(score.payload))
        assertTrue(snapshot.notes.isNotEmpty())
        assertEquals(score.entry.noteCount, snapshot.notes.size)
        println("Decoded ${score.entry.title}, ${snapshot.notes.size} notes")
    }
}
