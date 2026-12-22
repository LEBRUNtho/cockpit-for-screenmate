package io.github.lebruntho.cockpit.call

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.util.Log
import io.github.lebruntho.cockpit.home.MediaCandidate
import io.github.lebruntho.cockpit.notif.NotifListener

/**
 * Sessions média du boîtier (YouTube, Apple Music…), lues grâce au droit d'écouteur de notifications
 * de Cockpit. Sert à remplir la carte « Reprendre » de l'accueil (mini-lecteur) et au masque vidéo.
 */
class MediaSessions(ctx: Context) {
    private val msm = ctx.getSystemService(MediaSessionManager::class.java)
    private val listener = ComponentName(ctx, NotifListener::class.java)
    /** Faux si Android refuse la lecture (écouteur de notifications pas encore autorisé). */
    @Volatile var available = false; private set

    private fun controllers(): List<MediaController> = try {
        msm.getActiveSessions(listener).also { available = true }
    } catch (e: SecurityException) {
        available = false; emptyList()
    }

    /** Paquets des applis qui jouent en ce moment (hors CarPlay et Bluetooth, qui ne sont pas des lecteurs du boîtier). */
    fun playing(): Set<String> = controllers()
        .filter { it.packageName !in EXCLUDED && isPlaying(it.playbackState) }
        .map { it.packageName }.toSet()

    /** Vignettes déjà lues, par appli et par titre (suivi en direct seulement : il annonce les changements d'image). */
    private val arts = MediaArtCache<Bitmap>()

    /**
     * Sessions lisibles pour la carte « Reprendre » (titre, sous-titre, état), avec leur vignette éventuelle.
     * Plusieurs appels au système par session : à appeler HORS du fil principal (MainActivity.refreshResume).
     */
    fun candidates(): List<Pair<MediaCandidate, Bitmap?>> = controllers()
        .filter { it.packageName !in EXCLUDED }
        .also { list -> arts.keep(list.map { it.packageName }) }
        .mapNotNull { c ->
            runCatching {
                val md = c.metadata
                val st = c.playbackState
                fun str(k: String) = md?.getString(k)?.trim()?.takeIf { it.isNotEmpty() }
                val title = str(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: str(MediaMetadata.METADATA_KEY_TITLE)
                val sub = str(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: str(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: str(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) ?: str(MediaMetadata.METADATA_KEY_ALBUM)
                fun readArt() = md?.let {
                    it.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON) ?: it.getBitmap(MediaMetadata.METADATA_KEY_ART)
                        ?: it.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                }
                // Même titre qu'à la relecture d'avant : l'image déjà lue est reprise, pas redécodée. Sans suivi en
                // direct (aucune annonce de changement d'image), elle est relue à chaque fois, comme avant.
                val art = if (onChange != null) arts.get(c.packageName, title) { readArt() } else readArt()
                val actions = st?.actions ?: 0L
                MediaCandidate(c.packageName, title, sub, playing = isPlaying(st),
                    paused = st?.state == PlaybackState.STATE_PAUSED, updatedAt = st?.lastPositionUpdateTime ?: 0L,
                    canPrev = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
                    canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) to art
            }.getOrNull()
        }

    fun pause(pkg: String) = each(pkg) { it.transportControls.pause() }
    fun play(pkg: String) = each(pkg) { it.transportControls.play() }
    fun previous(pkg: String) = each(pkg) { it.transportControls.skipToPrevious() }
    fun next(pkg: String) = each(pkg) { it.transportControls.skipToNext() }
    /** Une session de [pkg] existe (relance du dernier média : l'appli a-t-elle recréé sa session ?). */
    fun has(pkg: String): Boolean = controllers().any { it.packageName == pkg }

    // ---- Suivi en direct : lecture / pause / titre changés, session ouverte ou fermée → [onChange] (fil principal).

    @Volatile private var onChange: (() -> Unit)? = null
    private var handler: Handler? = null
    private val watched = HashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list -> rebind(list.orEmpty()) }

    /**
     * Prévient [f] à chaque changement des sessions du boîtier (sans sondage). Faux si Android refuse (écouteur de
     * notifications pas encore autorisé) : l'appelant réessaiera plus tard.
     */
    fun watch(h: Handler, f: () -> Unit): Boolean {
        if (onChange != null) return true
        return try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, listener, h)
            onChange = f; handler = h
            rebind(msm.getActiveSessions(listener))
            available = true
            true
        } catch (e: SecurityException) { false }
    }

    fun unwatch() {
        if (onChange == null) return
        runCatching { msm.removeOnActiveSessionsChangedListener(sessionsListener) }
        watched.values.forEach { (c, cb) -> runCatching { c.unregisterCallback(cb) } }
        watched.clear(); onChange = null; handler = null; arts.clear()
    }

    private fun rebind(list: List<MediaController>) {
        val h = handler ?: return
        val keep = list.filter { it.packageName !in EXCLUDED }.associateBy { it.sessionToken }
        watched.keys.filter { it !in keep }.forEach { t -> watched.remove(t)?.let { (c, cb) -> runCatching { c.unregisterCallback(cb) } } }
        for ((t, c) in keep) if (t !in watched) {
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) { onChange?.invoke() }
                override fun onMetadataChanged(metadata: MediaMetadata?) { arts.forget(c.packageName); onChange?.invoke() }
                override fun onSessionDestroyed() { onChange?.invoke() }
            }
            runCatching { c.registerCallback(cb, h); watched[t] = c to cb }
        }
        onChange?.invoke()
    }

    private fun each(pkg: String, f: (MediaController) -> Unit) {
        controllers().filter { it.packageName == pkg }.forEach { c ->
            runCatching { f(c) }.onFailure { Log.w("Cockpit", "session média $pkg", it) }
        }
    }

    private fun isPlaying(s: PlaybackState?) =
        s != null && (s.state == PlaybackState.STATE_PLAYING || s.state == PlaybackState.STATE_BUFFERING)

    private companion object {
        /** La session « CarPlayMediaButtons » se déclare toujours en lecture ; celles du Bluetooth sont des relais. */
        val EXCLUDED = setOf("co.screenmate.carplay", "com.android.bluetooth")
    }
}
