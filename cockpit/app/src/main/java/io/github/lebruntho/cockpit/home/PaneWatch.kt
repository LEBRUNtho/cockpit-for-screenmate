package io.github.lebruntho.cockpit.home

/**
 * Suivi de l'appli AFFICHÉE dans la zone, d'après le relevé VD_TOP de l'assistant (logique pure, testée sur JVM).
 * Cas ajouté le 02/12/2026 (vu au banc) : l'appli affichée meurt (arrêt forcé, plantage) ; la zone restait « ouverte »
 * sur rien, son icône surlignée dans l'en-tête. Attendu : retour aux tuiles, comme ⌂.
 *
 * Règles (zone affichée, aucun lancement en cours, zone stable depuis 1,5 s : vérifié par l'appelant) :
 *  - premier plan = l'appli affichée : rien ;
 *  - écran virtuel vide (« - ») : retour aux tuiles, après [HOME_CONFIRM] relevés de suite ;
 *  - autre appli au premier plan :
 *      · l'appli affichée vit encore dessous (elle a ouvert une autre appli : lien, partage) : on SUIT, comme avant ;
 *      · l'appli affichée n'a plus de tâche, et ce qui apparaît est CarPlay que l'utilisateur n'a pas demandé (il attend
 *        derrière, en arrière-plan) : retour aux tuiles, CarPlay reste prêt sans s'imposer ;
 *      · sinon (l'appli s'est remplacée par une autre) : on suit.
 *  - CarPlay affiché : il se relance de lui-même (changement de taille, reconnexion de l'iPhone) et disparaît alors
 *    un instant. Tout changement doit être vu [CARPLAY_CONFIRM] relevés de suite avant d'être appliqué. Pendant cette
 *    attente, l'appli vue devant est annoncée par [awaiting] : en roulant, tout est masqué (relecture n° 2, 03/12/2026).
 */
class PaneWatch {
    sealed class Decision {
        object Keep : Decision()
        /** L'appli affichée a disparu : retour aux tuiles, elle est oubliée. */
        object Home : Decision()
        /** Une autre appli est devant : c'est elle que la zone montre désormais. */
        data class Follow(val pkg: String) : Decision()
    }

    private var pendingTop: String? = null
    private var pendingN = 0

    /**
     * Premier plan constaté mais pas encore confirmé (CarPlay affiché, [CARPLAY_CONFIRM] relevés exigés) ; null = rien
     * en attente. SÉCURITÉ VIDÉO : pendant cette attente, c'est peut-être déjà une appli vidéo qui est à l'écran sous la
     * règle de masque de CarPlay (aucun masque). En roulant, l'appelant masque TOUT tant que ce paquet n'est pas une
     * appli sans vidéo ([io.github.lebruntho.cockpit.pane.MaskPlanner.coverWhileAwaiting]), dès le premier relevé.
     */
    val awaiting: String? get() = pendingTop

    /** L'état de la zone a changé par un autre chemin (lancement, ⌂) : on repart de zéro. */
    fun reset() { pendingTop = null; pendingN = 0 }

    /**
     * Relevé : [top] = paquet au premier plan de l'écran virtuel (« - » = aucun) ; [alive] = l'appli affichée
     * [paneApp] y a encore une tâche (null = l'assistant ne le dit pas : supposée vivante, comportement d'origine).
     */
    fun onTop(top: String, alive: Boolean?, paneApp: String?, carPlayPkg: String, carPlayByUser: Boolean): Decision {
        val d: Decision = when {
            top == paneApp -> Decision.Keep
            top == NONE -> Decision.Home
            paneApp != null && alive == false && top == carPlayPkg && !carPlayByUser -> Decision.Home
            else -> Decision.Follow(top)
        }
        // Appli (hors CarPlay) donnée pour disparue : à confirmer aussi. Une appli qui change de tâche (Messenger
        // après la connexion, 11/12/2026 : page de connexion fermée, fenêtre principale ouverte juste après) laisse
        // un instant CarPlay ou le vide devant ; un seul relevé ramenait les tuiles et la perdait.
        if (d == Decision.Keep || (paneApp != carPlayPkg && d !is Decision.Home)) { reset(); return d }
        val need = if (paneApp == carPlayPkg) CARPLAY_CONFIRM else HOME_CONFIRM
        // CarPlay affiché : le même constat, plusieurs relevés de suite.
        if (pendingTop == top) pendingN++ else { pendingTop = top; pendingN = 1 }
        if (pendingN < need) return Decision.Keep
        reset()
        return d
    }

    companion object {
        const val NONE = "-"
        /** Relevés de suite (un par seconde) avant de croire que CarPlay affiché a vraiment cédé la place. */
        const val CARPLAY_CONFIRM = 3
        /** Relevés de suite avant de croire qu'une appli affichée a vraiment disparu (changement de tâche). */
        const val HOME_CONFIRM = 3

        /** Réponse de VD_TOP (« <premier plan> » ou « <premier plan> <1|0> ») → premier plan, appli affichée vivante. */
        fun parse(reply: String): Pair<String, Boolean?> {
            val p = reply.trim().split(' ').filter { it.isNotEmpty() }
            val alive = when (p.getOrNull(1)) { "1" -> true; "0" -> false; else -> null }
            return (p.firstOrNull() ?: NONE) to alive
        }
    }
}
