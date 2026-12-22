package io.github.lebruntho.cockpit.root

import io.github.lebruntho.cockpit.root.HelperRevive.CarPlay
import io.github.lebruntho.cockpit.root.HelperRevive.Kind
import org.junit.Assert.*
import org.junit.Test

class HelperReviveTest {
    private val cp = "com.exemple.carplay"
    private fun plan(kind: Kind, wasOn: Boolean = true, wanted: Boolean = true, showing: Boolean = true, app: String? = "com.youtube") =
        HelperRevive.plan(kind, wasOn, wanted, showing, app, cp)

    @Test fun `pid lu dans la reponse a PING`() {
        assertEquals(1234, HelperRevive.pidOf("pong pid=1234 uid=0 proto=3 actionsVoiture=true apk=/data/app/base.apk"))
        assertNull(HelperRevive.pidOf("pong uid=0"))
        assertNull(HelperRevive.pidOf("pong pid=abc"))
        assertNull(HelperRevive.pidOf("pong pid=0"))
    }

    @Test fun `premiere connexion puis meme assistant - rien a relancer`() {
        val r = HelperRevive()
        assertEquals(Kind.FIRST, r.onConnected(100))
        assertEquals(Kind.SAME, r.onConnected(100))
        assertEquals(0, r.generation)
        assertTrue(plan(Kind.FIRST).nothing)
        assertTrue(plan(Kind.SAME).nothing)
    }

    @Test fun `nouvel assistant - pid different ou illisible`() {
        val r = HelperRevive()
        r.onConnected(100)
        assertEquals(Kind.NEW, r.onConnected(101)); assertEquals(1, r.generation)
        assertEquals(Kind.NEW, r.onConnected(null)); assertEquals(2, r.generation)
        assertEquals(Kind.NEW, r.onConnected(null))
        // Première connexion avec pid illisible : toujours « première ».
        assertEquals(Kind.FIRST, HelperRevive().onConnected(null))
    }

    @Test fun `appli affichee et CarPlay en arriere-plan - les deux relances`() {
        assertEquals(HelperRevive.Plan(CarPlay.BEHIND, "com.youtube"), plan(Kind.NEW))
    }

    @Test fun `CarPlay affiche - session puis ecran, meme si le dernier releve le disait arrete`() {
        assertEquals(HelperRevive.Plan(CarPlay.SHOWN, null), plan(Kind.NEW, wasOn = false, app = cp))
    }

    @Test fun `tuiles affichees - seule la session CarPlay repart`() {
        assertEquals(HelperRevive.Plan(CarPlay.BEHIND, null), plan(Kind.NEW, showing = false))
        assertEquals(HelperRevive.Plan(CarPlay.BEHIND, null), plan(Kind.NEW, showing = false, app = cp))
        assertEquals(HelperRevive.Plan(CarPlay.BEHIND, null), plan(Kind.NEW, app = null))
    }

    @Test fun `CarPlay arrete par l'utilisateur ou reglage coupe - pas relance`() {
        assertEquals(HelperRevive.Plan(CarPlay.NONE, "com.youtube"), plan(Kind.NEW, wasOn = false))
        assertEquals(HelperRevive.Plan(CarPlay.NONE, "com.youtube"), plan(Kind.NEW, wanted = false))
        assertTrue(plan(Kind.NEW, wasOn = false, showing = false).nothing)
    }

    @Test fun `au plus deux essais par chose et par reconnexion`() {
        val r = HelperRevive()
        r.onConnected(1); r.onConnected(2)
        assertEquals(2, r.triesLeft(HelperRevive.APP))
        assertTrue(r.mayTry(HelperRevive.APP)); assertEquals(1, r.triesLeft(HelperRevive.APP))
        assertTrue(r.mayTry(HelperRevive.APP)); assertFalse(r.mayTry(HelperRevive.APP)); assertEquals(0, r.triesLeft(HelperRevive.APP))
        assertTrue(r.mayTry(HelperRevive.CARPLAY)); assertTrue(r.mayTry(HelperRevive.CARPLAY)); assertFalse(r.mayTry(HelperRevive.CARPLAY))
        // Même assistant retrouvé : le compte ne repart pas.
        r.onConnected(2); assertFalse(r.mayTry(HelperRevive.APP))
        // Nouvel assistant : deux nouveaux essais.
        r.onConnected(3); assertTrue(r.mayTry(HelperRevive.APP))
    }

    @Test fun `la relance fait tomber l'assistant - plafond global, la boucle s'arrete`() {
        // Chaque nouvel assistant remet les essais à zéro : sans plafond, CarPlay serait relancé sans fin.
        val r = HelperRevive()
        r.onConnected(1)
        var now = 10_000L
        var relaunched = 0
        for (pid in 2..40) {                      // l'assistant retombe toutes les 5 s, pendant plus de 3 minutes
            now += 5000
            assertEquals(Kind.NEW, r.onConnected(pid))
            assertTrue(r.mayTry(HelperRevive.CARPLAY))      // le compte par reconnexion, lui, laisserait toujours passer
            if (r.allowRelaunch(now)) relaunched++
        }
        assertEquals(HelperRevive.MAX_RELAUNCHES, relaunched)
    }

    @Test fun `plafond global - fenetre glissante de cinq minutes`() {
        val r = HelperRevive()
        val t0 = 1_000_000L
        assertTrue(r.allowRelaunch(t0)); assertTrue(r.allowRelaunch(t0 + 1000)); assertTrue(r.allowRelaunch(t0 + 2000))
        assertFalse(r.allowRelaunch(t0 + 3000))
        // Un refus n'est pas compté : dès que la plus ancienne relance sort de la fenêtre, une de plus est permise.
        assertFalse(r.allowRelaunch(t0 + HelperRevive.WINDOW_MS - 1))
        assertTrue(r.allowRelaunch(t0 + HelperRevive.WINDOW_MS))
        assertFalse(r.allowRelaunch(t0 + HelperRevive.WINDOW_MS + 500))
        assertTrue(r.allowRelaunch(t0 + HelperRevive.WINDOW_MS + 1000))
        // Longtemps après : tout est oublié.
        val later = t0 + 10 * HelperRevive.WINDOW_MS
        repeat(HelperRevive.MAX_RELAUNCHES) { assertTrue(r.allowRelaunch(later + it)) }
        assertFalse(r.allowRelaunch(later + 10))
    }

    @Test fun `pannes espacees - toujours relance`() {
        val r = HelperRevive()
        repeat(20) { assertTrue(r.allowRelaunch(1000L + it * (HelperRevive.WINDOW_MS / 3 + 1000))) }
    }
}
