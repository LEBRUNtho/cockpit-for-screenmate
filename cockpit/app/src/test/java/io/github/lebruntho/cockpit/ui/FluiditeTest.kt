package io.github.lebruntho.cockpit.ui

import io.github.lebruntho.cockpit.helper.VdSink
import org.junit.Assert.*
import org.junit.Test

/** Chantier fluidité du 02/12/2026 : cadence des relevés, bande d'état non réaffichée, mesure, surface poubelle. */
class FluiditeTest {
    private val carte = 0
    private val fenetre = 90

    // ---- TeslaWindowWatch : même règle qu'avant (référence, deux relevés de suite, délai de calme)

    private fun ouvert(now: Long = 10_000L): TeslaWindowWatch = TeslaWindowWatch().also { it.idle(now - TeslaWindowWatch.QUIET_MS) }
    private fun assertNone(a: TeslaWindowWatch.Action) = assertEquals(TeslaWindowWatch.Action.NONE, a)
    private fun assertHide(a: TeslaWindowWatch.Action) = assertEquals(TeslaWindowWatch.Action.HIDE, a)

    // ---- Effacement puis retour (Cockpit toujours ouvert, 05/12/2026)

    @Test fun `fenetre ouverte puis refermee - Cockpit s efface puis revient`() {
        val w = ouvert()
        w.read(carte, 10_000, true); w.read(fenetre, 10_200, true)
        assertHide(w.read(fenetre, 10_260, true))
        assertTrue(w.hidden)
        // Fenêtre toujours là : rien.
        repeat(5) { assertNone(w.read(fenetre, 10_460L + it * 200, true)) }
        // Refermée : trois relevés « carte » de suite.
        assertNone(w.read(carte, 11_500, true)); assertNone(w.read(carte, 11_700, true))
        assertEquals(TeslaWindowWatch.Action.SHOW, w.read(carte, 11_900, true))
        assertFalse(w.hidden); assertEquals(false, w.seen)
    }

    @Test fun `retour - pas avant le delai minimal, et un releve fenetre remet le compte a zero`() {
        val w = ouvert()
        w.hideNow(10_000)                                    // doigt sur la barre du bas
        assertNone(w.read(carte, 10_200, true)); assertNone(w.read(carte, 10_400, true)); assertNone(w.read(carte, 10_600, true))
        assertTrue(w.hidden)                                 // moins de HIDE_MIN_MS : pas encore
        assertNone(w.read(fenetre, 11_000, true))            // la fenêtre est finalement arrivée
        assertNone(w.read(carte, 11_600, true)); assertNone(w.read(carte, 11_800, true))
        assertEquals(TeslaWindowWatch.Action.SHOW, w.read(carte, 12_000, true))
    }

    @Test fun `efface - image illisible ou surveillance coupee ne font jamais revenir`() {
        val w = ouvert()
        w.hideNow(10_000)
        w.read(carte, 11_600, true); w.read(carte, 11_800, true)
        assertNone(w.read(-1, 12_000, true))
        assertNone(w.read(carte, 12_200, false))
        assertNone(w.read(carte, 12_400, true)); assertNone(w.read(carte, 12_600, true))
        assertTrue(w.hidden)
        w.idle(12_700)                                       // caméra prêtée, marche arrière… : l'effacement reste
        assertTrue(w.hidden)
        w.forget(); assertFalse(w.hidden)
    }

    @Test fun `cadence - plus lente a l arret`() {
        val w = ouvert()
        assertEquals(TeslaWindowWatch.PERIOD_PARK_MS, w.delayMs(parked = true))
        w.read(carte, 10_000, true); w.read(fenetre, 10_200, true)
        assertEquals(TeslaWindowWatch.CONFIRM_MS, w.delayMs(parked = true))
    }

    @Test fun `carte puis fenetre - range au deuxieme releve`() {
        val w = ouvert()
        assertNone(w.read(carte, 10_000, true))
        assertEquals(false, w.seen)
        assertNone(w.read(fenetre, 10_200, true))
        assertEquals(1, w.hits)
        assertHide(w.read(fenetre, 10_260, true))
        assertEquals(true, w.seen); assertEquals(0, w.hits)
    }

    @Test fun `fenetre deja la a l ouverture - reference, jamais range`() {
        val w = ouvert()
        repeat(5) { assertNone(w.read(fenetre, 10_000L + it * 200, true)) }
        assertEquals(true, w.seen)
    }

