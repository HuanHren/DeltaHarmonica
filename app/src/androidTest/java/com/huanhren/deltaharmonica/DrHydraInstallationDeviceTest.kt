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
        assertEquals("isolated-fixture", DrHydraInstallation(file).read())
        val damaged = file.readBytes()
        damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
        file.writeBytes(damaged)
        assertNull(store.read())
        assertArrayEquals(damaged, file.readBytes())
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertNull(store.read())
        store.write("replacement")
        assertEquals("replacement", DrHydraInstallation(file).read())
    }

    @Test(timeout = 90_000) fun liveCatalogRecoversOnceAndReusesRecord() = runBlocking {
        requireIsolatedTestHost()
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveOnlineLibrary") == "true")
        // Keep the isolated app foregrounded while waiting for the network on HyperOS.
        withIsolatedActivity {
            val folder = app.newTestDirectory("hydra_live")
            val file = folder.resolve("identity.bin")
            DrHydraInstallation(file).write("local-test-fixture")
            val damaged = file.readBytes()
            damaged[damaged.lastIndex] = (damaged.last().toInt() xor 1).toByte()
            file.writeBytes(damaged)
            fun repo() = OnlineLibraryRepository(folder.resolve("cache"), file)
            val first = repo().catalog(force = true)
            assertFalse(first.stale)
            assertTrue(first.entries.size in 1..50)
            assertFalse(DrHydraInstallation(file).read().isNullOrBlank())
            val saved = file.readBytes()
            val reopened = repo().catalog(force = true)
            assertFalse(reopened.stale)
            assertTrue(reopened.entries.size in 1..50)
            assertArrayEquals(saved, file.readBytes())
        }
    }
}
