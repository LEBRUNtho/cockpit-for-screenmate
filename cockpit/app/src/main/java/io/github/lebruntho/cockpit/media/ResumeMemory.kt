package io.github.lebruntho.cockpit.media

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import io.github.lebruntho.cockpit.Prefs
import io.github.lebruntho.cockpit.home.MiniPlayer
import io.github.lebruntho.cockpit.home.ResumeCard
import io.github.lebruntho.cockpit.home.ResumePick
import io.github.lebruntho.cockpit.root.RootManager

/**
 * Mémoire du dernier média pour la carte « Reprendre » (19/12/2026) : appli, titre, sous-titre ([Prefs.lastMedia]) et
 * point de reprise ([Prefs.resumePoint] : identifiant YouTube, position, durée).
 *
 * Alimentée par le service média ([MediaServer]), sur SON fil (« service-media ») : elle marche donc aussi en veille,
 * quand l'accueil n'est pas relu (avant, en veille, le dernier média n'était pas mémorisé : boîtier coupé = carte sur
 * une vidéo périmée). Rien sur le fil principal, aucun sondage : on réagit aux relectures de la session active que le
 * service fait déjà à chaque changement, plus un enregistrement de position toutes les [SAVE_EVERY_MS] tant que
 * quelque chose joue (position extrapolée, sans appel au système) et un à la mise en pause.
 *
 * Identifiant YouTube : au changement de titre d'une session YouTube ReVanced, demandé à l'assistant (`YT_ID`, lecture
 * seule) avec quelques réessais ([LOOKUP_DELAYS_MS]) ; retenu seulement s'il passe [IdMatcher] (dans le doute : aucun).
 */
object ResumeMemory {
    private const val TAG = "Cockpit"
    const val SAVE_EVERY_MS = 15_000L
    /** Délais successifs des demandes `YT_ID` après un changement de titre (la ligne arrive ~1 s avant, parfois juste après). */
    val LOOKUP_DELAYS_MS = longArrayOf(300L, 1_200L, 2_500L)

    private lateinit var appCtx: Context
    private lateinit var prefs: Prefs
    private lateinit var h: Handler
    @Volatile private var attached = false

    private val ids = IdMatcher()
    /** Dernier état lu du média courant ([ids].key). */
    private var last: MediaApi.Etat? = null
    private var playing = false

    private val tick = object : Runnable {
        override fun run() { if (playing) { save(); h.postDelayed(this, SAVE_EVERY_MS) } }
    }

    /** Appelé par [MediaServer.start] avec le fil du service média. */
    fun attach(ctx: Context, handler: Handler) {
        appCtx = ctx.applicationContext
        prefs = Prefs(appCtx)
        h = handler
        attached = true
    }

    /**
     * Session active relue (fil du service média) : [pkg] null = aucune session lisible ; [sub] : sous-titre au sens de
     * la carte (sous-titre affiché, artiste, artiste de l'album, album : même ordre que [io.github.lebruntho.cockpit.call.MediaSessions]).
     */
    fun onState(pkg: String?, sub: String?, e: MediaApi.Etat) {
        if (!attached) return
        val title = e.titre?.trim()?.takeIf { it.isNotEmpty() }
        if (pkg == null || title == null || pkg in ResumePick.EXCLUDED) {
            // Plus de session : dernière position gardée, minuterie arrêtée.
            if (playing) { playing = false; h.removeCallbacks(tick); save() }
            return
        }
        val key = "$pkg|$title"
        val card = ResumeCard(pkg, title, sub?.trim()?.takeIf { it.isNotEmpty() }, playing = false, live = true)
        if (key != ids.key) {
            val stored = prefs.resumePoint?.takeIf { it.key == key }
            ids.media(key, System.currentTimeMillis(), stored?.videoId)
            last = e
            if (playing) { playing = false; h.removeCallbacks(tick) }
            save()
            if (pkg == MediaApi.YOUTUBE_PKG && ids.id == null) lookup(key, 0)
        } else last = e
        if (MiniPlayer.shouldRemember(card, prefs.lastMedia)) prefs.lastMedia = card.copy(live = false)
        if (e.lecture && !playing) { playing = true; h.removeCallbacks(tick); h.postDelayed(tick, SAVE_EVERY_MS) }
        else if (!e.lecture && playing) { playing = false; h.removeCallbacks(tick); save() }
    }

    /** Point de reprise du média courant, d'après le dernier état lu (position extrapolée à maintenant). */
    private fun save() {
        val key = ids.key ?: return
        val e = last ?: return
        prefs.resumePoint = ResumePoint(key, ids.id, e.positionA(SystemClock.elapsedRealtime()), e.dureeMs, System.currentTimeMillis())
    }

    private fun lookup(key: String, attempt: Int) {
        if (attempt >= LOOKUP_DELAYS_MS.size) { Log.i(TAG, "reprendre : identifiant YouTube introuvable pour « ${key.substringAfter('|')} » (repli : recherche du titre)"); return }
        h.postDelayed({
            if (ids.key != key || ids.id != null) return@postDelayed
            val root = RootManager.get(appCtx)
            if (!root.connected) { lookup(key, attempt + 1); return@postDelayed }
            root.send("YT_ID") { r ->
                // Réponse sur le fil principal : traitée sur le fil du service média.
                h.post {
                    val seen = ResumeLink.parseYtId(r.getOrNull(), System.currentTimeMillis())
                    if (ids.offer(key, seen?.first, seen?.second)) {
                        Log.i(TAG, "reprendre : vidéo ${seen!!.first} associée à « ${key.substringAfter('|')} »")
                        save()
                    } else if (ids.key == key && ids.id == null) lookup(key, attempt + 1)
                }
            }
        }, LOOKUP_DELAYS_MS[attempt])
    }
}
