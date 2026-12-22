package io.github.lebruntho.cockpit.emu

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Le banc émulateur (fausse voiture TOUJOURS en P) ne doit jamais s'activer sur le boîtier. */
class EmuTest {
    @Test fun emulateurReconnu() {
        assertTrue(Emu.decide("1", "", "ranchu"))
        assertTrue(Emu.decide("", "1", "goldfish"))
    }

    @Test fun boitierJamaisEmulateur() {
        // Screenmate ONE : Qualcomm bengal, aucune propriété QEMU.
        assertFalse(Emu.decide("", "", "qcom"))
        assertFalse(Emu.decide("", "", "bengal"))
        // Une seule des deux conditions ne suffit pas.
        assertFalse(Emu.decide("1", "1", "qcom"))
        assertFalse(Emu.decide("", "", "ranchu"))
        assertFalse(Emu.decide("0", "0", "ranchu"))
        // Propriétés illisibles (null / vide) : faux.
        assertFalse(Emu.decide(null, null, null))
    }
}
