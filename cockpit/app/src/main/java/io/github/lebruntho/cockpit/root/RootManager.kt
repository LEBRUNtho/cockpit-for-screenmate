package io.github.lebruntho.cockpit.root

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Point d'entrée unique de l'appli vers l'assistant root : connexion, (re)lancement par ADB local,
 * et quatre files indépendantes, chacune avec SA connexion, pour qu'aucune n'attende derrière une autre :
 *  - commandes générales ([send]) ;
 *  - écran virtuel ([sendPane], [sendPaneBlocking]) : VD_ATTACH / VD_DETACH ne doivent jamais
 *    patienter derrière un CARPLAY_STOP ;
 *  - gardien ([watchdogBeat]) ;
 *  - tactile ([touch]).
 *
 * Instance unique pour toute l'application : [get].
 */
class RootManager private constructor(ctx: Context) {
    enum class State(val label: String) {
        IDLE("non connecté"), CONNECTING("connexion…"),
        STARTING("lancement par ADB… (si une demande « Autoriser le débogage » s'affiche : Toujours autoriser)"),
        CONNECTED("connecté"), FAILED("indisponible")
    }

    private val app = ctx.applicationContext
    private val launcher = RootLauncher(app)
    private val main = Handler(Looper.getMainLooper())
    private val cmdExec = Executors.newSingleThreadExecutor { Thread(it, "assistant-cmd") }
    private val paneExec = Executors.newSingleThreadExecutor { Thread(it, "assistant-ecran") }
    private val wdExec = Executors.newSingleThreadExecutor { Thread(it, "assistant-gardien") }
    private val touchExec = Executors.newSingleThreadExecutor { Thread(it, "assistant-tactile") }
    private var client: HelperClient? = null      // fil cmdExec uniquement

    @Volatile private var closed = false
    /** Augmente à chaque (re)connexion à l'assistant : les connexions annexes d'avant sont périmées. */
    @Volatile private var generation = 0
    private val ensurePending = AtomicBoolean(false)

    @Volatile var state = State.IDLE; private set
    @Volatile var lastError: String? = null; private set
    /** Appelé sur le fil principal à chaque changement d'état. À remettre à null dans onDestroy. */
    @Volatile var onState: ((State) -> Unit)? = null

    val connected get() = state == State.CONNECTED

    /** pid de l'assistant auquel on est connecté (lu dans PING) : s'il change, l'assistant a été relancé ([HelperRevive]). */
    @Volatile var helperPid: Int? = null; private set

    /**
     * Actions voiture (source vidéo, tactile Tesla, gardien réel) voulues pour l'assistant. Un assistant qui
     * tourne avec l'autre valeur est prié de sortir (QUIT authentifié) puis relancé, comme après une mise à jour.
     */
    @Volatile var wantCarActions = false

    /** Faux tant que l'avertissement du premier lancement n'est pas accepté : aucun assistant root n'est lancé. */
    @Volatile var allowed = false
    /** Lancer l'assistant avec les optimisations du système (éteint par défaut). */
    @Volatile var systemTweaks = false

    /** Applique un changement de [wantCarActions] : referme la connexion et repasse par [ensure]. */
    fun relaunch() {
        cmdExec.execute { runCatching { client?.close() }; client = null; set(State.IDLE) }
        ensure()
    }

    private fun set(s: State, err: String? = null) {
        state = s; lastError = err
        main.post { onState?.invoke(s) }
    }

    // ---------- Connexion et lancement ----------

    private enum class Probe { OK, ABSENT, STALE_GONE, STALE_BUSY, MUTE }

    /** Se connecte à l'assistant, en le lançant par ADB local s'il ne tourne pas. Sans effet si déjà en cours. */
    fun ensure() {
        if (!allowed || closed || !ensurePending.compareAndSet(false, true)) return
        cmdExec.execute {
            try { doEnsure() } catch (e: Throwable) {
                Log.w(TAG, "connexion à l'assistant", e)
                set(State.FAILED, "${e.javaClass.simpleName} ${e.message ?: ""}")
            } finally { ensurePending.set(false) }
        }
    }

