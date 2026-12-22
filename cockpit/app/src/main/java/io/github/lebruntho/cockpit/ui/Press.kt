package io.github.lebruntho.cockpit.ui

/**
 * Retour au toucher (logique pure, testée sur JVM) : l'élément touché se resserre un peu sous le doigt puis revient,
 * comme une icône de la barre Tesla. Mesures communes à [pressScale] ; rien ne bouge sans doigt posé.
 */
object Press {
    /** Échelle d'un élément touché. */
    const val SCALE = 0.96f
    /** Durée du resserrement, puis du retour (ms). */
    const val DOWN_MS = 80L
    const val UP_MS = 120L
    /** Un élément large (carte « Reprendre ») ne perd jamais plus que ça en largeur (px) : sinon il « saute ». */
    const val MAX_SHRINK_PX = 16f

    /** Échelle touchée d'un élément de [widthPx] px de large (0 = inconnue : échelle normale). */
    fun scaleFor(widthPx: Int): Float =
        if (widthPx <= 0) SCALE else maxOf(SCALE, 1f - MAX_SHRINK_PX / widthPx)
}
