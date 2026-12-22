package io.github.lebruntho.cockpit.home

/**
 * Lancements en cours dans la zone (VD_LAUNCH, démarrage de CarPlay à afficher) : logique pure, testée sur JVM.
 * Tant qu'un lancement attend sa réponse, le relevé VD_TOP ne part pas et ses réponses sont ignorées (l'écran virtuel
 * est encore vide ou montre l'appli d'avant : [PaneWatch] renverrait aux tuiles, l'appli s'ouvrant derrière).
 *
 * Avant (relecture de fiabilité n° 2, 03/12/2026) : un simple booléen, remis à faux par la réponse de N'IMPORTE QUELLE
 * opération (un CARPLAY_START qui répond pendant qu'un VD_LAUNCH est encore en route). Désormais un jeton par
 * lancement : seul celui qui l'a ouvert le referme, et la zone reste « occupée » tant qu'il en reste un.
 *
 * Garde-fou : un jeton jamais refermé (réponse perdue) expire après [MAX_MS] ; le suivi de la zone ne reste pas bloqué.
 * Fil de l'interface seulement.
 */
class LaunchFlight {
    private val open = HashMap<Int, Long>()
    private var last = 0

    /** Un lancement part à [now] (ms) : jeton à rendre à [end] quand SA réponse arrive. */
    fun begin(now: Long): Int {
        last++
        open[last] = now
        return last
    }

    /** La réponse du lancement [token] est arrivée. Jeton inconnu, déjà rendu ou expiré : sans effet. */
    fun end(token: Int) { open.remove(token) }

    /** Vrai tant qu'au moins un lancement attend sa réponse (les jetons de plus de [MAX_MS] sont oubliés). */
    fun busy(now: Long): Boolean {
        open.values.removeAll { now - it > MAX_MS }
        return open.isNotEmpty()
    }

    companion object {
        /** Bien plus que le délai de lecture d'une commande (10 s) et qu'un démarrage de CarPlay. */
        const val MAX_MS = 30_000L
    }
}