    @Test fun `un seul releve fenetre puis carte - rien`() {
        val w = ouvert()
        w.read(carte, 10_000, true)
        assertNone(w.read(fenetre, 10_200, true))
        assertNone(w.read(carte, 10_260, true))
        assertEquals(0, w.hits)
        assertNone(w.read(fenetre, 10_460, true))   // il faut de nouveau deux relevés de suite
    }

    @Test fun `pendant le delai de calme - aucune reference`() {
        val w = TeslaWindowWatch()
        w.idle(10_000)
        assertNone(w.read(carte, 10_500, true))
        assertNull(w.seen)
        assertNone(w.read(fenetre, 11_000, true)); assertNone(w.read(fenetre, 11_400, true))
        assertNull(w.seen)
        // Après le calme : la fenêtre vue en premier n'est qu'une référence.
        assertNone(w.read(fenetre, 11_500, true)); assertNone(w.read(fenetre, 11_700, true))
        assertEquals(true, w.seen)
    }

    @Test fun `image illisible ou Cockpit plus ouvert - reference perdue`() {
        val w = ouvert()
        w.read(carte, 10_000, true)
        assertNone(w.read(-1, 10_200, true)); assertNull(w.seen)
        // La fenêtre vue juste après n'est donc qu'une référence.
        assertNone(w.read(fenetre, 10_400, true)); assertNone(w.read(fenetre, 10_600, true))
        val v = ouvert()
        v.read(carte, 10_000, true); v.read(fenetre, 10_200, true)
        assertNone(v.read(fenetre, 10_260, false)); assertNull(v.seen); assertEquals(0, v.hits)
    }

    @Test fun `seuil - meme que TeslaWindow`() {
        val w = ouvert()
        w.read(TeslaWindow.ROWS_PCT - 1, 10_000, true); assertEquals(false, w.seen)
        w.read(TeslaWindow.ROWS_PCT, 10_200, true); assertEquals(1, w.hits)
    }

    @Test fun `cadence - confirmation rapide, et pire delai proche de l ancien`() {
        val w = ouvert()
        assertEquals(TeslaWindowWatch.PERIOD_MS, w.delayMs(parked = false))
        w.read(carte, 10_000, true); assertEquals(TeslaWindowWatch.PERIOD_MS, w.delayMs(parked = false))
        w.read(fenetre, 10_200, true); assertEquals(TeslaWindowWatch.CONFIRM_MS, w.delayMs(parked = false))
        w.read(fenetre, 10_260, true); assertEquals(TeslaWindowWatch.PERIOD_MS, w.delayMs(parked = false))
        // Ancien réglage : 120 ms, deux relevés → 240 ms au pire, 180 en moyenne.
        val pire = TeslaWindowWatch.PERIOD_MS + TeslaWindowWatch.CONFIRM_MS
        val moyen = TeslaWindowWatch.PERIOD_MS / 2 + TeslaWindowWatch.CONFIRM_MS
        assertTrue(pire <= 270); assertTrue(moyen <= 180)
        assertTrue(1000 / TeslaWindowWatch.PERIOD_MS <= 5)
    }

    // ---- FpsMeter

    @Test fun `debit moyen sur 10 s`() {
        val m = FpsMeter(10_000)
        assertNull(m.sample(1000, 5_000))
        assertNull(m.sample(1300, 10_000))
        assertEquals(52f, m.sample(1520, 15_000)!!, 0.01f)
        assertNull(m.sample(1700, 18_000))
        assertEquals(60f, m.sample(2120, 25_000)!!, 0.01f)
    }

    @Test fun `compteur reparti de zero - nouvelle fenetre sans valeur fausse`() {
        val m = FpsMeter(10_000)
        m.sample(5000, 1_000)
        assertNull(m.sample(10, 20_000))
        assertEquals(50f, m.sample(510, 30_000)!!, 0.01f)
    }

    // ---- VdSink

    @Test fun `surface poubelle - diviseur 1 par defaut, valeurs inconnues ignorees`() {
        assertEquals(1180 to 984, VdSink.size(1180, 984, 1))
        assertEquals(295 to 246, VdSink.size(1180, 984, 4))
        assertEquals(1180 to 984, VdSink.size(1180, 984, 3))
        assertEquals(1180 to 984, VdSink.size(1180, 984, 0))
        assertEquals(1 to 1, VdSink.size(0, 0, 8))
    }
}
