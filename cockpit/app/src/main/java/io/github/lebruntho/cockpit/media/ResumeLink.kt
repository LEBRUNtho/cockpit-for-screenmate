package io.github.lebruntho.cockpit.media

import java.net.URLEncoder

/**
 * Point de reprise du dernier média (19/12/2026), gardé à côté de la carte « Reprendre » mémorisée
 * ([io.github.lebruntho.cockpit.Prefs.lastMedia]). Il ne vaut QUE pour le média de clé [key] (« appli|titre », comme
 * [io.github.lebruntho.cockpit.home.ResumeCard.key]) : une carte d'un autre titre l'ignore, jamais l'identifiant d'une autre vidéo.
 */
data class ResumePoint(
    val key: String,
    /** Identifiant de la vidéo YouTube (11 caractères) ; null = inconnu (repli : recherche du titre). */
    val videoId: String?,
    val positionMs: Long?,
    val durationMs: Long?,
    /** Dernière mise à jour (horloge murale, ms). */
    val updatedAt: Long,
)

/**
 * Reprise d'une vidéo YouTube depuis la carte « Reprendre » quand plus aucune session n'existe (boîtier redémarré) :
 * logique PURE, testée sur JVM. Le lien est ensuite ouvert par le même chemin que POST /ouvrir du service média.
 */
object ResumeLink {
    /** On reprend un peu avant l'endroit quitté. */
    const val BACK_MS = 5_000L
    /** À moins de ce temps de la fin, la vidéo est jugée finie : reprise au début. */
    const val END_MARGIN_MS = 15_000L
    /** Une ligne « New video ID » vue au plus ce temps AVANT le changement de titre peut lui être associée… */
    const val ID_BEFORE_MS = 30_000L
    /** … ou au plus ce temps APRÈS (elle arrive parfois juste après le titre ; réessais de la mémoire compris). */
    const val ID_AFTER_MS = 6_000L

    private val ID = Regex("[A-Za-z0-9_-]{11}")

    fun validId(id: String?): Boolean = id != null && ID.matches(id)

    /**
     * Seconde de reprise : position moins [BACK_MS], jamais négative ; null (= au début) si la position est inconnue,
     * ou à moins de [END_MARGIN_MS] de la fin (durée connue).
     */
    fun startSeconds(positionMs: Long?, durationMs: Long?): Long? {
        val p = positionMs?.takeIf { it > 0 } ?: return null
        val d = durationMs?.takeIf { it > 0 }
        if (d != null && p >= d - END_MARGIN_MS) return null
        return ((p - BACK_MS).coerceAtLeast(0L) / 1000).takeIf { it > 0 }
    }

    /** Lien de reprise d'une vidéo ; null si l'identifiant n'est pas valide. */
    fun watchUrl(videoId: String?, positionMs: Long?, durationMs: Long?): String? {
        if (!validId(videoId)) return null
        val t = startSeconds(positionMs, durationMs)
        return "https://www.youtube.com/watch?v=$videoId" + (t?.let { "&t=${it}s" } ?: "")
    }

    /** Repli sans identifiant : recherche YouTube du titre et de la chaîne ; null si le titre est vide. */
    fun searchUrl(title: String?, channel: String?): String? {
        val q = listOfNotNull(title?.trim()?.takeIf { it.isNotEmpty() } ?: return null, channel?.trim()?.takeIf { it.isNotEmpty() })
            .joinToString(" ")
        return "https://www.youtube.com/results?search_query=" + URLEncoder.encode(q.take(200), "UTF-8")
    }

    /**
     * Lien à ouvrir pour une carte non vivante de YouTube : la vidéo à sa position si [point] se rapporte bien à [key]
     * et porte un identifiant, sinon la recherche du titre.
     */
    fun resumeUrl(key: String, title: String, channel: String?, point: ResumePoint?): String? {
        val p = point?.takeIf { it.key == key }
        return watchUrl(p?.videoId, p?.positionMs, p?.durationMs) ?: searchUrl(title, channel)
    }

    /** « 12:34 » ou « 1:02:03 ». */
    fun clock(ms: Long): String {
        val s = (ms.coerceAtLeast(0L) / 1000)
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    /**
     * Mention sobre pour le sous-titre d'une carte non vivante : « reprise à 12:34 » quand position et durée sont
     * connues et que la reprise ne se fait pas au début ; null sinon.
     */
    fun resumeLabel(point: ResumePoint?, key: String): String? {
        val p = point?.takeIf { it.key == key } ?: return null
        if (p.durationMs == null || p.durationMs <= 0) return null
        val t = startSeconds(p.positionMs, p.durationMs) ?: return null
        return "reprise à ${clock(t * 1000)}"
    }

    /** Réponse de `YT_ID` (« id=<id> age_ms=<n> » / « id=null ») → identifiant et heure à laquelle il a été vu. */
    fun parseYtId(reply: String?, nowMs: Long): Pair<String, Long>? {
        val f = reply?.trim()?.split(' ')?.associate { it.substringBefore('=') to it.substringAfter('=', "") } ?: return null
        val id = f["id"]?.takeIf { validId(it) } ?: return null
        val age = f["age_ms"]?.toLongOrNull()?.takeIf { it >= 0 } ?: return null
        return id to (nowMs - age)
    }

    /**
     * L'identifiant [id], vu à [seenAt], peut-il être associé au titre apparu à [titleAt] ? Seulement s'il est valide,
     * vu peu avant ou juste après ce changement de titre ([ID_BEFORE_MS], [ID_AFTER_MS]), différent de celui du média
     * précédent [prevId], et vu APRÈS l'apparition du titre précédent [prevTitleAt] (sa ligne à lui précède son titre).
     * Dans le doute : non (la carte retombe sur la recherche du titre, jamais sur une autre vidéo).
     */
    fun acceptId(id: String?, seenAt: Long?, titleAt: Long, prevId: String?, prevTitleAt: Long?): Boolean {
        if (!validId(id) || seenAt == null) return false
        if (seenAt < titleAt - ID_BEFORE_MS || seenAt > titleAt + ID_AFTER_MS) return false
        if (id == prevId) return false
        if (prevTitleAt != null && seenAt <= prevTitleAt) return false
        return true
    }
}

/**
 * Association identifiant ↔ titre (logique pure, testée) : suit le média courant (clé « appli|titre ») et n'accepte
 * pour lui qu'un identifiant qui passe [ResumeLink.acceptId] par rapport au média précédent. Une absence de session
 * (clé nulle) ne change pas le média courant : sa disparition puis son retour ne font pas perdre la référence.
 */
class IdMatcher {
    var key: String? = null; private set
    var id: String? = null; private set
    private var titleAt = 0L
    private var prevId: String? = null
    private var prevTitleAt: Long? = null

    /** Le média courant est [key] à l'heure murale [now] ; [known] : identifiant déjà mémorisé pour ce titre. Vrai si changement. */
    fun media(key: String?, now: Long, known: String? = null): Boolean {
        if (key == null || key == this.key) return false
        if (this.key != null) { prevId = id; prevTitleAt = titleAt }
        this.key = key
        titleAt = now
        id = known?.takeIf { ResumeLink.validId(it) }
        return true
    }

    /** Identifiant [id] vu à [seenAt] proposé pour le média [key] ; vrai s'il est retenu. */
    fun offer(key: String, id: String?, seenAt: Long?): Boolean {
        if (key != this.key || this.id != null) return false
        if (!ResumeLink.acceptId(id, seenAt, titleAt, prevId, prevTitleAt)) return false
        this.id = id
        return true
    }
}
