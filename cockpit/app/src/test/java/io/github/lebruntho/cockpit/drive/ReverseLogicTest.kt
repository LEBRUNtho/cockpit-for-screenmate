package io.github.lebruntho.cockpit.drive

import io.github.lebruntho.cockpit.Mode
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_D
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_N
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_P
import io.github.lebruntho.cockpit.drive.ParkLogic.GEAR_R
import org.junit.Assert.*
import org.junit.Test

class ReverseLogicTest {
    /** Petit simulateur : applique ce que la logique demande, comme MainActivity. */
    private class Car(var mode: Mode = Mode.CONDUITE) {
        val r = ReverseLogic()
        var now = 1000L
        fun read(gear: Int?, speed: Int? = 0, vspeed: Float? = 0f, fresh: Boolean = true, failed: Boolean = false) {
            r.onReading(fresh, gear, speed, vspeed, mode, now, failed)?.let { mode = it }
        }
        fun ask(m: Mode, gear: Int?, fresh: Boolean = true, auto: Boolean = false) { if (r.request(m, fresh, gear, auto)) mode = m }
    }

    @Test fun `R range Cockpit, P le ramene dans son mode`() {
        for (start in listOf(Mode.CONDUITE, Mode.CONDUITE)) {
            val c = Car(start)
            c.read(GEAR_R); assertEquals(Mode.TESLA, c.mode)
            c.read(GEAR_P); assertEquals(start, c.mode)
            assertNull(c.r.from)
        }
    }

    @Test fun `N et D ramenent aussi`() {
        for (g in listOf(GEAR_N, GEAR_D)) {
            val c = Car(); c.read(GEAR_R); c.read(g)
            assertEquals(Mode.CONDUITE, c.mode)
        }
    }