    private fun doEnsure() {
        if (client?.connected == true) { set(State.CONNECTED); return }
        set(State.CONNECTING)
        var p = probe()
        if (p == Probe.MUTE) { Thread.sleep(300); p = probe() }   // un raté passager ne justifie pas un kill
        val kill = when (p) {
            Probe.OK -> return
            Probe.ABSENT -> false
            Probe.STALE_GONE -> false
            Probe.STALE_BUSY -> {
                // L'ancien assistant n'a pas pu confirmer le retour à l'écran Tesla : on ne le tue surtout pas.
                set(State.FAILED, "ancien assistant encore occupé (retour ECU non confirmé)")
                return
            }
            // Il existe mais ne répond plus (ou parle l'ancien protocole, sans QUIT authentifiable) : kill.
            Probe.MUTE -> true
        }
        set(State.STARTING)
        try {
            val out = launcher.startHelper(allowCarActions = wantCarActions, killOld = kill, systemTweaks = systemTweaks)
            Log.i(TAG, "lancement assistant (kill=$kill) : $out")
        } catch (e: Throwable) {
            Log.w(TAG, "lancement assistant impossible", e)
            set(State.FAILED, "ADB local : ${e.javaClass.simpleName} ${e.message ?: ""}")
            return
        }
        for (i in 0 until 40) {            // l'assistant met ~1 s à démarrer
            if (probe() == Probe.OK) return
            Thread.sleep(150)
        }
        set(State.FAILED, "assistant lancé mais injoignable")
    }

    private fun probe(): Probe {
        val c = HelperClient(launcher.token())
        try {
            c.connect()
        } catch (e: java.net.ConnectException) {
            return Probe.ABSENT
        } catch (e: Throwable) {
            return Probe.MUTE
        }
        try {
            val pong = c.request("PING")
            if (pong.substringAfter("apk=", "") == app.applicationInfo.sourceDir && pong.contains("actionsVoiture=$wantCarActions ")) {
                client = c
                helperPid = HelperRevive.pidOf(pong)
                generation++
                set(State.CONNECTED)
                return Probe.OK
            }
            // Après une mise à jour de l'appli, l'ancien assistant (ancien code) tourne encore. On lui
            // demande de sortir PAR LE CANAL AUTHENTIFIÉ : il rend d'abord l'écran Tesla si son gardien est armé.
            Log.i(TAG, "assistant d'une autre version (ou autre réglage des actions voiture) : QUIT")
            val bye = runCatching { c.request("QUIT") }
            c.close()
            if (bye.exceptionOrNull() is HelperException) return Probe.STALE_BUSY
            for (i in 0 until 40) {        // attendre qu'il ait libéré le port
                Thread.sleep(100)
                val t = HelperClient(launcher.token())
                try { t.connect(); t.close() } catch (e: java.net.ConnectException) { return Probe.STALE_GONE } catch (_: Throwable) {}
            }
            return Probe.MUTE
        } catch (e: Throwable) {
            c.close()
            return Probe.MUTE
        }
    }

    // ---------- Commandes générales ----------

    /** Commande asynchrone ; le résultat revient sur le fil principal. */
    fun send(cmd: String, cb: ((Result<String>) -> Unit)? = null) {
        if (closed) { cb?.let { main.post { it(Result.failure(IOException("assistant fermé"))) } }; return }
        cmdExec.execute {
            val r = runCatching {
                val c = client ?: throw IOException("assistant non connecté")
                c.request(cmd)
            }
            r.exceptionOrNull()?.let { lost(cmd, it) }
            if (cb != null) main.post { cb(r) }
        }
    }

    /** Connexion principale perdue : état IDLE et reconnexion IMMÉDIATE (sans attendre le prochain tour de l'appli). */
    private fun lost(cmd: String, e: Throwable) {
        Log.w(TAG, "$cmd → $e")
        if (e is IOException && state == State.CONNECTED) {
            client = null
            set(State.IDLE, e.message)
            ensure()
        }
    }

    // ---------- Connexions annexes (une par file) ----------

    /** Connexion dédiée à une file ; n'est touchée que par le fil de cette file. */
    private inner class Side(private val readTimeoutMs: Int, private val onOpen: (HelperClient) -> Unit = {}) {
        private var c: HelperClient? = null
        private var gen = -1
        fun get(): HelperClient {
            val cur = c
            if (cur != null && cur.connected && gen == generation) return cur
            cur?.close(); c = null
            if (!connected) throw IOException("assistant non connecté")
            val g = generation
            val n = HelperClient(launcher.token())
            n.connect(400, readTimeoutMs)
            try { onOpen(n) } catch (e: Throwable) { n.close(); throw e }
            c = n; gen = g
            return n
        }
        fun drop() { c?.close(); c = null }
    }

    // ---------- Écran virtuel (file prioritaire, connexion dédiée) ----------

    private val paneSide = Side(10_000)

    private fun paneRequest(cmd: String): String {
        try {
            return paneSide.get().request(cmd)
        } catch (e: IOException) {
            // Connexion périmée (assistant relancé) : un second essai sur connexion neuve.
            paneSide.drop()
            return paneSide.get().request(cmd)
        }
    }

