package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.drive.CarReading
import io.github.lebruntho.cockpit.drive.ParkLogic
import io.github.lebruntho.cockpit.root.Protocol
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Côté assistant, avec des propriétés voiture factices : une famille de lectures calée ne touche pas les autres. */
class CarCmdReadsTest {
    private val release = CountDownLatch(1)
    private fun stall() { release.await(10, TimeUnit.SECONDS) }
    @After fun free() = release.countDown()

    private val inR = CarReading(ParkLogic.GEAR_R, 0, 0f)

    @Test fun `deux fils bornes independants - l'un bloque, l'autre repond`() {
        val a = BoundedCall("essai-a", 100); val b = BoundedCall("essai-b", 100)
        try { a.call { stall(); 1 }; fail() } catch (e: TimeoutException) { }
        assertTrue(a.busy)
        assertFalse(b.busy)
        assertEquals(2, b.call { 2 })
        try { a.call { 3 }; fail() } catch (e: TimeoutException) { }   // « a » toujours occupé…
        assertEquals(4, b.call { 4 })                                   // … « b » toujours libre
    }

    @Test fun `DRIVE_INFO lente - le VEHICLE suivant lit quand meme R`() {
        val warned = ArrayList<String>()
        // Propriété de la bande conduite qui ne répond pas ; rapport et vitesses, eux, répondent.
        val r = CarCmdReads(100, { inR }, { if (it == Protocol.PROP_SPEED_UNIT) 1 else { stall(); 0 } }, { 0f }) { what, _ -> warned += what }
        try { r.driveInfo(); fail() } catch (e: TimeoutException) { }
        assertEquals(listOf("lecture de la bande conduite"), warned)
        val v = ParkLogic.parseVehicle(r.vehicle())
        assertEquals(ParkLogic.GEAR_R, v.gear)
        assertTrue(v.failed.isEmpty())
        // HOLD et SPLIT_SWIPE lisent aussi, sur leur fil.
        assertEquals(inR, r.stopCheck())
        // La bande conduite et le thème restent en échec tant que le service est calé, sans rien bloquer.
        try { r.driveInfo(); fail() } catch (e: TimeoutException) { }
        try { r.info { 1 }; fail() } catch (e: TimeoutException) { }
        // Les clignotants (même propriétés calées) sont sur leur propre fil : illisibles, le rapport reste lu.
        val again = r.vehicle()
        assertEquals(ParkLogic.GEAR_R, ParkLogic.parseVehicle(again).gear)
        assertTrue(ParkLogic.parseVehicle(again).failed.isEmpty())
        assertEquals(null to null, io.github.lebruntho.cockpit.drive.TurnWatch.parse(again))
    }

    @Test fun `THEME lent - VEHICLE repond`() {
        val r = CarCmdReads(100, { inR }, { 1 }, { 0f })
        try { r.info { stall(); 1 }; fail() } catch (e: TimeoutException) { }
        assertEquals("gear=${ParkLogic.GEAR_R} speed=0 unit=1 vspeed=0.0 tl=1 tr=1", r.vehicle())
    }

    @Test fun `HOLD ou SPLIT_SWIPE cale - refuse (jamais un arret), VEHICLE repond`() {
        var calls = 0
        // Première lecture (celle de HOLD) calée, les suivantes normales.
        val r = CarCmdReads(100, { if (calls++ == 0) stall(); CarReading(ParkLogic.GEAR_P, 0, 0f) }, { 1 }, { 0f })
        val c = r.stopCheck()
        assertSame(CarReading.FAILED, c)
        assertFalse(ParkLogic.stopped(c)); assertFalse(ParkLogic.silent(c))
        assertTrue(ParkLogic.parked(ParkLogic.parseVehicle(r.vehicle())))
        // Fil des arrêts toujours occupé : refus immédiat, jamais « à l'arrêt » par défaut.
        assertSame(CarReading.FAILED, r.stopCheck())
    }

    @Test fun `VEHICLE cale - trois lectures en echec, la bande conduite repond toujours`() {
        val r = CarCmdReads(100, { stall(); inR }, { 1 }, { 0f })
        val v = ParkLogic.parseVehicle(r.vehicle())
        assertEquals(setOf(ParkLogic.GEAR, ParkLogic.SPEED, ParkLogic.VSPEED), v.failed)
        assertFalse(ParkLogic.stopped(v))
        assertTrue(r.driveInfo().startsWith("gear=1 "))
    }

    @Test fun `tout repond - reponses inchangees`() {
        val r = CarCmdReads(500, { CarReading(1, 0, 0f) }, { 1 }, { 2.5f })
        assertEquals("gear=1 speed=0 unit=1 vspeed=0.0 tl=1 tr=1", r.vehicle())
        val d = r.driveInfo().split(' ')
        assertEquals(Protocol.DRIVE_INT_PROPS.map { "${it.first}=1" } + Protocol.DRIVE_FLOAT_PROPS.map { "${it.first}=2.5" }, d)
    }

    @Test fun `VEHICLE - clignotants lus avec le rapport, illisibles = null, VEHICLE en echec = null`() {
        val r = CarCmdReads(500, { CarReading(4, 50, 14f) }, {
            when (it) { Protocol.PROP_TURN_LEFT -> 2; Protocol.PROP_TURN_RIGHT -> error("lecture ratée"); else -> 1 }
        }, { 0f })
        val s = r.vehicle()
        assertEquals(2 to null, io.github.lebruntho.cockpit.drive.TurnWatch.parse(s))
        assertEquals(4, ParkLogic.parseVehicle(s).gear)
        val f = CarCmdReads(100, { stall(); inR }, { 1 }, { 0f }).vehicle()
        assertEquals(null to null, io.github.lebruntho.cockpit.drive.TurnWatch.parse(f))
    }
}
