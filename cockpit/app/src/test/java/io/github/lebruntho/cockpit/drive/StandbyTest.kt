package io.github.lebruntho.cockpit.drive

import io.github.lebruntho.cockpit.root.Protocol
import org.junit.Assert.*
import org.junit.Test

class StandbyTest {
    @Test fun `veille seulement sur l ecran Tesla natif lu`() {
        assertTrue(Standby.on(connected = true, source = Protocol.SOURCE_ECU))
        assertFalse(Standby.on(connected = true, source = Protocol.SOURCE_SOM))
        // Source inconnue ou assistant injoignable : pas de veille (Cockpit continue comme avant).
        assertFalse(Standby.on(connected = true, source = null))
        assertFalse(Standby.on(connected = false, source = Protocol.SOURCE_ECU))
    }

    @Test fun `reveil - tactile rendu seulement apres lecture voiture ET battement posterieurs`() {
        val som = 10_000L
        assertFalse(Standby.resumed(vehicleAt = 9_900, beatAt = 10_100, somSince = som))   // lecture d'avant la veille
        assertFalse(Standby.resumed(vehicleAt = 10_050, beatAt = 9_990, somSince = som))   // pas encore de battement
        assertFalse(Standby.resumed(vehicleAt = som, beatAt = 10_100, somSince = som))     // demande partie au même instant
        assertTrue(Standby.resumed(vehicleAt = 10_050, beatAt = 10_250, somSince = som))
        assertFalse(Standby.resumed(vehicleAt = 0, beatAt = 0, somSince = 0))              // jamais rien lu
    }

    @Test fun `reveil - panneau rendu seulement si la lecture confirme pas en R`() {
        assertTrue(Standby.notReverse(CarReading(ParkLogic.GEAR_P, 0, 0f)))
        assertTrue(Standby.notReverse(CarReading(ParkLogic.GEAR_D, 50, 14f)))
        assertTrue(Standby.notReverse(CarReading(ParkLogic.GEAR_N, 0, 0f)))
        assertFalse(Standby.notReverse(CarReading(ParkLogic.GEAR_R, 0, 0f)))
        // Rien de lu, lecture en échec, rapport invalide (0) ou indisponible (7) : pas confirmé.
        assertFalse(Standby.notReverse(null))
        assertFalse(Standby.notReverse(CarReading.FAILED))
        assertFalse(Standby.notReverse(CarReading(null, 0, 0f, setOf(ParkLogic.GEAR))))
        assertFalse(Standby.notReverse(CarReading(0, 0, 0f)))
        assertFalse(Standby.notReverse(CarReading(7, 0, 0f)))
        // Camping (rapport non publié, à l'arrêt) et voiture muette : confirmé, sinon le panneau ne reviendrait jamais.
        assertTrue(Standby.notReverse(CarReading(null, 0, 0f)))
        assertTrue(Standby.notReverse(CarReading(null, null, null)))
        // Rapport non publié mais vitesse non nulle : pas confirmé.
        assertFalse(Standby.notReverse(CarReading(null, 5, 1.4f)))
    }

    /** Panne du 13/12/2026 : rapport ni confirmé ni en R après le démarrage du boîtier, le panneau ne revenait jamais. */
    @Test fun `reveil - retenue bornee quand la voiture ne dit rien d utilisable`() {
        val max = Standby.WAKE_MAX_MS
        val unavailable = CarReading(7, 0, 0f)
        // Confirmé tout de suite, comme avant.
        assertEquals(Standby.Wake.CONFIRMED, Standby.wake(CarReading(ParkLogic.GEAR_D, 50, 14f), true, false, 30))
        // Lecture d'AVANT le réveil : elle ne confirme rien.
        assertEquals(Standby.Wake.HOLD, Standby.wake(CarReading(ParkLogic.GEAR_P, 0, 0f), false, false, 30))
        // Indisponible, invalide, en échec ou aucune lecture : retenu, puis rendu au bout du délai.
        for (r in listOf(unavailable, CarReading(0, 0, 0f), CarReading.FAILED, CarReading(null, 0, 0f, setOf(ParkLogic.VSPEED)))) {
            assertEquals(Standby.Wake.HOLD, Standby.wake(r, true, false, max - 1))
            assertEquals(Standby.Wake.TIMEOUT, Standby.wake(r, true, false, max))
        }
        assertEquals(Standby.Wake.HOLD, Standby.wake(null, false, false, max - 1))
        assertEquals(Standby.Wake.TIMEOUT, Standby.wake(null, false, false, max))
        // R lu après le réveil : jamais rendu par le délai (ReverseLogic tient le panneau, la retenue lui passe la main).
        assertEquals(Standby.Wake.HOLD, Standby.wake(CarReading(ParkLogic.GEAR_R, 0, 0f), true, false, 10 * max))
        assertEquals(Standby.Wake.CONFIRMED, Standby.wake(CarReading(ParkLogic.GEAR_R, 0, 0f), true, true, 30))
        // Un R lu AVANT la veille ne vaut plus rien après le délai (lecture périmée).
        assertEquals(Standby.Wake.TIMEOUT, Standby.wake(CarReading(ParkLogic.GEAR_R, 0, 0f), false, false, max))
    }
}
