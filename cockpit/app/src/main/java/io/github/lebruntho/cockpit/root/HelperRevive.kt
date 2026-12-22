package io.github.lebruntho.cockpit.root

/**
 * Assistant root mort puis relancé pendant que Cockpit tourne (logique pure, testée sur JVM). Son écran virtuel est
 * mort avec lui, et les applis qu'il hébergeait aussi (CarPlay, appli de la zone) : à la reconnexion, Cockpit doit
 * relancer ce qui était AFFICHÉ, par le même chemin qu'au démarrage. Avant, rien n'était relancé (une seule fois par
 * processus) : la zone restait vide jusqu'au redémarrage du boîtier.
 *
 * Règles :
 *  - première connexion, ou reconnexion au MÊME assistant (même pid : simple coupure de la connexion, l'écran virtuel
 *    et ses applis sont toujours là) : rien à relancer ;
 *  - nouvel assistant (pid différent, ou pid illisible : dans le doute on relance, c'est sans effet sur une appli
 *    déjà ouverte) : CarPlay s'il était en marche et voulu, l'appli de la zone si elle était affichée ;
 *  - au plus [MAX_TRIES] essais par chose à relancer et par reconnexion : jamais de boucle si la relance échoue ;
 *  - au plus [MAX_RELAUNCHES] relances en [WINDOW_MS], toutes reconnexions confondues ([allowRelaunch]) : jamais de
 *    boucle non plus si c'est la relance qui fait tomber l'assistant (relecture de fiabilité n° 2, 03/12/2026).
 */
class HelperRevive {
    enum class Kind { FIRST, SAME, NEW }

    /** Ce qu'il faut relancer pour CarPlay. */
    enum class CarPlay {
        NONE,
        /** Session relancée, écran posé DERRIÈRE l'appli affichée (CarPlay tournait en arrière-plan). */
        BEHIND,
        /** Session relancée puis écran CarPlay affiché dans la zone (c'est lui que l'utilisateur regardait). */
        SHOWN,
    }

    /** [app] : paquet à rouvrir dans la zone (null = aucun ; jamais CarPlay, qui passe par [carPlay]). */
    data class Plan(val carPlay: CarPlay, val app: String?) {
        val nothing: Boolean get() = carPlay == CarPlay.NONE && app == null
    }

    private var seen = false
    private var pid: Int? = null
    private val tries = HashMap<String, Int>()

    /** Change à chaque nouvel assistant : un nouvel essai différé d'une reconnexion précédente est abandonné. */
    var generation = 0; private set

    /** Connexion établie avec l'assistant de pid [newPid] (null = illisible). */
    fun onConnected(newPid: Int?): Kind {
        val kind = when {
            !seen -> Kind.FIRST
            newPid != null && newPid == pid -> Kind.SAME
            else -> Kind.NEW
        }
        seen = true; pid = newPid
        if (kind == Kind.NEW) { generation++; tries.clear() }
        return kind
    }

    /** Vrai si un essai de plus est permis pour [what] depuis la dernière reconnexion (il est alors compté). */
    fun mayTry(what: String): Boolean {
        val n = tries[what] ?: 0
        if (n >= MAX_TRIES) return false
        tries[what] = n + 1
        return true
    }

    /** Essais encore permis pour [what] depuis la dernière reconnexion. */
    fun triesLeft(what: String): Int = MAX_TRIES - (tries[what] ?: 0)

    /** Instants (ms) des relances accordées, les plus anciennes d'abord ; jamais vidé par une reconnexion. */
    private val relaunches = ArrayDeque<Long>()

    /**
     * Plafond GLOBAL, toutes reconnexions confondues : un nouvel assistant vient d'arriver à [now] (ms) et il y a
     * quelque chose à relancer. Vrai : relance accordée (et comptée). Faux : déjà [MAX_RELAUNCHES] relances dans les
     * [WINDOW_MS] dernières ; on ne relance plus rien, l'utilisateur rouvre à la main.
     * Sans cela, si c'était la relance elle-même (CARPLAY_START, VD_LAUNCH) qui faisait tomber l'assistant, chaque
     * nouvel assistant remettait les essais à zéro et la boucle ne s'arrêtait jamais. L'assistant, lui, est toujours
     * relancé ([RetryPace]) : il porte le gardien. Une relance refusée n'est pas comptée.
     */
    fun allowRelaunch(now: Long): Boolean {
        while (relaunches.isNotEmpty() && now - relaunches.first() >= WINDOW_MS) relaunches.removeFirst()
        if (relaunches.size >= MAX_RELAUNCHES) return false
        relaunches.addLast(now)
        return true
    }

    companion object {
        const val MAX_TRIES = 2
        /** Au plus ce nombre de relances d'appli / CarPlay après retour de l'assistant, par fenêtre de [WINDOW_MS]. */
        const val MAX_RELAUNCHES = 3
        const val WINDOW_MS = 5 * 60_000L
        const val CARPLAY = "carplay"
        const val APP = "appli"

        /** pid de l'assistant dans sa réponse à PING (« pong pid=1234 uid=0 … ») ; null si absent. */
        fun pidOf(pong: String): Int? =
            pong.split(' ').firstOrNull { it.startsWith("pid=") }?.substringAfter('=')?.toIntOrNull()?.takeIf { it > 0 }

        /**
         * Ce qu'il faut relancer. [carPlayWasOn] : session CarPlay en marche au dernier relevé d'avant la coupure ;
         * [carPlayWanted] : réglage « CarPlay en arrière-plan » ; [showingPane] / [paneApp] : la zone montrait cette
         * appli (une appli cachée sous les tuiles n'est pas rouverte : la carte « Reprendre » s'en charge).
         */
        fun plan(kind: Kind, carPlayWasOn: Boolean, carPlayWanted: Boolean, showingPane: Boolean, paneApp: String?, carPlayPkg: String): Plan {
            if (kind != Kind.NEW) return Plan(CarPlay.NONE, null)
            val shown = paneApp?.takeIf { showingPane }
            // CarPlay affiché : l'utilisateur l'avait demandé, on le lui rend même si le dernier relevé de session a raté.
            if (shown == carPlayPkg) return Plan(CarPlay.SHOWN, null)
            return Plan(if (carPlayWasOn && carPlayWanted) CarPlay.BEHIND else CarPlay.NONE, shown)
        }
    }
}
