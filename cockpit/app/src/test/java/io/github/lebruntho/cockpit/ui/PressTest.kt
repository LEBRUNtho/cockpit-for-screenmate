package io.github.lebruntho.cockpit.ui

import org.junit.Assert.*
import org.junit.Test

class PressTest {
    @Test fun `tuile ou bouton - 0,96`() {
        assertEquals(0.96f, Press.scaleFor(0), 0f)
        assertEquals(0.96f, Press.scaleFor(72), 0f)      // case de l'en-tête
        assertEquals(0.96f, Press.scaleFor(279), 0f)     // tuile de l'accueil
    }

    @Test fun `element large - resserrement borne en pixels`() {
        val s = Press.scaleFor(1116)                     // carte « Reprendre »
        assertTrue(s > Press.SCALE && s < 1f)
        assertEquals(Press.MAX_SHRINK_PX, 1116 * (1f - s), 0.01f)
    }

    @Test fun `durees courtes - 80 ms puis 120 ms`() {
        assertEquals(80L, Press.DOWN_MS); assertEquals(120L, Press.UP_MS)
    }
}
