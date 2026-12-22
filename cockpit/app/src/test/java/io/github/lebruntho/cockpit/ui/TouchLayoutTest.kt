package io.github.lebruntho.cockpit.ui

import io.github.lebruntho.cockpit.Mode
import org.junit.Assert.*
import org.junit.Test

class TouchLayoutTest {
    private val dock = Box(1363, 1117, 1427, 1181)
    /** Panneau depuis le 08/12/2026 : zone de la carte + bande d'état redessinée au-dessus (y 0 à 52). */
    private val full = Box(740, 0, 1920, 1100)
    /** Panneau d'avant (sous la bande d'état Tesla) : l'état déjà posé sur le MCU au moment de la mise à jour. */
    private val old = Box(740, 52, 1920, 1100)
    private val compact = Box(740, 600, 1920, 1100)
    private val snackIn = Box(764, 888, 1896, 1088)        // message bref dans la carte
    private val callOut = Box(900, 64, 1800, 196)            // bandeau d'appel, Cockpit fermé
    private val straddle = Box(764, 480, 1896, 680)          // bandeau à cheval sur le haut du panneau réduit

    private fun input(mode: Mode = Mode.CONDUITE, panel: Box = full, overlays: List<Box> = listOf(dock), kind: Int = 2,
                      ready: Boolean = true, som: Boolean = true, stopped: Boolean = true, driving: Boolean = true) =
        TouchLayout.Input(kind, ready, som, stopped, driving, mode, 740, panel, overlays)

    // ---- état voulu

    @Test fun `rien de permis - rien de voulu`() {
        assertNull(TouchLayout.want(input(kind = 0)))
        assertNull(TouchLayout.want(input(ready = false)))
        assertNull(TouchLayout.want(input(som = false)))
        assertNull(TouchLayout.want(input(stopped = false, driving = false)))
    }

    @Test fun `Conduite partout - miroir plein, panneau et bouton bloques`() {
        val w = TouchLayout.want(input())!!
        assertEquals(1, TouchLayout.parts(w, 'm').size)
        assertTrue("b ${TouchLayout.mcu(full)}" in w.split('|'))
        assertTrue("b ${TouchLayout.mcu(dock)}" in w.split('|'))
    }

    @Test fun `Conduite - un message dans le panneau n'ajoute aucune zone`() {
        assertEquals(TouchLayout.want(input()), TouchLayout.want(input(overlays = listOf(dock, snackIn))))
    }

    @Test fun `Tesla - miroir plein et bandeaux bloques`() {
        val w = TouchLayout.want(input(mode = Mode.TESLA, overlays = listOf(dock, callOut)))!!
        assertEquals(2, TouchLayout.parts(w, 'b').size)
        assertFalse(w.contains(TouchLayout.mcu(full)))
    }

    @Test fun `panneau gauche seul`() {
        assertEquals("m 0 0 ${TouchLayout.MIRROR_H} 740", TouchLayout.want(input(kind = 1)))
    }

    @Test fun `repere MCU - x vertical, y horizontal`() {
        assertEquals("0 740 1100 1180", TouchLayout.mcu(full))
        assertEquals("52 740 1048 1180", TouchLayout.mcu(old))
    }

    // ---- enchaînements : simulateur du MCU, dans les deux fonctionnements possibles

    /** Rejoue [steps] depuis [old] et vérifie les garanties ; renvoie les zones bloquées à la fin. */
    private fun check(old: String?, want: String?) {
        val steps = TouchLayout.steps(old, want)
        val wantB = TouchLayout.parts(want, 'b').toSet()
        val blocked = TouchLayout.parts(old, 'b').toMutableSet()
        var mirror = TouchLayout.parts(old, 'm').firstOrNull()
        if (want == null && mirror != null) assertEquals("rien de voulu : MIRROR_STOP d'abord", "MIRROR_STOP", steps.firstOrNull())
        for (s in steps) {
            val arg = s.substringAfter(' ', "")
            when {
                s == "MIRROR_STOP" -> mirror = null
                s.startsWith("MIRROR ") -> {
                    assertTrue("MIRROR avant toutes les zones voulues : $steps", blocked.containsAll(wantB))
                    mirror = arg
                }
                s.startsWith("BLOCK ") -> blocked += arg
                s.startsWith("UNBLOCK ") -> {
                    if (mirror != null) for (k in wantB) if (k != arg)
                        assertFalse("UNBLOCK $arg chevauche $k, miroir actif : $steps", overlap(arg, k))
                    blocked -= arg
                }
            }
        }
        assertEquals("zones finales", wantB, blocked)
        assertEquals("miroir final", TouchLayout.parts(want, 'm').firstOrNull(), mirror)
    }

