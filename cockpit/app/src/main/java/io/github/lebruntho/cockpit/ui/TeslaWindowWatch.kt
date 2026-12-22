package io.github.lebruntho.cockpit.ui

/**
 * Suivi dans le temps des relevés de [TeslaWindow] : décide quand Cockpit s'EFFACE devant une fenêtre Tesla, quand il
 * REVIENT, et quand relire l'image. Logique pure (testée sur JVM).
 *
 * Depuis le 05/12/2026 Cockpit est toujours ouvert : une fenêtre Tesla qui s'ouvre sur la zone de la carte (réglages,
 * musique, téléphone, alerte…) ne doit jamais rester cachée dessous, surtout en roulant. Règles :
 *  - effacement : seul le PASSAGE carte → fenêtre compte, confirmé par deux relevés de suite ; le premier relevé après
 *    une période sans surveillance (caméra prêtée, marche arrière, image illisible) ne sert que de référence, et pas
 *    avant [QUIET_MS]. Un doigt sur la barre du bas Tesla efface aussi tout de suite ([hideNow]) ;
 *  - retour : Cockpit effacé depuis au moins [HIDE_MIN_MS], puis [CLEAR_HITS] relevés « carte » de suite (fenêtre
 *    refermée, ou doigt sur la barre qui n'a rien ouvert).
 *
 * Cadence (chaque relevé est une copie d'image par la puce graphique, au quart de la taille de la carte) : un relevé
 * toutes les [PERIOD_MS] (5 par seconde) en roulant, toutes les [PERIOD_PARK_MS] à l'arrêt confirmé, et le relevé de
 * CONFIRMATION tout de suite après un premier « fenêtre » ([CONFIRM_MS]).
 */
class TeslaWindowWatch {
    enum class Action { NONE, HIDE, SHOW }

    /** null = pas encore de relevé de référence ; vrai = fenêtre déjà vue ; faux = carte vue. */
    var seen: Boolean? = null; private set
    /** Relevés « fenêtre » de suite depuis le dernier relevé « carte » (Cockpit affiché). */
    var hits = 0; private set
    /** Cockpit effacé par ce suivi depuis cet instant ; 0 = pas effacé. */
    var hiddenAt = 0L; private set
    val hidden: Boolean get() = hiddenAt != 0L
    /** Relevés « carte » de suite pendant l'effacement. */
    var clear = 0; private set
    private var quietUntil = 0L

    /** Rien à surveiller en ce moment : on repartira d'un relevé de référence, après [QUIET_MS]. L'effacement reste. */
    fun idle(now: Long) { seen = null; hits = 0; clear = 0; quietUntil = now + QUIET_MS }

    /** Image illisible : la référence est perdue (sans rallonger le délai de calme). */
    fun unreadable() { seen = null; hits = 0; clear = 0 }

    /** Doigt sur la barre du bas Tesla : Cockpit s'efface tout de suite, sans attendre l'image. */
    fun hideNow(now: Long) { hiddenAt = now; seen = true; hits = 0; clear = 0 }

    /** Cockpit réaffiché par un autre chemin (fin de marche arrière, réglage coupé) : plus d'effacement en cours. */
    fun forget() { hiddenAt = 0L; clear = 0 }

    /**
     * Relevé arrivé : [pct] = part des rangées « de fenêtre » (négatif = illisible), [watching] = surveillance toujours
     * permise (source Screenmate, pas de marche arrière). Rend l'action à faire.
     */
    fun read(pct: Int, now: Long, watching: Boolean): Action {
        if (pct < 0 || !watching || now < quietUntil) { unreadable(); return Action.NONE }
        val window = pct >= TeslaWindow.ROWS_PCT
        if (hidden) {
            if (window) { clear = 0; return Action.NONE }
            if (++clear < CLEAR_HITS || now - hiddenAt < HIDE_MIN_MS) return Action.NONE
            hiddenAt = 0L; clear = 0; seen = false; hits = 0
            return Action.SHOW
        }
        if (!window) { seen = false; hits = 0; return Action.NONE }
        if (seen != false) { seen = true; return Action.NONE }   // référence : la fenêtre était déjà là
        if (++hits < HITS) return Action.NONE
        seen = true; hits = 0; hiddenAt = now; clear = 0
        return Action.HIDE
    }

    /** Délai avant le prochain relevé : court quand un premier « fenêtre » attend sa confirmation, plus long à l'arrêt. */
    fun delayMs(parked: Boolean): Long = when {
        hits > 0 -> CONFIRM_MS
        parked -> PERIOD_PARK_MS
        else -> PERIOD_MS
    }

    companion object {
        const val PERIOD_MS = 200L
        const val PERIOD_PARK_MS = 400L
        const val CONFIRM_MS = 60L
        const val QUIET_MS = 1_500L
        const val HITS = 2
        /** Effacement minimal (la fenêtre Tesla finit de s'ouvrir), puis relevés « carte » de suite pour revenir. */
        const val HIDE_MIN_MS = 1_500L
        const val CLEAR_HITS = 3
    }
}