    /**
     * Commande de l'écran virtuel (VD_ATTACH, VD_DETACH) ; résultat sur le fil principal.
     * L'assistant rattache l'écran virtuel à CETTE connexion : si elle tombe (appli morte), il
     * rebranche seul l'écran sur sa surface poubelle et coupe la capture automatique.
     */
    fun sendPane(cmd: String, cb: ((Result<String>) -> Unit)? = null) {
        if (closed) { cb?.let { main.post { it(Result.failure(IOException("assistant fermé"))) } }; return }
        paneExec.execute {
            val r = runCatching { paneRequest(cmd) }
            r.exceptionOrNull()?.let { Log.w(TAG, "$cmd → $it") }
            if (cb != null) main.post { cb(r) }
        }
    }

    /**
     * Variante synchrone avec délai maximal (pour surfaceDestroyed : il faut que l'assistant ait lâché
     * notre surface avant qu'Android la détruise). Peut être appelée du fil principal.
     */
    fun sendPaneBlocking(cmd: String, timeoutMs: Long): Result<String> = runCatching {
        if (closed || !connected) throw IOException("assistant non connecté")
        paneExec.submit(Callable { paneRequest(cmd) }).get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    // ---------- Tactile vers l'écran virtuel (connexion dédiée, sans réponse) ----------

    private val touchSide = Side(10_000) { it.request("TOUCHSTREAM") }
    private var touchBrokenGen = -1        // fil touchExec uniquement
    private var touchBrokenAt = 0L

    /**
     * Ligne du flux tactile (« U … », voir helper/TouchLine). En cas d'échec : un nouvel essai sur
     * connexion neuve, puis on renonce (au plus un essai par seconde) jusqu'à la reconnexion de l'assistant.
     */
    fun touch(line: String) {
        if (closed) return
        touchExec.execute {
            val now = SystemClock.elapsedRealtime()
            if (touchBrokenGen == generation && now - touchBrokenAt < 1000) return@execute
            for (essai in 0..1) {
                try {
                    touchSide.get().write(line)
                    touchBrokenGen = -1
                    return@execute
                } catch (e: Throwable) {
                    touchSide.drop()
                }
            }
            touchBrokenGen = generation; touchBrokenAt = now
        }
    }

    // ---------- Gardien (connexion dédiée) ----------

    private val wdSide = Side(2000)
    private val wdBusy = AtomicBoolean(false)

    /**
     * Battement du gardien : l'arme si besoin et le rattache à cette connexion.
     * [frameAgeMs] = âge de la dernière image Tesla affichée, ou -1 = « vivant, aucune image attendue »
     * (mode Plein écran, caméra fermée). Tant que la première image n'est pas arrivée, envoyer un âge
     * croissant (temps écoulé depuis l'ouverture) : toléré 5 s après l'armement.
     * Un battement est ignoré si le précédent est encore en route (l'assistant ne répond pas).
     */
    fun watchdogBeat(frameAgeMs: Long) {
        if (closed || !connected || !wdBusy.compareAndSet(false, true)) return
        val age = if (frameAgeMs < 0) -1 else frameAgeMs.coerceAtMost(3_600_000)
        wdExec.execute {
            try {
                wdSide.get().request("BEAT $age")
            } catch (e: Throwable) {
                if (e !is HelperException) wdSide.drop()
            } finally { wdBusy.set(false) }
        }
    }

    /** Désarmement volontaire (appli en pause…). N'est accepté que de la connexion du gardien. */
    fun watchdogDisarm() {
        if (closed || !connected) return
        wdExec.execute {
            try {
                wdSide.get().request("DISARM")
            } catch (e: Throwable) {
                if (e !is HelperException) wdSide.drop()
            }
        }
    }

    // ---------- Fin ----------

    /**
     * Ferme toutes les connexions (l'assistant reste en vie ; ses protections « connexion perdue »
     * jouent : écran virtuel détaché, gardien déclenché s'il était armé). L'instance n'est plus utilisable.
     */
    fun close() {
        if (closed) return
        closed = true
        synchronized(Companion) { if (instance === this) instance = null }
        onState = null
        runCatching { cmdExec.execute { client?.close(); client = null; state = State.IDLE } }
        runCatching { paneExec.execute { paneSide.drop() } }
        runCatching { wdExec.execute { wdSide.drop() } }
        runCatching { touchExec.execute { touchSide.drop() } }
        for (e in listOf(cmdExec, paneExec, wdExec, touchExec)) e.shutdown()
    }

    companion object {
        const val TAG = "Cockpit"
        @Volatile private var instance: RootManager? = null

        /** L'instance unique de l'application (créée au premier appel). */
        fun get(ctx: Context): RootManager = instance ?: synchronized(this) {
            instance ?: RootManager(ctx.applicationContext).also { instance = it }
        }
    }
}
