package io.github.lebruntho.cockpit.helper

import android.os.Looper
import android.os.SystemClock
import io.github.lebruntho.cockpit.drive.ParkLogic
import io.github.lebruntho.cockpit.root.Auth
import io.github.lebruntho.cockpit.root.LineIO
import io.github.lebruntho.cockpit.root.PackagePolicy
import io.github.lebruntho.cockpit.root.Protocol
import io.github.lebruntho.cockpit.watchdog.WatchdogLogic
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Assistant root de Cockpit. Lancé par l'appli via l'adbd local :
 *   CLASSPATH=<apk> app_process /system/bin --nice-name=cockpit_helper \
 *       io.github.lebruntho.cockpit.helper.HelperMain --token-file <fichier> [--port N] [--client-uid UID]
 *       [--log-file <fichier>] [--allow-car-actions] [--system-tweaks]
 *
 * Il n'expose que des fonctions sûres : lecture de la source vidéo et du VHAL, écran virtuel des
 * applis, CarPlay (démarrage en arrière-plan, arrêt, état d'appel lu passivement), écouteur de
 * notifications de Cockpit et bandeaux « tête haute » d'Android,
 * et — verrouillées par CarGate — source vidéo et tactile. Rien d'autre.
 */
object HelperMain {
    fun log(msg: String) = HelperLog.log(msg)

    @JvmStatic
    fun main(args: Array<String>) {
        var tokenFile: String? = null
        var port = Protocol.PORT
        var allow = false
        var idleExitMin = 15L
        var clientUid: Int? = null
        var logFile: String? = null
        var i = 0
        while (i < args.size) {
            when (args[i]) {
                "--token-file" -> tokenFile = args[++i]
                "--port" -> port = args[++i].toInt()
                "--allow-car-actions" -> allow = true
                "--system-tweaks" -> SystemTweaks.on = true
                "--idle-exit-min" -> idleExitMin = args[++i].toLong()
                "--client-uid" -> clientUid = args[++i].toInt()
                "--log-file" -> logFile = args[++i]
                else -> { System.err.println("argument inconnu : ${args[i]}"); exitProcess(2) }
            }
            i++
        }
        if (android.os.Process.myUid() != 0) { System.err.println("root requis"); exitProcess(3) }
        val token = runCatching { File(tokenFile!!).readText().trim() }.getOrNull()
        if (token == null || token.length < 32) { System.err.println("jeton illisible"); exitProcess(4) }

        Looper.prepareMainLooper()
        val server = try {
            HelperServer(port, token, allow, idleExitMin, clientUid)
        } catch (e: java.net.BindException) {
            System.err.println("port $port déjà pris (assistant déjà lancé ?)"); exitProcess(5)
        }
        // Le journal n'est ouvert qu'une fois le port obtenu : un doublon ne touche pas au fichier.
        logFile?.let { HelperLog.open(it) }
        // Toute exception non attrapée, sur n'importe quel fil : rendre l'écran Tesla si besoin, puis sortir
        // (l'appli relancera un assistant sain).
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            server.fatal("exception non attrapée sur « ${t.name} » : " + android.util.Log.getStackTraceString(e), 10)
        }
        log("assistant démarré pid=${android.os.Process.myPid()} port=$port actionsVoiture=$allow uidClient=${clientUid ?: "non vérifié"}")
        // L'API Car exige un fil avec Looper : on l'initialise ici, sur le fil principal.
        server.initVehicle()
        server.recoverBluetooth()
        server.armIfSom()
        thread(name = "sans-pip", isDaemon = true) { server.noVideoPip(); server.quietStatusBar(); if (SystemTweaks.on) { server.wideApps(); server.fluid() } }
        thread(name = "serveur") { server.acceptLoop() }
        thread(name = "gardien", isDaemon = true) { server.watchdogLoop() }
        thread(name = "adoption", isDaemon = true) { server.adoptLoop() }
        // Journal radio (lecture seule, un relevé toutes les 30 s) : à côté du journal de l'assistant.
        logFile?.let { java.io.File(it).parentFile }?.let { dir -> thread(name = "radio", isDaemon = true) { RadioLog.loop(dir) { server.speedText() } } }
        // Identifiant de la vidéo YouTube en cours, suivi dans le journal de ReVanced (lecture seule, carte « Reprendre »).
        thread(name = "yt-id", isDaemon = true) { VideoIdLog.loop(::log) }
        // Journal de l'appli, gardé d'un démarrage du boîtier à l'autre ([AppLogKeeper]).
        logFile?.let { java.io.File(it).parentFile }?.let { dir -> thread(name = "journal-appli", isDaemon = true) { AppLogKeeper.start(dir, ::log) } }
        Looper.loop()
    }
}

private const val COCKPIT = "io.github.lebruntho.cockpit"
private const val MAX_CONNECTIONS = 8
private const val AUTH_DEADLINE_MS = 3000L
/** Période de la boucle d'adoption (et de la barre latérale, une fois sur 5). */
private const val ADOPT_PERIOD_MS = 1000L
/** Réglages de [HelperServer.fluid]. */
private const val CACHED_PROCESSES = "96"
private const val ANIMATION_SCALE = "0.5"
/** Délai des lectures voiture faites pour une commande (celui du gardien : 600 ms). */
private const val CMD_READ_MS = 600L

