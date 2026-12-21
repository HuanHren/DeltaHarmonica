package com.huanhren.deltaharmonica

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.huanhren.deltaharmonica.online.DrHydraInstallation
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
            val first = repo().catalog(force = true)
            assertFalse(first.stale)
            assertTrue(first.entries.size in 1..50)
            val original = DrHydraInstallation(file).read()
            assertFalse(original.isNullOrBlank())
            val spare = secondary.readBytes()
            // Simulate a cold start with only the secondary record available.
            file.writeBytes(byteArrayOf(1))
            val reopened = repo().catalog(force = true)
            assertFalse(reopened.stale)
            assertTrue(reopened.entries.size in 1..50)
            assertArrayEquals(spare, secondary.readBytes())
            val repaired = DrHydraInstallation(file)
            assertTrue(original == repaired.read())
            assertFalse(repaired.needsRepair)
            secondary.writeBytes(byteArrayOf(2))
            assertTrue(original == DrHydraInstallation(file).read())
        }
    }
}
