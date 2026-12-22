package io.github.lebruntho.cockpit.media

import io.github.lebruntho.cockpit.tr
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import io.github.lebruntho.cockpit.Prefs
import io.github.lebruntho.cockpit.home.ResumePick
import io.github.lebruntho.cockpit.notif.NotifListener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Service média de Cockpit pour l'appli iPhone « Cockpit Compagnon » (port [MediaApi.PORT]) : état de la session
 * média active (celle du mini-lecteur), pochette, commandes de transport, ouverture d'un lien YouTube.
 *
 * - Vit dans le processus de Cockpit, démarré une fois ([start]) : il tourne aussi quand Cockpit est en veille.
 * - Répond seulement aux connexions arrivées par le point d'accès Wi-Fi, Tailscale ou la boucle locale
 *   ([MediaApi.ifaceAllowed]) : une connexion arrivée par la SIM est fermée sans un octet de réponse.
 * - Rien d'autre que les routes de [MediaApi.route] ; corps limité à [MediaApi.MAX_BODY] ; une connexion = une requête.
 * - Port pris : on le dit au journal et on ne démarre PAS (jamais d'autre port choisi en silence).
 */
object MediaServer {
    private const val TAG = "Cockpit"
    @Volatile private var started = false
    /** null = démarré ; sinon la raison de l'échec (affichée dans les infos de contrôle). */
    @Volatile var failure: String? = "pas démarré"; private set

    /** Ouverture d'un lien YouTube déjà validé dans l'écran de Cockpit (posé par l'activité) ; rappel = réussite. */
    @Volatile var opener: ((String, (Boolean) -> Unit) -> Unit)? = null

    private lateinit var msm: MediaSessionManager
    private lateinit var listener: ComponentName
    private lateinit var appCtx: Context
    private val thread = HandlerThread("service-media")
    private lateinit var h: Handler
    private val pool = ThreadPoolExecutor(0, 8, 30, TimeUnit.SECONDS, SynchronousQueue()) { r -> Thread(r, "service-media-requête").apply { isDaemon = true } }

    private val pairing by lazy { val p = Prefs(appCtx); Pairing { p.pairingCode } }

    private val lock = Object()
    private var version = 0L
    private var etat = MediaApi.Etat()
    private var jpeg: ByteArray? = null
    private var active: MediaController? = null

    fun start(ctx: Context) {
        if (started) return
        started = true
        appCtx = ctx.applicationContext
        msm = appCtx.getSystemService(MediaSessionManager::class.java)
        listener = ComponentName(appCtx, NotifListener::class.java)
        thread.start(); h = Handler(thread.looper)
        ResumeMemory.attach(appCtx, h)
        h.post { watch() }
        Thread({ serve() }, "service-media-écoute").apply { isDaemon = true }.start()
    }

    // ---------------------------------------------------------------- sessions média

    private val watched = HashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { rebind(it.orEmpty()) }
    private var watching = false

    private fun watch() {
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, listener, h)
            watching = true
            rebind(msm.getActiveSessions(listener))
        } catch (e: SecurityException) {
            // Écouteur de notifications pas encore autorisé : nouvel essai plus tard.
            h.postDelayed({ if (!watching) watch() }, 10_000)
        }
    }

    private fun rebind(list: List<MediaController>) {
        val keep = list.filter { it.packageName !in ResumePick.EXCLUDED }
        val tokens = keep.map { it.sessionToken }.toSet()
        watched.entries.removeAll { (t, p) -> if (t !in tokens) { runCatching { p.first.unregisterCallback(p.second) }; true } else false }
        for (c in keep) if (c.sessionToken !in watched) {
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) = refresh(false)
                override fun onMetadataChanged(metadata: MediaMetadata?) = refresh(true)
                override fun onSessionDestroyed() = refresh(true)
            }
            runCatching { c.registerCallback(cb, h); watched[c.sessionToken] = c to cb }
        }
        refresh(true)
    }

    private fun playing(s: PlaybackState?) = s?.state == PlaybackState.STATE_PLAYING || s?.state == PlaybackState.STATE_BUFFERING
    private fun usable(c: MediaController) = runCatching {
        val s = c.playbackState
        (playing(s) || s?.state == PlaybackState.STATE_PAUSED) && !title(c.metadata).isNullOrBlank()
    }.getOrDefault(false)
    private fun text(md: MediaMetadata?, vararg keys: String) = keys.firstNotNullOfOrNull { k -> md?.getString(k)?.trim()?.takeIf { it.isNotEmpty() } }
    private fun title(md: MediaMetadata?) = text(md, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE)

    /** Session active : comme le mini-lecteur ([ResumePick]), celle qui joue, sinon la dernière mise en pause. */
    private fun pick(): MediaController? {
        val ok = watched.values.map { it.first }.filter { usable(it) }
        return ok.firstOrNull { playing(it.playbackState) } ?: ok.maxByOrNull { it.playbackState?.lastPositionUpdateTime ?: 0L }
    }

    private var artKey: String? = null

    /** Relit la session active (fil « service-media ») ; [meta] : les métadonnées ont pu changer (pochette relue). */
    private fun refresh(meta: Boolean) {
        val c = pick()
        var sub: String? = null
        val e = if (c == null) MediaApi.Etat() else runCatching {
            val md = c.metadata; val st = c.playbackState
            sub = text(md, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_ALBUM)
            val key = c.packageName + "\u0000" + title(md)
            if (meta || key != artKey || c !== active) { artKey = key; readArt(md) }
            val actions = st?.actions ?: 0L
            val dur = md?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.takeIf { it > 0 }
            MediaApi.Etat(
                lecture = playing(st), titre = title(md),
                artiste = text(md, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
                appli = runCatching { appCtx.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(c.packageName, 0)).toString() } }.getOrDefault(c.packageName),
                dureeMs = dur, positionMs = st?.position?.takeIf { it >= 0 }, positionAt = st?.lastPositionUpdateTime?.takeIf { it > 0 } ?: SystemClock.elapsedRealtime(),
                vitesse = st?.playbackSpeed?.takeIf { it > 0f } ?: 1f, pochette = artHash,
                peutSuivant = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L, peutPrecedent = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
                peutDeplacer = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            )
        }.getOrDefault(MediaApi.Etat())
        if (c == null) { artKey = null; artHash = null; artBytes = null }
        synchronized(lock) {
            active = c
            jpeg = artBytes
            if (MediaApi.changed(etat, e)) { version++; lock.notifyAll() }
            etat = e
        }
        // Mémoire du dernier média (carte « Reprendre ») : ici, parce que ce fil suit les sessions même en veille.
        runCatching { ResumeMemory.onState(c?.packageName, sub, e) }.onFailure { Log.w(TAG, "mémoire du dernier média", it) }
    }

    private var artHash: String? = null
    private var artBytes: ByteArray? = null

    private fun readArt(md: MediaMetadata?) {
        val b = runCatching {
            md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART) ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }.getOrNull()
        if (b == null || b.width <= 0 || b.height <= 0) { artHash = null; artBytes = null; return }
        runCatching {
            val k = 600f / maxOf(b.width, b.height)
            val s = if (k < 1f) Bitmap.createScaledBitmap(b, maxOf(1, (b.width * k).toInt()), maxOf(1, (b.height * k).toInt()), true) else b
            val soft = if (s.config == Bitmap.Config.HARDWARE) s.copy(Bitmap.Config.ARGB_8888, false) else s
            val out = ByteArrayOutputStream()
            soft.compress(Bitmap.CompressFormat.JPEG, 85, out)
            val bytes = out.toByteArray()
            artBytes = bytes
            artHash = "%08x".format(java.util.zip.CRC32().apply { update(bytes) }.value)
        }.onFailure { artHash = null; artBytes = null }
    }

    /** Commande de transport sur la session active ; null = faite, sinon la raison du refus. */
    private fun command(kind: String, n: Long): String? {
        val done = CountDownLatch(1)
        var why: String? = "sans réponse"
        h.post {
            why = runCatching {
                val c = pick() ?: return@runCatching tr("nothing is playing", "aucune lecture en cours")
                val st = c.playbackState; val t = c.transportControls
                val actions = st?.actions ?: 0L
                when (kind) {
                    "lecture" -> t.play()
                    "pause" -> t.pause()
                    "basculer" -> if (playing(st)) t.pause() else t.play()
                    "suivant" -> if (actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) t.skipToNext() else return@runCatching tr("no next track", "pas de piste suivante")
                    "precedent" -> if (actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L) t.skipToPrevious() else return@runCatching tr("no previous track", "pas de piste précédente")
                    else -> {
                        if (actions and PlaybackState.ACTION_SEEK_TO == 0L) return@runCatching tr("this app can't seek", "déplacement impossible dans cette appli")
                        val e = synchronized(lock) { etat }
                        val pos = e.positionA(SystemClock.elapsedRealtime()) ?: return@runCatching tr("unknown position", "position inconnue")
                        t.seekTo(MediaApi.target(kind, n, pos, e.dureeMs))
                    }
                }
                null
            }.getOrElse { tr("failed: ${it.message}", "échec : ${it.message}") }
            done.countDown()
        }
        done.await(2, TimeUnit.SECONDS)
        return why
    }

    // ---------------------------------------------------------------- HTTP

    private fun serve() {
        val server = try {
            ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(MediaApi.PORT), 16) }
        } catch (e: Exception) {
            failure = "port ${MediaApi.PORT} indisponible (${e.message})"
            Log.e(TAG, "service média : $failure ; service NON démarré")
            return
        }
        failure = null
        Log.i(TAG, "service média : à l'écoute sur le port ${MediaApi.PORT} (point d'accès Wi-Fi et Tailscale seulement)")
        while (true) {
            val s = try { server.accept() } catch (e: Exception) { runCatching { Thread.sleep(200) }; continue }
            try { pool.execute { handle(s) } } catch (e: Exception) { runCatching { s.close() } }   // trop de requêtes à la fois
        }
    }

    private fun arrivedBy(s: Socket): String? = runCatching { NetworkInterface.getByInetAddress(s.localAddress)?.name }.getOrNull()

    private fun handle(s: Socket) {
        try {
            if (!MediaApi.ifaceAllowed(arrivedBy(s)) && !s.localAddress.isLoopbackAddress) return   // SIM ou autre : fermée sans réponse
            s.soTimeout = 5000
            val inp = s.getInputStream()
            val head = readHead(inp) ?: return reply(s, 400, MediaApi.refus(tr("malformed request", "requête mal formée")))
            val req = MediaApi.parseHead(head) ?: return reply(s, 400, MediaApi.refus(tr("malformed request", "requête mal formée")))
            when (pairing.check(s.inetAddress?.hostAddress ?: "?", req.code, SystemClock.elapsedRealtime())) {
                Pairing.Verdict.OK -> {}
                Pairing.Verdict.REFUSED -> return reply(s, 401, MediaApi.refus(tr("iPhone not paired", "iPhone non associé")))
                Pairing.Verdict.LOCKED -> return reply(s, 429, MediaApi.refus(tr("too many attempts, wait a minute", "trop d'essais, attendre une minute")))
            }
            val r = MediaApi.route(req.method, req.target)
            if (req.contentLength > MediaApi.MAX_BODY) return reply(s, 413, MediaApi.refus(tr("body too long", "corps trop long")))
            val body = ByteArray(req.contentLength)
            var got = 0
            while (got < body.size) { val n = inp.read(body, got, body.size - got); if (n < 0) return; got += n }
            when (r) {
                is MediaApi.Route.LireEtat -> {
                    val (v, e) = synchronized(lock) {
                        if (r.depuis != null) {
                            val end = SystemClock.elapsedRealtime() + MediaApi.LONG_POLL_MS
                            while (version <= r.depuis) {
                                val left = end - SystemClock.elapsedRealtime()
                                if (left <= 0) break
                                lock.wait(left)
                            }
                        }
                        version to etat
                    }
                    reply(s, 200, MediaApi.json(v, e, SystemClock.elapsedRealtime(), System.currentTimeMillis()))
                }
                MediaApi.Route.Pochette -> synchronized(lock) { jpeg }.let { j ->
                    if (j == null) reply(s, 404, MediaApi.refus(tr("no artwork", "pas de pochette"))) else reply(s, 200, j, "image/jpeg")
                }
                is MediaApi.Route.Commande -> command(r.kind, r.n).let { why -> if (why == null) reply(s, 200, MediaApi.ok()) else reply(s, 409, MediaApi.refus(why)) }
                MediaApi.Route.Ouvrir -> {
                    val url = MediaApi.jsonUrl(String(body, Charsets.UTF_8))
                    if (!MediaApi.youtubeLink(url)) return reply(s, 422, MediaApi.refus(tr("link refused", "lien refusé")))
                    val open = opener ?: return reply(s, 409, MediaApi.refus(tr("Cockpit is not ready", "Cockpit n'est pas prêt")))
                    val done = CountDownLatch(1)
                    var ok = false
                    open(url!!) { ok = it; done.countDown() }
                    done.await(4, TimeUnit.SECONDS)
                    if (ok) reply(s, 200, MediaApi.ok()) else reply(s, 409, MediaApi.refus(tr("couldn't open", "ouverture impossible")))
                }
                is MediaApi.Route.Refus -> reply(s, 409, MediaApi.refus(r.raison))
                MediaApi.Route.Inconnue -> reply(s, 404, MediaApi.refus("inconnu"))
            }
        } catch (_: Exception) {
        } finally { runCatching { s.close() } }
    }

    /** Lit jusqu'à la ligne vide ; null si trop long ou coupé. */
    private fun readHead(inp: InputStream): String? {
        val o = ByteArrayOutputStream()
        var state = 0
        while (o.size() < MediaApi.MAX_HEAD) {
            val b = inp.read()
            if (b < 0) return null
            o.write(b)
            state = when {
                b == '\r'.code && (state == 0 || state == 2) -> state + 1
                b == '\n'.code && (state == 1 || state == 3) -> state + 1
                else -> 0
            }
            if (state == 4) return String(o.toByteArray(), 0, o.size() - 4, Charsets.ISO_8859_1)
        }
        return null
    }

    private fun reply(s: Socket, code: Int, json: String) = reply(s, code, json.toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")

    private fun reply(s: Socket, code: Int, body: ByteArray, type: String) {
        val reason = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 429 -> "Too Many Requests"; 404 -> "Not Found"; 409 -> "Conflict"; 413 -> "Payload Too Large"; 422 -> "Unprocessable Entity"; else -> "Error" }
        val out = s.getOutputStream()
        out.write("HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
        out.write(body)
        out.flush()
    }
}