class HelperServer(
    private val port: Int, private val token: String, allowCarActions: Boolean,
    private val idleExitMin: Long, private val clientUid: Int?,
) {
    private val socket = ServerSocket(port, 8, Protocol.LOOPBACK)
    private val car = ScreenmateCar()
    private val gate = CarGate(allowCarActions, car, HelperMain::log)
    private val vehicle = VehicleProps()
    private val wm = WmBridge()
    private val windows = WindowControl(wm, HelperMain::log)
    private val screen = VirtualScreen(HelperMain::log)
    private val injector = Injector()
    private val headsUp = HeadsUp(HelperMain::log)
    private val privacyDot = PrivacyDot(HelperMain::log)
    private val sidebar = SidebarLock(HelperMain::log)
    private var sidebarTick = 0     // fil « adoption » uniquement

    /** Une connexion authentifiée. [carUser] : elle a émis au moins une action voiture. */
    private class Conn(val s: Socket) { var carUser = false; /** A posé un miroir, une zone bloquée ou des points. */ var touchUser = false }

    private val connections = AtomicInteger(0)
    @Volatile private var lastClientAt = SystemClock.elapsedRealtime()
    private val authTimer = Executors.newSingleThreadScheduledExecutor { Thread(it, "delai-auth").apply { isDaemon = true } }
    @Volatile private var uidCheckWarned = false

    // Gardien : [wdLock] protège la logique et son propriétaire ; jamais tenu pendant une action.
    private val wdLock = Any()
    private val watchdog = WatchdogLogic(Protocol.WD_FRAME_TIMEOUT_MS, Protocol.WD_HEARTBEAT_TIMEOUT_MS, Protocol.WD_FIRST_FRAME_MS)
    private var watchdogOwner: Socket? = null
    /**
     * Gardien en attente « à l'arrêt » : Cockpit a ouvert exprès une appli sur l'écran réel (réglages du
     * Screenmate, accueil Android) et ne bat plus. Tenu tant que la voiture est à l'arrêt ; au premier signe de
     * départ sans Cockpit devant, retour à l'écran Tesla. Levé au premier battement.
     */
    @Volatile private var parkHold = false
    private var holdTick = 0
    /** Une appli vient de s'ouvrir par-dessus Cockpit et va être rangée : le gardien patiente jusque-là (3 s au plus). */
    @Volatile private var adoptGraceUntil = 0L

    /** Suspension demandée par le conducteur (HOLD 1) : pas de retour au départ, mais Cockpit doit rester en vie. */
    @Volatile private var forcedHold = false
    private var goneSince = 0L
    private var rearmTick = 0
    private val vhalExec = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "lecture-voiture").apply { isDaemon = true } }
    private var stoppedMisses = 0
    /**
     * Lectures voiture des COMMANDES (VEHICLE, DRIVE_INFO, THEME, SPLIT_SWIPE, HOLD) et lecture de la source (SOURCE),
     * bornées comme celle du gardien ([BoundedCall], testé) : un service qui cale ne gèle plus la file de commandes de
     * Cockpit. Fils à part de celui du gardien, pour ne jamais le faire attendre derrière une commande, et un fil par
     * famille ([CarCmdReads], testé) : VEHICLE a le sien, que DRIVE_INFO, THEME, HOLD et SPLIT_SWIPE ne peuvent pas occuper.
     */
    private val carReads = CarCmdReads(CMD_READ_MS, { vehicle.readCar() }, { vehicle.readInt(it) }, { vehicle.readFloat(it) }, ::warnSlow)
    /** STATUS_BAR : vidage du VHAL borné à 1 s, au plus un toutes les 2 s (émulateur : faux vidage, [EmuCar.statusDump]). */
    private val statusBar = StatusBarRead(1000, 2000, {
        if (io.github.lebruntho.cockpit.emu.Emu.ON) io.github.lebruntho.cockpit.emu.EmuCar.statusDump()
        else Shell.run("/system/bin/dumpsys", StatusBarRead.VHAL_SERVICE, timeoutMs = 900).also {
            check(it.code == 0) { "dumpsys en échec (${it.code})" }
        }.out
    }, warn = ::warnSlow)
    private val sourceCmd = BoundedCall("lecture-source-cmd", CMD_READ_MS)
    private val appearance = Appearance(vehicle, HelperMain::log) { f -> carReads.info(f) }
    private var cmdReadWarnAt = 0L

    private fun warnSlow(what: String, e: Throwable) {
        val now = SystemClock.elapsedRealtime()
        if (now - cmdReadWarnAt < 10_000) return   // au plus une ligne toutes les 10 s
        cmdReadWarnAt = now
        HelperMain.log("$what : ${e.message} (réponse en échec, la file de commandes n'attend pas)")
    }

    /**
     * Voiture à l'arrêt : P, ou rapport non publié (mode Camping) avec des vitesses nulles et au moins une donnée lue.
     * Une lecture en ÉCHEC (service voiture pas prêt ou tombé) n'est jamais un arrêt ([ParkLogic.stopped]).
     */
    private fun stoppedNow(): Boolean = ParkLogic.stopped(vehicle.readCar())

    /**
     * Même question, bornée à 600 ms : un service voiture muet ne doit pas figer le fil du gardien. Sans réponse, la
     * voiture est supposée encore à l'arrêt deux fois de suite (raté passager), puis considérée comme partie.
     */
    private fun stopped(): Boolean {
        val f = runCatching { vhalExec.submit(java.util.concurrent.Callable { stoppedNow() }) }.getOrNull() ?: return false
        val r = runCatching { f.get(600, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull()
        if (r == null) { f.cancel(true); return ++stoppedMisses <= 2 }
        stoppedMisses = 0
        return r
    }

    // Écran virtuel : connexion qui l'a branché (VD_ATTACH) et connexion qui a demandé la capture automatique.
    private val vdLock = Any()
    private var attachOwner: Socket? = null
    private var adoptOwner: Socket? = null
    /** Cockpit demande que les applis ouvertes par-dessus lui (notification, CarPlay…) rejoignent l'écran virtuel. */
    @Volatile private var adoptEnabled = false
    private val adoptFailed = HashSet<Int>()     // fil « adoption » uniquement
    private var adoptSeen = -1
    private var adoptSeenAt = 0L

    private val dying = AtomicBoolean(false)

    /**
     * Fenêtre « Bluetooth libéré » laissée ouverte par un ANCIEN assistant (fonction retirée le 05/12/2026) : le
     * Bluetooth du boîtier est rallumé une fois, au démarrage. Plus rien d'autre ne coupe le Bluetooth.
     */
    fun recoverBluetooth() {
        val w = File(Protocol.BT_RELEASE_FILE)
        if (!w.exists()) return
        val r = Shell.run("cmd", "bluetooth_manager", "enable")
        if (r.code == 0) w.delete()
        HelperMain.log("Bluetooth : témoin d'un ancien « Bluetooth libéré » → rallumage ${if (r.code == 0) "fait" else "refusé (${r.out.trim()})"}")
    }

    /** Vitesse de la voiture pour le journal radio (« 0 », « 87.0 »…), null si illisible. */
    fun speedText(): String? = Regex("""vspeed=([0-9.]+)""").find(carReads.vehicle())?.groupValues?.get(1)

    fun initVehicle() {
        // Une couche d'écran en moins (voir PrivacyDot) : appliqué à chaque démarrage de l'assistant.
        runCatching { if (SystemTweaks.on) privacyDot.off() else privacyDot.restore() }.onFailure { HelperMain.log("voyant caméra/micro : $it") }
        runCatching { vehicle.connect() }
            .onSuccess { HelperMain.log("VHAL prêt") }
            .onFailure {
                var c: Throwable = it
                while (c is java.lang.reflect.InvocationTargetException && c.cause != null) c = c.cause!!
                HelperMain.log("VHAL indisponible : " + android.util.Log.getStackTraceString(c))
            }
    }

    /**
     * Picture-in-Picture coupé pour les applis vidéo ([VideoApps.DEFAULT] : YouTube, ReVanced, Jellyfin, Findroid) : en
     * quittant l'appli, sa vignette flottante s'ouvrirait sur l'écran réel, par-dessus l'image Tesla, hors de la zone
     * de Cockpit. Appliqué à chaque démarrage de l'assistant (idempotent), pour l'utilisateur de Cockpit
     * (déduit de son uid ; « current » sinon), seulement pour les paquets installés. Rallumer à la main :
     * `appops set --user 10 <paquet> PICTURE_IN_PICTURE allow`.
     */
    fun noVideoPip() {
        val user = clientUid?.let { (it / 100_000).toString() } ?: "current"
        for (pkg in io.github.lebruntho.cockpit.VideoApps.DEFAULT.sorted()) {
            runCatching {
                if (Shell.run("pm", "path", "--user", user, pkg).code != 0) return@runCatching
                val r = Shell.run("appops", "set", "--user", user, pkg, "PICTURE_IN_PICTURE", "ignore")
                HelperMain.log(if (r.code == 0) "PiP coupé : $pkg (utilisateur $user)" else "PiP $pkg : ${r.out.trim()}")
            }.onFailure { HelperMain.log("PiP $pkg : $it") }
        }
    }

    /**
     * Barre d'état Android : elle ressort quelques secondes quand une fenêtre qui ne la cache pas prend
     * la main sur l'écran réel. On la vide (ni heure, ni icônes, ni volet, ni bandeau) ; son fond semi-opaque
     * est rendu transparent par la surcouche `com.android.shell:nobar_semi` posée le 11/12 (persistante).
     * Les drapeaux, eux, se perdent au redémarrage : reposés ici, une seule fois par démarrage du boîtier.
     * Notifications du Play Store coupées au passage (inutiles dans la voiture).
     */
    /**
     * Applis de [io.github.lebruntho.cockpit.WideApps] : orientation libre imposée (sinon colonne portrait entre deux bandes
     * noires). `am compat enable` arrête l'appli : posé seulement s'il manque (premier démarrage, mise à jour).
     */
    fun wideApps() {
        val ids = listOf("OVERRIDE_UNDEFINED_ORIENTATION_TO_NOSENSOR" to 265451093L, "OVERRIDE_ANY_ORIENTATION" to 265464455L)
        val compat = runCatching { Shell.run("dumpsys", "platform_compat").out }.getOrDefault("")
        for (pkg in io.github.lebruntho.cockpit.WideApps.ALL) for ((name, id) in ids) runCatching {
            val line = compat.lineSequence().firstOrNull { it.contains("ChangeId($id;") }.orEmpty()
            if (line.contains("$pkg=true")) return@runCatching
            val r = Shell.run("am", "compat", "enable", name, pkg)
            HelperMain.log("orientation libre $pkg ($name) : ${r.out.trim()}")
        }.onFailure { HelperMain.log("orientation libre $pkg : $it") }
    }

    /**
     * Réglages de réactivité du système (19/12/2026), posés seulement s'ils manquent ; persistants, donc sans effet aux
     * démarrages suivants. Retour arrière : `device_config delete activity_manager max_cached_processes` et les trois
     * échelles d'animation à 1.
     *  - applis gardées en mémoire : le boîtier n'en garde que 32 (16 « vides ») alors que 5 Go restent libres ;
     *    YouTube et Messenger étaient tués en arrière-plan puis rouverts à froid (journal am_kill « empty #17 ») ;
     *  - animations du système (ouverture d'appli, transitions) deux fois plus courtes.
     */
    fun fluid() {
        runCatching {
            if (Shell.run("device_config", "get", "activity_manager", "max_cached_processes").out.trim() != CACHED_PROCESSES) {
                Shell.run("device_config", "put", "activity_manager", "max_cached_processes", CACHED_PROCESSES)
                HelperMain.log("réactivité : $CACHED_PROCESSES applis gardées en mémoire")
            }
            for (k in listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")) {
                if (Shell.run("settings", "get", "global", k).out.trim() != ANIMATION_SCALE) {
                    Shell.run("settings", "put", "global", k, ANIMATION_SCALE)
                    HelperMain.log("réactivité : $k = $ANIMATION_SCALE")
                }
            }
        }.onFailure { HelperMain.log("réactivité : $it") }
    }

    fun quietStatusBar() {
        runCatching {
            if (!Shell.run("dumpsys", "statusbar").out.contains("what1=0x00930000")) {
                val r = Shell.run("cmd", "statusbar", "send-disable-flag",
                    "system-icons", "clock", "notification-icons", "notification-peek", "statusbar-expansion")
                HelperMain.log(if (r.code == 0) "barre d'état vidée" else "barre d'état : ${r.out.trim()}")
            }
            if (SystemTweaks.on) for (u in listOf("0", "10")) Shell.run("appops", "set", "--user", u, "com.android.vending", "POST_NOTIFICATION", "ignore")
        }.onFailure { HelperMain.log("barre d'état : $it") }
    }

    /**
     * Démarrage avec les actions voiture permises alors que la source est déjà SOM (l'assistant
     * précédent est mort en laissant l'écran sur Android ?) : gardien armé d'office. Si aucun
     * battement valable n'arrive sous 5 s, retour à l'écran Tesla.
     */
    fun armIfSom() {
        if (!gate.allowCarActions) return
        val src = gate.currentSource()
        if (src == Protocol.SOURCE_SOM) {
            synchronized(wdLock) { watchdog.armFirstFrame(SystemClock.elapsedRealtime()) }
            HelperMain.log("source SOM au démarrage : gardien armé d'office (première image due sous ${Protocol.WD_FIRST_FRAME_MS} ms)")
        } else HelperMain.log("source au démarrage : ${Protocol.sourceName(src)}")
    }

    private fun armed() = synchronized(wdLock) { watchdog.armed }

    /**
     * Sortie sur erreur fatale. D'abord l'action (retour à l'écran Tesla si les actions voiture sont
     * permises et que le gardien est armé ou la source SOM), ensuite la trace, puis la sortie.
     */
    fun fatal(why: String, code: Int) {
        if (!dying.compareAndSet(false, true)) return
        runCatching {
            if (gate.allowCarActions && (armed() || gate.ecuPending || gate.currentSource() == Protocol.SOURCE_SOM)) {
                gate.requestEcu("ARRÊT_FATAL")
                gate.awaitEcu(4000)
            }
        }
        runCatching { HelperMain.log("ARRÊT FATAL : $why — retour ECU : ${gate.lastEcuRequest}") }
        runCatching { System.err.println(why); System.err.flush() }
        GpuBoost.set(false)
        Runtime.getRuntime().halt(code)
    }

    /** N'en sort jamais : une erreur d'accept est tracée et la boucle reprend. */
    fun acceptLoop() {
        while (true) {
            try {
                val s = socket.accept()
                if (connections.incrementAndGet() > MAX_CONNECTIONS) {
                    connections.decrementAndGet()
                    runCatching { s.close() }
                    continue
                }
                try {
                    thread(name = "client", isDaemon = true) { serve(s) }
                } catch (e: Throwable) {            // plus de fil disponible, mémoire…
                    connections.decrementAndGet()
                    runCatching { s.close() }
                    throw e
                }
            } catch (e: Throwable) {
                if (socket.isClosed) fatal("socket d'écoute fermée : $e", 6)
                runCatching { HelperMain.log("accept : $e") }
                runCatching { Thread.sleep(200) }
            }
        }
    }

    /** Vérifie le gardien toutes les 100 ms ; gère aussi l'arrêt automatique quand plus personne ne s'en sert. */
    fun watchdogLoop() {
        while (true) {
            try {
                Thread.sleep(100)
                val now = SystemClock.elapsedRealtime()
                // Rangement automatique en cours : Cockpit est caché une à deux secondes et ne bat pas ; on bat pour lui
                // (« vivant, sans image attendue »), 3 s au plus, le temps que l'assistant le ramène devant.
                if (now < adoptGraceUntil && armed()) synchronized(wdLock) { watchdog.beat(now, -1) }
                val trip = synchronized(wdLock) { watchdog.check(now) }
                if (trip != null) gate.requestEcu(trip.name)       // ne bloque pas
                if (parkHold && ++holdTick % 5 == 0 && !stopped()) {   // toutes les 500 ms
                    parkHold = false
                    HelperMain.log("la voiture repart sans Cockpit devant : fin de l'attente à l'arrêt")
                    gate.requestEcu("DÉPART_SANS_COCKPIT")
                }
                // Suspension forcée (HOLD 1) : elle ne vaut que tant que Cockpit vit (sa connexion de commandes reste
                // ouverte). Cockpit disparu plus de 3 s = plus de pastille de retour ni d'image Tesla : écran Tesla natif.
                if (forcedHold && holdTick++ % 5 == 0 &&
                    runCatching { vhalExec.submit(java.util.concurrent.Callable { vehicle.readInt(Protocol.PROP_GEAR) }).get(600, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull() == 2) {
                    forcedHold = false; goneSince = 0L
                    HelperMain.log("marche arrière pendant une suspension du gardien : retour à l'écran Tesla (caméra de recul)")
                    gate.requestEcu("MARCHE_ARRIÈRE")
                }
                if (forcedHold) {
                    if (connections.get() > 0) goneSince = 0L
                    else if (goneSince == 0L) goneSince = now
                    else if (now - goneSince > 3000) {
                        forcedHold = false; goneSince = 0L
                        HelperMain.log("Cockpit a disparu pendant une suspension du gardien : retour à l'écran Tesla")
                        gate.requestEcu("COCKPIT_DISPARU")
                    }
                }
                // Écran revenu sur le Screenmate (4 doigts) alors que plus personne ne bat : gardien armé d'office, une
                // image ou un battement est dû sous 5 s (comme au démarrage). Vérifié une fois par seconde.
                if (gate.allowCarActions && !parkHold && !forcedHold && ++rearmTick % 10 == 0 && !armed() && !gate.ecuPending &&
                    gate.currentSource() == Protocol.SOURCE_SOM) {
                    synchronized(wdLock) { watchdog.armFirstFrame(SystemClock.elapsedRealtime()) }
                    HelperMain.log("source Screenmate sans gardien armé : armé d'office")
                }
                if (connections.get() > 0) lastClientAt = now
                else if (!armed() && !parkHold && !forcedHold && !gate.ecuPending && now - lastClientAt > idleExitMin * 60_000) {
                    HelperMain.log("inactif depuis $idleExitMin min : arrêt")
                    // Cockpit n'est plus là pour afficher les notifications : Android reprend ses bandeaux.
                    runCatching { headsUp.restore() }.onFailure { HelperMain.log("bandeaux Android : $it") }
                    runCatching { privacyDot.restore() }.onFailure { HelperMain.log("voyant caméra/micro : $it") }
                    GpuBoost.set(false)
                    exitProcess(0)
                }
            } catch (e: Throwable) {
                runCatching { HelperMain.log("gardien : $e") }
            }
        }
    }

    /**
     * Toutes les secondes (500 ms jusqu'au 05/12/2026 : l'adoption prend ~2 s au lieu de ~1,5 s, sans effet sur la
     * sécurité) : si une appli s'est ouverte en plein écran sur l'écran réel JUSTE par-dessus
     * Cockpit (notification, appel CarPlay, lien…), on la range dans l'écran virtuel et on ramène Cockpit.
     * Jamais pour une appli exclue par [PackagePolicy] (accueil, Tesla Interface, applis système Screenmate).
     * Au passage : toute appli exclue trouvée DANS l'écran virtuel en est chassée.
     */
    fun adoptLoop() {
        while (true) {
            try {
                Thread.sleep(ADOPT_PERIOD_MS)
                // Toutes les ~5 s, écran virtuel ou non : la barre latérale du Screenmate reste masquée.
                if (sidebarTick++ % 5 == 0) runCatching { sidebar.enforce() }.onFailure { HelperMain.log("barre latérale : $it") }
                if (!screen.exists) continue
                screen.evictForbidden(wm)
                if (adoptEnabled) adoptOnce()
            } catch (e: Throwable) {
                runCatching { HelperMain.log("adoption : $e") }
            }
        }
    }

    private fun adoptOnce() {
        val d0 = wm.runningTasks().filter { wm.displayOf(it) == 0 }
        val top = d0.firstOrNull() ?: return
        val pkg = top.baseActivity?.packageName ?: return
        if (!top.isVisible || wm.activityType(top) != 1 /* ACTIVITY_TYPE_STANDARD */) return
        if (!VirtualScreen.allowed(top) || top.taskId in adoptFailed) return
        if (d0.getOrNull(1)?.baseActivity?.packageName != COCKPIT) { adoptSeen = -1; return }
        // Attendre ~1,2 s que l'appli soit installée par-dessus : si Cockpit est caché puis réaffiché
        // trop vite, Android (14) lui laisse une fenêtre NOIRE (images refusées « Out of order
        // buffers » par SurfaceFlinger) — constaté le 29/11/2026.
        val now = SystemClock.elapsedRealtime()
        if (adoptSeen != top.taskId) { adoptSeen = top.taskId; adoptSeenAt = now; adoptGraceUntil = now + 3000; return }
        if (now - adoptSeenAt < 1200) return
        adoptSeen = -1
        try {
            screen.adopt(top, wm)
        } catch (e: Throwable) {
            adoptFailed.add(top.taskId); HelperMain.log("adoption de $pkg impossible : $e"); return
        }
        Shell.run("cmd", "activity", "start-activity", "--user", "current", "-n", "$COCKPIT/.MainActivity", "--es", "adopted", pkg)
    }

    /**
     * Écran CarPlay ouvert directement dans l'écran virtuel (jamais sur l'écran réel : pas de barres Android).
     * Écran virtuel pas encore créé (démarrage du boîtier : VD_ATTACH passe par une autre connexion) : on
     * patiente en arrière-plan 5 s au plus, sans bloquer la commande.
     */
    private fun placeCarPlay(place: CarPlayPlacement.Place): String {
        if (screen.exists) return runCatching { placeCarPlayNow(place) }.getOrElse { "placement CarPlay : ${it.message}" }
        thread(name = "placement-carplay", isDaemon = true) {
            val until = SystemClock.elapsedRealtime() + 5000
            while (!screen.exists && SystemClock.elapsedRealtime() < until) runCatching { Thread.sleep(200) }
            val r = runCatching { placeCarPlayNow(place) }.getOrElse { "placement CarPlay : ${it.message}" }
            HelperMain.log("CarPlay (différé) : $r")
        }
        return "placement CarPlay différé (écran virtuel pas encore prêt)"
    }

    private fun placeCarPlayNow(place: CarPlayPlacement.Place): String {
        val tasks = wm.runningTasks().map {
            CarPlayPlacement.Task(it.taskId, wm.displayOf(it), it.baseActivity?.packageName, it.topActivity?.packageName,
                it.baseIntent?.component?.flattenToShortString(), it.isVisible)
        }
        return when (val pl = CarPlayPlacement.plan(place, screen.displayId, tasks, Protocol.CARPLAY_PACKAGE)) {
            is CarPlayPlacement.Plan.Skip -> pl.why
            is CarPlayPlacement.Plan.Launch -> {
                screen.launch(Protocol.CARPLAY_ACTIVITY, wm)
                // L'appli que Cockpit montrait (podcast…) repasse devant : CarPlay reste prêt, derrière.
                val back = pl.refront?.let { c ->
                    runCatching { screen.launch(c, wm) }.fold({ " ; $c remise devant" }, { e -> " ; $c non remise devant ($e)" })
                } ?: ""
                HelperMain.log("écran CarPlay ouvert dans l'écran virtuel ${pl.display}$back")
                "écran CarPlay placé dans l'écran virtuel$back"
            }
        }
    }

    /**
     * Flux tactile : une ligne par événement, sans réponse (latence minimale). Fin = fermeture.
     * Lignes « U … » / « T … » (voir [TouchLine]) et « K <code touche> ». Si le flux se ferme en plein
     * geste, le geste est annulé (ACTION_CANCEL) : aucun doigt ne reste « posé » dans l'appli.
     */
    private fun touchStream(input: BufferedReader) {
        HelperMain.log("flux tactile ouvert")
        var last: TouchEvent? = null        // dernier événement du geste en cours (null = aucun doigt posé)
        var lastDisplay = -1
        var errors = 0
        try {
            while (true) {
                val line = LineIO.readLine(input) ?: break
                val p = line.trim().split(' ').filter { it.isNotEmpty() }
                if (p.isEmpty()) continue
                try {
                    when (p[0]) {
                        "U", "T" -> {
                            val e = TouchLine.parse(p)
                            // Un geste commence par DOWN ; le reste d'un geste dont on n'a pas vu le début est ignoré.
                            if (last == null && e.action != 0) continue
                            val id = screen.displayId
                            injector.touch(id, e)
                            lastDisplay = id
                            last = if (e.action == 1 || e.action == 3) null else e
                        }
                        "K" -> injector.key(screen.displayId, p[1].toInt())
                        else -> throw IllegalArgumentException("ligne inconnue")
                    }
                } catch (e: Throwable) {
                    if (errors++ < 20) HelperMain.log("tactile : $e")
                }
            }
        } finally {
            val l = last
            if (l != null && lastDisplay > 0) {
                val r = runCatching { injector.cancel(lastDisplay, l) }
                HelperMain.log("flux tactile fermé en plein geste : geste annulé (${r.exceptionOrNull() ?: "fait"})")
            } else HelperMain.log("flux tactile fermé")
        }
    }

    /** Vrai si la connexion vient bien de Cockpit (uid lu dans /proc/net/tcp*), ou si on ne peut pas le savoir. */
    private fun peerAllowed(s: Socket): Boolean {
        val expected = clientUid ?: return true
        val uid = PeerUid.lookup(s.port, port)
        if (uid == null) {
            // Lecture impossible : on ne ferme pas la porte à Cockpit pour autant, la poignée de main HMAC reste le verrou.
            if (!uidCheckWarned) { uidCheckWarned = true; HelperMain.log("uid du pair illisible dans /proc/net/tcp* : vérification ignorée") }
            return true
        }
        if (uid == expected || uid == 0) return true
        HelperMain.log("connexion refusée : uid $uid (attendu $expected)")
        return false
    }

    private fun serve(s: Socket) {
        val conn = Conn(s)
        try {
            s.tcpNoDelay = true
            if (!peerAllowed(s)) return
            // Délai GLOBAL de la poignée de main : passé 3 s sans authentification, la connexion est coupée
            // (un délai par lecture ne suffirait pas contre un pair qui envoie un octet de temps en temps).
            val authed = AtomicBoolean(false)
            val deadline = authTimer.schedule({ if (!authed.get()) runCatching { s.close() } }, AUTH_DEADLINE_MS, TimeUnit.MILLISECONDS)
            s.soTimeout = AUTH_DEADLINE_MS.toInt()
            val input = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val out = PrintWriter(s.getOutputStream().bufferedWriter(Charsets.UTF_8), false)
            fun reply(r: String) { out.print(r); out.print('\n'); out.flush() }

            // Authentification mutuelle par défi-réponse (voir Auth) : le jeton ne circule pas.
            val hello = (LineIO.readLine(input) ?: return).split(' ')
            if (hello.size != 2 || hello[0] != "HELLO" || !Auth.isNonce(hello[1])) { reply("ERR protocole (HELLO attendu)"); return }
            val nonceS = Auth.nonce()
            reply("CHAL $nonceS ${Auth.serverProof(token, hello[1], nonceS)}")
            val auth = (LineIO.readLine(input) ?: return).split(' ')
            if (auth.size != 2 || auth[0] != "AUTH" || !Auth.same(auth[1], Auth.clientProof(token, hello[1], nonceS))) {
                reply("ERR authentification refusée"); return
            }
            authed.set(true)
            deadline.cancel(false)
            reply("OK cockpit-helper ${Auth.VERSION}")
            s.soTimeout = 0

            while (true) {
                val line = LineIO.readLine(input) ?: break
                val p = line.trim().split(' ').filter { it.isNotEmpty() }
                if (p.isEmpty()) continue
                if (p[0] == "TOUCHSTREAM") { reply("OK flux"); touchStream(input); break }
                val r = try {
                    "OK " + handle(p, conn)
                } catch (e: CarGate.Refused) {
                    "ERR REFUSÉ ${e.message}"
                } catch (e: Throwable) {
                    "ERR ${e.javaClass.simpleName}: ${e.message}".replace('\n', ' ')
                }
                reply(r)
                if (p[0] == "QUIT" && r.startsWith("OK")) {
                    runCatching { HelperMain.log("arrêt demandé (QUIT)") }
                    GpuBoost.set(false)
                    exitProcess(0)
                }
            }
        } catch (e: IOException) {
            // connexion coupée, ligne trop longue, délai : fermeture simple
        } catch (e: Throwable) {
            runCatching { HelperMain.log("client : $e") }
        } finally {
            closed(conn)
        }
    }

    /** Fin d'une connexion : chaque protection est indépendante des autres ; la plus urgente d'abord. */
    private fun closed(conn: Conn) {
        val s = conn.s
        runCatching { s.close() }
        connections.decrementAndGet()
        lastClientAt = SystemClock.elapsedRealtime()
        // 1. Connexion du gardien tombée sans désarmement : l'appli est morte → écran Tesla.
        runCatching {
            val trip = synchronized(wdLock) {
                if (watchdogOwner === s) { watchdogOwner = null; watchdog.clientGone() } else null
            }
            if (trip != null) gate.requestEcu(trip.name)
        }
        // 2. Elle a touché au tactile de la voiture : tout défaire, gardien armé ou non.
        // Seule la connexion qui a posé quelque chose sur le tactile le retire en partant (un outil de passage qui bascule
        // la source ou envoie le glissement ne défait pas les zones de Cockpit).
        if (conn.touchUser) runCatching { gate.cleanupTouch("connexion fermée") }
        // 3. Elle tenait l'écran virtuel : il repasse sur la poubelle (la surface de Cockpit va mourir),
        //    et plus de capture automatique tant que Cockpit ne la redemande pas.
        runCatching {
            synchronized(vdLock) {
                if (adoptOwner === s) { adoptOwner = null; adoptEnabled = false }
                if (attachOwner === s) {
                    attachOwner = null
                    adoptEnabled = false; adoptOwner = null
                    screen.detach()
                    HelperMain.log("connexion de l'écran virtuel perdue : écran détaché, capture automatique coupée")
                }
            }
        }.onFailure { runCatching { HelperMain.log("détachement à la fermeture : $it") } }
    }

    private fun ints(p: List<String>, from: Int, n: Int): IntArray {
        require(n >= 0 && p.size == from + n) { "nombre d'arguments incorrect" }
        return IntArray(n) { p[from + it].toInt() }
    }

    private fun arg(p: List<String>, i: Int): String = p.getOrNull(i) ?: throw IllegalArgumentException("argument manquant")

    private fun handle(p: List<String>, conn: Conn): String {
        val s = conn.s
        val now = SystemClock.elapsedRealtime()
        return when (p[0]) {
            "PING" -> "pong pid=${android.os.Process.myPid()} uid=${android.os.Process.myUid()} proto=${Auth.VERSION} " +
                "actionsVoiture=${gate.allowCarActions} apk=${System.getenv("CLASSPATH")}"
            "QUIT" -> {
                // D'abord rendre l'écran Tesla si le gardien est armé ; on ne sort PAS tant que ce n'est pas confirmé.
                val wasArmed = synchronized(wdLock) { watchdog.armed.also { watchdog.disarm(); watchdogOwner = null } }
                if (wasArmed) gate.requestEcu("QUIT")
                if (!gate.awaitEcu(4000)) throw IllegalStateException("retour ECU non confirmé : l'assistant reste en vie")
                "au revoir"
            }

            // ---------- Lectures ----------
            // Sans réponse du service en [CMD_READ_MS] : ERR (l'appli garde la dernière source connue, comme pour tout raté).
            "SOURCE" -> try {
                sourceCmd.call { car.getCurrentSourceType() }.let { GpuBoost.set(it == Protocol.SOURCE_SOM); "$it ${Protocol.sourceName(it)}" }
            } catch (e: java.util.concurrent.TimeoutException) { warnSlow("lecture de la source", e); throw e }
            // « err=… » : lectures en ÉCHEC (et non « non publiées ») ; l'appli ne les prend jamais pour un arrêt.
            // Service voiture sans réponse à temps : les trois lectures sont en échec. Fil réservé à VEHICLE.
            "VEHICLE" -> carReads.vehicle()
            // Bande conduite du mode Plein écran : liste FIXE de propriétés (Protocol), lecture seule.
            // Toute la liste en [CMD_READ_MS] au plus, sinon ERR : l'appli garde son dernier relevé, qui vieillit.
            "DRIVE_INFO" -> carReads.driveInfo()
            // Bande d'état de Cockpit (cadenas, température, réseau de la voiture, Sentinelle) : sans argument, lecture
            // seule, liste blanche de signaux tirée du vidage du VHAL ([StatusBarRead]).
            "STATUS_BAR" -> { require(p.size == 1) { "aucun argument attendu" }; statusBar.read() }

            // ---------- Apparence jour / nuit ----------
            // THEME [0|1] : lecture seule (1 = ajoute la luminosité de sortie du Screenmate, plus lente).
            "THEME" -> {
                require(p.size <= 2 && (p.size == 1 || p[1] == "0" || p[1] == "1")) { "argument : 0 ou 1" }
                appearance.read(p.getOrNull(1) == "1")
            }
            // Sans argument : Android remis sur « custom_car » (= réglage Screenmate « Thème du système : Auto »).
            "UIMODE_CAR" -> { require(p.size == 1) { "aucun argument attendu" }; appearance.followCar() }
            // Sans argument : luminosité « Auto » du Screenmate (son propre réglage), rien vers la voiture.
            "BRIGHTNESS_AUTO" -> {
                require(p.size == 1) { "aucun argument attendu" }
                car.setAutoBrightness()
                HelperMain.log("luminosité du Screenmate remise sur « Auto » (setAutoBrightness)")
                "fait"
            }

            // ---------- Écran virtuel des applis ----------
            "VD_ATTACH" -> {                                      // VD_ATTACH <w> <h> <dpi> <utilisateur>
                val a = ints(p, 1, 4)
                synchronized(vdLock) {
                    // Propriétaire posé AVANT : si la connexion tombe pendant le branchement, sa fermeture détachera.
                    attachOwner = s
                    screen.attach(a[0], a[1], a[2], a[3]).toString()
                }
            }
            "VD_DETACH" -> synchronized(vdLock) { attachOwner = null; screen.detach(); "fait" }
            "VD_LAUNCH" -> screen.launch(arg(p, 1), wm)           // VD_LAUNCH <paquet/activité>
            "VD_KEY" -> { injector.key(screen.displayId, arg(p, 1).toInt()); "fait" }
            // VD_TOP [<paquet>] : premier plan de l'écran virtuel ; avec un paquet, « 1 » ou « 0 » en plus (il y vit encore).
            "VD_TOP" -> {
                require(p.size <= 2) { "trop d'arguments" }
                screen.topPackage(wm, p.getOrNull(1)?.also { require(Regex("[A-Za-z0-9_.]+").matches(it)) { "paquet invalide" } })
            }
            // VD_ORIENT <paquet> : orientation que l'appli demande (paysage, portrait, libre, -). Voir [AppOrientation].
            "VD_ORIENT" -> {
                val pkg = arg(p, 1)
                require(Regex("[A-Za-z0-9_.]+").matches(pkg)) { "paquet invalide" }
                AppOrientation.requested(Shell.run("dumpsys", "activity", "activities", timeoutMs = 3000).out.lineSequence(), pkg)
            }
            "VD_INFO" -> "id=${screen.displayId} ${screen.width}x${screen.height}@${screen.dpi} affiché=${screen.showing} adoption=$adoptEnabled poubelle=1/${screen.sinkDiv}"
            "VD_SINK" -> synchronized(vdLock) { screen.setSinkDiv(arg(p, 1).toInt()) }   // VD_SINK 1|2|4|8 : essai de fluidité (VdSink)
            "VD_ADOPT" -> synchronized(vdLock) {                  // VD_ADOPT 0|1 : capture automatique
                adoptEnabled = arg(p, 1) == "1"
                adoptOwner = if (adoptEnabled) s else null
                adoptEnabled.toString()
            }
            "VD_CLOSE" -> {                                       // VD_CLOSE <paquet> : ferme sa tâche
                val pkg = arg(p, 1)
                require(PackagePolicy.allowedInPane(pkg)) { "$pkg n'est pas une appli de la zone" }
                val t = wm.taskOf(pkg)
                if (t != null) wm.removeTask(t.taskId)
                (t != null).toString()
            }
            // ---------- Notifications (sans argument : composant et réglage fixes) ----------
            "NOTIF_LISTENER_ALLOW" -> {
                // Utilisateur courant (celui de Cockpit) : « cmd notification » le prend par défaut.
                val r = Shell.run("cmd", "notification", "allow_listener", Protocol.NOTIF_LISTENER)
                // Succès = code 0 (la sortie est muette d'ordinaire) ; Cockpit vérifie ensuite l'autorisation lui-même.
                check(r.code == 0 && !r.out.contains("Invalid", ignoreCase = true)) { r.out.trim().ifEmpty { "code ${r.code}" } }
                HelperMain.log("écouteur de notifications de Cockpit autorisé")
                "fait"
            }
            "HEADS_UP_OFF" -> headsUp.off()
            "HEADS_UP_RESTORE" -> headsUp.restore()

            // ---------- CarPlay ----------
            "CARPLAY_STATE" -> if (windows.carPlayRunning()) "on" else "off"
            // Qualité de la session CarPlay : lignes SESSION / surface / bande du journal de l'appli du constructeur,
            // résumées en une ligne ([CarPlayStats], testé). Lecture seule. Argument facultatif : taille demandée « LxH ».
            "CARPLAY_STATS" -> {
                val r = Shell.run("logcat", "-d", "-t", "30000", "-e", "SESSION: uptime=|Surface changed:|\\[SoftAP\\] Frequency", timeoutMs = 6000)
                io.github.lebruntho.cockpit.call.CarPlayStats.summary(r.out.lines(), p.getOrNull(1))
            }
            // CARPLAY_START <utilisateur> <auto 0|1> <largeur> <hauteur> (0 0 = adaptative) [placement 0|1|2]
            // placement : écran CarPlay ouvert d'emblée dans l'écran virtuel (1 = derrière l'appli affichée, 2 = devant).
            "CARPLAY_START" -> {
                // Le placement (6e mot) est facultatif : ints() exige un compte exact, on ne lui passe que les 4 nombres.
                require(p.size == 5 || p.size == 6) { "nombre d'arguments incorrect" }
                val a = ints(p.take(5), 1, 4)
                require(a[1] == 0 || a[1] == 1) { "auto invalide" }
                val place = CarPlayPlacement.parse(p.getOrNull(5))
                val r = windows.carPlayStart(a[0], a[1] == 1, a[2], a[3])
                if (place == CarPlayPlacement.Place.NONE) r else "$r ; ${placeCarPlay(place)}"
            }
            "CARPLAY_STOP" -> windows.carPlayStop()
            "CARPLAY_AUTOSTART" -> {                              // CARPLAY_AUTOSTART <utilisateur> <0|1>
                val a = ints(p, 1, 2)
                require(a[1] == 0 || a[1] == 1) { "valeur invalide" }
                windows.carPlayAutostart(a[0], a[1] == 1)
            }

            // ---------- Son par le navigateur Tesla (WEB Audio du fabricant), lecture seule, sans argument ----------
            "WEB_AUDIO" -> { require(p.size == 1) { "aucun argument attendu" }; WebAudioProbe.read() }

            "OVERLAY_PERM" -> {   // sans argument : droit d'afficher la pastille de retour par-dessus l'accueil Android, pour Cockpit seulement
                require(p.size == 1) { "aucun argument attendu" }
                val user = clientUid?.let { (it / 100_000).toString() } ?: "current"
                val r = Shell.run("appops", "set", "--user", user, COCKPIT, "SYSTEM_ALERT_WINDOW", "allow")
                check(r.code == 0) { "appops : ${r.out.trim()}" }
                "fait"
            }

            // ---------- Gardien ----------
            "BEAT" -> {     // BEAT <âge image ms | -1> : arme si besoin, et rattache le gardien à CETTE connexion
                val age = arg(p, 1).toLong()
                require(age >= -1) { "âge invalide" }
                parkHold = false; forcedHold = false
                synchronized(wdLock) {
                    watchdogOwner = s
                    watchdog.beat(now, age)
                    "armé image=${if (watchdog.frameExpected) "attendue" else "non"} déclenchements=${watchdog.tripCount}"
                }
            }
            "HOLD" -> {     // HOLD : gardien en attente tant que la voiture reste à l'arrêt.
                            // HOLD 1 : passage en force demandé et confirmé par le conducteur, même en roulant ; le gardien
                            // se tait jusqu'au prochain battement de Cockpit (l'écran Tesla natif reste à 4 doigts).
                val force = p.size > 1 && p[1] == "1"
                if (!force) require(ParkLogic.stopped(carReads.stopCheck())) { "voiture pas à l'arrêt" }
                synchronized(wdLock) { watchdog.disarm(); watchdogOwner = null }
                parkHold = !force
                forcedHold = force; goneSince = 0L
                HelperMain.log(if (force) "gardien suspendu À LA DEMANDE du conducteur (appli ouverte sur l'écran réel, voiture pas forcément à l'arrêt)"
                    else "gardien en attente à l'arrêt (appli ouverte sur l'écran réel)")
                "tenu"
            }
            "DISARM" -> synchronized(wdLock) {
                check(watchdogOwner == null || watchdogOwner === s) { "le gardien appartient à une autre connexion" }
                watchdog.disarm(); watchdogOwner = null
                "désarmé"
            }
            "WD_STATUS" -> synchronized(wdLock) {
                "armé=${watchdog.armed} image=${if (watchdog.frameExpected) "attendue" else "non"} déclenchements=${watchdog.tripCount} " +
                    "dernier=${watchdog.lastTrip ?: "aucun"} demandesECU=${gate.ecuRequests} résultat=${gate.lastEcuRequest.replace(' ', '_')} " +
                    gate.touchState()
            }

            // ---------- Actions voiture (verrouillées par CarGate ; jamais appelées par l'appli pour l'instant) ----------
            "SET_SOURCE" -> {
                val t = arg(p, 1).toInt()
                conn.carUser = true
                // Vers SOM : gardien armé AVANT la bascule, rattaché à cette connexion ; la première image
                // (ou un « BEAT -1 ») est due sous 5 s, sinon retour à l'écran Tesla.
                if (gate.allowCarActions && t == Protocol.SOURCE_SOM && !gate.ecuPending) {
                    synchronized(wdLock) { watchdogOwner = s; watchdog.armFirstFrame(now) }
                }
                gate.setSource(t); "fait"
            }
            "MIRROR" -> { val a = ints(p, 1, 4); conn.carUser = true; conn.touchUser = true; gate.mirror(a[0], a[1], a[2], a[3]); "fait" }   // x y w h (repère MCU)
            "SPLIT_SWIPE" -> {   // sans argument ; refusé si la voiture n'est pas à l'arrêt
                // À l'arrêt, ou voiture muette (aucune donnée publiée : écran allumé à distance, mode Camping).
                // « Muette » seulement si les trois lectures RÉPONDENT sans valeur : une lecture en échec n'est pas un arrêt.
                val c = carReads.stopCheck()
                val muette = ParkLogic.silent(c)
                require(muette || ParkLogic.stopped(c)) { "voiture pas à l'arrêt" }
                val gear = if (muette) "muette" else "arrêt"
                conn.carUser = true; gate.splitSwipe(); HelperMain.log("glissement « carte à droite » envoyé à l'écran Tesla (rapport=$gear)"); "fait"
            }
            // TESLA_TAP <x> <y> : UN appui simulé sur l'écran Tesla, en pixels d'écran (essais à l'arrêt : POINTS n'a aucun
            // effet sur la Tesla, seul le glissement simulé du constructeur passe ; un glissement sans déplacement = un appui).
            // Refusé si la voiture n'est pas à l'arrêt (ou muette, voir SPLIT_SWIPE). Durée fixe.
            "TESLA_TAP" -> {
                val a = ints(p, 1, 2)
                val c = carReads.stopCheck()
                val muette = ParkLogic.silent(c)
                require(muette || ParkLogic.stopped(c)) { "voiture pas à l'arrêt" }
                conn.carUser = true; gate.tap(a[0], a[1]); HelperMain.log("appui simulé sur l'écran Tesla en ${a[0]},${a[1]} (rapport=${if (muette) "muette" else "arrêt"})"); "fait"
            }
            // TESLA_SWIPE <x1> <y1> <x2> <y2> <ms> : glissement simulé libre (essais à l'arrêt seulement, mêmes garde-fous).
            "TESLA_SWIPE" -> {
                val a = ints(p, 1, 5)
                val c = carReads.stopCheck()
                val muette = ParkLogic.silent(c)
                require(muette || ParkLogic.stopped(c)) { "voiture pas à l'arrêt" }
                conn.carUser = true; gate.swipe(a[0], a[1], a[2], a[3], a[4])
                HelperMain.log("glissement simulé sur l'écran Tesla ${a[0]},${a[1]} → ${a[2]},${a[3]} en ${a[4]} ms"); "fait"
            }
            // RADIO : dernier relevé du journal radio, en clair (⚙ > Avancé > Réseau mobile).
            "RADIO" -> RadioLog.summary(RadioLog.last, RadioLog.lastTest)
            // YT_ID : dernier identifiant de vidéo vu dans le journal de YouTube ReVanced (« id=… age_ms=… » ou « id=null »).
            "YT_ID" -> VideoIdLog.reply()
            // RADIO_TEST 0|1 : coupe ou rétablit les mesures de débit actives (1 Mo par mesure, par la SIM). Sans argument : état.
            "RADIO_TEST" -> {
                require(p.size <= 2 && (p.size == 1 || p[1] == "0" || p[1] == "1")) { "argument : 0 ou 1" }
                (if (p.size == 2) RadioLog.setTests(p[1] == "1") else RadioLog.testsOn()).toString()
            }
            "MIRROR_STOP" -> { conn.carUser = true; conn.touchUser = true; gate.mirrorStop(); "fait" }
            "BLOCK" -> { val a = ints(p, 1, 4); conn.carUser = true; conn.touchUser = true; gate.block(a[0], a[1], a[2], a[3]); "fait" }
            "UNBLOCK" -> { val a = ints(p, 1, 4); conn.carUser = true; conn.touchUser = true; gate.unblock(a[0], a[1], a[2], a[3]); "fait" }
            "POINTS" -> {   // POINTS <n> (x y pression)×n, n ≤ 10
                val n = arg(p, 1).toInt()
                require(n in 0..Protocol.MCU_MAX_POINTS) { "n hors plage (0…${Protocol.MCU_MAX_POINTS})" }
                val a = ints(p, 2, n * 3)
                conn.carUser = true
                conn.touchUser = true
                gate.points(List(n) { intArrayOf(a[it * 3], a[it * 3 + 1], a[it * 3 + 2]) }); "fait"
            }
            else -> throw IllegalArgumentException("commande inconnue : ${p[0]}")
        }
    }
}
