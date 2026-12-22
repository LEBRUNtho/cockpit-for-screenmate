package io.github.lebruntho.cockpit.notif

/**
 * Le bandeau de notification réserve-t-il sa place en haut du panneau RÉDUIT ? (logique pure, testée)
 *
 *  - À l'arrêt : oui, le panneau grandit vers le haut et les icônes descendent (rien n'est recouvert).
 *  - En roulant : non, le bandeau se pose par-dessus la première rangée, comme en pleine hauteur ; le bord du panneau
 *    ne bouge pas sur la carte pendant la conduite.
 *
 * La décision est prise à l'APPARITION de chaque bandeau et tenue tant que ce même bandeau reste affiché : un départ
 * ou un arrêt ne fait donc jamais sauter le panneau sous un bandeau déjà là ; le nouveau régime vaut au bandeau suivant.
 */
class NotifSlot {
    private var shown: Any? = null
    /** Place réservée pour le bandeau affiché (faux sans bandeau). */
    var reserve = false; private set

    /**
     * À appeler à chaque rendu du bandeau. [current] : bandeau affiché (comparé par identité), null = aucun ;
     * [moving] : la voiture roule. Rend [reserve].
     */
    fun update(current: Any?, moving: Boolean): Boolean {
        if (current == null) { shown = null; reserve = false }
        else if (current !== shown) { shown = current; reserve = !moving }
        return reserve
    }
}
