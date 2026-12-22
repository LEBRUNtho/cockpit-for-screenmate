package io.github.lebruntho.cockpit.drive

import org.junit.Assert.*
import org.junit.Test

class TurnWatchTest {
    private val d = CarReading(ParkLogic.GEAR_D, 50, 14f)
    private val camping = CarReading(null, 0, 0f)
    private val silent = CarReading(null, null, null)

    @Test fun `clignotement - actif tant qu un relevé allumé date de moins de 1,2 s`() {
        val t = TurnWatch()
        assertFalse(t.active(0)); assertFalse(t.holding(0))
        t.reading(1, 0, unknownCounts = true, now = 1_000)
        assertTrue(t.active(1_000))
        // La lampe clignote : relevés éteints entre deux battements, l'état reste actif.
        t.reading(0, 0, true, 1_500); assertTrue(t.active(1_500))
        t.reading(2, 0, true, 2_000); assertTrue(t.active(2_000))
        t.reading(0, 0, true, 2_500); assertTrue(t.active(2_500))
        t.reading(0, 0, true, 3_000); assertTrue(t.active(3_000))
        // Extinction constatée 1,2 s après le dernier battement, retour 2 s plus tard.
        assertFalse(t.active(3_200))
        assertTrue(t.holding(3_200))
        assertTrue(t.holding(5_199))
        assertFalse(t.holding(5_200))
    }

    @Test fun `droite seule, valeur 2 maintenue, aussi active`() {
        val t = TurnWatch()
        t.reading(0, 2, true, 100)
        assertTrue(t.active(100))
    }

    @Test fun `illisible ou incoherent = allume, sauf voiture endormie ou muette`() {
        for ((l, r) in listOf(null to 0, 0 to null, null to null, 5 to 0, 0 to -1)) {
            val t = TurnWatch()
            t.reading(l, r, TurnWatch.unknownCounts(d, fresh = true), 100)
            assertTrue("$l/$r en D", t.active(100))
            assertTrue(t.lastWasUnknown)
            val c = TurnWatch()
            c.reading(l, r, TurnWatch.unknownCounts(camping, fresh = true), 100)
            assertFalse("$l/$r en Camping", c.active(100))
            val m = TurnWatch()
            m.reading(l, r, TurnWatch.unknownCounts(silent, fresh = true), 100)
            assertFalse("$l/$r voiture muette", m.active(100))
        }
        // Lecture voiture périmée ou en échec : on ne sait rien, compté allumé.
        assertTrue(TurnWatch.unknownCounts(camping, fresh = false))
        assertTrue(TurnWatch.unknownCounts(CarReading.FAILED, fresh = true))
        assertTrue(TurnWatch.unknownCounts(null, fresh = false))
    }

    @Test fun `un cote lu allume suffit meme si l autre est illisible, en Camping aussi`() {
        val t = TurnWatch()
        t.reading(1, null, TurnWatch.unknownCounts(camping, true), 100)
        assertTrue(t.active(100))
        assertFalse(t.lastWasUnknown)
    }

    @Test fun `effacement seulement en roulant peut-etre, source Screenmate, hors veille, reglage actif`() {
        assertTrue(TurnWatch.hide(enabled = true, som = true, standby = false, maybeMoving = true, holding = true))
        assertFalse(TurnWatch.hide(enabled = false, som = true, standby = false, maybeMoving = true, holding = true))
        assertFalse(TurnWatch.hide(enabled = true, som = false, standby = false, maybeMoving = true, holding = true))
        assertFalse(TurnWatch.hide(enabled = true, som = true, standby = true, maybeMoving = true, holding = true))
        // P confirmé : clignotant sans effet (Cockpit revient aussitôt s'il était effacé).
        assertFalse(TurnWatch.hide(enabled = true, som = true, standby = false, maybeMoving = false, holding = true))
        assertFalse(TurnWatch.hide(enabled = true, som = true, standby = false, maybeMoving = true, holding = false))
    }

    @Test fun `reponse VEHICLE - champs tl et tr`() {
        assertEquals(1 to 0, TurnWatch.parse("gear=4 speed=50 unit=1 vspeed=14.0 tl=1 tr=0"))
        assertEquals(null to 2, TurnWatch.parse("gear=4 speed=50 unit=1 vspeed=14.0 err=gear tl=null tr=2"))
        // Ancien assistant (sans clignotants) : illisible.
        assertEquals(null to null, TurnWatch.parse("gear=4 speed=50 unit=1 vspeed=14.0"))
    }
}
