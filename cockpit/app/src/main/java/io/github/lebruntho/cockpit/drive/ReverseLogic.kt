package io.github.lebruntho.cockpit.drive

import io.github.lebruntho.cockpit.Mode

/**
 * Marche arrière (sans dépendance Android : testée sur JVM). La Tesla affiche sa caméra de recul sur la zone de la
 * carte : Cockpit se range (mode Tesla) dès que R est lu, et revient au mode d'avant en quittant R.
 *
 * Règles (revue du 30/11/2026, S3) :
 *  - tant que R est lu (donnée fraîche), AUCUN chemin n'affiche le panneau : une ouverture demandée (bouton de la
 *    barre, appli lancée, notification, appli adoptée) est seulement mémorisée et appliquée en quittant R ;
 *  - le retour automatique n'a lieu que sur P, N ou D lus, ou sur rapport non publié pendant [ABSENT_MS] avec les deux
 *    vitesses lues à 0 (mode Camping). Un rapport illisible, invalide (0), indisponible (7) ou des données périmées ne
 *    font JAMAIS ressortir Cockpit tout seul ;
 *  - lecture du rapport EN ÉCHEC ([gearFailed]) après R : on reste comme en R (pas de retour, le compte « rapport
 *    absent » repart de zéro) ; le doute ne fait jamais ressortir Cockpit ;
 *  - retour en attente ([from] non nul) : une ouverture AUTOMATIQUE (appli lancée, notification, appli adoptée) est
 *    seulement mémorisée, quel que soit le rapport lu (périmé, invalide, en échec) ;
 *  - hors R, une demande manuelle s'applique toujours (le conducteur n'est jamais bloqué si le rapport devient
 *    illisible après R) et annule le retour automatique.
 */
class ReverseLogic {
    /** Mode d'avant la marche arrière (à rétablir en quittant R, Conduite si Cockpit était effacé) ; null = pas de retour en attente. */
    var from: Mode? = null
        private set
    private var absentSince = 0L

    /** R lu, donnée fraîche. */
    fun inReverse(fresh: Boolean, gear: Int?): Boolean = fresh && gear == ParkLogic.GEAR_R

    /** R lu, ou lecture du rapport en échec alors qu'un retour est en attente (on ne sait pas si R est quitté). */
    fun inReverse(fresh: Boolean, gear: Int?, gearFailed: Boolean): Boolean =
        inReverse(fresh, gear) || (gearFailed && from != null)

    /**
     * Relevé voiture. Renvoie le mode à appliquer maintenant (null = rien à changer). [mode] = mode actuel.
     * [gearFailed] : la lecture du rapport a raté (null n'est alors PAS « rapport non publié »).
     */
    fun onReading(fresh: Boolean, gear: Int?, speed: Int?, vspeed: Float?, mode: Mode, now: Long, gearFailed: Boolean = false): Mode? {
        if (gearFailed && from != null) { absentSince = 0L; return null }
        if (inReverse(fresh, gear)) {
            absentSince = 0L
            // Déjà effacé (fenêtre Tesla) : ce n'est jamais un choix, Cockpit revient ouvert en quittant R.
            if (from == null) from = if (mode == Mode.TESLA) Mode.CONDUITE else mode
            return if (mode == Mode.TESLA) null else Mode.TESLA
        }
        val back = from ?: return null
        if (!fresh) return null
        val leave = when (gear) {
            ParkLogic.GEAR_P, ParkLogic.GEAR_N, ParkLogic.GEAR_D -> true
            null -> {
                if (speed != 0 || vspeed != 0f) { absentSince = 0L; false }
                else {
                    if (absentSince == 0L) absentSince = now
                    now - absentSince >= ABSENT_MS
                }
            }
            else -> false   // 0 invalide, 7 indisponible : on attend une vraie lecture
        }
        if (gear != null) absentSince = 0L
        if (!leave) return null
        from = null
        absentSince = 0L
        return if (mode == Mode.TESLA) back else null
    }

    /**
     * Demande de passer en [m]. Vrai : l'appliquer maintenant. Faux : la demande est mémorisée pour le retour (R lu, ou
     * ouverture automatique [auto] pendant qu'un retour est en attente). Une fermeture, elle, passe toujours.
     */
    fun request(m: Mode, fresh: Boolean, gear: Int?, auto: Boolean = false): Boolean {
        if (m != Mode.TESLA && (inReverse(fresh, gear) || (auto && from != null))) { from = m; return false }
        from = null
        absentSince = 0L
        return true
    }

    companion object {
        /** Rapport non publié (vitesses nulles) pendant ce délai après R : Cockpit revient (mode Camping). */
        const val ABSENT_MS = 3000L
    }
}
