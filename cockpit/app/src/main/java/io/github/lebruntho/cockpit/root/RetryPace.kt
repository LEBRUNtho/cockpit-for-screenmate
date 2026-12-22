package io.github.lebruntho.cockpit.root

/**
 * Rythme des nouveaux essais de connexion à l'assistant root quand il est injoignable (logique pure, testée sur JVM).
 * Avant : un essai toutes les 10 s seulement ; au démarrage à froid du boîtier (ADB local pas encore prêt), Cockpit
 * restait jusqu'à 10 s sans assistant pour un raté de quelques centaines de millisecondes.
 * Désormais : essais 1 s, puis 2 s, puis 4 s après le précédent, toutes les 4 s pendant la première minute sans
 * assistant, puis le rythme d'origine (10 s). Un essai déjà en cours n'est jamais doublé (RootManager.ensure s'en charge).
 */
class RetryPace {
    private var since = 0L
    private var next = 0L
    private var tries = 0

    /** Assistant connecté : le prochain décrochage repartira des essais rapprochés. */
    fun connected() { since = 0L; tries = 0 }

    /**
     * Assistant injoignable et aucun essai en cours, à l'instant [now] (ms) : vrai s'il faut relancer un essai
     * maintenant. À appeler régulièrement (chaque seconde).
     */
    fun due(now: Long): Boolean {
        if (since == 0L) { since = now.coerceAtLeast(1); tries = 0; next = now + delay(0, 0); return false }
        if (now < next) return false
        tries++
        next = now + delay(tries, now - since)
        return true
    }

    companion object {
        const val FAST_MS = 60_000L
        const val SLOW_MS = 10_000L

        /** Attente avant l'essai suivant, après [tries] essais, [downMs] ms après le début de la panne. */
        fun delay(tries: Int, downMs: Long): Long = when {
            downMs >= FAST_MS -> SLOW_MS
            tries == 0 -> 1000L
            tries == 1 -> 2000L
            else -> 4000L
        }
    }
}
