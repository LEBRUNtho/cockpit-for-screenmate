package io.github.lebruntho.cockpit.drive

import org.junit.Assert.*
import org.junit.Test

class SplitSwipeGuardTest {
    /** Un épisode comme MainActivity.syncSplit : coup d'œil, glissement, coup d'œil, glissement, coup d'œil de contrôle. */
    private fun episode(g: SplitSwipeGuard, looks: List<Boolean?>): Int {
        var swipes = 0; var tries = 0
        g.newEpisode()
        for (split in looks) {
            g.look(split)
            if (split == true) break
            if (split == null) continue
            if (tries >= 2 || g.blocked) break
            tries++; swipes++; g.swipeSent()
        }
        return swipes
    }

    @Test fun `mise en page reconnue - le glissement reussit, jamais bloque`() {
        val g = SplitSwipeGuard()
        repeat(20) { assertEquals(1, episode(g, listOf(false, true))) }
        assertEquals(0, g.fails); assertFalse(g.blocked)
    }

    @Test fun `mise en page plus reconnue - trois echecs de suite puis plus rien`() {
        val g = SplitSwipeGuard()
        assertEquals(2, episode(g, listOf(false, false, false)))   // 2 glissements, 2 échecs constatés
        assertFalse(g.blocked)
        assertEquals(1, episode(g, listOf(false, false, false)))   // 3e échec : bloqué, pas de 4e glissement
        assertTrue(g.blocked)
        repeat(10) { assertEquals(0, episode(g, listOf(false, false, false))) }
    }

    @Test fun `le blocage est signale une seule fois`() {
        val g = SplitSwipeGuard()
        var signals = 0
        repeat(6) { g.swipeSent(); if (g.look(false)) signals++ }
        assertEquals(1, signals)
    }

    @Test fun `un succes remet le compte a zero`() {
        val g = SplitSwipeGuard()
        episode(g, listOf(false, false, false)); assertEquals(2, g.fails)
        episode(g, listOf(false, true)); assertEquals(0, g.fails)
        assertEquals(2, episode(g, listOf(false, false, false))); assertFalse(g.blocked)
    }

    @Test fun `ne comptent pas - image illisible, glissement refuse, glissement non juge`() {
        val g = SplitSwipeGuard()
        g.swipeSent(); assertFalse(g.look(null)); assertEquals(0, g.fails)
        g.look(false); assertEquals(1, g.fails)
        g.swipeSent(); g.swipeNotDone(); g.look(false); assertEquals(1, g.fails)
        g.swipeSent(); g.newEpisode(); g.look(false); assertEquals(1, g.fails)
        // Premier coup d'œil d'un épisode (aucun glissement en attente) : « voiture en grand » n'est pas un échec.
        repeat(5) { g.look(false) }; assertEquals(1, g.fails)
    }
}

class SplitLookTest {
    private fun g(v: Int) = (v shl 16) or (v shl 8) or v
    private fun look(c: List<Int>, f: List<Int>) = SplitLook.judge(c.toIntArray(), f.toIntArray())

    @Test fun `carte a droite - vraies valeurs du 05-12, niveaux bruts puis etendus`() {
        // Même image, lue deux fois à 3 s d'écart sur la voiture : 292523 puis 1d1915 (sol 131313 puis ~030303).
        assertEquals(true, look(listOf(0x292523, 0x2a2722, 0x292621), listOf(0x131313, 0x131313, 0x121212)))
        assertEquals(true, look(listOf(0x1d1915, 0x1e1a15, 0x1d1913), listOf(0x030303, 0x030303, 0x020202)))
    }

    @Test fun `voiture sur tout l'ecran - seul le point de droite est sur la carte`() {
        // Capture du 30/11 (av.png) : sol 131313 à gauche, carte 2f2f2f à droite.
        assertEquals(false, look(listOf(0x131313, 0x141414, 0x2d2d2d), listOf(0x131313, 0x131313, 0x151515)))
        assertEquals(false, look(listOf(g(3), g(4), g(0x21)), listOf(g(3), g(3), g(5))))
    }

    @Test fun `ecran eteint ou inconnu - illisible, jamais un glissement`() {
        assertNull(look(listOf(g(16), g(16), g(16)), listOf(g(16), g(16), g(16))))   // noir vidéo
        assertNull(look(listOf(0, 0, 0), listOf(0, 0, 0)))
        assertNull(look(listOf(g(200), g(40), g(40)), listOf(g(40), g(40), g(40))))   // autre écran
        assertNull(look(listOf(g(40), g(40)), listOf(g(40), g(40))))
    }
}
