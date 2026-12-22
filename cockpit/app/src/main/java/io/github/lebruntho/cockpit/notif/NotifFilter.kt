package io.github.lebruntho.cockpit.notif

import io.github.lebruntho.cockpit.tr

/**
 * Ce qu'il faut savoir d'une notification pour décider si Cockpit l'affiche (logique pure, testée).
 *
 * [importance] : importance du canal selon le classement Android (NotificationManager.IMPORTANCE_*),
 * [IMPORTANCE_UNKNOWN] si le classement manque. [update] : la même notification (même clé) a déjà été vue.
 */
data class NotifFacts(
    val pkg: String,
    val ongoing: Boolean = false,
    val foregroundService: Boolean = false,
    val groupSummary: Boolean = false,
    val onlyAlertOnce: Boolean = false,
    val update: Boolean = false,
    val importance: Int = NotifFilter.IMPORTANCE_UNKNOWN,
    /** Faux quand « Ne pas déranger » filtre cette notification. */
    val passesDnd: Boolean = true,
    val suspended: Boolean = false,
    /** Catégorie « appel » (Notification.CATEGORY_CALL). */
    val call: Boolean = false,
    /** Titre ou texte non vide. */
    val hasContent: Boolean = true,
)

object NotifFilter {
    const val IMPORTANCE_UNKNOWN = -1000      // NotificationManager.IMPORTANCE_UNSPECIFIED
    const val IMPORTANCE_DEFAULT = 3          // NotificationManager.IMPORTANCE_DEFAULT : sonne (≥ : alerte)

    private const val COCKPIT = "io.github.lebruntho.cockpit"
    // Services Google Play et Play Store : alertes de compte et mises à jour, jamais utiles en voiture (15/12/2026).
    private val systemExact = setOf(COCKPIT, "android", "com.android.systemui", "com.google.android.gms", "com.android.vending")
    private val systemPrefixes = listOf("co.screenmate", "co.teslogic")

    /** Cockpit lui-même, Android, l'interface système, et tout le système Screenmate (co.screenmate.*, co.teslogic.*). */
    fun isSystem(pkg: String): Boolean {
        val p = pkg.trim()
        if (p.isEmpty() || p in systemExact) return true
        return systemPrefixes.any { p == it || p.startsWith("$it.") }
    }

    /**
     * Vrai si la notification mérite un bandeau Cockpit : celles qui auraient « alerté » sous Android.
     * Exclues : système, résumés de groupe, notifications en cours / de service, silencieuses (importance
     * < DEFAULT), filtrées par Ne pas déranger, appli suspendue, mises à jour « sans nouvelle alerte »,
     * vides. Exception : un appel entrant (catégorie appel, première apparition) passe même « en cours ».
     */
    fun accept(f: NotifFacts): Boolean {
        if (isSystem(f.pkg) || f.groupSummary || !f.hasContent || f.suspended || !f.passesDnd) return false
        if (f.importance != IMPORTANCE_UNKNOWN && f.importance < IMPORTANCE_DEFAULT) return false
        if (f.update && f.onlyAlertOnce) return false
        if (f.call && !f.update) return true
        if (f.ongoing || f.foregroundService) return false
        return true
    }

    /** Texte montré à la place du contenu d'un message quand la voiture roule. */
    val MOVING_BODY = tr("New message", "Nouveau message")

    /**
     * Texte du bandeau. En roulant ([moving]), le contenu du message n'est jamais affiché : seuls restent l'appli et
     * l'expéditeur (titre), le texte devient [MOVING_BODY]. À l'arrêt (P), le texte complet. Un bandeau sans texte
     * reste sans texte. [keep] : le texte n'est pas un contenu à lire (nom de l'appelant d'un appel manqué), il est gardé.
     */
    fun bodyFor(moving: Boolean, text: String, keep: Boolean = false): String =
        if (moving && !keep && text.isNotBlank()) MOVING_BODY else text

    /** Texte montré en roulant pour tout ce qui n'est pas un message (actualités, agenda, vidéo…). */
    val MOVING_OTHER = tr("New notification", "Nouvelle notification")

    /** Notification.CATEGORY_MESSAGE. */
    const val CATEGORY_MESSAGE = "msg"
    /** Valeur de Notification.EXTRA_TEMPLATE pour le style « conversation » d'Android. */
    const val MESSAGING_STYLE = "android.app.Notification\$MessagingStyle"

    /**
     * Vrai si la notification est un MESSAGE d'une personne : catégorie « message » ou style MessagingStyle. Seul cas où
     * le titre est un expéditeur ; ailleurs le titre peut être le contenu lui-même (titre d'article, rendez-vous, vidéo).
     * Dans le doute (catégorie absente, autre style) : faux.
     */
    fun isMessage(category: String?, template: String?): Boolean =
        category == CATEGORY_MESSAGE || template == MESSAGING_STYLE

    /** Les deux lignes du bandeau. */
    data class Lines(val head: String, val body: String)

    /**
     * Lignes du bandeau d'une notification (hors résumé de rafale). [label] = nom de l'appli.
     *  - À l'arrêt : « Appli · titre » et le texte complet.
     *  - En roulant ([moving]), message ([message]) : « Appli · expéditeur » et [MOVING_BODY] ([bodyFor]).
     *  - En roulant, autre notification : le nom de l'appli SEUL et [MOVING_OTHER] ; ni titre ni texte, qui peuvent
     *    être un contenu à lire.
     *  - [keep] (appel manqué de l'iPhone : « Appel manqué » + nom de l'appelant) : rien n'est retiré.
     */
    fun linesFor(moving: Boolean, label: String, title: String, text: String, message: Boolean, keep: Boolean = false): Lines {
        if (moving && !message && !keep) return Lines(label, MOVING_OTHER)
        val head = if (title.isEmpty() || title == label) label else "$label · $title"
        return Lines(head, bodyFor(moving, text, keep))
    }
}
