package io.github.lebruntho.cockpit.home

/**
 * Logique pure de l'accueil de Cockpit (sans dépendance Android : testée sur JVM) :
 * applis récentes de l'en-tête, compteur de non-lus, carte « Reprendre », applis épinglées, tri du tiroir.
 */

/**
 * Applis récentes de l'en-tête : au plus [max] paquets, la plus récente en tête. Alimentée à chaque appli
 * affichée dans la zone (tuile, notification, adoption, récent touché) ; une appli fermée en sort.
 */
class RecentApps(val max: Int = 5, private val excluded: Set<String> = EXCLUDED) {
    private val list = ArrayList<String>()
    val items: List<String> get() = list.toList()

    /** [pkg] vient d'être affichée : en tête de liste. Vrai si la liste a changé. */
    fun touch(pkg: String?): Boolean {
        val p = pkg?.trim().orEmpty()
        if (p.isEmpty() || p in excluded || p.contains(',')) return false
        if (list.firstOrNull() == p) return false
        list.remove(p)
        list.add(0, p)
        while (list.size > max) list.removeAt(list.size - 1)
        return true
    }

    /** L'appli a été fermée (ou désinstallée). Vrai si elle était dans la liste. */
    fun remove(pkg: String?): Boolean = pkg != null && list.remove(pkg)

    /** Ne garde que les paquets qui satisfont [keep] (appli toujours installée…). Vrai si la liste a changé. */
    fun retain(keep: (String) -> Boolean): Boolean = list.retainAll(keep)

    fun encode(): String = list.joinToString(",")

    companion object {
        /** Jamais dans les récents : écran Wi-Fi d'Android (ouvert depuis les réglages), Cockpit lui-même. */
        val EXCLUDED = setOf("com.android.settings", "io.github.lebruntho.cockpit")

        fun decode(s: String?, max: Int = 5): RecentApps {
            val r = RecentApps(max)
            s?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.reversed()?.forEach { r.touch(it) }
            return r
        }
    }
}

/**
 * Non-lus par appli : notifications actives (déjà retenues par le filtre de l'écouteur), comptées par clé
 * Android. Une notification mise à jour garde sa clé (pas de double compte) ; retirée (lue, annulée), elle sort.
 */
class UnreadCounter {
    private val byKey = LinkedHashMap<String, String>()

    /** Vrai si un compteur a changé. */
    fun posted(key: String, pkg: String): Boolean {
        if (key.isEmpty() || pkg.isEmpty()) return false
        return byKey.put(key, pkg) != pkg
    }

    fun removed(key: String): Boolean = byKey.remove(key) != null

    fun count(pkg: String): Int = byKey.values.count { it == pkg }

    /** Total pour l'une des applis de [pkgs] (tuile à plusieurs paquets candidats : YouTube, Jellyfin). */
    fun countAny(pkgs: Collection<String>): Int = byKey.values.count { it in pkgs }

    val total: Int get() = byKey.size

    fun clear() = byKey.clear()

    companion object {
        /** Texte de la pastille rouge : null = pas de pastille ; au-delà de 9, « 9+ ». */
        fun badgeText(n: Int): String? = when {
            n <= 0 -> null
            n > 9 -> "9+"
            else -> n.toString()
        }
    }
}

/** Une session média lue sur le boîtier (MediaController), réduite à ce qui sert à la carte « Reprendre ». */
data class MediaCandidate(
    val pkg: String,
    val title: String?,
    val subtitle: String?,
    /** Lecture ou mise en mémoire tampon. */
    val playing: Boolean,
    /** En pause (une session arrêtée ou en erreur n'est ni l'un ni l'autre). */
    val paused: Boolean,
    /** Dernière mise à jour de l'état de lecture (horloge de la session) : départage les sessions en pause. */
    val updatedAt: Long = 0L,
    /** La session accepte « précédent » / « suivant » (actions annoncées dans son état de lecture). */
    val canPrev: Boolean = false,
    val canNext: Boolean = false,
)

