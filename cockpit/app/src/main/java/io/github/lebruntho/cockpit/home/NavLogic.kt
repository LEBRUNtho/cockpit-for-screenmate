package io.github.lebruntho.cockpit.home

import io.github.lebruntho.cockpit.Mode

/**
 * Navigation de Cockpit (sans dépendance Android : testée sur JVM). Depuis le 05/12/2026 Cockpit est toujours ouvert
 * quand le Screenmate est affiché : il n'est « effacé » (mode Tesla) que pendant la marche arrière ou le temps qu'une
 * fenêtre Tesla est ouverte sur la carte.
 */
object NavLogic {
    const val SCREEN_W = 1920
    const val SCREEN_H = 1200

    /**
     * Doigt posé sur la barre du bas Tesla : faut-il effacer Cockpit (une fenêtre Tesla va s'ouvrir sur la carte) ?
     * Seulement si ce doigt part VRAIMENT vers la Tesla (revue du 30/11, T6) : tactile posé ([touchOn]), et point dans
     * la zone miroir ([kind] 2 = tout l'écran, 1 = à gauche de [mapLeft]). Icône voiture (x < 140) et applis (x 600 à
     * 1330) seulement ; température, sièges et volume n'effacent rien.
     */
    fun barTouchCloses(x: Float, y: Float, mode: Mode, touchOn: Boolean, kind: Int, mapLeft: Int): Boolean {
        if (mode != Mode.CONDUITE || y < 1100f || !touchOn) return false
        val mirrored = when (kind) { 2 -> true; 1 -> x < mapLeft; else -> false }
        if (!mirrored) return false
        return x < 140f || (x >= 600f && x < 1330f)
    }
}
