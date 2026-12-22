package io.github.lebruntho.cockpit.helper

import org.junit.Assert.assertEquals
import org.junit.Test

class PrivacyDotTest {
    @Test fun normalise() {
        assertEquals("true", PrivacyDot.normalize("true\n"))
        assertEquals("false", PrivacyDot.normalize(" false "))
        assertEquals("null", PrivacyDot.normalize("null"))
        assertEquals("null", PrivacyDot.normalize(""))
        assertEquals("null", PrivacyDot.normalize("n'importe quoi"))
    }

    @Test fun restauration() {
        assertEquals(listOf("device_config", "delete", "privacy", "camera_mic_icons_enabled"), PrivacyDot.restoreArgv("null"))
        assertEquals(listOf("device_config", "put", "privacy", "camera_mic_icons_enabled", "true"), PrivacyDot.restoreArgv("true"))
    }
}