    private fun overlap(a: String, b: String): Boolean {
        val x = a.split(' ').map { it.toInt() }; val y = b.split(' ').map { it.toInt() }
        return x[0] < y[0] + y[2] && y[0] < x[0] + x[2] && x[1] < y[1] + y[3] && y[1] < x[1] + x[3]
    }

    @Test fun `toutes les transitions respectent les garanties`() {
        val states = listOf(
            null,
            TouchLayout.want(input()),
            TouchLayout.want(input(panel = compact)),
            TouchLayout.want(input(panel = compact, overlays = listOf(dock, straddle))),   // bandeau à cheval sur le panneau réduit
            TouchLayout.want(input(mode = Mode.TESLA)),
            TouchLayout.want(input(mode = Mode.TESLA, overlays = listOf(dock, callOut))),
            TouchLayout.want(input(mode = Mode.TESLA, overlays = listOf(dock, callOut, snackIn))),
            TouchLayout.want(input(kind = 1)),
        )
        for (a in states) for (b in states) check(a, b)
    }

    @Test fun `accueil reduit vers appli - miroir coupe pendant l'echange`() {
        val steps = TouchLayout.steps(TouchLayout.want(input(panel = compact)), TouchLayout.want(input()))
        assertEquals("MIRROR_STOP", steps.first())
        assertTrue(steps.last().startsWith("MIRROR "))
    }

    @Test fun `message bref qui disparait du panneau reduit - jamais de trou dans le panneau`() {
        val withSnack = TouchLayout.want(input(panel = compact, overlays = listOf(dock, straddle)))
        val without = TouchLayout.want(input(panel = compact))
        val steps = TouchLayout.steps(withSnack, without)
        // Le bandeau chevauche le panneau réduit : on coupe le miroir avant de le libérer, puis le panneau est reposé.
        assertEquals("MIRROR_STOP", steps.first())
        check(withSnack, without)
    }

    @Test fun `bandeau hors de tout qui disparait - simple liberation, miroir garde`() {
        val a = TouchLayout.want(input(mode = Mode.TESLA, overlays = listOf(dock, callOut)))
        val b = TouchLayout.want(input(mode = Mode.TESLA))
        assertEquals(listOf("UNBLOCK ${TouchLayout.mcu(callOut)}"), TouchLayout.steps(a, b))
    }

    @Test fun `bande d'etat redessinee - bloquee avec le panneau, jamais vers la Tesla`() {
        val w = TouchLayout.want(input())!!
        val b = TouchLayout.parts(w, 'b').map { z -> z.split(' ').map { it.toInt() } }
        // Repère MCU : x vertical, y horizontal. Tous les points de la bande (y 0 à 51, x 740 à 1919) sont dans une zone bloquée.
        for (sy in listOf(0, 20, 51)) for (sx in listOf(740, 768, 1500, 1919))
            assertTrue("($sx, $sy) bloqué", b.any { z -> sy >= z[0] && sy < z[0] + z[2] && sx >= z[1] && sx < z[1] + z[3] })
        // Panneau gauche seul : le miroir ne couvre que x < 740, jamais la bande au-dessus de la carte.
        val m = TouchLayout.parts(TouchLayout.want(input(kind = 1)), 'm').single().split(' ').map { it.toInt() }
        assertTrue(m[1] + m[3] <= 740)
    }

    @Test fun `mise a jour - panneau qui monte en haut, miroir coupe pendant l'echange`() {
        val before = TouchLayout.want(input(panel = old))
        val after = TouchLayout.want(input())
        assertEquals("MIRROR_STOP", TouchLayout.steps(before, after).first())
        check(before, after)
        check(after, before)
    }

    @Test fun `meme etat - aucune commande`() {
        val a = TouchLayout.want(input())
        assertTrue(TouchLayout.steps(a, a).isEmpty())
    }
}
