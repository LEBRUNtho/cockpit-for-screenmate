package io.github.lebruntho.cockpit.watchdog

import io.github.lebruntho.cockpit.watchdog.WatchdogLogic.Reason
import org.junit.Assert.*
import org.junit.Test

class WatchdogLogicTest {
    /** Gardien armé par un battement à t=0 avec une image fraîche (tolérance « première image » close). */
    private fun armed() = WatchdogLogic().apply { beat(0, 0) }

    @Test fun `non arme ne declenche jamais`() {
        val w = WatchdogLogic()
        assertNull(w.check(10_000))
        assertNull(w.clientGone())
        assertEquals(0, w.tripCount)
    }

    @Test fun `le battement arme`() {
        val w = WatchdogLogic()
        assertFalse(w.armed)
        w.beat(100, 20)
        assertTrue(w.armed)
        assertTrue(w.frameExpected)
    }

    @Test fun `images regulieres pas de declenchement`() {
        val w = armed()
        var t = 0L
        repeat(100) { t += 250; w.beat(t, 20); assertNull(w.check(t + 100)) }
        assertTrue(w.armed)
    }

    @Test fun `image figee plus d une seconde declenche NO_FRAME`() {
        val w = armed()
        w.beat(250, 10)       // dernière image à t=240
        w.beat(500, 260)      // toujours la même image
        w.beat(1000, 760)
        assertNull(w.check(1000))
        w.beat(1250, 1010)    // image vieille de 1010 ms
        assertEquals(Reason.NO_FRAME, w.check(1250))
        assertFalse(w.armed)
    }

    @Test fun `limite exacte a 1000 ms ne declenche pas`() {
        assertNull(armed().check(1000))
        assertEquals(Reason.NO_FRAME, armed().check(1001))
    }

    @Test fun `delai de battement de 2,5 s`() {
        val w = WatchdogLogic(frameTimeoutMs = 60_000)
        assertEquals(2500, w.heartbeatTimeoutMs)
        w.beat(0, 0)
        w.beat(500, 0)
        assertNull("le fil d'interface peut caler une seconde", w.check(2000))
        assertNull(w.check(3000))
        assertEquals(Reason.HEARTBEAT_LOST, w.check(3001))
    }

    @Test fun `plein ecran - seul le battement compte`() {
        val w = WatchdogLogic()
        var t = 0L
        repeat(40) { t += 500; w.beat(t, -1); assertNull(w.check(t + 400)) }   // 20 s sans aucune image
        assertFalse(w.frameExpected)
        assertTrue(w.armed)
        assertEquals(Reason.HEARTBEAT_LOST, w.check(t + 2501))
    }

    @Test fun `premiere image - tolerance de 5 s a l armement`() {
        val w = WatchdogLogic()
        w.beat(0, 3000)                 // caméra ouverte, aucune image encore
        w.beat(2000, 5000)
        assertNull(w.check(2000))
        w.beat(4000, 7000)
        assertNull(w.check(5000))       // limite exacte
        w.beat(5001, 8001)
        assertEquals(Reason.NO_FRAME, w.check(5001))
    }

    @Test fun `la tolerance cesse des la premiere image fraiche`() {
        val w = WatchdogLogic()
        w.beat(0, 3000)
        w.beat(500, 10)                 // première image
        w.beat(1000, 510)
        w.beat(1600, 1110)              // figée : la règle normale s'applique, pas les 5 s
        assertEquals(Reason.NO_FRAME, w.check(1600))
    }

    @Test fun `retour du plein ecran - nouvelle echeance premiere image`() {
        val w = WatchdogLogic()
        w.beat(0, -1)
        w.beat(1000, -1)
        w.beat(1500, 9000)              // on rouvre la caméra : image attendue, pas encore là
        w.beat(3500, 11000)
        assertNull(w.check(3500))
        w.beat(5000, 12500); w.beat(6000, 13500)
        assertNull(w.check(6500))       // 1500 + 5000
        w.beat(6501, 14001)
        assertEquals(Reason.NO_FRAME, w.check(6501))
    }

    @Test fun `passage en plein ecran - plus d image attendue`() {
        val w = armed()
        w.beat(500, 20)
        w.beat(1000, -1)
        w.beat(3000, -1)
        assertNull(w.check(3500))
    }

    @Test fun `armement d office - sans battement retour ECU a l echeance`() {
        val w = WatchdogLogic()
        w.armFirstFrame(1000)
        assertTrue(w.armed)
        assertNull("pas de battement exigé pendant l'échéance", w.check(4000))
        assertNull(w.check(6000))
        assertEquals(Reason.NO_FRAME, w.check(6001))
        assertFalse(w.armed)
    }

    @Test fun `armement d office - une image fraiche suffit`() {
        val w = WatchdogLogic()
        w.armFirstFrame(0)
        w.beat(3000, 3000)
        w.beat(4000, 50)
        var t = 4000L
        repeat(20) { t += 500; w.beat(t, 30); assertNull(w.check(t)) }
    }

    @Test fun `armement d office - plein ecran accepte`() {
        val w = WatchdogLogic()
        w.armFirstFrame(0)
        w.beat(2000, -1)
        w.beat(4000, -1); w.beat(6000, -1)
        assertNull(w.check(7000))
    }

    @Test fun `armement d office - battements puis silence`() {
        val w = WatchdogLogic()
        w.armFirstFrame(0)
        w.beat(500, 4000)               // vivant, première image pas encore arrivée
        // Un battement a été vu : son absence compte, même pendant l'échéance première image.
        assertNull(w.check(3000))
        assertEquals(Reason.HEARTBEAT_LOST, w.check(3001))
    }

    @Test fun `appli morte declenche si arme`() {
        val w = armed()
        assertEquals(Reason.CLIENT_GONE, w.clientGone())
        assertEquals(1, w.tripCount)
        assertNull("un seul déclenchement", w.clientGone())
        assertNull(w.check(99_999))
    }

    @Test fun `desarmement volontaire puis deconnexion ne declenche pas`() {
        val w = armed()
        w.disarm()
        assertNull(w.clientGone())
        assertNull(w.check(60_000))
        assertEquals(0, w.tripCount)
    }

    @Test fun `le battement suivant rearme apres un declenchement`() {
        val w = armed()
        assertEquals(Reason.NO_FRAME, w.check(2000))
        assertNull(w.check(3000))
        w.beat(3000, 0)
        assertTrue(w.armed)
        assertNull(w.check(3500))
        assertEquals(Reason.NO_FRAME, w.check(4100))
        assertEquals(2, w.tripCount)
        assertEquals(Reason.NO_FRAME, w.lastTrip)
    }
}
