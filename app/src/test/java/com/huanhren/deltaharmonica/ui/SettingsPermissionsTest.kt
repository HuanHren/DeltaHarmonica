package com.huanhren.deltaharmonica.ui

import com.huanhren.deltaharmonica.input.BackendAvailability
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPermissionsTest {
    @Test fun permissionStatusDistinguishesAuthorizationFromBackendConnection() {
        assertEquals(AccessibilitySetting.UNSUPPORTED, accessibilitySetting(false, BackendAvailability.AVAILABLE))
        assertEquals(AccessibilitySetting.UNSUPPORTED, accessibilitySetting(true, BackendAvailability.NOT_IMPLEMENTED))
        assertEquals(AccessibilitySetting.DISABLED, accessibilitySetting(true, BackendAvailability.NOT_ENABLED))
        assertEquals(AccessibilitySetting.CONNECTED, accessibilitySetting(true, BackendAvailability.AVAILABLE))
        assertEquals(AccessibilitySetting.DISCONNECTED, accessibilitySetting(true, BackendAvailability.NOT_CONNECTED))
        assertEquals(AccessibilitySetting.UNCHECKED, accessibilitySetting(true, null))
    }
}
