package com.huanhren.deltaharmonica.online

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OnlineLibraryCacheTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun cancelledResponseCannotReplaceARefresh() =
        checkLateResponse(OnlineLibraryCache.Record("old", 200L))

    @Test fun cancelledEvictionCannotDeleteARefresh() = checkLateResponse(null)

    private fun checkLateResponse(stale: OnlineLibraryCache.Record?) = runBlocking {
        val cache = OnlineLibraryCache(temporary.root)
        val epoch = cache.generation()
        val fresh = OnlineLibraryCache.Record("fresh", 300L)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val old = launch(Dispatchers.IO) {
            // Model a non-suspending encode that finishes after the last reader leaves.
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            cache.write("catalog.cache", stale, epoch, 1024)
        }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            old.cancel()
            cache.write("catalog.cache", fresh, epoch, 1024)
        } finally {
            release.countDown()
        }
        old.join()
        assertTrue(old.isCancelled)
        assertEquals(fresh, cache.read("catalog.cache", 1024))
    }
}
