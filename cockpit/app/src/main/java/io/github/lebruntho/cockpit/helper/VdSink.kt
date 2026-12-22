package io.github.lebruntho.cockpit.helper

/**
 * Taille de la surface « poubelle » de l'écran virtuel (celle qui reçoit son image quand Cockpit ne la montre pas :
 * Cockpit fermé, accueil réduit). Android compose l'écran virtuel avec la puce graphique à chaque image d'appli, même
 * quand personne ne regarde. Avec un diviseur, la poubelle est plus petite : seul le coin haut gauche de l'écran
 * virtuel est dessiné (SUPPOSÉ, à vérifier sur le boîtier : image rognée, pas réduite), donc bien moins de travail.
 * Diviseur 8 par défaut depuis le 05/12/2026 ([VirtualScreen.sinkDiv]) ; 1 = comportement d'origine. Les applis gardent
 * leur taille et continuent de tourner.
 */
object VdSink {
    val DIVS = setOf(1, 2, 4, 8)

    fun size(w: Int, h: Int, div: Int): Pair<Int, Int> {
        val d = if (div in DIVS) div else 1
        return (w / d).coerceAtLeast(1) to (h / d).coerceAtLeast(1)
    }
}
