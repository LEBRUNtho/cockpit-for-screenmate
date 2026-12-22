package io.github.lebruntho.cockpit

import io.github.lebruntho.cockpit.helper.RadioLog
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LangTest {
    private val before = Locale.getDefault()
    @After fun back() = Locale.setDefault(before)

    @Test fun `francais en francais, anglais partout ailleurs`() {
        for ((l, want) in listOf(Locale.FRANCE to "Réglages", Locale.CANADA_FRENCH to "Réglages", Locale.US to "Settings", Locale.GERMANY to "Settings")) {
            Locale.setDefault(l); assertEquals(l.toString(), want, tr("Settings", "Réglages"))
        }
    }

    @Test fun `releve radio en anglais`() {
        Locale.setDefault(Locale.US)
        assertEquals("no reading yet", RadioLog.summary(null, null))
    }
}