/** Contenu de la carte « Reprendre ». [live] : une session existe encore (⏯ agit dessus directement). */
data class ResumeCard(
    val pkg: String,
    val title: String,
    val subtitle: String?,
    val playing: Boolean,
    val live: Boolean,
    val canPrev: Boolean = false,
    val canNext: Boolean = false,
) {
    /** Clé du média (vignette mémorisée, mémoire du dernier média) : appli et titre. */
    val key: String get() = "$pkg|$title"
}

/**
 * Mini-lecteur de la carte « Reprendre » : ce que montrent les boutons (logique pure).
 *  - ⏯ : « pause » si ça joue, « lecture » sinon (session en pause, ou dernier média mémorisé à relancer) ;
 *  - ⏮ ⏭ : actifs seulement sur une session vivante qui les annonce ; sinon grisés (la carte ne change pas de forme).
 */
object MiniPlayer {
    data class Buttons(val showPause: Boolean, val prev: Boolean, val next: Boolean)

    fun buttons(c: ResumeCard): Buttons = Buttons(showPause = c.live && c.playing, prev = c.live && c.canPrev, next = c.live && c.canNext)

    /** Faut-il réécrire le dernier média mémorisé ? Seulement pour une session vivante, et si quelque chose a changé. */
    fun shouldRemember(card: ResumeCard?, mem: ResumeCard?): Boolean =
        card != null && card.live && (mem == null || mem.pkg != card.pkg || mem.title != card.title || mem.subtitle != card.subtitle)

    /**
     * Témoin « en lecture » du bouton de la barre (Cockpit fermé) : un média du boîtier joue. Les paquets exclus
     * (CarPlay, dont la session « CarPlayMediaButtons » se dit toujours en lecture ; relais Bluetooth ; Cockpit) ne
     * comptent pas.
     */
    fun anyPlaying(live: Collection<String>, excluded: Set<String> = ResumePick.EXCLUDED): Boolean = live.any { it !in excluded }
}

object ResumePick {
    /**
     * Carte à montrer : une session en lecture d'abord, sinon la session en pause la plus récente ; sans
     * session lisible (titre vide, session arrêtée), le dernier média mémorisé si son appli est encore
     * installée ([installed]) ; sinon rien (pas de carte). Les paquets de [excluded] ne comptent jamais.
     */
    fun pick(
        live: List<MediaCandidate>,
        remembered: ResumeCard?,
        installed: (String) -> Boolean,
        excluded: Set<String> = EXCLUDED,
    ): ResumeCard? {
        val ok = live.filter { it.pkg !in excluded && !it.title.isNullOrBlank() && (it.playing || it.paused) }
        val best = ok.firstOrNull { it.playing } ?: ok.filter { it.paused }.maxByOrNull { it.updatedAt }
        if (best != null) return ResumeCard(best.pkg, best.title!!.trim(), best.subtitle?.trim()?.takeIf { it.isNotEmpty() },
            best.playing, live = true, canPrev = best.canPrev, canNext = best.canNext)
        val r = remembered ?: return null
        if (r.pkg in excluded || r.title.isBlank() || !installed(r.pkg)) return null
        return r.copy(playing = false, live = false, canPrev = false, canNext = false)
    }

    /** CarPlay (session « boutons média » toujours en lecture), relais Bluetooth, Cockpit. */
    val EXCLUDED = setOf("co.screenmate.carplay", "com.android.bluetooth", "io.github.lebruntho.cockpit")
}

/**
 * Applis épinglées sur l'accueil (grille 4 × 2 : au plus [MAX] applis, « Toutes » toujours en dernier).
 * Une épingle peut porter plusieurs paquets candidats séparés par « | » (le premier installé gagne).
 */
object HomePins {
    const val MAX = 7
    const val YOUTUBE = "app.revanced.android.youtube|com.google.android.youtube"
    const val JELLYFIN = "dev.jdtech.jellyfin|org.jellyfin.mobile"
    const val CARPLAY = "co.screenmate.carplay"
    /**
     * Accueil par défaut, puis « Toutes ». Les DEUX premières sont les grandes tuiles : YouTube à gauche (côté conducteur,
     * c'est pour lui qu'on vient : choisir un podcast), CarPlay à droite (05/12/2026 ; avant : CarPlay en premier).
     */
    val DEFAULT: List<String> = listOf(
        YOUTUBE, CARPLAY, "com.apple.android.music", JELLYFIN,
        "com.facebook.orca", "com.google.android.gm",
    )

