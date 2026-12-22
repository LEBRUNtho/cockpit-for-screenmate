package io.github.lebruntho.cockpit.drive

import io.github.lebruntho.cockpit.root.Protocol

/**
 * Veille de Cockpit (sans dépendance Android : testée sur JVM). Quand la Tesla affiche son écran NATIF (source lue,
 * autre que le Screenmate), rien de Cockpit n'est visible : seuls le battement du gardien et la lecture de la source
 * continuent ; voiture, thème, médias, WEB Audio et copies d'image s'arrêtent.
 */
object Standby {
    /** En veille : assistant joint ET source connue autre que le Screenmate. Source inconnue : jamais (rien ne change). */
    fun on(connected: Boolean, source: Int?): Boolean = connected && source != null && source != Protocol.SOURCE_SOM

    /**
     * Réveil sûr : une lecture voiture ([vehicleAt], instant de la DEMANDE) et un battement du gardien ([beatAt]) ont eu
     * lieu depuis le passage au Screenmate ([somSince]). Avant, aucun doigt n'est rendu à la Tesla.
     */
    fun resumed(vehicleAt: Long, beatAt: Long, somSince: Long): Boolean = vehicleAt > somSince && beatAt > somSince

    /**
     * Retour au Screenmate : le panneau reste EFFACÉ tant qu'une lecture voiture demandée APRÈS le retour n'a pas
     * confirmé « pas en marche arrière » (la Tesla peut montrer sa caméra de recul sur la carte). Confirmé : rapport P,
     * N ou D lu ; ou rapport non publié sans lecture en échec et voiture à l'arrêt (Camping) ou muette. Rapport R, en
     * échec, invalide (0) ou indisponible (7) : pas confirmé, on attend la lecture suivante (500 ms).
     */
    /** Retenue du panneau au réveil : ce qu'il faut en faire maintenant ([wake]). */
    enum class Wake { HOLD, CONFIRMED, TIMEOUT }

    /**
     * Retenue maximale du panneau au réveil quand la voiture ne dit RIEN d'utilisable. Panne du 13/12/2026 : dans la
     * minute qui suit le démarrage du boîtier, le rapport n'était ni confirmé ni en R ; le panneau restait effacé sans
     * fin alors que sa zone tactile était posée (image Tesla seule, moitié droite morte), à chaque geste à 4 doigts.
     */
    const val WAKE_MAX_MS = 2_000L

    /**
     * Le panneau retenu au réveil peut-il être rendu ? [r] = dernière lecture voiture, [readAfterWake] = elle a été
     * DEMANDÉE après le retour au Screenmate, [reverseHeld] = la marche arrière a été lue et [ReverseLogic] tient déjà
     * le panneau effacé (la retenue n'a plus d'objet), [sinceWakeMs] = temps écoulé depuis le retour.
     *  - confirmé : comme avant ([notReverse] sur une lecture d'après le réveil) ;
     *  - délai : [WAKE_MAX_MS] écoulés sans qu'aucune lecture d'après le réveil ne dise R. Le geste à 4 doigts est une
     *    demande explicite : un rapport illisible, invalide ou indisponible ne la bloque plus indéfiniment. Si R est lu
     *    ensuite, [ReverseLogic] efface le panneau à la lecture (500 ms) ;
     *  - R lu après le réveil : jamais rendu ici.
     */
    fun wake(r: CarReading?, readAfterWake: Boolean, reverseHeld: Boolean, sinceWakeMs: Long): Wake = when {
        reverseHeld -> Wake.CONFIRMED
        readAfterWake && notReverse(r) -> Wake.CONFIRMED
        readAfterWake && r != null && ParkLogic.GEAR !in r.failed && r.gear == ParkLogic.GEAR_R -> Wake.HOLD
        sinceWakeMs >= WAKE_MAX_MS -> Wake.TIMEOUT
        else -> Wake.HOLD
    }

    fun notReverse(r: CarReading?): Boolean {
        r ?: return false
        if (ParkLogic.GEAR in r.failed) return false
        return when (r.gear) {
            ParkLogic.GEAR_P, ParkLogic.GEAR_N, ParkLogic.GEAR_D -> true
            null -> ParkLogic.stopped(r) || ParkLogic.silent(r)
            else -> false
        }
    }
}
