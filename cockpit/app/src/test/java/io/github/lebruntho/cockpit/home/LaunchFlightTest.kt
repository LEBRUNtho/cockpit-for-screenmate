package io.github.lebruntho.cockpit.home

import org.junit.Assert.*
import org.junit.Test

class LaunchFlightTest {
    @Test fun `aucun lancement - libre`() {
        assertFalse(LaunchFlight().busy(1000))
    }

    @Test fun `un lancement - occupe jusqu'a sa reponse`() {
        val f = LaunchFlight()
        val t = f.begin(1000)
        assertTrue(f.busy(1500))
        f.end(t)
        assertFalse(f.busy(1600))
    }

    @Test fun `la reponse d'une autre operation ne libere pas le lancement en cours`() {
        // Relance après le retour de l'assistant : CarPlay à afficher démarre, puis l'utilisateur ouvre une appli.
        val f = LaunchFlight()
        val carPlay = f.begin(1000)
        val appli = f.begin(1200)
        assertNotEquals(carPlay, appli)
        f.end(carPlay)                      // CARPLAY_START répond en premier
        assertTrue("VD_LAUNCH toujours en route : pas de VD_TOP", f.busy(1300))
        f.end(appli)
        assertFalse(f.busy(1400))
    }

    @Test fun `reponses dans l'autre ordre, jeton rendu deux fois ou inconnu`() {
        val f = LaunchFlight()
        val a = f.begin(0); val b = f.begin(10)
        f.end(b); f.end(b); f.end(999)
        assertTrue(f.busy(20))
        f.end(a)
        assertFalse(f.busy(30))
        // Un vieux jeton rendu en retard ne libère pas un lancement plus récent.
        val c = f.begin(40)
        f.end(a); f.end(b)
        assertTrue(f.busy(50))
        f.end(c)
        assertFalse(f.busy(60))
    }

    @Test fun `reponse perdue - le jeton expire, le suivi de la zone reprend`() {
        val f = LaunchFlight()
        f.begin(1000)
        assertTrue(f.busy(1000 + LaunchFlight.MAX_MS))
        assertFalse(f.busy(1001 + LaunchFlight.MAX_MS))
        // Un lancement récent, lui, tient toujours.
        f.begin(50_000); f.begin(70_000)
        assertTrue(f.busy(50_001 + LaunchFlight.MAX_MS))
        assertFalse(f.busy(70_001 + LaunchFlight.MAX_MS))
    }
}