    fun alternatives(pin: String): List<String> = pin.split('|').map { it.trim() }.filter { it.isNotEmpty() }

    fun contains(pins: List<String>, pkg: String): Boolean = pins.any { pkg in alternatives(it) }

    /** Épingle ou retire [pkg]. Null = grille pleine (rien n'est changé). */
    fun toggle(pins: List<String>, pkg: String): List<String>? {
        if (contains(pins, pkg)) return pins.filter { pkg !in alternatives(it) }
        if (pins.size >= MAX) return null
        return pins + pkg
    }

    /** Ce que propose le menu d'une appli (appui long) pour l'accueil. */
    enum class Offer { ADD, REMOVE, REPLACE }

    /** Déjà épinglée : retirer ; place libre : ajouter ; accueil complet : remplacer une tuile (jamais d'impasse). */
    fun offer(pins: List<String>, pkg: String): Offer = when {
        contains(pins, pkg) -> Offer.REMOVE
        pins.size >= MAX -> Offer.REPLACE
        else -> Offer.ADD
    }

    /**
     * [pkg] prend la place de l'épingle [old] (même position : le reste de l'accueil ne bouge pas). Rien n'est changé
     * si [old] n'est pas épinglée ou si [pkg] l'est déjà.
     */
    fun replace(pins: List<String>, old: String, pkg: String): List<String> {
        if (old !in pins || contains(pins, pkg) || pkg.isBlank()) return pins
        return pins.map { if (it == old) pkg else it }
    }

    /**
     * null (jamais réglé) = liste par défaut, CarPlay en tête s'il est installé ([carPlayInstalled] ; sinon il n'y
     * figure pas, plutôt qu'une première tuile « non installée ») ; chaîne vide = aucune épingle. Une liste
     * enregistrée (épingles personnalisées) est rendue telle quelle, jamais réordonnée.
     */
    fun decode(s: String?, carPlayInstalled: Boolean = true): List<String> {
        if (s == null) return if (carPlayInstalled) DEFAULT else DEFAULT.filter { it != CARPLAY }
        return s.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX)
    }

    fun encode(pins: List<String>): String = pins.joinToString(",")
}

/**
 * Applis masquées du tiroir « Toutes » (appui long › « Masquer » ; Réglages › Avancé › « Applis masquées » pour
 * les faire revenir). Tant que l'utilisateur n'a rien changé, la liste par défaut s'applique ([defaults]).
 */
object HiddenApps {
    const val YT_OFFICIEL = "com.google.android.youtube"
    const val YT_REVANCED = "app.revanced.android.youtube"

    /** Inutiles en voiture, ou atteignables autrement (réglages Android et Screenmate : depuis les réglages de Cockpit). */
    val DEFAULT = setOf(
        "com.android.dialer", "com.google.android.dialer", "com.android.contacts", "com.google.android.contacts",
        "com.android.documentsui", "com.google.android.documentsui", "com.android.settings",
        "co.screenmate.settings", "co.teslogic.screenmate",
        "com.android.deskclock", "com.google.android.deskclock", "com.android.gallery3d", "com.android.music",
        "com.android.calendar", "com.google.android.calendar", "com.android.browser", "com.android.camera2",
        "com.android.calculator2", "com.google.android.googlequicksearchbox", "com.android.quicksearchbox",
    )

    /** Liste par défaut ; YouTube officiel en plus quand YouTube ReVanced est installé (doublon). */
    fun defaults(installed: Set<String>): Set<String> = if (YT_REVANCED in installed) DEFAULT + YT_OFFICIEL else DEFAULT

    /** [saved] null = jamais modifiée : liste par défaut. */
    fun current(saved: String?, installed: Set<String>): Set<String> =
        if (saved == null) defaults(installed) else saved.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun hide(hidden: Set<String>, pkg: String): Set<String> = hidden + pkg
    fun show(hidden: Set<String>, pkg: String): Set<String> = hidden - pkg

    fun encode(hidden: Set<String>): String = hidden.sorted().joinToString(",")
}
