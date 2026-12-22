package io.github.lebruntho.cockpit.home

import io.github.lebruntho.cockpit.helper.VdTop
import io.github.lebruntho.cockpit.home.PaneWatch.Decision
import org.junit.Assert.*
import org.junit.Test

class PaneWatchTest {
    private val cp = "com.exemple.carplay"
    private val jeu = "com.limelight"
    private fun w() = PaneWatch()
    private fun PaneWatch.top(top: String, alive: Boolean?, pane: String?, byUser: Boolean = false) = onTop(top, alive, pane, cp, byUser)
    /** Même relevé répété jusqu'à confirmation : les relevés d'avant doivent tous dire « on garde ». */
    private fun PaneWatch.confirm(top: String, alive: Boolean?, pane: String?): Decision {
        repeat(PaneWatch.HOME_CONFIRM - 1) { assertEquals(Decision.Keep, top(top, alive, pane)) }
        return top(top, alive, pane)
    }

    // ---------- côté appli

    @Test fun `appli affichee toujours devant - rien`() {
        assertEquals(Decision.Keep, w().top(jeu, true, jeu))
    }

    @Test fun `appli tuee, ecran virtuel vide - retour aux tuiles`() {
        assertEquals(Decision.Home, w().confirm("-", false, jeu))
        assertEquals(Decision.Home, w().confirm("-", null, jeu))
    }

    @Test fun `appli tuee, CarPlay attendait derriere - retour aux tuiles, CarPlay ne s'impose pas`() {
        assertEquals(Decision.Home, w().confirm(cp, false, jeu))
    }

    @Test fun `appli qui change de tache (Messenger apres connexion) - un trou d'un ou deux releves ne la perd pas`() {
        val p = w()
        assertEquals(Decision.Keep, p.top(cp, false, jeu))
        assertEquals(Decision.Keep, p.top("-", false, jeu))
        assertEquals(Decision.Keep, p.top(jeu, true, jeu))   // nouvelle tâche de la même appli : rien
        assertEquals(Decision.Keep, p.top(cp, false, jeu))   // le compte est reparti de zéro
        assertEquals(Decision.Keep, p.top(cp, false, jeu))
        assertEquals(Decision.Home, p.top(cp, false, jeu))
    }

    @Test fun `l'appli affichee en ouvre une autre (elle vit dessous) - on suit, comme avant`() {
        assertEquals(Decision.Follow("org.navigateur"), w().top("org.navigateur", true, jeu))
        // CarPlay passé devant une appli vivante (appel entrant, notification) : suivi aussi.
        assertEquals(Decision.Follow(cp), w().top(cp, true, jeu))
        // Assistant qui ne dit pas si elle vit : comportement d'origine.
        assertEquals(Decision.Follow(cp), w().top(cp, null, jeu))
    }

    @Test fun `l'appli s'est remplacee par une autre - on suit`() {
        assertEquals(Decision.Follow("org.autre"), w().top("org.autre", false, jeu))
        // CarPlay demandé par l'utilisateur pendant que l'appli mourait : on le lui montre.
        assertEquals(Decision.Follow(cp), w().top(cp, false, jeu, byUser = true))
    }

    @Test fun `CarPlay affiche qui se relance - un trou d'un ou deux releves ne ramene pas les tuiles`() {
        val p = w()
        assertEquals(Decision.Keep, p.top("-", false, cp, byUser = true))
        assertEquals(Decision.Keep, p.top("-", false, cp, byUser = true))
        assertEquals(Decision.Keep, p.top(cp, true, cp, byUser = true))   // revenu : le compte repart
        assertEquals(Decision.Keep, p.top("-", false, cp, byUser = true))
        assertEquals(Decision.Keep, p.top(jeu, false, cp, byUser = true)) // autre constat : le compte repart aussi
        assertEquals(Decision.Keep, p.top(jeu, false, cp, byUser = true))
        assertEquals(Decision.Follow(jeu), p.top(jeu, false, cp, byUser = true))
    }

    @Test fun `CarPlay affiche vraiment ferme - tuiles au troisieme releve`() {
        val p = w()
        repeat(PaneWatch.CARPLAY_CONFIRM - 1) { assertEquals(Decision.Keep, p.top("-", false, cp)) }
        assertEquals(Decision.Home, p.top("-", false, cp))
    }

    @Test fun `changement d'etat de la zone - le compte de CarPlay repart`() {
        val p = w()
        p.top("-", false, cp); p.top("-", false, cp); p.reset()
        assertEquals(Decision.Keep, p.top("-", false, cp))
    }

    // ---------- côté assistant

    private fun t(display: Int, pkg: String, visible: Boolean = true, live: Boolean = true) = VdTop.Task(display, pkg, pkg, visible, live)

    @Test fun `premier plan - premiere tache visible et vivante de l'ecran virtuel`() {
        assertEquals("$jeu 1", VdTop.answer(listOf(t(0, "io.github.lebruntho.cockpit"), t(7, jeu), t(7, cp)), 7, jeu))
        assertEquals(jeu, VdTop.answer(listOf(t(7, jeu)), 7, null))
        assertEquals("-", VdTop.answer(listOf(t(0, jeu)), 7, null))
        assertEquals("-", VdTop.answer(listOf(t(7, jeu)), -1, null))
    }

    @Test fun `tache d'une appli tuee, encore listee visible mais sans activite - ne compte plus`() {
        assertEquals("- 0", VdTop.answer(listOf(t(7, jeu, live = false)), 7, jeu))
        assertEquals("$cp 0", VdTop.answer(listOf(t(7, jeu, live = false), t(7, cp)), 7, jeu))
    }

    @Test fun `appli recouverte par une autre - vivante`() {
        assertEquals("org.navigateur 1", VdTop.answer(listOf(t(7, "org.navigateur"), t(7, jeu, visible = false)), 7, jeu))
        // Sa tâche est restée sur l'écran réel : pas « vivante dans l'écran virtuel ».
        assertEquals("org.navigateur 0", VdTop.answer(listOf(t(7, "org.navigateur"), t(0, jeu)), 7, jeu))
    }

    @Test fun `bout en bout - appli tuee avec CarPlay derriere`() {
        val (top, alive) = PaneWatch.parse(VdTop.answer(listOf(t(7, jeu, live = false), t(7, cp)), 7, jeu))
        assertEquals(Decision.Home, w().confirm(top, alive, jeu))
    }
}
