package com.huanhren.deltaharmonica.online

import java.net.URI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrecisionMidiCatalogTest {
    @Test fun catalogTargetsOfficialDeltaForceTagWithoutTrackingOrCredentials() {
        val page = URI(PrecisionMidiCatalog.deltaForcePage)
        assertEquals("https", page.scheme)
        assertEquals("precisionmidi.cloud", page.host)
        assertEquals("/tag/\u4e09\u89d2\u6d32\u884c\u52a8", page.path)
        assertNull(page.rawQuery)
        assertNull(page.rawFragment)
        assertNull(page.rawUserInfo)
        assertEquals("https://precisionmidi.cloud/", PrecisionMidiCatalog.homePage)
    }
}
