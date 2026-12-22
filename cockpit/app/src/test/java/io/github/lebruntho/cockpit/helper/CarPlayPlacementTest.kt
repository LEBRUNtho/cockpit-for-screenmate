package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.helper.CarPlayPlacement.Place
import io.github.lebruntho.cockpit.helper.CarPlayPlacement.Plan
import io.github.lebruntho.cockpit.helper.CarPlayPlacement.Task
import org.junit.Assert.*
import org.junit.Test

class CarPlayPlacementTest {
    private val cp = "co.screenmate.carplay"
    private val vd = 2
    private val yt = Task(31, vd, "com.google.android.youtube", "com.google.android.youtube",
        "com.google.android.youtube/.HomeActivity", visible = true)
    private val cockpit = Task(5, 0, "io.github.lebruntho.cockpit", "io.github.lebruntho.cockpit", "io.github.lebruntho.cockpit/.Accueil", visible = true)

    private fun plan(place: Place, tasks: List<Task>, id: Int = vd) = CarPlayPlacement.plan(place, id, tasks, cp)

    @Test fun `argument - absent ou 0 = rien, 1 derriere, 2 devant`() {
        assertEquals(Place.NONE, CarPlayPlacement.parse(null))
        assertEquals(Place.NONE, CarPlayPlacement.parse("0"))
        assertEquals(Place.BEHIND, CarPlayPlacement.parse("1"))
        assertEquals(Place.FRONT, CarPlayPlacement.parse("2"))
    }

    @Test(expected = IllegalArgumentException::class) fun `argument invalide refuse`() {
        CarPlayPlacement.parse("3")
    }

    @Test fun `rien demande - rien`() {
        assertTrue(plan(Place.NONE, listOf(cockpit)) is Plan.Skip)
    }

    @Test fun `ecran virtuel absent - rien`() {
        assertTrue(plan(Place.BEHIND, listOf(cockpit), id = -1) is Plan.Skip)
    }

    @Test fun `demarrage - ecran virtuel vide, CarPlay ouvert dedans`() {
        assertEquals(Plan.Launch(vd, null), plan(Place.BEHIND, listOf(cockpit)))
    }

    @Test fun `podcast affiche - CarPlay ouvert dessous, podcast remis devant`() {
        assertEquals(Plan.Launch(vd, "com.google.android.youtube/.HomeActivity"), plan(Place.BEHIND, listOf(yt, cockpit)))
    }

    @Test fun `devant - le podcast n'est pas remis devant`() {
        assertEquals(Plan.Launch(vd, null), plan(Place.FRONT, listOf(yt, cockpit)))
    }

    @Test fun `tache CarPlay deja dans l'ecran virtuel - rien`() {
        val t = Task(40, vd, cp, cp, "$cp/.ui.MainActivity", visible = false)
        assertTrue(plan(Place.BEHIND, listOf(yt, t, cockpit)) is Plan.Skip)
    }

    @Test fun `tache CarPlay sur l'ecran reel - laissee a la capture automatique`() {
        val t = Task(40, 0, cp, cp, "$cp/.ui.MainActivity", visible = true)
        assertTrue(plan(Place.BEHIND, listOf(t, cockpit)) is Plan.Skip)
    }

    @Test fun `appli cachee ou d'un autre ecran - pas remise devant`() {
        assertEquals(Plan.Launch(vd, null), plan(Place.BEHIND, listOf(yt.copy(visible = false), cockpit)))
        assertEquals(Plan.Launch(vd, null), plan(Place.BEHIND, listOf(yt.copy(display = 0), cockpit)))
    }

    @Test fun `appli exclue ou composant douteux - jamais relancee`() {
        val fpd = Task(9, vd, "co.screenmate.fpd", "co.screenmate.fpd", "co.screenmate.fpd/.Main", visible = true)
        assertEquals(Plan.Launch(vd, null), plan(Place.BEHIND, listOf(fpd, cockpit)))
        val other = yt.copy(component = "com.autre/.Main")
        assertEquals(Plan.Launch(vd, null), plan(Place.BEHIND, listOf(other, cockpit)))
        val sansComposant = yt.copy(component = null)
        assertEquals(Plan.Launch(vd, null), plan(Place.BEHIND, listOf(sansComposant, cockpit)))
    }
}
