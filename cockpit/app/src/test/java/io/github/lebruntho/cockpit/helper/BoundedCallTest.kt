package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.drive.CarReading
import io.github.lebruntho.cockpit.drive.ParkLogic
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class BoundedCallTest {
    @Test fun `appel normal - valeur rendue`() {
        val b = BoundedCall("essai", 500)
        assertEquals(42, b.call { 42 })
        assertNull(b.call<Int?> { null })
        assertFalse(b.busy)
    }

    @Test fun `exception de l'appel relancee telle quelle`() {
        val b = BoundedCall("essai", 500)
        try { b.call { throw IllegalStateException("service tombé") }; fail() } catch (e: IllegalStateException) { assertEquals("service tombé", e.message) }
        assertEquals(1, b.call { 1 })
    }

    @Test fun `service cale - echec au delai, puis echecs immediats, puis reprise`() {
        val b = BoundedCall("essai", 150)
        val release = CountDownLatch(1)
        val t0 = System.nanoTime()
        try { b.call { release.await(10, TimeUnit.SECONDS); 1 }; fail() } catch (e: TimeoutException) { }
        val first = (System.nanoTime() - t0) / 1_000_000
        assertTrue("borné ($first ms)", first in 140..1500)
        assertTrue(b.busy)
        // Fil toujours bloqué : les appels suivants n'attendent pas un nouveau délai.
        val t1 = System.nanoTime()
        repeat(5) { try { b.call { 2 }; fail() } catch (e: TimeoutException) { } }
        assertTrue("immédiat", (System.nanoTime() - t1) / 1_000_000 < 100)
        // Le service répond enfin : les lectures reprennent.
        release.countDown()
        val until = System.currentTimeMillis() + 2000
        while (b.busy && System.currentTimeMillis() < until) Thread.sleep(5)
        assertEquals(3, b.call { 3 })
    }

    @Test fun `la reponse VEHICLE d'un delai depasse n'est jamais un arret`() {
        val r = ParkLogic.parseVehicle(ParkLogic.encodeVehicle(CarReading.FAILED, null))
        assertEquals(setOf(ParkLogic.GEAR, ParkLogic.SPEED, ParkLogic.VSPEED), r.failed)
        assertFalse(ParkLogic.parked(r)); assertFalse(ParkLogic.asleep(r)); assertFalse(ParkLogic.silent(r)); assertFalse(ParkLogic.stopped(r))
    }

    @Test fun `reponse VEHICLE normale inchangee`() {
        assertEquals("gear=1 speed=0 unit=1 vspeed=0.0", ParkLogic.encodeVehicle(CarReading(1, 0, 0f), 1))
        assertEquals("gear=null speed=null unit=null vspeed=null", ParkLogic.encodeVehicle(CarReading(null, null, null), null))
        assertEquals("gear=null speed=12 unit=1 vspeed=3.5 err=gear", ParkLogic.encodeVehicle(CarReading(null, 12, 3.5f, setOf("gear")), 1))
        assertTrue(ParkLogic.parked(ParkLogic.parseVehicle(ParkLogic.encodeVehicle(CarReading(1, 0, 0f), 1))))
    }
}
