package com.huanhren.deltaharmonica

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.online.DrHydraInstallation
import com.huanhren.deltaharmonica.online.CatalogRequest
import com.huanhren.deltaharmonica.online.OnlineSource
import com.huanhren.deltaharmonica.online.OnlineLibraryRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DrHydraInstallationDeviceTest {
    private val app get() =
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as IsolatedTestApplication

    @Test fun unreadableRecordCanBeReplacedAndReopened() {
        requireIsolatedTestHost()
        val file = app.newTestDirectory("hydra_storage").resolve("identity.bin")
        val store = DrHydraInstallation(file)
        assertNull(store.read())
        store.write("isolated-fixture")
        val secondary = file.resolveSibling("identity.bin.secondary")
        assertFalse(file.readBytes().contentEquals(secondary.readBytes()))
        assertEquals("isolated-fixture", DrHydraInstallation(file).read())
        val damaged = file.readBytes()
        damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
        file.writeBytes(damaged)
        assertEquals("isolated-fixture", store.read())
        assertTrue(store.needsRepair)
        assertArrayEquals(damaged, file.readBytes())
        secondary.writeBytes(byteArrayOf(1))
        assertNull(store.read())
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(store.read())
        store.write("replacement")
        assertEquals("replacement", DrHydraInstallation(file).read())
        val healthy = file.readBytes()
        secondary.writeBytes(byteArrayOf(2))
        assertEquals("replacement", store.read())
        assertTrue(store.needsRepair)
        store.write("replacement")
        assertArrayEquals(healthy, file.readBytes())
        file.writeBytes(byteArrayOf(1))
        assertEquals("replacement", DrHydraInstallation(file).read())
    }

    @Test(timeout = 150_000) fun liveCatalogRecoversOnceAndReusesRecord() = runBlocking {
        requireIsolatedTestHost()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveOnlineLibrary") == "true")
        // Keep the isolated app foregrounded while waiting for the network on HyperOS.
        withIsolatedActivity {
            val folder = app.newTestDirectory("hydra_live")
            val file = folder.resolve("identity.bin")
            DrHydraInstallation(file).write("local-test-fixture")
            val secondary = file.resolveSibling("identity.bin.secondary")
            secondary.writeBytes(byteArrayOf(1))
            val damaged = file.readBytes()
            damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
            file.writeBytes(damaged)
            fun repo() = OnlineLibraryRepository(folder.resolve("cache"), file)
            fun report(message: String) {
                InstrumentationRegistry.getInstrumentation().sendStatus(2,
                    android.os.Bundle().apply { putString("hydraTiming", message) })
            }
            val initial = repo()
            val first = initial.page(OnlineSource.ORIGINAL, CatalogRequest(), false)
            initial.timings.value.forEach { report(it.toString()) }
            assertFalse(first.stale)
            assertTrue(first.entries.size in 1..50)
            val original = DrHydraInstallation(file).read()
            assertFalse(original.isNullOrBlank())
            val spare = secondary.readBytes()
            // Simulate a cold start with only the secondary record available.
            file.writeBytes(byteArrayOf(1))
            val second = repo()
            val start = android.os.SystemClock.elapsedRealtime()
            val local = second.page(OnlineSource.ORIGINAL, CatalogRequest(), false)
            report("localMs=${android.os.SystemClock.elapsedRealtime() - start}, rows=${local.entries.size}, requests=${second.timings.value.size}")
            assertEquals(first.entries.map { it.id }, local.entries.map { it.id })
            assertTrue(second.timings.value.isEmpty())
            val reopened = second.page(OnlineSource.ORIGINAL, CatalogRequest(), true)
            assertFalse(reopened.stale)
            assertTrue(reopened.entries.size in 1..50)
            assertArrayEquals(spare, secondary.readBytes())
            val repaired = DrHydraInstallation(file)
            assertTrue(original == repaired.read())
            assertFalse(repaired.needsRepair)
            reopened.nextCursor?.let {
                val next = CatalogRequest(cursor = it)
                val more = second.page(OnlineSource.ORIGINAL, next, false)
                assertTrue(more.entries.size in 1..50)
                val cold = repo()
                assertEquals(more.entries.map { row -> row.id },
                    cold.page(OnlineSource.ORIGINAL, next, false).entries.map { row -> row.id })
                assertTrue(cold.timings.value.isEmpty())
            }
            val score = second.detail(reopened.entries.first())
            assertTrue(score.payload.isNotEmpty())
            second.timings.value.forEach { report(it.toString()) }
            secondary.writeBytes(byteArrayOf(2))
            assertTrue(original == DrHydraInstallation(file).read())
        }
    }
}