    @Test fun `Cockpit efface avant R (fenetre Tesla) - revient ouvert apres`() {
        val c = Car(Mode.TESLA)
        c.read(GEAR_R); assertEquals(Mode.TESLA, c.mode)
        c.read(GEAR_P)
        assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `aucun chemin n'ouvre le panneau tant que R est lu`() {
        val c = Car(Mode.TESLA)
        c.read(GEAR_R)
        for (m in listOf(Mode.CONDUITE, Mode.CONDUITE)) { c.ask(m, GEAR_R); assertEquals(Mode.TESLA, c.mode) }
        repeat(5) { c.now += 500; c.read(GEAR_R); assertEquals(Mode.TESLA, c.mode) }
        // La dernière demande devient le mode du retour.
        c.read(GEAR_P); assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `fermer pendant R annule le retour`() {
        val c = Car(); c.read(GEAR_R)
        c.ask(Mode.TESLA, GEAR_R)
        c.read(GEAR_P); assertEquals(Mode.TESLA, c.mode)
    }

    @Test fun `rapport illisible, invalide ou indisponible - jamais de retour automatique`() {
        for (g in listOf(0, 7)) {
            val c = Car(); c.read(GEAR_R)
            repeat(20) { c.now += 500; c.read(g) }
            assertEquals("rapport $g", Mode.TESLA, c.mode)
        }
        val c = Car(); c.read(GEAR_R)
        repeat(20) { c.now += 500; c.read(null, speed = null, vspeed = null) }   // voiture devenue muette
        assertEquals(Mode.TESLA, c.mode)
    }

    @Test fun `donnees perimees - rien ne change`() {
        val c = Car(); c.read(GEAR_R)
        c.read(GEAR_P, fresh = false); assertEquals(Mode.TESLA, c.mode)
        assertNotNull(c.r.from)
    }

    @Test fun `rapport absent avec vitesses nulles 3 s - retour (mode Camping)`() {
        val c = Car(); c.read(GEAR_R)
        c.read(null); assertEquals(Mode.TESLA, c.mode)
        c.now += 2900; c.read(null); assertEquals(Mode.TESLA, c.mode)
        c.now += 200; c.read(null); assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `rapport absent mais vitesse non nulle - le compte repart`() {
        val c = Car(); c.read(GEAR_R)
        c.read(null); c.now += 2000; c.read(null, speed = 3)
        c.now += 2000; c.read(null); assertEquals(Mode.TESLA, c.mode)
        c.now += 3000; c.read(null); assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `hors R le conducteur n'est jamais bloque`() {
        val c = Car(); c.read(GEAR_R)
        c.read(0)   // rapport invalide après R : pas de retour automatique…
        assertEquals(Mode.TESLA, c.mode)
        c.ask(Mode.CONDUITE, 0)   // … mais le bouton de la barre rouvre
        assertEquals(Mode.CONDUITE, c.mode)
        assertNull(c.r.from)
        c.ask(Mode.CONDUITE, null, fresh = false)   // données périmées : rien n'empêche d'ouvrir
        assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `creneau R D R - range a chaque R, revient a chaque D`() {
        val c = Car()
        c.read(GEAR_R); assertEquals(Mode.TESLA, c.mode)
        c.read(GEAR_D); assertEquals(Mode.CONDUITE, c.mode)
        c.read(GEAR_R); assertEquals(Mode.TESLA, c.mode)
        c.read(GEAR_P); assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `ouverture manuelle sur R perime - permise`() {
        val c = Car(Mode.TESLA)
        c.ask(Mode.CONDUITE, GEAR_R, fresh = false)
        assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `lecture du rapport en echec apres R - Cockpit ne ressort pas`() {
        val c = Car(); c.read(GEAR_R)
        // Vitesses nulles, rapport null MAIS en échec : ce n'est pas « rapport non publié ».
        repeat(20) { c.now += 500; c.read(null, failed = true) }
        assertEquals(Mode.TESLA, c.mode)
        assertTrue(c.r.inReverse(true, null, gearFailed = true))
        // Une ouverture automatique est mémorisée, pas appliquée.
        c.ask(Mode.CONDUITE, null, auto = true); assertEquals(Mode.TESLA, c.mode)
        // Lecture revenue sans rapport : le compte de 3 s part de là, pas d'avant.
        c.read(null); c.now += 2900; c.read(null); assertEquals(Mode.TESLA, c.mode)
        c.now += 200; c.read(null); assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `echec intercale dans le compte rapport absent - il repart`() {
        val c = Car(); c.read(GEAR_R)
        c.read(null); c.now += 2000; c.read(null, failed = true)
        c.now += 2000; c.read(null); assertEquals(Mode.TESLA, c.mode)
        c.now += 3000; c.read(null); assertEquals(Mode.CONDUITE, c.mode)
    }

    @Test fun `retour en attente - ouverture automatique memorisee, manuelle permise`() {
        val c = Car(); c.read(GEAR_R)
        c.read(0)   // rapport invalide : retour toujours en attente
        c.ask(Mode.CONDUITE, 0, auto = true); assertEquals(Mode.TESLA, c.mode)
        c.ask(Mode.CONDUITE, null, fresh = false, auto = true); assertEquals(Mode.TESLA, c.mode)
        c.read(GEAR_P); assertEquals(Mode.CONDUITE, c.mode)
        // Plus de retour en attente : l'ouverture automatique passe.
        c.ask(Mode.TESLA, GEAR_P); c.ask(Mode.CONDUITE, GEAR_P, auto = true); assertEquals(Mode.CONDUITE, c.mode)
        // Bouton (manuel) pendant un échec après R : jamais bloqué.
        val d = Car(); d.read(GEAR_R); d.read(null, failed = true)
        d.ask(Mode.CONDUITE, null); assertEquals(Mode.CONDUITE, d.mode)
    }

    @Test fun `VEHICLE en echec au passage en R - R vu des la premiere lecture reussie`() {
        // Lectures en échec (« err=gear… ») avant tout R : rien n'est retenu, rien n'empêche de voir R ensuite.
        val c = Car(Mode.CONDUITE); c.read(GEAR_D)
        repeat(3) { c.now += 1000; c.read(null, null, null, failed = true); assertEquals(Mode.CONDUITE, c.mode) }
        assertNull(c.r.from)
        c.now += 1000; c.read(GEAR_R); assertEquals(Mode.TESLA, c.mode)
        assertEquals(Mode.CONDUITE, c.r.from)
        c.read(GEAR_D); assertEquals(Mode.CONDUITE, c.mode)
        // Réponse perdue (ancien rapport gardé, puis données périmées) : même chose.
        val d = Car(); d.read(GEAR_D); d.read(GEAR_D, fresh = false)
        d.read(GEAR_R); assertEquals(Mode.TESLA, d.mode)
    }
}
