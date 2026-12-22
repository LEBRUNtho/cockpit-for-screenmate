package io.github.lebruntho.cockpit.helper

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CarGateTest {
    /** Fausse voiture : enregistre les appels reçus. */
    class Fake(@Volatile var source: Int = 1, @Volatile var failSwitches: Int = 0) : CarActions {
        val calls = CopyOnWriteArrayList<String>()
        /** Si posé : setSourceType reste bloqué dessus (binder qui ne répond plus). */
        @Volatile var hang: CountDownLatch? = null
        override fun getCurrentSourceType(): Int = source
        override fun setSourceType(type: Int) {
            calls += "setSourceType($type)"
            hang?.await()
            if (failSwitches > 0) failSwitches-- else source = type
        }
        override fun startMirroringTouchscreen(x: Int, y: Int, w: Int, h: Int) { calls += "mirror($x,$y,$w,$h)" }
        override fun stopMirroringTouchscreen() { calls += "mirrorStop" }
        override fun blockTouchscreenRegion(x: Int, y: Int, w: Int, h: Int) { calls += "block($x,$y,$w,$h)" }
        override fun unblockTouchscreenRegion(x: Int, y: Int, w: Int, h: Int) { calls += "unblock($x,$y,$w,$h)" }
        override fun setTouchscreenPoints(points: List<IntArray>) { calls += "points(${points.size})" }
        override fun emulateTouchSwipe(xStart: Int, yStart: Int, xEnd: Int, yEnd: Int, durationMs: Int) { calls += "swipe($xStart,$yStart,$xEnd,$yEnd,$durationMs)" }
    }

    private fun gate(car: Fake, allow: Boolean = true) = CarGate(allow, car) {}.apply {
        confirmDelayMs = 0; retryBaseMs = 1; retryMaxMs = 4; callTimeoutMs = 2000
    }

    private fun refused(block: () -> Unit) {
        try { block(); fail("aurait dû être refusé") } catch (_: CarGate.Refused) {}
    }
    private inline fun <reified T : Throwable> throws(block: () -> Unit) {
        try { block(); fail("aurait dû lever ${T::class.simpleName}") } catch (e: Throwable) { if (e !is T) throw e }
    }

    @Test fun `sans autorisation rien n atteint la voiture`() {
        val car = Fake()
        val g = gate(car, allow = false)
        refused { g.setSource(0) }
        refused { g.mirror(0, 0, 100, 100) }
        refused { g.mirrorStop() }
        refused { g.block(0, 0, 1, 1) }
        refused { g.unblock(0, 0, 1, 1) }
        refused { g.points(listOf(intArrayOf(1, 2, 3))) }
        g.requestEcu("NO_FRAME")                // gardien simulé
        assertTrue(g.awaitEcu(1000))
        g.cleanupTouch("connexion fermée", forceMirrorStop = true)
        assertTrue("aucun appel voiture", car.calls.isEmpty())
        assertEquals(1, g.ecuRequests)
        assertTrue(g.lastEcuRequest.startsWith("SIMULÉ"))
        assertEquals(1, car.source)
    }

    @Test fun `le retour ECU bascule la source puis nettoie le tactile`() {
        val car = Fake(source = 1)
        val g = gate(car)
        g.requestEcu("CLIENT_GONE")
        assertTrue(g.awaitEcu(3000))
        assertEquals(listOf("setSourceType(0)", "mirrorStop"), car.calls)
        assertEquals(0, car.source)
        assertTrue(g.lastEcuRequest, g.lastEcuRequest.startsWith("RÉUSSI"))
        assertFalse(g.ecuPending)
    }

    @Test fun `le retour ECU defait tout ce qui a ete pose`() {
        val car = Fake(source = 1)
        val g = gate(car)
        g.mirror(0, 0, 1098, 1920)
        g.block(0, 740, 84, 1180)
        g.block(1100, 0, 100, 1920)
        g.points(listOf(intArrayOf(600, 900, 50)))
        car.calls.clear()
        g.requestEcu("NO_FRAME")
        assertTrue(g.awaitEcu(3000))
        assertEquals(listOf("setSourceType(0)", "points(0)", "unblock(0,740,84,1180)", "unblock(1100,0,100,1920)", "mirrorStop"), car.calls)
        assertEquals("miroir=false zonesBloquées=0 points=false", g.touchState())
    }

    @Test fun `le retour ECU insiste jusqu a confirmation`() {
        val car = Fake(source = 1, failSwitches = 7)
        val g = gate(car)
        g.requestEcu("NO_FRAME")
        assertTrue(g.awaitEcu(5000))
        assertEquals(8, car.calls.count { it == "setSourceType(0)" })
        assertEquals(0, car.source)
        assertTrue(g.lastEcuRequest.startsWith("RÉUSSI"))
    }

    @Test fun `requestEcu ne bloque jamais meme si le service ne repond pas`() {
        val car = Fake(source = 1).apply { hang = CountDownLatch(1) }
        val g = gate(car).apply { callTimeoutMs = 50 }
        val t0 = System.nanoTime()
        g.requestEcu("NO_FRAME")
        g.requestEcu("HEARTBEAT_LOST")          // une seule tentative à la fois
        assertTrue("retour immédiat", (System.nanoTime() - t0) / 1_000_000 < 500)
        assertFalse(g.awaitEcu(300))
        assertTrue(g.ecuPending)
        assertTrue(g.lastEcuRequest, g.lastEcuRequest.startsWith("EN COURS"))
        assertEquals(2, g.ecuRequests)
        // Tant que le retour n'est pas confirmé, rien de nouveau ne passe vers la voiture.
        throws<IllegalStateException> { g.setSource(1) }
        throws<IllegalStateException> { g.mirror(0, 0, 10, 10) }
        // Le service revient : le retour aboutit tout seul.
        val h = car.hang!!; car.hang = null; h.countDown()
        assertTrue(g.awaitEcu(5000))
        assertEquals(0, car.source)
        assertTrue(g.lastEcuRequest.startsWith("RÉUSSI"))
    }

    @Test fun `un appel sans reponse est abandonne apres le delai`() {
        val car = Fake().apply { hang = CountDownLatch(1) }
        val g = gate(car).apply { callTimeoutMs = 50 }
        throws<java.util.concurrent.TimeoutException> { g.setSource(1) }
        car.hang!!.countDown()
    }

    @Test fun `seules les sources ECU et SOM sont acceptees`() {
        val car = Fake()
        val g = gate(car)
        throws<IllegalArgumentException> { g.setSource(2) }
        g.setSource(0)
        assertEquals(listOf("setSourceType(0)"), car.calls)
    }

    @Test fun `source ECU demandee - le tactile est nettoye`() {
        val car = Fake()
        val g = gate(car)
        g.mirror(0, 0, 100, 100)
        g.setSource(0)
        assertEquals(listOf("mirror(0,0,100,100)", "setSourceType(0)", "mirrorStop"), car.calls)
    }

    @Test fun `zones validees dans le repere MCU - x vertical 1200 y horizontal 1920`() {
        val car = Fake()
        val g = gate(car)
        g.mirror(0, 0, 1200, 1920)                                   // toute la dalle
        g.mirror(0, 0, 1098, 1920)                                   // la zone relevée chez Tesla Interface
        throws<IllegalArgumentException> { g.mirror(0, 0, 1920, 1200) }   // axes non permutés
        throws<IllegalArgumentException> { g.mirror(-1, 0, 10, 10) }
        throws<IllegalArgumentException> { g.mirror(0, 0, 0, 10) }
        throws<IllegalArgumentException> { g.block(1100, 0, 101, 10) }
        throws<IllegalArgumentException> { g.unblock(0, 1900, 10, 21) }
        throws<IllegalArgumentException> { g.block(0, 0, Int.MAX_VALUE, 10) }
        assertEquals(2, car.calls.size)
    }

    @Test fun `points valides - dix au plus plages et pression bornees`() {
        val car = Fake()
        val g = gate(car)
        g.points(List(10) { intArrayOf(1200, 1920, 255) })
        throws<IllegalArgumentException> { g.points(List(11) { intArrayOf(1, 1, 1) }) }
        throws<IllegalArgumentException> { g.points(listOf(intArrayOf(1201, 0, 1))) }
        throws<IllegalArgumentException> { g.points(listOf(intArrayOf(0, 1921, 1))) }
        throws<IllegalArgumentException> { g.points(listOf(intArrayOf(0, 0, 256))) }
        throws<IllegalArgumentException> { g.points(listOf(intArrayOf(0, 0, -1))) }
        throws<IllegalArgumentException> { g.points(listOf(intArrayOf(0, 0))) }
        g.points(emptyList())
        assertEquals(listOf("points(10)", "points(0)"), car.calls)
        assertEquals("miroir=false zonesBloquées=0 points=false", g.touchState())
    }

    @Test fun `nettoyage a la fermeture d une connexion - seulement ce qui a ete pose`() {
        val car = Fake()
        val g = gate(car)
        g.cleanupTouch("connexion fermée")
        assertTrue("rien posé : aucun appel", car.calls.isEmpty())
        g.block(10, 20, 30, 40)
        g.block(10, 20, 30, 40)                 // deux fois la même : une seule mémorisée
        g.points(listOf(intArrayOf(5, 5, 1)))
        car.calls.clear()
        g.cleanupTouch("connexion fermée")
        assertEquals(listOf("points(0)", "unblock(10,20,30,40)"), car.calls)
        car.calls.clear()
        g.cleanupTouch("connexion fermée")
        assertTrue("déjà nettoyé", car.calls.isEmpty())
    }

    @Test fun `miroir arrete et zone debloquee sortent de la memoire`() {
        val car = Fake()
        val g = gate(car)
        g.mirror(0, 0, 10, 10); g.mirrorStop()
        g.block(1, 2, 3, 4); g.unblock(1, 2, 3, 4)
        car.calls.clear()
        g.cleanupTouch("connexion fermée")
        assertTrue(car.calls.isEmpty())
    }

    @Test fun `nombre de zones bloquees plafonne`() {
        val g = gate(Fake())
        repeat(CarGate.MAX_BLOCKED) { g.block(it, 0, 1, 1) }
        throws<IllegalArgumentException> { g.block(500, 0, 1, 1) }
    }

    @Test fun `attente du retour ECU bornee`() {
        val car = Fake(source = 1, failSwitches = Int.MAX_VALUE)
        val g = gate(car)
        g.requestEcu("QUIT")
        assertFalse(g.awaitEcu(100))
        car.failSwitches = 0
        assertTrue(g.awaitEcu(5000))
        assertTrue(TimeUnit.SECONDS.toMillis(1) > 0)
    }
}
