package io.github.lebruntho.cockpit.drive

import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_D
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_N
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_P
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_R
import io.github.lebruntho.cockpit.drive.ParkLogic.SPEED
import io.github.lebruntho.cockpit.drive.ParkLogic.VSPEED
import org.junit.Assert.*
import org.junit.Test

class ParkLogicTest {
    private fun r(g: Int?, s: Int?, v: Float?, vararg failed: String) = CarReading(g, s, v, failed.toSet())

    @Test fun `P et vitesses nulles - arret confirme partout`() {
        val c = r(GEAR_P, 0, 0f)
        assertTrue(ParkLogic.parked(c)); assertTrue(ParkLogic.stopped(c))
        assertFalse(ParkLogic.asleep(c)); assertFalse(ParkLogic.silent(c))
    }

    @Test fun `R N D jamais a l'arret`() {
        for (g in listOf(GEAR_R, GEAR_N, GEAR_D, 0, 7)) {
            val c = r(g, 0, 0f)
            assertFalse("rapport $g", ParkLogic.parked(c)); assertFalse(ParkLogic.stopped(c))
            assertFalse(ParkLogic.asleep(c)); assertFalse(ParkLogic.silent(c))
        }
    }

    @Test fun `P avec une vitesse non nulle - pas a l'arret`() {
        assertFalse(ParkLogic.parked(r(GEAR_P, 3, 0f)))
        assertFalse(ParkLogic.parked(r(GEAR_P, 0, 0.5f)))
        assertFalse(ParkLogic.stopped(r(GEAR_P, 0, -0.5f)))
        assertTrue(ParkLogic.parked(r(GEAR_P, 0, 0.1f)))   // bruit de mesure toléré
    }

    @Test fun `P lu, vitesses non lues - arret (comportement d'origine)`() {
        assertTrue(ParkLogic.parked(r(GEAR_P, null, null)))
        assertTrue(ParkLogic.parked(r(GEAR_P, null, null, SPEED, VSPEED)))
    }

    @Test fun `rapport en echec - jamais un arret, quelles que soient les vitesses`() {
        val c = r(null, 0, 0f, GEAR)
        assertFalse(ParkLogic.parked(c)); assertFalse(ParkLogic.asleep(c))
        assertFalse(ParkLogic.stopped(c)); assertFalse(ParkLogic.silent(c))
    }

    @Test fun `mode Camping - rapport non publie, vitesses nulles`() {
        val c = r(null, 0, 0f)
        assertTrue(ParkLogic.asleep(c)); assertTrue(ParkLogic.stopped(c))
        assertFalse(ParkLogic.parked(c)); assertFalse(ParkLogic.silent(c))
    }

    @Test fun `rapport non publie et une vitesse en echec - pas un arret pour l'assistant`() {
        assertFalse(ParkLogic.stopped(r(null, 0, null, VSPEED)))
        assertTrue(ParkLogic.stopped(r(null, 0, null)))   // non publiée (sans échec) : comportement d'origine
    }

    @Test fun `voiture muette - tout non publie, sans echec`() {
        assertTrue(ParkLogic.silent(r(null, null, null)))
        assertFalse(ParkLogic.stopped(r(null, null, null)))   // muette n'est pas « à l'arrêt » (le glissement l'accepte à part)
    }

    @Test fun `panne de lecture - jamais muette`() {
        assertFalse(ParkLogic.silent(r(null, null, null, GEAR, SPEED, VSPEED)))
        assertFalse(ParkLogic.silent(r(null, null, null, SPEED)))
        assertFalse(ParkLogic.silent(null))
    }

    @Test fun `aucune lecture - rien n'est un arret`() {
        assertFalse(ParkLogic.parked(null)); assertFalse(ParkLogic.stopped(null)); assertFalse(ParkLogic.asleep(null))
    }

    @Test fun `appli et assistant d'accord - P confirme implique arret pour l'assistant`() {
        val gears = listOf(null, 0, GEAR_P, GEAR_R, GEAR_N, GEAR_D, 7)
        val speeds = listOf(null, 0, 2)
        val vs = listOf(null, 0f, 0.05f, 1.2f)
        val fails = listOf(emptySet(), setOf(GEAR), setOf(SPEED), setOf(VSPEED), setOf(GEAR, SPEED, VSPEED))
        for (g in gears) for (s in speeds) for (v in vs) for (f in fails) {
            val c = CarReading(g, s, v, f)
            if (ParkLogic.parked(c) || ParkLogic.asleep(c)) assertTrue("$c", ParkLogic.stopped(c))
            if (GEAR in f) assertFalse("$c", ParkLogic.stopped(c) || ParkLogic.asleep(c) || ParkLogic.silent(c))
            if (ParkLogic.stopped(c) || ParkLogic.silent(c)) assertTrue("$c", g == null || g == GEAR_P)
        }
    }

    @Test fun `codes non disponible du service voiture - reponse, pas echec`() {
        assertTrue(ParkLogic.unavailableCode(3))
        for (c in 6..10) assertTrue(ParkLogic.unavailableCode(c))
        assertTrue(ParkLogic.unavailableCode((5 shl 16) or 3))   // code fabricant dans les bits hauts
        for (c in listOf(0, 1, 2, 4, 5, 11)) assertFalse("code $c", ParkLogic.unavailableCode(c))
    }

    @Test fun `reponse VEHICLE lue, champ err compris`() {
        assertEquals(CarReading(1, 0, 0.0f), ParkLogic.parseVehicle("gear=1 speed=0 unit=1 vspeed=0.0"))
        assertEquals(CarReading(null, null, null), ParkLogic.parseVehicle("gear=null speed=null unit=null vspeed=null"))
        assertEquals(CarReading(null, 0, null, setOf(GEAR, VSPEED)),
            ParkLogic.parseVehicle("gear=null speed=0 unit=1 vspeed=null err=gear,vspeed"))
        assertEquals(CarReading(null, null, null), ParkLogic.parseVehicle("gear=x vspeed=NaN"))
    }

    @Test fun `champ err ecrit puis relu`() {
        assertEquals("", ParkLogic.encodeFailed(emptySet()))
        val s = "gear=null speed=null unit=null vspeed=null" + ParkLogic.encodeFailed(setOf(VSPEED, GEAR))
        assertEquals(" err=gear,vspeed", ParkLogic.encodeFailed(setOf(VSPEED, GEAR)))
        assertEquals(setOf(GEAR, VSPEED), ParkLogic.parseVehicle(s).failed)
    }
}
