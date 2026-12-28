package com.huanhren.deltaharmonica.online

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibrarySourcePolicyTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyFourSourcesAfterUpgrade() {
        assertEquals(listOf("azure", "dr-hydra-dfh-public", "tdhp", "precision-midi-deltaforce"),
            OnlineSource.entries.map { it.key })
        assertEquals("azure", OnlineSource.fromId("az.song_1")?.key)
        assertEquals(OnlineSource.ORIGINAL, OnlineSource.fromId("song_1"))
        assertNull(OnlineSource.fromId("az../song_1"))
    }

    @Test fun defaultsAndLegacyIds() {
        for (key in listOf(null, "removed", "sky-piano", "midicn-game", "midicn-british", "midicn-classical"))
            assertEquals(OnlineSource.AZURE, OnlineSource.resolve(key))
        OnlineSource.entries.forEach { assertEquals(it, OnlineSource.resolve(it.key)) }
        assertEquals("song_1", OnlineSource.wireId("az.song_1"))
        assertNull(OnlineSource.storedSourceKey("mg../a"))
    }

    @Test fun cleanupPreservesOtherSourcesAndUserFiles() {
        val dir = folder.newFolder()
        listOf("score-mg.test.cache", "page-sky-piano-0.cache", "catalog-midicn-british.cache",
            "score-song_1.cache", "mg.test.dfhs", "score-mg.test.cache.extra").forEach { dir.resolve(it).writeText("ok") }
        OnlineLibraryCache(dir).retireOldProviders()
        assertEquals(setOf("mg.test.dfhs", "score-song_1.cache", "score-mg.test.cache.extra"), dir.list()!!.toSet())
    }

    @Test fun retiredFavoritesNeverFetch() = runBlocking {
        var requests = 0
        val repo = OnlineLibraryRepository(folder.newFolder(), OnlineLibraryConfig(), { 0L }) { _,_,_,_,_ ->
            requests++
            error("retired request")
        }
        for (id in listOf("mg.test", "mc.a", "mf.b", "sky.0123456789abcdef01234567")) {
            assertNull(OnlineSource.fromId(id))
            val failure = runCatching { repo.detail(id) }.exceptionOrNull()
            assertEquals(OnlineLibraryException.Kind.INVALID_ID, (failure as OnlineLibraryException).kind)
        }
        assertEquals(0, requests)
    }
}
