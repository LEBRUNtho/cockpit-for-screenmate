package io.github.lebruntho.cockpit.home

import io.github.lebruntho.cockpit.Mode
import org.junit.Assert.*
import org.junit.Test

class NavLogicTest {
    private fun closes(x: Float, y: Float = 1150f, mode: Mode = Mode.CONDUITE, on: Boolean = true, kind: Int = 2) =
        NavLogic.barTouchCloses(x, y, mode, on, kind, 740)

    @Test fun `voiture et applis de la barre effacent Cockpit`() {
        assertTrue(closes(60f)); assertTrue(closes(900f)); assertTrue(closes(1329f))
    }

    @Test fun `temperature, sieges, volume - rien`() {
        assertFalse(closes(300f)); assertFalse(closes(1395f)); assertFalse(closes(1600f))
    }

    @Test fun `hors barre, Cockpit efface ou plein ecran - rien`() {
        assertFalse(closes(900f, y = 900f))
        assertFalse(closes(900f, mode = Mode.TESLA))
    }

    @Test fun `doigt qui ne part pas vers la Tesla - rien`() {
        assertFalse(closes(900f, on = false))
        assertFalse(closes(900f, kind = 0))
        assertFalse(closes(900f, kind = 1))   // tactile « Gauche » : la barre au-delà de la carte n'est pas transmise
        assertTrue(closes(60f, kind = 1))
    }
}
