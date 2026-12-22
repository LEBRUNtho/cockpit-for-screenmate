package io.github.lebruntho.cockpit.drive

/**
 * Clignotant = Cockpit s'efface (garde-fou du 05/12/2026). Logique pure, testée sur JVM.
 *
 * Avec un clignotant, la Tesla montre la caméra d'angle mort, et l'appli Screenmate (fpd) connaît des positions de cette
 * vignette DANS la zone de la carte (droite : 1200,215 et 1200,740, 700 × 360). Cockpit ne doit jamais la recouvrir :
 * en roulant peut-être (même notion que le masque vidéo : tout sauf « P confirmé »), un clignotant actif efface Cockpit,
 * qui revient [RETURN_MS] après l'extinction.
 *
 * Signal : VCFRONT_INDICATOR_LEFT/RIGHT_REQUEST (0 éteint, 1 impulsion, 2 maintenu), les deux propriétés que fpd
 * surveille pour sa propre vignette de clignotant. Elles sont lues avec VEHICLE (toutes les 500 ms). Comme un signal
 * peut suivre le clignotement de la lampe, le clignotant reste « actif » tant qu'un relevé allumé date de moins de
 * [BEAT_HOLD_MS] ; l'extinction est donc constatée [BEAT_HOLD_MS] après le dernier relevé allumé.
 *
 * Lecture impossible ou incohérente (propriété absente, en échec, valeur hors 0…2) : comptée ALLUMÉE (côté sûr), SAUF
 * voiture endormie (Camping) ou muette, où les données du véhicule ne sont pas publiées : là, Cockpit resterait effacé
 * en permanence alors que la voiture est garée. Choix fait par [unknownCounts].
 */
class TurnWatch {
    /** Dernier relevé « allumé » (ou illisible compté allumé) ; 0 = jamais. */
    var lastOnAt = 0L; private set
    /** Dernier relevé illisible compté allumé (pour le journal) : vrai si c'est lui qui a fait [lastOnAt]. */
    var lastWasUnknown = false; private set
    /** Cockpit est effacé à cause du clignotant (posé par l'appli, qui applique [hide]). */
    var hidden = false

    /**
     * Un relevé. [left] / [right] : valeur brute (null = illisible). [unknownCounts] : un relevé illisible vaut « allumé »
     * ([unknownCounts] de la lecture voiture du même relevé).
     */
    fun reading(left: Int?, right: Int?, unknownCounts: Boolean, now: Long) {
        val l = left?.takeIf { it in 0..2 }
        val r = right?.takeIf { it in 0..2 }
        val on = (l ?: 0) != 0 || (r ?: 0) != 0
        val unknown = !on && (l == null || r == null) && unknownCounts
        if (on || unknown) { lastOnAt = now; lastWasUnknown = unknown }
    }

    /** Clignotant actif : un relevé allumé il y a moins de [BEAT_HOLD_MS]. */
    fun active(now: Long): Boolean = lastOnAt != 0L && now - lastOnAt < BEAT_HOLD_MS

    /** Cockpit doit rester effacé : clignotant actif, ou éteint depuis moins de [RETURN_MS]. */
    fun holding(now: Long): Boolean = lastOnAt != 0L && now - lastOnAt < BEAT_HOLD_MS + RETURN_MS

    companion object {
        const val BEAT_HOLD_MS = 1_200L
        const val RETURN_MS = 2_000L

        /**
         * Cockpit effacé par le clignotant : réglage actif, source Screenmate, pas en veille, voiture qui roule peut-être
         * ([maybeMoving] : même règle que le masque vidéo) et clignotant actif ou éteint depuis moins de [RETURN_MS].
         */
        fun hide(enabled: Boolean, som: Boolean, standby: Boolean, maybeMoving: Boolean, holding: Boolean): Boolean =
            enabled && som && !standby && maybeMoving && holding

        /**
         * Relevé de clignotant illisible compté ALLUMÉ, sauf voiture endormie (Camping) ou muette, lue fraîchement : là,
         * rien n'est publié et compter « allumé » effacerait Cockpit en permanence, voiture garée. Lecture voiture périmée
         * ou en échec : on ne sait rien, compté allumé (et le masque vidéo, lui, masque déjà).
         */
        fun unknownCounts(car: CarReading?, fresh: Boolean): Boolean =
            !(fresh && (ParkLogic.asleep(car) || ParkLogic.silent(car)))

        /** Champs « tl= tr= » de la réponse VEHICLE (absents d'un ancien assistant ou illisibles : null). */
        fun parse(s: String): Pair<Int?, Int?> {
            val m = s.trim().split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            return m["tl"]?.toIntOrNull() to m["tr"]?.toIntOrNull()
        }
    }
}
