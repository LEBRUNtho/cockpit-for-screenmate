package io.github.lebruntho.cockpit

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.github.lebruntho.cockpit.call.CarPlayRes
import io.github.lebruntho.cockpit.call.MediaSessions
import io.github.lebruntho.cockpit.home.HiddenApps
import io.github.lebruntho.cockpit.home.HomePins
import io.github.lebruntho.cockpit.home.NavLogic
import io.github.lebruntho.cockpit.home.PaneWatch
import io.github.lebruntho.cockpit.home.RecentApps
import io.github.lebruntho.cockpit.home.ResumeCard
import io.github.lebruntho.cockpit.home.ResumePick
import io.github.lebruntho.cockpit.home.MiniPlayer
import io.github.lebruntho.cockpit.home.UnreadCounter
import io.github.lebruntho.cockpit.drive.CarReading
import io.github.lebruntho.cockpit.drive.ParkLogic
import io.github.lebruntho.cockpit.drive.ReverseLogic
import io.github.lebruntho.cockpit.drive.Standby
import io.github.lebruntho.cockpit.drive.TurnWatch
import io.github.lebruntho.cockpit.notif.NotifBanner
import io.github.lebruntho.cockpit.notif.NotifHub
import io.github.lebruntho.cockpit.notif.NotifItem
import io.github.lebruntho.cockpit.notif.NotifListener
import io.github.lebruntho.cockpit.notif.NotifQueue
import io.github.lebruntho.cockpit.notif.NotifSlot
import io.github.lebruntho.cockpit.pane.AppPane
import io.github.lebruntho.cockpit.root.PackagePolicy
import io.github.lebruntho.cockpit.root.Protocol
import io.github.lebruntho.cockpit.root.HelperRevive
import io.github.lebruntho.cockpit.root.RootManager
import io.github.lebruntho.cockpit.ui.Badge
import io.github.lebruntho.cockpit.ui.Box
import io.github.lebruntho.cockpit.ui.TouchLayout
import io.github.lebruntho.cockpit.ui.Dim
import io.github.lebruntho.cockpit.ui.HeadButton
import io.github.lebruntho.cockpit.ui.Fonts
import io.github.lebruntho.cockpit.ui.IconButton
import io.github.lebruntho.cockpit.ui.Palette
import io.github.lebruntho.cockpit.ui.PillButton
import io.github.lebruntho.cockpit.ui.Segmented
import io.github.lebruntho.cockpit.ui.SheetHost
import io.github.lebruntho.cockpit.ui.TeslaWindow
import io.github.lebruntho.cockpit.ui.TeslaWindowWatch
import io.github.lebruntho.cockpit.ui.Snack
import io.github.lebruntho.cockpit.ui.StatusBand
import io.github.lebruntho.cockpit.ui.StatusBandLogic
import io.github.lebruntho.cockpit.ui.CarStatus
import io.github.lebruntho.cockpit.ui.Surface
import io.github.lebruntho.cockpit.ui.TeslaToggle
import io.github.lebruntho.cockpit.ui.ThemeLogic
import io.github.lebruntho.cockpit.ui.ThemePref
import io.github.lebruntho.cockpit.ui.ThemeReading
import io.github.lebruntho.cockpit.ui.Themer
import io.github.lebruntho.cockpit.ui.fadeIn
import io.github.lebruntho.cockpit.ui.pressScale
import io.github.lebruntho.cockpit.ui.icon
import io.github.lebruntho.cockpit.ui.text
import io.github.lebruntho.cockpit.ui.tint
import kotlin.math.abs

/**
 * Écran unique de Cockpit : visionneuse Tesla en fond + panneau lanceur. Depuis le 05/12/2026, Cockpit est TOUJOURS
 * ouvert quand le Screenmate est affiché (on passe de l'écran Tesla natif au Screenmate par le geste à 4 doigts) ;
 * en interne, deux modes :
 *
 *  - Conduite    (= ouvert) : image Tesla plein écran 1:1 ; le panneau (en-tête + zone) occupe le rectangle
 *                  de la carte Tesla ; la zone montre l'accueil (icônes) OU l'appli ouverte.
 *  - Tesla       (= effacé, automatique seulement) : image Tesla entière, pendant la marche arrière ou le temps
 *                  qu'une fenêtre Tesla est ouverte sur la carte.
 *
 * Les applis tournent dans un écran VIRTUEL (assistant root) que la zone affiche et auquel elle
 * transmet les doigts. Cockpit garde donc toujours le focus de l'écran réel : aucune barre système
 * Android ne réapparaît par-dessus l'image Tesla. Sans assistant, aucune appli n'est ouverte.
 *
 * Les notifications s'affichent dans la zone (bandeaux Android coupés).
 *
 * CarPlay « discret » : l'interrupteur CarPlay tient la session connectée EN ARRIÈRE-PLAN sans jamais afficher
 * son écran ; la tuile CarPlay l'affiche à la demande. Les appels de l'iPhone sont gérés par la Tesla elle-même
 * (iPhone relié à elle en Bluetooth) : Cockpit ne s'en occupe plus (05/12/2026).
 */
class MainActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var root: RootManager
    private lateinit var viewer: TeslaViewer

    private lateinit var surface: SurfaceView
    /** Panneau de Cockpit : [column] (bandeau + zone) et, par-dessus, les panneaux de réglages ([sheet]). */
    private lateinit var panel: FrameLayout
    private lateinit var column: LinearLayout
    private lateinit var strip: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var tiles: LinearLayout
    private lateinit var drawer: LinearLayout
    /**
     * Bande d'état de Cockpit (cadenas, réseau, heure, température) à la place de celle de la Tesla, en haut du panneau
     * (y 0 à [Prefs.mapRect].top) : le panneau monte jusqu'en haut de l'écran ([panelRect]).
     */
    private lateinit var statusBand: StatusBand
    /** Dernière lecture STATUS_BAND réussie et son heure (0 = jamais) ; périmée au bout de [StatusBandLogic.STALE_MS]. */
    private var carStatus = CarStatus.NONE
    private var carStatusAt = 0L
    private var statusInFlight = false
    /** Détection de fenêtre Tesla (5 relevés par seconde) : son propre fil, elle n'attend plus derrière la bande d'état. */
    private val twExec = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "fenetre-tesla").apply { isDaemon = true } }
    // Fenêtre Tesla ouverte derrière Cockpit (voir [pollTeslaWindow]) : règle et cadence dans [TeslaWindowWatch].
    private val tw = TeslaWindowWatch()
    /** Clignotant = Cockpit s'efface ([TurnWatch], [syncTurn]). */
    private val turn = TurnWatch()
    /**
     * Réveil de veille : panneau EFFACÉ tant qu'une lecture voiture demandée après le retour au Screenmate n'a pas
     * confirmé « pas en marche arrière » ([Standby.notReverse]). Posé à l'entrée en veille.
     */
    private var wakeHold = false
    private var twBusy = false
    private var twBmp: Bitmap? = null
    private var twPx = IntArray(0)
    private var twPct = -1
    /** Rectangle où le panneau est posé en Conduite (null = à refaire). */
    private var panelPlaced: Rect? = null
    private lateinit var debug: TextView
    private lateinit var notice: TextView
    private lateinit var pane: AppPane

    // ---- En-tête : ⊞ accueil, ‹ retour, applis récentes, (⚠ assistant en panne), ⚙ (accueil seulement)
    private lateinit var homeButton: HeadButton
    private lateinit var backButton: HeadButton
    private lateinit var gearButton: HeadButton
    private lateinit var alertButton: HeadButton
    private lateinit var recentBox: LinearLayout
    private lateinit var recents: RecentApps
    private val recentButtons = ArrayList<Pair<String, HeadButton>>()
    private var recentShown: List<String>? = null
    /** Réglages ⚙ affichés (⚙ surligné ; un nouvel appui les referme). */
    private var settingsShowing = false
    /** Assistant root déconnecté depuis (elapsedRealtime) ; 0 = connecté. ⚠ dans l'en-tête après [HELPER_ALERT_MS]. */
    private var helperDownSince = 0L

    // ---- Apparence (thème jour / nuit suivant la Tesla)
    private lateinit var themer: Themer
    private lateinit var themeLogic: ThemeLogic
    private lateinit var sheet: SheetHost
    private lateinit var snack: Snack
    private var themeInFlight = false
    /** Dernière réponse de THEME et son instant (elapsedRealtime) ; 0 = jamais. */
    private var themeReading: ThemeReading? = null
    private var themeAt = 0L

    // ---- Notifications dans la zone (les bandeaux « tête haute » d'Android sont coupés)
    private lateinit var banner: NotifBanner
    private val notifQueue = NotifQueue<NotifItem>()
    /** Non-lus par appli (notifications actives) : pastilles rouges des icônes et, Cockpit fermé, du bouton de la barre. */
    private val unread = UnreadCounter()
    private val notifSink: (NotifHub.Event) -> Unit = { onNotifEvent(it) }

    private val ui = Handler(Looper.getMainLooper())
    private var mode = Mode.CONDUITE
    /** Dernier mode réellement appliqué (pour savoir si la caméra vient d'être rendue à la visionneuse). */
    private var appliedMode: Mode? = null
    private var started = false
    private var tick = 0

    // ---- Zone d'applis
    /** La zone montre l'appli (vrai) ou les tuiles / le tiroir (faux). Les applis continuent de tourner dans les deux cas. */
    private var showingPane = false
    /** Paquet au premier plan de l'écran virtuel (lu par l'assistant). */
    private var paneApp: String? = null
        set(v) { field = v; if (v != AppCatalog.CARPLAY) { paneAppBeforeCarPlay = v; carPlayByUser = false } }
    /**
     * CarPlay est devant parce que l'utilisateur l'a demandé (tuile, appui long, « Afficher l'appel », appli lancée) : rien ne
     * le recouvre de soi-même ([refrontPaneApp]). Retombe dès qu'une autre appli (ou aucune) est au premier plan.
     */
    private var carPlayByUser = false
    /** Dernière valeur de [paneApp] autre que CarPlay (null = rien) : ce que [refrontPaneApp] remet devant. */
    private var paneAppBeforeCarPlay: String? = null
    /** Change à chaque changement d'état de la zone : une réponse VD_TOP partie avant est ignorée. */
    private var paneGen = 0
    private var paneChangedAt = 0L
    /** Lancements en attente de réponse, un jeton chacun ([LaunchFlight], testé) : pas de VD_TOP tant qu'il en reste un. */
    private val launches = io.github.lebruntho.cockpit.home.LaunchFlight()
    private fun launchInFlight(): Boolean = launches.busy(SystemClock.elapsedRealtime())
    /** État de la zone déjà restauré depuis l'assistant (une fois, à la première connexion). */
    private var paneRestored = false
    /** Suivi de l'appli affichée d'après VD_TOP : appli morte = retour aux tuiles ([PaneWatch], testé). */
    private val paneWatch = PaneWatch()

    // ---- CarPlay
    private var carPlayOn = false
    private var carPlayGen = 0
    private var carPlayChangedAt = 0L
    /** Dernière fois que l'utilisateur a demandé à VOIR l'écran CarPlay (tuile, « Afficher l'appel ») ; 0 = jamais. */
    private var carPlayAskedAt = 0L
    private val user = android.os.Process.myUid() / 100_000

    // ---- Son et médias du boîtier
    private lateinit var media: MediaSessions

    // ---- Voiture (lue par l'assistant)
    private var gear: Int? = null
    private var speed: Int? = null
    /** Vitesse véhicule en m/s (null = inconnue). */
    private var vspeed: Float? = null
    /** Instant (elapsedRealtime) de la DEMANDE qui a donné les données voiture ci-dessus ; 0 = jamais. */
    private var vehicleAt = 0L
    private var vehicleInFlight = false

    // ---- Source vidéo et gardien
    /** Dernière source connue, retenue [SOURCE_HOLD_MS] quand la lecture échoue (null = inconnue). */
    private var source: Int? = null
    private var sourceAt = 0L
    private var sourceSeen = false
    /** Depuis quand on attend des images (ouverture de la visionneuse) : référence avant la première image. */
    private var expectSince = 0L
    /** Dernier battement envoyé au gardien (affichage de contrôle). */
    private var lastBeat: Long? = null

    // ---- Mesure du débit caméra
    private var lastFrames = 0L
    private var lastFpsAt = 0L
    private var fps = 0f

    // ---- Accueil (icônes épinglées, carte « Reprendre ») et tiroir « Toutes »
    private class Tile(val pkgs: List<String>, val icon: ImageView, val glyph: ImageView, val label: TextView,
                       val fixedLabel: Boolean, val missingLabel: TextView, val view: View, val badge: Badge) {
        /** Appli absente du boîtier (tuile estompée, flèche de téléchargement). */
        var missing = false
        /** Paquet que la tuile ouvrirait (le premier installé de ses candidats). */
        var openPkg: String? = pkgs.firstOrNull()
    }
    private val appTiles = ArrayList<Tile>()
    private var pins: List<String> = HomePins.DEFAULT
    private lateinit var grid: LinearLayout
    private var drawerApps: List<AppCatalog.App> = emptyList()
    /** Applis non masquées, séparées : « Toutes » (sans les jeux) et le dossier « Jeux » ([GameApps]). */
    private var drawerAll: List<AppCatalog.App> = emptyList()
    private var drawerGames: List<AppCatalog.App> = emptyList()
    /** Le tiroir montre le dossier « Jeux » (vrai) ou « Toutes » (faux). */
    private var drawerFolder = false
    private lateinit var drawerAdapter: BaseAdapter
    private lateinit var resumeCard: LinearLayout
    private lateinit var resumeArt: ImageView
    private lateinit var resumeTitle: TextView
    private lateinit var resumeSub: TextView
    private lateinit var resumePlay: HeadButton
    private lateinit var resumePrev: HeadButton
    private lateinit var resumeNext: HeadButton
    /** Icône posée sur ⏯ (pause pendant la lecture, lecture sinon) : changée seulement quand l'état change. */
    private var resumeShowsPause: Boolean? = null
    /** Vignette mémorisée du dernier média (clé « appli|titre » → image), relue une fois du fichier. */
    private var savedArt: Pair<String, android.graphics.Bitmap?>? = null
    /** Un média du boîtier joue (session vivante hors CarPlay) : témoin de la barre et sondage WEB Audio. */
    private var boxPlaying = false
    private var mediaWatched = false
    private val mediaPump = Runnable { onMediaChanged() }
    /** Dernier état WEB Audio lu par l'assistant (null = inconnu) et décision de la pastille « Son ». */
    private var webAudio: io.github.lebruntho.cockpit.audio.WebAudio.State? = null
    private val soundHint = io.github.lebruntho.cockpit.audio.SoundHint()
    private var webAudioInFlight = false
    private lateinit var soundButton: PillButton
    private val resumeBg = Surface(Dim.R_CARD)
    private val resumePlayBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private var resume: ResumeCard? = null
    private var resumeArtKey: Any? = null
    /** Icônes et noms d'applis déjà lus (en-tête, carte « Reprendre »). */
    private val iconCache = HashMap<String, android.graphics.drawable.Drawable?>()
    private val labelCache = HashMap<String, String?>()

    private val stateListener: (RootManager.State) -> Unit = { st ->
        syncHelperAlert()
        refreshDebug()
        if (st == RootManager.State.CONNECTED) onHelperConnected() else pane.markDetached()
    }

    // ------------------------------------------------------------------ cycle de vie

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Fonts.init(this)
        prefs = Prefs(this)
        // Toujours ouvert au lancement, jamais agrandi (Plein écran, sans image Tesla) : le conducteur retrouve l'image Tesla.
        mode = Mode.CONDUITE
        recents = RecentApps.decode(prefs.recents)
        pins = HomePins.decode(prefs.pins, carPlayInstalled = runCatching { packageManager.getLaunchIntentForPackage(AppCatalog.CARPLAY) != null }.getOrDefault(true))
        themeLogic = ThemeLogic(prefs.teslaDark)
        themer = Themer(Palette.of(themeLogic.isDark(prefs.themePref)))
        root = RootManager.get(this)
        root.wantCarActions = true   // gardien RÉEL en permanence : il ne dépend d'aucun réglage de confort
        media = MediaSessions(this)
        root.systemTweaks = prefs.systemTweaks
        root.allowed = prefs.accepted
        // Service média pour l'appli iPhone (port 8889) : démarré une fois pour le processus, actif même en veille.
        if (prefs.accepted) io.github.lebruntho.cockpit.media.MediaServer.start(this)
        io.github.lebruntho.cockpit.media.MediaServer.opener = { url, done -> ui.post { openYoutubeLink(url, done) } }
        buildUi()
        viewer = TeslaViewer(this, surface)
        root.onState = stateListener
        NotifHub.enabled = prefs.notifInCockpit
        NotifHub.sink = notifSink
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 1)
        }
        handleIntent(intent)
        applyMode(relaunch = false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
        applyMode(relaunch = true)
    }

    /** Extras acceptés (essais par adb) : mode, map_rect « l,t,r,b », debug, launch <paquet>. */
    private fun handleIntent(i: Intent?) {
        i ?: return
        i.getStringExtra(EXTRA_MODE)?.let { m -> runCatching { Mode.valueOf(m) }.getOrNull()?.let { mode = it; prefs.mode = it } }
        Prefs.parseRect(i.getStringExtra("map_rect"), prefs.stripHeight)?.let { prefs.mapRect = it }
        if (i.hasExtra("debug")) prefs.debugOverlay = i.getBooleanExtra("debug", false)
        // Essai : rapport simulé (2 = R) pour vérifier le rangement en marche arrière ; -1 ou absent = rapport réel. Jamais mémorisé.
        if (i.hasExtra("fake_gear")) fakeGear = i.getIntExtra("fake_gear", -1).takeIf { it >= 0 }
        i.getStringExtra("launch")?.let { pkg ->
            AppCatalog.find(this, pkg)?.let { app -> ui.postDelayed({ launchApp(app.component) }, 1500) }
        }
        // Appli ouverte par-dessus Cockpit puis rangée dans l'écran virtuel par l'assistant.
        i.getStringExtra("adopted")?.let { pkg ->
            val now = SystemClock.elapsedRealtime()
            if (pkg == AppCatalog.CARPLAY && now - carPlayAskedAt > CARPLAY_ASKED_MS) {
                // L'écran CarPlay s'est ouvert de lui-même (démarrage du boîtier…) sans que l'utilisateur l'ait
                // demandé : il reste en arrière-plan, et l'appli d'avant repasse devant dans l'écran virtuel.
                // (Sauf si l'utilisateur affichait déjà CarPlay lui-même : refrontPaneApp ne fait alors rien.)
                refrontPaneApp()
            } else {
                openIfClosed(apply = false)   // appliqué juste après ; pendant R, mémorisé seulement
                showPane(true, pkg)
            }
        }
        // Banc d'essai sur émulateur (outils/emu) : fausse image Tesla (chemin d'un PNG 1920×1200). Sans effet sur le boîtier.
        if (io.github.lebruntho.cockpit.emu.Emu.ON) i.getStringExtra("emu_tesla")?.let { TeslaViewer.emuPath = it.ifEmpty { null } }
        // Essai visuel (adb) : --es demo appel|appel_en_cours|bt|notif — affichage seul, rien n'est envoyé.
        i.getStringExtra("demo")?.let { d -> ui.postDelayed({ demo(d) }, 900) }
        // Les extras ne doivent agir qu'une fois (l'intention est rejouée si l'activité est recréée).
        for (k in listOf(EXTRA_MODE, "launch", "map_rect", "adopted", "fake_gear", "debug", "demo", "emu_tesla")) i.removeExtra(k)
    }

    override fun onStart() {
        super.onStart()
        started = true
        holding = false
        hideReturnPill()
        expectSince = SystemClock.elapsedRealtime()
        if (prefs.accepted) root.ensure() else ui.post { showWarning() }
        if (root.connected) onHelperConnected()   // instance déjà connectée : pas de changement d'état à attendre
        viewer.start()
        applyTheme(animate = false)   // réglage ou état Tesla connu : appliqué d'emblée, sans fondu
        // Retour au premier plan : une appli a pu être installée ou désinstallée entre-temps.
        AppCatalog.load(this) { onCatalog(it) }
        syncPane()
        syncNotifPause()
        watchMedia()
        refreshResume()
        ui.removeCallbacks(ticker)
        ui.post(ticker)
        ui.removeCallbacks(twPump)
        ui.post(twPump)
    }

    override fun onResume() {
        super.onResume()
        holding = false   // retour d'une appli ouverte par-dessus Cockpit (réglages du Screenmate) : les battements reprennent
        hideReturnPill()
        immersive()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    override fun onStop() {
        started = false
        syncPane()   // geste en cours annulé ; la zone ne montre plus rien
        syncTeslaTouch()   // Cockpit n'est plus devant : plus aucun doigt transmis à la Tesla
        syncNotifPause()   // les notifications s'accumulent jusqu'au retour de Cockpit
        // Gardien : on cesse simplement de battre, SANS désarmer. Si Cockpit n'est plus devant, le retour
        // à l'écran Tesla natif décidé par l'assistant est le bon comportement (effet réel seulement quand
        // les actions voiture seront déverrouillées).
        ui.removeCallbacks(ticker)
        ui.removeCallbacks(twPump)
        ui.removeCallbacks(mediaPump)
        media.unwatch(); mediaWatched = false
        viewer.stop()
        super.onStop()
    }

    override fun onDestroy() {
        io.github.lebruntho.cockpit.media.MediaServer.opener = null
        hideReturnPill()
        viewer.release()
        if (root.onState === stateListener) root.onState = null
        if (NotifHub.sink === notifSink) NotifHub.sink = null
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (started) viewer.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Un lanceur ne se ferme pas avec Retour. En mode Tesla, rien (la zone n'est pas affichée).
        if (mode == Mode.TESLA) return
        if (sheet.showing) sheet.close()
        else if (drawer.visibility == View.VISIBLE) showDrawer(false)
        else if (showingPane) paneBack()
    }

    /**
     * Retour dans l'appli affichée. Pour CarPlay : simple retour aux tuiles — sa touche Retour ferait
     * sortir du plein cadre puis fermerait son écran, et un écran CarPlay fermé peut arrêter la session.
     */
    private fun paneBack() {
        if (paneApp == AppCatalog.CARPLAY) goHome() else { root.send("VD_KEY 4"); checkOrientationSoon() }
    }

    private fun immersive() {
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        }
    }

    /** Assistant (re)connecté : capture automatique, rebranchement de la zone, état de l'écran virtuel. */
    private fun onHelperConnected() {
        // Nouvel assistant (l'ancien est mort en route) : ce qui était affiché est à relancer ([HelperRevive], testé).
        val revivePlan = HelperRevive.plan(revive.onConnected(root.helperPid), carPlayOn, prefs.carPlayBackground == true,
            showingPane, paneApp, AppCatalog.CARPLAY)
        teslaTouchApplied = null   // nouvelle connexion : l'assistant a tout défait à la fermeture de l'ancienne
        touchBusy = false; touchRetryAt = 0L
        if (!android.provider.Settings.canDrawOverlays(this)) root.send("OVERLAY_PERM") { logErr("OVERLAY_PERM", it) }
        syncTeslaTouch()
        root.send("VD_ADOPT 1")
        pane.reattach()
        // Zone d'applis non affichée (accueil, Cockpit effacé) : l'écran virtuel doit exister quand même, pour
        // que l'assistant y range ce qui s'ouvre tout seul par-dessus Cockpit. Même taille que la zone une fois affichée.
        if (io.github.lebruntho.cockpit.pane.PaneSurface.current == null) prefs.mapRect.let { m ->
            val (zw, zh) = appZone()
            root.sendPane("VD_ATTACH $zw $zh ${prefs.dpiFor(paneApp)} ${android.os.Process.myUid() / 100_000}") {
                root.send("VD_ADOPT 1")
            }
        }
        queryTop(restore = !paneRestored)
        paneRestored = true
        syncNotifSetup()
        // « CarPlay en arrière-plan » mis en service : la session est (re)démarrée, sans écran, une fois
        // par lancement de Cockpit (un arrêt voulu depuis l'appli CarPlay n'est pas contrarié ensuite).
        pollTheme()   // thème de la Tesla sans attendre la prochaine seconde
        refreshStatusBand(car = true)
        val auto = prefs.carPlayBackground == true && !autoStartDone
        if (auto) autoStartDone = true
        if (auto && revivePlan.carPlay == HelperRevive.CarPlay.NONE) setCarPlay(true)
        if (!revivePlan.nothing) {
            val now = SystemClock.elapsedRealtime()
            if (revive.allowRelaunch(now)) reviveAfterRestart(revivePlan)
            else {
                // Plafond global atteint (l'assistant tombe en boucle, peut-être à cause de la relance) : on ne relance
                // plus rien de nous-mêmes. Retour aux tuiles (rien derrière la zone), l'utilisateur rouvre à la main.
                Log.w(RootManager.TAG, "assistant relancé (pid ${root.helperPid ?: "?"}) : déjà ${HelperRevive.MAX_RELAUNCHES} relances en " +
                    "${HelperRevive.WINDOW_MS / 60_000} min, rien n'est rouvert (CarPlay=${revivePlan.carPlay} appli=${revivePlan.app ?: "aucune"})")
                if (showingPane) showPane(false)
                if (reviveCapToldAt == 0L || now - reviveCapToldAt >= HelperRevive.WINDOW_MS) {
                    reviveCapToldAt = now
                    toast(tr("Too many restarts: reopen the app yourself", "Trop de relances : rouvre l'appli à la main"))
                }
            }
        }
    }

    private val revive = HelperRevive()
    /** Dernier message « trop de relances » affiché (au plus un par fenêtre) ; 0 = jamais. */
    private var reviveCapToldAt = 0L

    /**
     * L'assistant est mort puis revenu : son écran virtuel a disparu avec les applis qu'il hébergeait. On relance ce
     * que l'utilisateur avait sous les yeux, par le même chemin qu'au démarrage (CARPLAY_START, VD_LAUNCH), sans ouvrir
     * Cockpit s'il est fermé. Au plus [HelperRevive.MAX_TRIES] essais par reconnexion, puis on laisse les tuiles.
     */
    private fun reviveAfterRestart(plan: HelperRevive.Plan) {
        Log.i(RootManager.TAG, "assistant relancé (pid ${root.helperPid ?: "?"}) : relance CarPlay=${plan.carPlay} appli=${plan.app ?: "aucune"}")
        // CarPlay d'abord (file de commandes unique : l'ordre est gardé), puis l'appli, qui passe donc devant lui.
        if (plan.carPlay != HelperRevive.CarPlay.NONE) reviveCarPlay(plan.carPlay == HelperRevive.CarPlay.SHOWN, revive.generation)
        val app = plan.app?.let { AppCatalog.find(this, it) }
        if (app != null && revive.mayTry(HelperRevive.APP)) launchApp(app.component, open = false)   // un second essai compris (écran virtuel pas prêt)
    }

    private fun reviveCarPlay(shown: Boolean, gen: Int) {
        if (gen != revive.generation || !root.connected || !revive.mayTry(HelperRevive.CARPLAY)) return
        val app = AppCatalog.find(this, AppCatalog.CARPLAY) ?: return
        var token = 0
        if (shown) {
            // Le relevé VD_TOP (écran virtuel vide) ne doit pas ramener les tuiles pendant le démarrage de la session.
            paneGen++; paneChangedAt = SystemClock.elapsedRealtime(); token = launches.begin(paneChangedAt)
            carPlayAskedAt = SystemClock.elapsedRealtime()
        }
        setCarPlay(true, place = !shown, onFail = {
            launches.end(token)
            // Second et dernier essai, un peu plus tard ; au-delà, retour aux tuiles (rien derrière la zone).
            if (gen == revive.generation && revive.triesLeft(HelperRevive.CARPLAY) > 0) ui.postDelayed({ reviveCarPlay(shown, gen) }, 1500)
            else if (shown && gen == revive.generation && paneApp == AppCatalog.CARPLAY && showingPane) showPane(false)
        }) {
            if (!shown) return@setCarPlay
            launches.end(token)
            // l'utilisateur est peut-être revenu aux tuiles pendant le démarrage : on ne lui impose pas l'écran CarPlay.
            if (gen == revive.generation && showingPane && paneApp == AppCatalog.CARPLAY) {
                carPlayAskedAt = SystemClock.elapsedRealtime()
                launchApp(app.component, open = false)
            }
        }
    }

    // ------------------------------------------------------------------ modes

    /** Marche arrière : Cockpit rangé d'office pendant R, mode d'avant à rétablir ([ReverseLogic], testé). */
    private val reverse = ReverseLogic()
    private var fakeGear: Int? = null

    private fun gearFresh(): Boolean = vehicleAt != 0L && SystemClock.elapsedRealtime() - vehicleAt <= VEHICLE_FRESH_MS

    /**
     * Marche arrière : la Tesla affiche sa caméra de recul sur la zone de la carte. Cockpit se range de lui-même
     * (mode Tesla, image entière) dès que le rapport R est lu, et revient à son mode d'avant en quittant R (P, N ou D
     * lus, ou rapport non publié 3 s avec les vitesses nulles). Le mode enregistré n'est pas touché.
     */
    private fun syncReverse() {
        val now = SystemClock.elapsedRealtime()
        // Lecture du rapport en échec : ce n'est pas « rapport non publié », Cockpit ne ressort pas sur un doute.
        val gearFailed = car?.failed?.contains(ParkLogic.GEAR) == true
        val next = reverse.onReading(gearFresh(), gear, speed, vspeed, mode, now, gearFailed) ?: return
        mode = next
        applyMode(relaunch = false)
    }

    /**
     * Ouverture de Cockpit fermé par un autre chemin que le bouton (appli lancée, notification, appli adoptée). Pendant
     * R elle est seulement mémorisée : le panneau ne passe jamais, même un instant, sur la caméra de recul. Vrai si
     * Cockpit est (ou reste) ouvert.
     */
    private fun openIfClosed(apply: Boolean = true): Boolean {
        if (mode != Mode.TESLA) return true
        // Effacé devant une fenêtre Tesla : il reviendra quand elle sera refermée, pas avant (sécurité).
        if (tw.hidden || turn.hidden) return false
        // Ouverture automatique : refusée (mémorisée) aussi tant qu'un retour de marche arrière est en attente.
        if (!reverse.request(Mode.CONDUITE, gearFresh(), gear, auto = true)) return false
        mode = Mode.CONDUITE; prefs.mode = mode
        if (apply) applyMode(relaunch = false)
        return true
    }

    private fun setMode(m: Mode) {
        // Pendant R, une ouverture devient seulement le mode du retour ; hors R, un choix manuel annule le retour automatique.
        if (!reverse.request(m, gearFresh(), gear)) return
        if (m == mode) {
            bringSelfToFront()
            return
        }
        mode = m
        if (m != Mode.TESLA) prefs.mode = m   // « effacé » n'est jamais un choix : jamais mémorisé
        applyMode(relaunch = true)
    }

    private fun applyMode(relaunch: Boolean) {
        val map = prefs.mapRect
        val panelWasHidden = appliedMode == Mode.TESLA
        appliedMode = mode
        // Réaffiché (fin de R, réglage, fenêtre refermée) : plus d'effacement en cours pour le suivi des fenêtres Tesla.
        if (mode != Mode.TESLA) tw.forget()
        when (mode) {
            Mode.CONDUITE -> {
                surface.visibility = View.VISIBLE
                panel.visibility = View.VISIBLE
                panelPlaced = null
                syncPanelSize()
                // Retour après un effacement (marche arrière, fenêtre Tesla) : simple fondu, à sa place définitive.
                if (panelWasHidden) panel.fadeIn(ms = REAPPEAR_MS)
                // Ouverture de Cockpit : revérifier la mise en page Tesla TOUT DE SUITE (à l'arrêt la voiture occupe tout
                // l'écran ; essai réel : « la correction met plusieurs secondes »). Le délai de 1,2 s ne vaut que pour
                // l'arrivée en P, le temps que la Tesla finisse sa propre animation.
                splitTries = 0; splitNextAt = SystemClock.elapsedRealtime() + 120; splitGuard.newEpisode()
                ui.postDelayed({ syncSplit() }, 150)
                if (started) viewer.start()
                if (relaunch) bringSelfToFront()
            }
            Mode.TESLA -> {
                surface.visibility = View.VISIBLE
                panel.visibility = View.GONE
                sheet.close()
                if (started) viewer.start()
                if (relaunch) bringSelfToFront()   // les applis continuent de tourner dans l'écran virtuel
            }
        }
        if (mode != Mode.CONDUITE) panelPlaced = null
        // Réveil de veille pas encore confirmé « hors marche arrière » : le panneau ne passe jamais sur la caméra de recul.
        if (wakeHold) panel.visibility = View.GONE
        syncBannerSlot()   // place du bandeau réservée en Conduite seulement : rendue aux icônes dans les autres modes
        syncPanePresence()
        if (mode == Mode.CONDUITE) refreshStatusBand(car = true)
        syncHeader()
        syncPane()
        syncTeslaTouch()
        syncNotifPause()
        refreshNotice()
        refreshDebug()
    }

    /**
     * Bande d'état : hauteur = haut de la carte Tesla (la bande Tesla qu'elle recouvre) ; l'en-tête, la zone d'applis et
     * les réglages commencent dessous, à la même place qu'avant : la zone d'applis (1168×960) ne change pas.
     */
    private fun syncStatusBandSize() {
        if (!::statusBand.isInitialized || !::column.isInitialized || !::sheet.isInitialized) return
        val bh = prefs.mapRect.top
        val v = if (bh > 0) View.VISIBLE else View.GONE
        if (statusBand.visibility != v) statusBand.visibility = v
        for (child in listOf(statusBand, column, sheet)) {
            val lp = child.layoutParams as FrameLayout.LayoutParams
            val (h, top) = if (child === statusBand) maxOf(bh, 0) to 0 else -1 to maxOf(bh, 0)
            if (lp.height != h || lp.topMargin != top) { lp.height = h; lp.topMargin = top; child.layoutParams = lp }
        }
    }

    /**
     * Bande d'état à jour : heure (chaque seconde, rien de redessiné si la minute n'a pas changé) et, si [car], nouveau
     * relevé de la voiture par l'assistant (STATUS_BAR : cadenas, température, réseau, Sentinelle ; lecture seule).
     */
    private fun refreshStatusBand(car: Boolean = false) {
        if (!::statusBand.isInitialized || statusBand.visibility != View.VISIBLE) return
        val now = java.time.LocalTime.now()
        statusBand.setTime(StatusBandLogic.clock(now.hour, now.minute))
        statusBand.setCar(StatusBandLogic.shown(carStatus, carStatusAt, SystemClock.elapsedRealtime()))
        if (car) pollStatusBand()
    }

    /**
     * Relevé de la voiture pour la bande d'état (toutes les 3 s, Cockpit affiché ; l'assistant ne vide le VHAL qu'une
     * fois par 2 s au plus). Assistant d'avant cette commande (« commande inconnue »), vidage lent ou raté : le dernier
     * relevé reste [StatusBandLogic.STALE_MS], puis plus rien.
     */
    private fun pollStatusBand() {
        if (!root.connected || statusInFlight) return
        statusInFlight = true
        root.send("STATUS_BAR") { r ->
            statusInFlight = false
            r.onSuccess { carStatus = StatusBandLogic.parse(it); carStatusAt = SystemClock.elapsedRealtime() }
            if (::statusBand.isInitialized) statusBand.setCar(StatusBandLogic.shown(carStatus, carStatusAt, SystemClock.elapsedRealtime()))
        }
    }

    /**
     * Bouton « écran Tesla » de la bande d'état (08/12/2026) : la source vidéo repasse sur la Tesla d'origine
     * (SET_SOURCE 0, service du constructeur, comme le gardien ; rien sur le CAN), en roulant comme à l'arrêt. Cockpit le
     * voit à la relecture de la source et passe en veille comme après le geste à 4 doigts, qui le ramène ensuite.
     * Le gardien ne peut que renvoyer vers l'écran Tesla (jamais vers le Screenmate) : rien ne le contredit.
     */
    private fun backToTesla() {
        if (!root.connected) { toast(NOT_READY); root.ensure(); return }
        Log.i(RootManager.TAG, "bouton « écran Tesla » : source Tesla demandée")
        root.send("SET_SOURCE ${Protocol.SOURCE_ECU}") { r ->
            r.exceptionOrNull()?.let { Log.w(RootManager.TAG, "SET_SOURCE 0 → $it"); toast(tr("Couldn't return to the Tesla screen: ${it.message}", "Retour à l'écran Tesla impossible : ${it.message}")); return@send }
            // Source relue tout de suite : veille sans attendre la prochaine seconde, battements « aucune image attendue ».
            pollHelper()
        }
    }

    /**
     * Place réservée au bandeau de notification en haut de l'ACCUEIL (px, 0 = aucun bandeau) : les icônes descendent
     * d'autant, au lieu d'être recouvertes par le bandeau. Sur une appli ou « Toutes », le bandeau reste posé
     * par-dessus le haut de la zone, comme un bandeau Android. En roulant, le bandeau de NOTIFICATION ne réserve rien
     * non plus ([notifSlot]) : il se pose sur la première rangée, rien ne bouge.
     */
    private var bannerSlot = 0
    /** Place réservée ou non pour le bandeau de notification affiché, décidée à son apparition ([renderNotif]). */
    private val notifSlot = NotifSlot()

    private fun syncBannerSlot() {
        if (!::banner.isInitialized || !::tiles.isInitialized) return
        var slot = 0
        val notifRoom = banner.visibility == View.VISIBLE && notifSlot.reserve
        if (notifRoom && mode == Mode.CONDUITE && !showingPane && !sheetPage && drawer.visibility != View.VISIBLE) {
            val w = prefs.mapRect.width() - 2 * BANNER_SIDE
            banner.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            slot = (banner.layoutParams as FrameLayout.LayoutParams).topMargin + banner.measuredHeight
        }
        if (slot == bannerSlot) return
        bannerSlot = slot
        for (v in listOf(tiles, drawer)) { (v.layoutParams as FrameLayout.LayoutParams).topMargin = slot; v.requestLayout() }
    }

    /**
     * Rectangle RÉEL du panneau (repère écran 1920×1200), seule source pour le poser ([syncPanelSize], [updateBand])
     * ET pour la zone tactile bloquée de [syncTeslaTouch] : affichage et blocage ne peuvent pas diverger.
     *  - Plein écran : tout l'écran, à droite de la bande conduite si elle est affichée ;
     *  - sinon : TOUTE la zone de la carte ([Prefs.mapRect], 740,52 → 1920,1100), quoi qu'affiche le panneau (panneau
     *    fixe depuis le 05/12/2026 : plus d'accueil réduit ni de hauteur qui change), PLUS la bande d'état Tesla
     *    au-dessus (y 0 à 52, 08/12/2026) que Cockpit recouvre et redessine ([StatusBand]). Bloquée avec le reste : un
     *    doigt sur la bande ne part jamais vers le cadenas ou HomeLink Tesla cachés dessous.
     */
    private fun panelRect(): Rect = prefs.mapRect.let { m -> Rect(m.left, 0, m.right, m.bottom) }

    /** Pose le panneau à [panelRect] en Conduite (une fois, ou si la zone de la carte est changée), puis bandeaux et zones. */
    private fun syncPanelSize() {
        if (!::statusBand.isInitialized || !::drawer.isInitialized) return
        syncBannerSlot()
        syncStatusBandSize()
        if (mode == Mode.CONDUITE) {
            val r = panelRect()
            if (r != panelPlaced) {
                panelPlaced = r
                place(panel, r)
                syncTeslaTouch()
            }
        }
        syncPaneShape()
        syncPanePresence()
    }

    /**
     * Zone d'applis (écran virtuel) : retirée (GONE) quand elle ne montre pas d'appli (accueil, « Toutes »), où les
     * tuiles opaques la cacheraient de toute façon : sa surface est détruite et l'écran virtuel bascule sur la surface
     * « poubelle » ([io.github.lebruntho.cockpit.helper.VdSink]), au lieu d'être composé pour rien sous les tuiles.
     */
    private fun syncPanePresence() {
        if (!::pane.isInitialized || !::drawer.isInitialized) return
        val v = if (showingPane) View.VISIBLE else View.GONE
        if (pane.visibility != v) pane.visibility = v
    }

    private val twPump = object : Runnable {
        override fun run() {
            if (!started) return
            pollTeslaWindow()
            ui.postDelayed(this, if (standbyOn) 1000L else tw.delayMs(parked = parkedConfirmed()))
        }
    }

    /**
     * Garde-fou de sécurité (05/12/2026) : Cockpit, toujours ouvert, ne doit jamais cacher une fenêtre Tesla qui s'ouvre
     * sur la zone de la carte (réglages, musique, téléphone, alerte…), surtout en roulant. La zone de la carte est relue
     * dans l'image Tesla, au quart de sa taille, et [TeslaWindow] dit si une fenêtre l'occupe : Cockpit s'EFFACE (mode
     * Tesla) le temps qu'elle est là, puis REVIENT. Règles et cadence (5 relevés par seconde en roulant, 2,5 à l'arrêt) :
     * [TeslaWindowWatch]. Réglage « S'effacer devant une fenêtre Tesla » (Général), actif par défaut.
     */
    /** Domaine de niveaux du dernier relevé (trace au journal quand il change). */
    @Volatile private var twExpanded: Boolean? = null
    /** Le domaine change plusieurs fois par seconde sur le boîtier (vu le 05/12) : une ligne par minute au plus. */
    @Volatile private var twLogAt = -60_000L
    private fun pollTeslaWindow() {
        val now = SystemClock.elapsedRealtime()
        // Réglage coupé pendant un effacement : Cockpit revient tout de suite.
        if (!prefs.teslaWindowClose && tw.hidden) { tw.forget(); if (mode == Mode.TESLA) setMode(Mode.CONDUITE) }
        val watching = mode == Mode.CONDUITE || (mode == Mode.TESLA && tw.hidden)
        if (!prefs.teslaWindowClose || !watching || source != Protocol.SOURCE_SOM ||
            reverse.from != null || !surface.holder.surface.isValid) {
            tw.idle(now); return
        }
        if (twBusy) return
        val map = prefs.mapRect
        // La zone de la carte PUIS un morceau de la barre du bas Tesla (noir de référence, [TeslaWindow.blackOf]).
        val barTop = map.bottom + 24; val barBottom = minOf(map.bottom + 88, 1196)
        val withBar = barBottom - barTop >= 32
        val r = Rect(map.left, map.top + 8, map.right, if (withBar) barBottom else map.bottom)
        val w = r.width() / 4; val h = r.height() / 4
        val mapRows = if (withBar) (map.bottom - map.top - 8) / 4 else h
        if (w <= 0 || h <= 0) return
        val bmp = twBmp?.takeIf { it.width == w && it.height == h }
            ?: runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull()?.also { twBmp = it; twPx = IntArray(w * h) }
            ?: return
        val px = twPx
        twBusy = true
        runCatching {
            PixelCopy.request(surface, r, bmp, { res ->
                if (res != PixelCopy.SUCCESS) { twBusy = false; tw.unreadable(); return@request }
                val sent = runCatching {
                    twExec.execute {
                        val pct = runCatching { bmp.getPixels(px, 0, w, 0, 0, w, h)
                            // Rangées de la barre : seulement celles franchement sous la zone (au moins 24 px sous la carte).
                            val refFrom = minOf(h, mapRows + 6)
                            val ex = if (withBar) TeslaWindow.expandedFrom(TeslaWindow.blackOf(px, w, refFrom, h)) else null
                            if (ex != twExpanded && SystemClock.elapsedRealtime() - twLogAt > 60_000) { twLogAt = SystemClock.elapsedRealtime(); Log.i(RootManager.TAG, "fenêtres Tesla : image lue en niveaux ${when (ex) { true -> "étendus"; false -> "bruts"; null -> "inconnus (bruts supposés)" }}") }
                            twExpanded = ex
                            TeslaWindow.rowsPct(px, w, mapRows, ex ?: false) }.getOrDefault(-1)
                        ui.post { twBusy = false; onTeslaWindowRead(pct) }
                    }
                }.isSuccess
                if (!sent) { twBusy = false; tw.unreadable() }
            }, ui)
        }.onFailure { twBusy = false }
    }

    private fun onTeslaWindowRead(pct: Int) {
        twPct = pct
        val watching = reverse.from == null && (mode == Mode.CONDUITE || (mode == Mode.TESLA && tw.hidden))
        val a = tw.read(pct, SystemClock.elapsedRealtime(), watching)
        // Premier « fenêtre » : le relevé de confirmation part tout de suite, sans attendre la période entière.
        if (tw.hits > 0 && started) { ui.removeCallbacks(twPump); ui.postDelayed(twPump, tw.delayMs(parked = parkedConfirmed())) }
        when (a) {
            TeslaWindowWatch.Action.NONE -> Unit
            TeslaWindowWatch.Action.HIDE -> {
                Log.i(RootManager.TAG, "fenêtre Tesla ouverte sur la carte ($pct % des rangées) : Cockpit s'efface")
                setMode(Mode.TESLA)
            }
            TeslaWindowWatch.Action.SHOW -> {
                Log.i(RootManager.TAG, "fenêtre Tesla refermée : Cockpit revient")
                // Pendant R (ou retour de R en attente), ReverseLogic mémorise seulement : jamais sur la caméra de recul.
                // Clignotant encore actif : c'est lui qui fera revenir Cockpit ([syncTurn]).
                if (mode == Mode.TESLA && !turn.hidden) setMode(Mode.CONDUITE)
            }
        }
    }

    /**
     * Garde-fou de sécurité (05/12/2026) : clignotant actif en roulant peut-être (même règle que le masque vidéo) =
     * Cockpit s'efface, pour ne jamais recouvrir la caméra d'angle mort de la Tesla ; il revient [TurnWatch.RETURN_MS]
     * après l'extinction. Évalué à chaque lecture voiture (500 ms). Réglage « S'effacer au clignotant », ÉTEINT par défaut depuis le 08/12 (vignette d'angle mort réglée à gauche).
     */
    private fun syncTurn() {
        val now = SystemClock.elapsedRealtime()
        val want = TurnWatch.hide(prefs.turnHide, source == Protocol.SOURCE_SOM, standbyOn, moving(), turn.holding(now))
        if (want) {
            if (!turn.hidden) {
                turn.hidden = true
                Log.i(RootManager.TAG, if (turn.lastWasUnknown) "clignotant illisible, compté allumé : Cockpit s'efface"
                    else "clignotant : Cockpit s'efface")
            }
            if (mode == Mode.CONDUITE && reverse.from == null) setMode(Mode.TESLA)
        } else if (turn.hidden) {
            turn.hidden = false
            Log.i(RootManager.TAG, "clignotant éteint : Cockpit revient")
            // Fenêtre Tesla encore ouverte : c'est elle qui fera revenir Cockpit. Pendant R : ReverseLogic s'en charge.
            if (mode == Mode.TESLA && !tw.hidden && reverse.from == null) setMode(Mode.CONDUITE)
        }
    }

    /** Une ligne au journal par réveil quand la première lecture voiture ne confirme rien. */
    private var wakeHoldLogged = false

    /**
     * Retenue du réveil ([wakeHold]) : rendue dès qu'une lecture voiture d'après le retour confirme « pas en R », ou au
     * bout de [Standby.WAKE_MAX_MS] si aucune ne dit R (règle et raison : [Standby.wake], panne du 13/12/2026). Appelé à
     * chaque lecture voiture ET à chaque battement (250 ms) : le délai court même si l'assistant ne répond plus.
     */
    private fun syncWakeHold() {
        if (!wakeHold || standbyOn || source != Protocol.SOURCE_SOM) return
        val read = vehicleAt > somSince
        when (Standby.wake(car, read, reverse.from != null, SystemClock.elapsedRealtime() - somSince)) {
            Standby.Wake.HOLD -> if (read && !wakeHoldLogged) {
                wakeHoldLogged = true
                Log.w(RootManager.TAG, "réveil : lecture voiture sans confirmation « pas en R » ($car) : panneau retenu ${Standby.WAKE_MAX_MS} ms au plus")
            }
            Standby.Wake.CONFIRMED -> releaseWakeHold(timeout = false)
            Standby.Wake.TIMEOUT -> releaseWakeHold(timeout = true)
        }
    }

    /** Fin de la retenue du réveil ([wakeHold]) : le panneau reparaît (fondu) s'il n'est pas effacé pour une autre raison. */
    private fun releaseWakeHold(timeout: Boolean) {
        wakeHold = false
        wakeHoldLogged = false
        Log.i(RootManager.TAG, when {
            reverse.from != null -> "réveil : marche arrière lue, Cockpit reste effacé jusqu'à la sortie de R"
            timeout -> "réveil : rapport toujours pas confirmé après ${Standby.WAKE_MAX_MS} ms (${if (vehicleAt > somSince) car.toString() else "aucune lecture voiture"}), aucune marche arrière lue : panneau rendu"
            else -> "réveil : hors marche arrière confirmé, panneau rendu"
        })
        if (mode != Mode.TESLA && panel.visibility != View.VISIBLE) {
            panel.visibility = View.VISIBLE
            panel.fadeIn(ms = REAPPEAR_MS)
        }
        syncTeslaTouch()   // la zone du panneau n'est bloquée qu'une fois le panneau affiché
    }

    /**
     * Doigt posé hors du panneau (le MCU le transmet aussi à la Tesla). Sur la barre du bas Tesla, l'icône voiture
     * (x < 140) et les applis (x 600…1330) ouvrent une fenêtre Tesla sur la carte : Cockpit se range.
     * Température, sièges et volume ne rangent rien.
     */
    private fun onTeslaBarTouch(x: Float, y: Float) {
        // Seulement si ce doigt part vraiment vers la Tesla (tactile posé, point dans la zone miroir) : NavLogic, testé.
        if (!NavLogic.barTouchCloses(x, y, mode, teslaTouchApplied != null, prefs.teslaTouch, prefs.mapRect.left)) return
        if (!prefs.teslaWindowClose) return
        ui.postDelayed({
            if (mode != Mode.CONDUITE) return@postDelayed
            tw.hideNow(SystemClock.elapsedRealtime())
            setMode(Mode.TESLA)
        }, 150)
    }

    private fun place(v: View, r: Rect) {
        v.layoutParams = FrameLayout.LayoutParams(r.width(), r.height()).apply { leftMargin = r.left; topMargin = r.top }
    }

    private fun bringSelfToFront() {
        runCatching { getSystemService(ActivityManager::class.java).moveTaskToFront(taskId, 0) }
    }

    /** Ouvre une appli dans l'écran virtuel affiché par la zone (Conduite / Plein écran). */
    private fun launchApp(c: ComponentName, retry: Boolean = true, open: Boolean = true) {
        if (open) showDrawer(false)
        if (!PackagePolicy.allowedInPane(c.packageName)) { toast(tr("This app can't open inside Cockpit", "Cette appli ne s'ouvre pas dans Cockpit")); return }
        if (c.packageName == AppCatalog.CARPLAY) carPlayByUser = true
        // [open] faux : relance après le retour de l'assistant ([reviveAfterRestart]), Cockpit fermé reste fermé.
        if (open) openIfClosed()   // pendant R : l'appli s'ouvre dans l'écran virtuel, Cockpit reste rangé jusqu'à la sortie de R
        if (!root.connected) {
            // Pas d'écran virtuel sans assistant. Ouvrir l'appli sur l'écran réel ramènerait les barres
            // Android par-dessus la barre Tesla : on ne le fait pas.
            toast(NOT_READY)
            root.ensure()
            return
        }
        syncPaneDpi(c.packageName)   // avant le lancement : YouTube naît directement à sa densité
        showPane(true, c.packageName)
        // Jeton propre à CE lancement : la réponse d'une autre opération (relance de CarPlay) ne le referme pas.
        val token = launches.begin(SystemClock.elapsedRealtime())
        val gen = paneGen
        root.send("VD_LAUNCH ${c.flattenToShortString()}") { res ->
            launches.end(token)
            paneChangedAt = SystemClock.elapsedRealtime()   // l'appli s'installe : VD_TOP attendra encore un peu
            res.exceptionOrNull()?.let { e ->
                // Premier lancement : l'écran virtuel naît quand la zone a sa surface (quelques centaines de ms).
                if (retry && e.message?.contains("écran virtuel absent") == true) {
                    pane.markDetached(); pane.reattach()
                    ui.postDelayed({ launchApp(c, retry = false, open = open) }, 800)
                } else {
                    toast(tr("Couldn't open: ${e.message}", "Ouverture impossible : ${e.message}"))
                    if (gen == paneGen) showPane(false)
                }
            }
        }
    }

    /** Zone : appli (vrai) ou tuiles (faux). */
    private fun showPane(show: Boolean, pkg: String? = paneApp) {
        showingPane = show
        paneWatch.reset()
        paneGen++
        paneChangedAt = SystemClock.elapsedRealtime()
        if (show) { paneApp = pkg; drawer.visibility = View.GONE; if (recents.touch(pkg)) saveRecents() }
        tiles.visibility = if (show) View.GONE else View.VISIBLE
        if (!show) refreshResume()
        syncPanelSize()   // appli : pleine hauteur et zone d'applis visible AVANT le lancement
        syncHeader()
        syncPane()
    }

    /** La zone montre réellement l'appli : activité démarrée, mode ≠ Tesla, ni tuiles ni tiroir. */
    private fun paneShowsApp() = started && mode != Mode.TESLA && showingPane

    /** Transmet à la zone si elle montre l'appli (les doigts n'y vont que dans ce cas). */
    private fun syncPane() {
        pane.showingApp = paneShowsApp()
        syncFocus()
    }

    private var sheetOpen = false
    /**
     * Une PAGE de réglages est ouverte : elle prend tout le panneau (pleine hauteur). Une simple carte flottante
     * (confirmation, menu d'une appli) laisse le panneau à sa taille : l'accueil ne saute pas en pleine hauteur pour
     * deux boutons.
     */
    private val sheetPage: Boolean get() = sheetOpen && ::sheet.isInitialized && sheet.fill

    /**
     * Tant que la zone montre une appli, la fenêtre de Cockpit ne prend PAS le focus : sinon chaque doigt posé
     * sur l'écran réel rendait le focus à Cockpit, et Android fermait aussitôt le clavier de l'appli (constaté
     * le 30/11/2026 : « onRequestHide … HIDE_UNSPECIFIED_WINDOW » pour io.github.lebruntho.cockpit à chaque appui).
     * Les doigts continuent d'arriver (seules les touches clavier suivent le focus). Panneau de réglages
     * ouvert (champ de saisie) ou tuiles affichées : focus normal.
     */
    private fun syncFocus() {
        val nf = paneShowsApp() && !sheetOpen
        val f = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (((window.attributes.flags and f) != 0) == nf) return
        if (nf) window.addFlags(f) else window.clearFlags(f)
        // Cockpit vient de lâcher le focus : l'appli de l'écran virtuel doit le REGAGNER pour avoir le clavier ([FocusKick]).
        if (nf) ui.postDelayed({ if (paneShowsApp() && !sheetOpen && pane.vdId > 0) io.github.lebruntho.cockpit.pane.FocusKick.kick(this, pane.vdId) }, 250)
    }

    /** ⌂ : retour aux tuiles. L'appli reste ouverte dans l'écran virtuel (le son continue). */
    private fun goHome() {
        showDrawer(false)
        showPane(false)
        bringSelfToFront()
    }

    // ------------------------------------------------------------------ CarPlay

    /** Résolution CarPlay fixe = zone d'applis du mode Conduite ; 0×0 = résolution adaptative du constructeur. */
    private fun carPlayRes(): Pair<Int, Int> {
        if (!prefs.carPlayFixedRes) return 0 to 0
        val m = prefs.mapRect
        return CarPlayRes.forZone(m.width(), m.height() - prefs.stripHeight)
    }

    /** YouTube a demandé le plein écran (rotation en paysage) : sa zone est large au lieu de carrée. */
    private var paneWide = false
    private val orientCheck = Runnable {
        val pkg = paneApp ?: return@Runnable
        if (!paneShowsApp() || !CarPlayRes.squared(pkg, prefs.dpiFor(pkg))) return@Runnable
        root.send("VD_ORIENT $pkg") { r ->
            val wide = CarPlayRes.wideAfter(paneWide, r.getOrNull()?.trim())
            if (wide != paneWide && paneApp == pkg) {
                paneWide = wide
                Log.i(RootManager.TAG, "zone de $pkg : ${if (wide) "large (plein écran demandé)" else "carrée (plein écran quitté)"}")
                syncPaneShape()
            }
        }
    }

    /**
     * Après un appui dans une appli montrée carrée (ou sa touche Retour) : a-t-elle demandé une rotation ? Deux relevés
     * (la demande suit l'appui de 100 à 300 ms), jamais de boucle : ~80 ms de travail système par relevé.
     */
    private fun checkOrientationSoon() {
        if (!CarPlayRes.squared(paneApp, prefs.dpiFor(paneApp))) return
        ui.removeCallbacks(orientCheck)
        ui.postDelayed(orientCheck, 350)
        ui.postDelayed(orientCheck, 1100)
    }

    /** Zone de l'appli AFFICHÉE : carrée pour YouTube en présentation téléphone ([CarPlayRes.zoneFor]), entière sinon. */
    private fun syncPaneShape() {
        if (!::pane.isInitialized) return
        val m = prefs.mapRect
        // Sur l'accueil la zone garde sa forme : la changer ferait basculer l'appli cachée (plein écran, retour…) pour rien.
        if (!showingPane) return
        val shown = paneApp
        syncPaneDpi(shown)
        if (!CarPlayRes.squared(shown, prefs.dpiFor(shown))) paneWide = false
        val (zw, zh) = CarPlayRes.zoneFor(shown, prefs.dpiFor(shown), m.width(), m.height() - prefs.stripHeight, paneWide)
        val lp = pane.layoutParams ?: return
        if (lp.width != zw || lp.height != zh) { lp.width = zw; lp.height = zh; pane.layoutParams = lp }
    }

    /**
     * Densité de l'écran virtuel selon l'appli qui va être montrée ([Prefs.dpiFor] : YouTube plus dense que les
     * autres en « Grande »). Changée seulement si elle diffère : l'écran virtuel est alors rebranché à la même taille.
     */
    private fun syncPaneDpi(pkg: String?) {
        if (!::pane.isInitialized || pkg == null) return
        val d = prefs.dpiFor(pkg)
        if (pane.dpi == d) return
        pane.dpi = d
        if (pane.attached && pane.vdWidth > 0) {
            root.sendPane("VD_ATTACH ${pane.vdWidth} ${pane.vdHeight} $d ${android.os.Process.myUid() / 100_000}") { r ->
                if (r.isFailure) { pane.markDetached(); pane.reattach() }
            }
        }
    }

    /** Taille de la zone d'applis et de l'écran virtuel : multiples de 16 dans la place disponible sous l'en-tête. */
    private fun appZone(): Pair<Int, Int> = prefs.mapRect.let { m -> CarPlayRes.zone(m.width(), m.height() - prefs.stripHeight) }

    /**
     * Interrupteur CarPlay = « connecté en arrière-plan ». Allumé : l'assistant démarre la SESSION
     * (service de l'appli CarPlay) et ouvre son écran DERRIÈRE l'appli affichée, dans l'écran virtuel ([place]) ;
     * [then] est appelé une fois la session lancée. Éteint : arrêt propre + démarrage automatique coupé.
     * Démarrage automatique de l'appli CarPlay COUPÉ (auto 0) : au démarrage du boîtier c'est Cockpit qui relance la
     * session (onHelperConnected) ; celui de l'appli ouvrait son écran sur l'écran réel, barres Android comprises (A3-1).
     */
    private fun setCarPlay(on: Boolean, place: Boolean = true, onFail: (() -> Unit)? = null, then: (() -> Unit)? = null) {
        carPlayGen++
        carPlayChangedAt = SystemClock.elapsedRealtime()
        if (!root.connected) {
            toast(NOT_READY)
            root.ensure()
            showCarPlay(carPlayOn); return
        }
        if (on) {
            if (AppCatalog.find(this, AppCatalog.CARPLAY) == null) { toast(tr("CarPlay is not installed", "CarPlay n'est pas installé")); carPlayOn = false; showCarPlay(false); return }
            prefs.carPlayBackground = true
            syncNotifSetup()   // l'écouteur de notifications donne aussi accès aux sessions média (pause du podcast)
            val (w, h) = carPlayRes()
            root.send("CARPLAY_START $user 0 $w $h ${if (place) 1 else 0}") { res ->
                carPlayChangedAt = SystemClock.elapsedRealtime()
                res.onSuccess {
                    carPlayOn = true
                    Log.i(RootManager.TAG, "CarPlay : $it")
                    if (it.contains("différés") || it.contains("non écrits")) toast(tr("CarPlay started; its settings will apply next time it starts", "CarPlay démarré ; ses réglages seront appliqués au prochain démarrage"))
                    then?.invoke()
                }.onFailure { if (onFail != null) { Log.w(RootManager.TAG, "démarrage CarPlay : $it"); onFail() } else toast(tr("Starting CarPlay: ${it.message}", "Démarrage CarPlay : ${it.message}")) }
                showCarPlay(carPlayOn)
            }
        } else {
            prefs.carPlayBackground = false
            root.send("CARPLAY_STOP") { res ->
                carPlayChangedAt = SystemClock.elapsedRealtime()
                res.onSuccess {
                    carPlayOn = false
                    if (recents.remove(AppCatalog.CARPLAY)) { saveRecents(); renderRecents() }
                    if (paneApp == AppCatalog.CARPLAY) goHome()
                    root.send("CARPLAY_AUTOSTART $user 0") { r -> logErr("CARPLAY_AUTOSTART", r); r.getOrNull()?.let { Log.i(RootManager.TAG, "CarPlay : $it") } }
                }.onFailure { toast(tr("Stopping CarPlay: ${it.message}", "Arrêt CarPlay : ${it.message}")) }
                showCarPlay(carPlayOn)
            }
        }
    }

    /** Tuile CarPlay : AFFICHER l'écran CarPlay dans la zone (la session est démarrée d'abord si besoin). */
    private fun showCarPlayScreen() {
        val app = AppCatalog.find(this, AppCatalog.CARPLAY)
        if (app == null) { toast(tr("CarPlay is not installed", "CarPlay n'est pas installé")); return }
        carPlayAskedAt = SystemClock.elapsedRealtime()
        if (carPlayOn) launchApp(app.component)
        else { showCarPlay(true); setCarPlay(true, place = false) { carPlayAskedAt = SystemClock.elapsedRealtime(); launchApp(app.component) } }
    }

    /** Remet l'appli d'avant au premier plan de l'écran virtuel (CarPlay s'y était posé par-dessus). */
    private fun refrontPaneApp(tries: Int = 0) {
        // Pas paneApp : le relevé VD_TOP a pu y écrire CarPlay avant l'arrivée de l'intention (constat du 01/12 au matin :
        // CarPlay resté devant). Vérifié 2 s après ; un second essai au plus, sauf si l'utilisateur a demandé CarPlay entre-temps.
        // CarPlay affiché par l'utilisateur lui-même : on ne repasse rien par-dessus.
        if (carPlayByUser) return
        val pkg = paneAppBeforeCarPlay ?: return
        val prev = AppCatalog.find(this, pkg) ?: return
        // Masque d'abord (en roulant, règle de l'appli qui revient), PUIS l'appli : jamais visible sans masque.
        paneApp = pkg
        root.send("VD_LAUNCH ${prev.component.flattenToShortString()}") { r ->
            logErr("VD_LAUNCH", r)
            if (tries >= 1) return@send
            ui.postDelayed({
                if (SystemClock.elapsedRealtime() - carPlayAskedAt <= CARPLAY_ASKED_MS || paneAppBeforeCarPlay != pkg || carPlayByUser) return@postDelayed
                root.send("VD_TOP") { t -> if (t.getOrNull() == AppCatalog.CARPLAY && paneAppBeforeCarPlay == pkg && !carPlayByUser) refrontPaneApp(tries + 1) }
            }, 2000)
        }
    }

    /** État réel de la session CarPlay connu : les réglages ouverts (interrupteur « CarPlay en arrière-plan ») suivent. */
    private var carPlayShown: Boolean? = null
    private fun showCarPlay(on: Boolean) {
        if (carPlayShown == on) return
        carPlayShown = on
        if (settingsShowing) sheet.refresh()
    }

    // ------------------------------------------------------------------ boucle périodique

    private val ticker = object : Runnable {
        override fun run() {
            if (!started) return
            tick++
            beatWatchdog()                  // toutes les 250 ms
            if (standbyOn) {
                // Veille ([standby]) : la Tesla affiche son écran natif, rien de Cockpit n'est visible. Seuls restent le
                // battement du gardien (ci-dessus) et la lecture de la source (1 s), qui réveille Cockpit.
                // Source relue à CHAQUE battement (250 ms, une lecture locale sur le fil dédié de l'assistant) : au geste à
                // 4 doigts, Cockpit se réveille en un quart de seconde au pire, au lieu d'une seconde (05/12).
                pollHelper()
                ui.postDelayed(this, 250)
                return
            }
            wakeAt.takeIf { it != 0L }?.let { t0 ->
                // Première image Tesla après un réveil : délai noté au journal (mesure de l'ouverture « instantanée »).
                if (viewer.lastFrameEverAt >= t0) {
                    Log.i(RootManager.TAG, "réveil : première image Tesla après ${viewer.lastFrameEverAt - t0} ms")
                    wakeAt = 0L
                }
            }
            syncSplit()                     // ne fait rien tant qu'il n'y a rien à corriger
            syncWakeHold()                  // retenue du réveil : bornée même sans réponse de l'assistant
            if (notifQueue.tick(SystemClock.elapsedRealtime(), brief = moving())) renderNotif()
            else if (notifQueue.current != null && moving() != notifMoving) renderNotif()   // arrêt ou départ : le texte suit
            if (tick % 2 == 0) {            // toutes les 500 ms
                pollVehicle()
                syncDebugVisibility()       // infos de contrôle : retirées dès que la voiture quitte P
            }
            if (tick % 4 == 0) {            // toutes les secondes
                // Bande d'état (Cockpit affiché) : heure chaque seconde ; relevé de la voiture toutes les 3 s.
                if (mode == Mode.CONDUITE) refreshStatusBand(car = tick % 12 == 0)
                measureFps()
                pollHelper()
                syncSplit()
                // Thème Tesla toutes les 10 s ; chaque seconde seulement le temps de confirmer un changement vu.
                if (tick % 40 == 0 || themeLogic.pending) pollTheme()
                refreshDebug()
                syncHelperAlert()
                if (!mediaWatched) watchMedia()   // écouteur de notifications autorisé entre-temps
            }
            if (tick % 20 == 9) {           // toutes les 5 s
                if (!mediaWatched) onMediaChanged()   // repli sans suivi en direct
                pollWebAudio()
            }
            ui.postDelayed(this, 250)
        }
    }

    /**
     * Battement du gardien de l'assistant (qui décide seul du retour à l'écran Tesla natif) :
     *  - Plein écran : « vivant, sans image attendue » (-1) ;
     *  - source SOM (ou devenue inconnue) : âge RÉEL de l'image, même quand la visionneuse vient de
     *    refermer la caméra faute d'image. Avant la première image, l'âge se compte depuis le moment où
     *    la visionneuse a commencé à attendre ([expectSince]) ;
     *  - autre source connue (écran Tesla natif affiché) : -1.
     * Rien n'est envoyé avant la première lecture de la source.
     */
    private fun beatWatchdog() {
        if (!root.connected) { lastBeat = null; return }
        // Gardien mis en attente (HOLD) le temps d'une appli ouverte exprès sur l'écran réel : un battement de plus
        // le réarmerait avec une image qui vieillit (constaté le 30/11 : retour à l'écran Tesla natif).
        if (holding) { lastBeat = null; return }
        val v = when {
            !sourceSeen -> { lastBeat = null; return }
            // Âge RÉEL de la dernière image. Ne pas le rajeunir avec l'instant où l'image a commencé à être attendue :
            // l'assistant y voyait une « image fraîche », annulait sa tolérance de première image (5 s) et rendait
            // l'écran Tesla natif 1 s plus tard si la caméra tardait (constaté le 30/11/2026 au retour sur Screenmate).
            // La tolérance est gérée par l'assistant, qui la relance à chaque passage par « aucune image attendue ».
            // L'image vient de recommencer à être attendue (retour au premier plan, source redevenue Screenmate,
            // sortie du Plein écran) : un court « aucune image attendue » fait repartir la tolérance de l'assistant.
            SystemClock.elapsedRealtime() - expectSince < 600 -> -1L
            source == null || source == Protocol.SOURCE_SOM ->
                (SystemClock.elapsedRealtime() - viewer.lastFrameEverAt).coerceAtLeast(0)
            else -> -1L
        }
        root.watchdogBeat(v)
        lastBeat = v
        beatAt = SystemClock.elapsedRealtime()
    }

    private fun measureFps() {
        val now = SystemClock.elapsedRealtime()
        val n = viewer.frames.get()
        if (lastFpsAt != 0L && now > lastFpsAt) fps = (n - lastFrames) * 1000f / (now - lastFpsAt)
        lastFrames = n; lastFpsAt = now
        // Moyenne sur 10 s au journal (logcat -s Cockpit) : mesure possible SANS les infos de contrôle à l'écran.
        fpsMeter.sample(n, now)?.let {
            Log.i(RootManager.TAG, "image Tesla : %.1f i/s sur 10 s (mode %s, %s)".format(it, mode.label,
                if (paneShowsApp()) "appli ${paneApp ?: "?"}" else if (mode == Mode.TESLA) "fermé" else "accueil"))
        }
    }
    private val fpsMeter = io.github.lebruntho.cockpit.ui.FpsMeter()

    private val retryPace = io.github.lebruntho.cockpit.root.RetryPace()

    private fun pollHelper() {
        if (!root.connected) {
            applySource(null)
            // Nouveaux essais rapprochés (1, 2, 4 s) la première minute, puis toutes les 10 s ([RetryPace], testé).
            if ((root.state == RootManager.State.FAILED || root.state == RootManager.State.IDLE) &&
                retryPace.due(SystemClock.elapsedRealtime())) root.ensure()
            return
        }
        retryPace.connected()
        val now = SystemClock.elapsedRealtime()
        root.send("SOURCE") { r -> applySource(r.getOrNull()?.substringBefore(' ')?.toIntOrNull()) }
        if (standbyOn) return   // veille : la source seule
        // La zone montre l'appli mais l'écran virtuel n'y est pas branché : nouvel essai.
        if (paneShowsApp() && !pane.attached) pane.reattach()
        if (showingPane && !launchInFlight() && now - paneChangedAt > PANE_SETTLE_MS) queryTop(restore = false)
        // Le tactile réellement posé fait foi : si l'assistant a tout retiré (retour à l'écran Tesla, autre client), on repose.
        if (tick % 20 == 12 && !touchBusy && teslaTouchApplied != null) root.send("WD_STATUS") { r ->
            val st = r.getOrNull() ?: return@send
            val wantB = teslaTouchApplied?.split('|')?.count { it.startsWith("b ") } ?: return@send
            if (touchBusy) return@send
            if (!st.contains("miroir=true") || !st.contains("zonesBloquées=$wantB ")) {
                Log.w(RootManager.TAG, "tactile Tesla : état de l'assistant différent ($st), repose")
                teslaTouchApplied = null
            }
        }
        if (tick % 20 == 4 && now - carPlayChangedAt > CARPLAY_SETTLE_MS) {
            val gen = carPlayGen
            root.send("CARPLAY_STATE") { r ->
                if (gen != carPlayGen || SystemClock.elapsedRealtime() - carPlayChangedAt < CARPLAY_SETTLE_MS) return@send
                r.onSuccess { carPlayOn = it == "on"; showCarPlay(carPlayOn) }
            }
        }
    }

    /**
     * Appli au premier plan de l'écran virtuel. [restore] : première connexion depuis la création de
     * l'activité, on remontre l'appli qui tourne encore (sinon on ne fait que suivre le paquet affiché).
     */
    private fun queryTop(restore: Boolean) {
        val gen = paneGen
        val asked = paneApp
        root.send(if (asked != null) "VD_TOP $asked" else "VD_TOP") { r ->
            val (top, alive) = PaneWatch.parse(r.getOrNull() ?: return@send)
            if (gen != paneGen || launchInFlight()) return@send   // l'état de la zone a changé entre-temps
            // Zone affichée : l'appli montrée est-elle toujours là ? ([PaneWatch], testé). Morte : retour aux tuiles.
            if (showingPane && !restore) {
                when (val d = paneWatch.onTop(top, alive, paneApp, AppCatalog.CARPLAY, carPlayByUser)) {
                    // Constat en attente apparu ou levé (CarPlay revenu devant) : le masque suit aussitôt.
                    PaneWatch.Decision.Keep -> {}
                    PaneWatch.Decision.Home -> {
                        Log.i(RootManager.TAG, "appli de la zone disparue (${paneApp ?: "?"}, premier plan « $top ») : retour aux tuiles")
                        if (recents.remove(paneApp)) saveRecents()
                        paneApp = null
                        showPane(false)
                    }
                    is PaneWatch.Decision.Follow -> {
                        paneApp = d.pkg
                        syncPaneShape()
                        if (PackagePolicy.allowedInPane(d.pkg) && recents.touch(d.pkg)) saveRecents()
                        renderRecents()
                    }
                }
                return@send
            }
            when {
                top == "-" -> {   // l'appli s'est fermée (Retour)
                    if (recents.remove(paneApp)) saveRecents()
                    paneApp = null
                    if (showingPane) showPane(false) else renderRecents()
                }
                restore && !showingPane && drawer.visibility != View.VISIBLE && PackagePolicy.allowedInPane(top) -> showPane(true, top)
                top != paneApp -> {
                    paneApp = top
                    syncPaneShape()
                    if (showingPane && PackagePolicy.allowedInPane(top) && recents.touch(top)) saveRecents()
                    renderRecents()
                }
            }
        }
    }

    /**
     * Source vidéo du MCU. Une lecture qui échoue (ou l'assistant injoignable) ne fait pas oublier
     * aussitôt la dernière source connue : elle est retenue [SOURCE_HOLD_MS], pour ne pas refermer la
     * caméra sur un raté passager. La vraie barrière reste la protection de TeslaViewer (aucune image →
     * fermeture immédiate).
     */
    private fun applySource(s: Int?) {
        val now = SystemClock.elapsedRealtime()
        if (s != null) {
            if (s == Protocol.SOURCE_SOM && source != Protocol.SOURCE_SOM) { expectSince = now; somSince = now }
            if (s != Protocol.SOURCE_SOM && source == Protocol.SOURCE_SOM) dropSwitchTouch(now)
            source = s; sourceAt = now; sourceSeen = true
        } else if (source != null && now - sourceAt > SOURCE_HOLD_MS) {
            source = null
        }
        // La caméra ne s'ouvre que si la source est le Screenmate (sinon pas de signal → plantage du service caméra).
        viewer.setSourceOk(source == Protocol.SOURCE_SOM)
        val sb = standby()
        if (sb != standbyOn) { standbyOn = sb; if (sb) enterStandby() else leaveStandby() }
        syncTeslaTouch()
        refreshNotice()
    }

    /**
     * Veille : la Tesla affiche son écran NATIF (source lue, autre que le Screenmate) ; rien de Cockpit n'est visible.
     * Plus de lecture voiture, de thème, de médias, de WEB Audio ni de copie d'image : seuls le battement du gardien et
     * la lecture de la source (1 s) continuent. Assistant injoignable ou source inconnue : pas de veille (rien ne change).
     */
    private fun standby(): Boolean = io.github.lebruntho.cockpit.drive.Standby.on(root.connected, source)
    private var standbyOn = false
    /** Instant du dernier réveil tant que la première image Tesla n'est pas arrivée ; 0 sinon. */
    private var wakeAt = 0L
    /** Dernier passage de la source au Screenmate (elapsedRealtime) ; 0 = jamais. */
    private var somSince = 0L
    /** Dernier battement envoyé au gardien (elapsedRealtime). */
    private var beatAt = 0L
    /** Sessions média changées pendant la veille : relues au réveil. */
    private var mediaDirty = false

    private fun enterStandby() {
        Log.i(RootManager.TAG, "écran Tesla natif affiché : Cockpit en veille (source + gardien seulement)")
        // Retour possible en marche arrière : panneau effacé dès maintenant, rendu au réveil par une lecture voiture
        // postérieure qui confirme « pas en R » ([wakeHold]). Rien de visible pendant la veille de toute façon.
        wakeHold = true
        wakeHoldLogged = false
        panel.visibility = View.GONE
        // Vidéo masquée d'office pendant la veille (rien de visible) : au réveil, jamais d'image vidéo restée découverte
        // le temps de relire la voiture, même si elle s'est mise à rouler entre-temps.
    }

    /**
     * Réveil (retour au Screenmate) : voiture relue AUSSITÔT, puis masque, thème, médias. Le tactile vers la Tesla
     * attend une lecture voiture ET un battement du gardien postérieurs au réveil ([resumed]).
     */
    private fun leaveStandby() {
        Log.i(RootManager.TAG, "retour au Screenmate : fin de la veille")
        wakeAt = SystemClock.elapsedRealtime()
        // Le geste à 4 doigts est une demande explicite : un effacement d'AVANT la veille (fenêtre Tesla, clignotant) ne
        // lui survit pas. Fenêtre encore ouverte au retour : elle sert de référence ([TeslaWindowWatch]), Cockpit reste
        // affiché ; clignotant encore actif : [syncTurn] l'efface de nouveau à la prochaine lecture voiture.
        if (mode == Mode.TESLA && reverse.from == null) {
            Log.i(RootManager.TAG, "retour au Screenmate : effacement d'avant la veille oublié (fenêtre Tesla ${tw.hidden}, clignotant ${turn.hidden})")
            tw.forget(); turn.hidden = false
            mode = Mode.CONDUITE
            applyMode(relaunch = false)
        }
        // Nouvel épisode pour le repli de la voiture à gauche : pendant la veille la Tesla a pu repasser en « voiture sur
        // tout l'écran » (cause du « une fois sur deux » du 05/12 : le compteur restait à « fini » d'un retour à l'autre).
        splitTries = 0; splitNextAt = SystemClock.elapsedRealtime() + 400; splitGuard.newEpisode()
        pollVehicle()
        pollTheme()
        if (mode == Mode.CONDUITE) refreshStatusBand(car = true)
        if (mediaDirty) { mediaDirty = false; onMediaChanged() } else if (homeVisible()) refreshResume()
        pollWebAudio()
        syncTeslaTouch()
    }

    /** Lecture voiture et battement du gardien reçus depuis le dernier passage au Screenmate. */
    private fun resumed(): Boolean = io.github.lebruntho.cockpit.drive.Standby.resumed(vehicleAt, beatAt, somSince)

    // ------------------------------------------------------------------ son vers la Tesla

    /** La Tesla est-elle une sortie audio Bluetooth du boîtier (même critère que le fabricant : nom contenant « Tesla ») ? */
    private fun teslaAudioConnected(): Boolean = runCatching {
        getSystemService(android.media.AudioManager::class.java).getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).any {
            (it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO) &&
                it.productName?.toString()?.contains("tesla", ignoreCase = true) == true
        }
    }.getOrDefault(false)


    // ------------------------------------------------------------------ tactile vers la Tesla (essai)

    /**
     * Voiture garée mais « endormie » (mode Camping) : le rapport n'est pas publié (null) alors que les vitesses,
     * fraîches, sont nulles. En roulant le rapport est toujours publié (R/N/D) : ce cas ne peut pas s'y confondre.
     * Ne sert qu'au tactile vers la Tesla (pas au masquage vidéo, qui reste sur « P confirmé »).
     */
    private fun asleepStill(): Boolean = vehicleFresh() && ParkLogic.asleep(car)

    /** Dernière lecture voiture : null tant qu'aucune n'a réussi. */
    private var car: CarReading? = null
    /** Nombre de réponses « muettes » de suite ([ParkLogic.silent]). */
    private var silentReads = 0

    private fun vehicleFresh(): Boolean =
        root.connected && vehicleAt != 0L && SystemClock.elapsedRealtime() - vehicleAt <= VEHICLE_FRESH_MS

    // ------------------------------------------------------------------ carte Tesla ramenée à droite, à l'arrêt

    private var splitTries = 0
    private var splitNextAt = 0L
    private var splitChecking = false
    /** Dernier constat : vrai = carte à droite, faux = voiture sur tout l'écran, null = pas regardé. */
    private var splitSeen: Boolean? = null
    /**
     * Mise en page Tesla plus reconnue (mise à jour Tesla) : après 3 glissements de suite sans effet constaté, plus
     * aucun SPLIT_SWIPE jusqu'au prochain démarrage de Cockpit ([SplitSwipeGuard], testé).
     */
    private val splitGuard = io.github.lebruntho.cockpit.drive.SplitSwipeGuard()

    /**
     * À l'arrêt (P), la Tesla affiche la voiture sur TOUT l'écran, sans carte : Cockpit, calé sur la mise en page
     * « en roulant », en recouvre la moitié, et la fenêtre de volume Tesla tombe sous Cockpit. Le glissement du
     * constructeur (voir CarGate.splitSwipe) ramène la carte à droite. Envoyé au plus 2 fois par arrêt (ou par
     * retour en Conduite), 1,2 s après, et seulement si l'image montre bien la voiture en grand ([looksSplit]).
     */
    /**
     * Voiture « muette » : écran allumé à distance (mode Camping lancé depuis l'appli Tesla), le VHAL répond mais ne
     * publie NI rapport NI vitesse (constaté le 30/11/2026). Compté comme à l'arrêt pour le SEUL glissement « carte à
     * droite » (un glissement de trop sur la carte est sans conséquence) ; ni le masquage vidéo ni le gardien ne s'en servent.
     * Une lecture en ÉCHEC (service voiture pas prêt ou tombé, champ « err » de l'assistant) n'est jamais « muette », et il
     * faut deux réponses muettes de suite (revue du 30/11, S2).
     */
    private fun silentCar(): Boolean = vehicleFresh() && silentReads >= 2 && ParkLogic.silent(car)

    private fun syncSplit() {
        val parked = parkedConfirmed() || asleepStill() || silentCar()
        if (!parked) { splitTries = 0; splitNextAt = 0L; splitGuard.newEpisode(); return }
        // splitTries : 0, 1 = glissements envoyés ; 2 = second glissement envoyé, un dernier coup d'œil le juge ; 3 = fini.
        if (!prefs.splitInPark || !started || mode != Mode.CONDUITE || source != Protocol.SOURCE_SOM ||
            !root.connected || !root.wantCarActions || splitChecking || splitTries >= 3 || splitGuard.blocked) return
        val now = SystemClock.elapsedRealtime()
        if (splitNextAt == 0L) { splitNextAt = now + 1200; return }
        if (now < splitNextAt) return
        splitChecking = true
        looksSplit { split ->
            splitChecking = false
            splitSeen = split
            // Juge le glissement d'avant ; trois échecs de suite : plus de glissement jusqu'au prochain démarrage.
            if (splitGuard.look(split)) Log.w(RootManager.TAG, "carte à droite : ${io.github.lebruntho.cockpit.drive.SplitSwipeGuard.MAX_FAILS} glissements de suite sans effet, " +
                "mise en page Tesla non reconnue (mise à jour Tesla ?) : plus de SPLIT_SWIPE jusqu'au prochain démarrage de Cockpit")
            // Carte à droite : on garde un œil dessus (3 s) tant que Cockpit est affiché à l'arrêt. La Tesla repasse
            // d'elle-même en « voiture sur tout l'écran » (icône voiture, fermeture d'une appli Tesla) : nouvel épisode.
            if (split == true) { splitTries = 0; splitNextAt = SystemClock.elapsedRealtime() + SPLIT_WATCH_MS; return@looksSplit }
            // Image illisible : on ne glisse pas à l'aveugle, on regardera de nouveau dans 2 s.
            if (split == null) { splitNextAt = SystemClock.elapsedRealtime() + 2000; return@looksSplit }
            // C'était le coup d'œil de contrôle après le second glissement : fini pour cet arrêt.
            // Les deux glissements n'ont rien donné : on repasse dans 15 s plutôt que d'abandonner jusqu'au prochain
            // arrêt (le garde-fou [splitGuard] coupe tout après 3 échecs de suite).
            if (splitTries >= 2) { splitTries = 0; splitNextAt = SystemClock.elapsedRealtime() + SPLIT_RETRY_MS; return@looksSplit }
            if (splitGuard.blocked) return@looksSplit
            // La situation a pu changer pendant la lecture de l'image.
            if (!started || mode != Mode.CONDUITE || source != Protocol.SOURCE_SOM || !(parkedConfirmed() || asleepStill() || silentCar())) return@looksSplit
            splitTries++
            splitNextAt = SystemClock.elapsedRealtime() + 4000
            splitGuard.swipeSent()
            // Refusé ou raté côté assistant : rien n'est parti vers l'écran, ce n'est pas un échec de reconnaissance.
            root.send("SPLIT_SWIPE") { r -> r.exceptionOrNull()?.let { Log.w(RootManager.TAG, "SPLIT_SWIPE → $it"); splitGuard.swipeNotDone() } }
        }
    }

    /**
     * La Tesla est-elle en « voiture à gauche + carte à droite » ? Lu sur l'image : dans cette mise en page la
     * carte média occupe le bas du panneau gauche (x 20…720), dans l'autre elle est centrée (x 385…1084) et le
     * bas gauche montre le sol sombre. Trois points sous les boutons du lecteur (y ≈ 1066) : même teinte, pas le
     * sol → carte à droite. null = image illisible.
     */
    private fun looksSplit(cb: (Boolean?) -> Unit) {
        val r = Rect(60, 1062, 700, 1090)
        val bmp = runCatching { Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888) }.getOrNull()
        if (bmp == null || !surface.holder.surface.isValid) { cb(null); return }
        runCatching {
            PixelCopy.request(surface, r, bmp, { res ->
                if (res != PixelCopy.SUCCESS) { bmp.recycle(); cb(null); return@request }
                // x 100, 360, 650 ; y 1066 (carte média en « carte à droite ») et 1086 (sol, juste dessous) : [SplitLook].
                val xs = intArrayOf(40, 300, 590)
                val card = IntArray(3) { bmp.getPixel(xs[it], 4) }
                val floor = IntArray(3) { bmp.getPixel(xs[it], 24) }
                bmp.recycle()
                val split = io.github.lebruntho.cockpit.drive.SplitLook.judge(card, floor)
                // Trace du constat quand il change (réglage de la reconnaissance sur de vraies images).
                if (split != splitSeen) Log.i(RootManager.TAG, "mise en page Tesla : ${when (split) { true -> "carte à droite"; false -> "voiture en grand"; null -> "illisible" }} " +
                    "(points ${card.joinToString(" ") { "%06x".format(it and 0xFFFFFF) }} / sol ${floor.joinToString(" ") { "%06x".format(it and 0xFFFFFF) }})")
                cb(split)
            }, ui)
        }.onFailure { bmp.recycle(); cb(null) }
    }

    /** Ce qui est posé sur le tactile de la voiture (« m x y w h[ b x y w h] », repère MCU) ; null = rien. */
    private var teslaTouchApplied: String? = null

    /**
     * ESSAI du 30/11/2026 (réglage ⚙, coupé par défaut). L'image Tesla est à taille réelle et à sa place : le
     * MCU peut laisser passer les vrais doigts vers la Tesla (« zone miroir », un seul rectangle).
     *   1 = panneau gauche seul (rectangle à gauche de la carte, toute la hauteur) ;
     *   2 = tout l'écran, la zone de Cockpit étant « bloquée » (fonction du MCU qu'aucune appli du
     *       constructeur n'utilise : effet à constater).
     * Conditions, toutes requises : Cockpit devant, source Screenmate, voiture CONFIRMÉE en P (règle de la
     * phase d'essai), mode Conduite ou Tesla. Sinon tout est retiré. Repère MCU : x = vertical, y = horizontal.
     */
    private var touchBusy = false
    private var touchRetryAt = 0L

    private fun syncTeslaTouch() {
        if (touchBusy || SystemClock.elapsedRealtime() < touchRetryAt) return   // rappelé toutes les 500 ms par le relevé voiture
        fun box(r: Rect) = Box(r.left, r.top, r.right, r.bottom)
        fun viewBox(view: View): Box? =
            if (view.visibility != View.VISIBLE || view.width <= 0 || view.height <= 0) null
            else Box(view.left.coerceAtLeast(0), view.top.coerceAtLeast(0), view.right.coerceAtMost(Prefs.TESLA_W), view.bottom.coerceAtMost(Prefs.TESLA_H))
        // Tout ce que Cockpit dessine par-dessus l'image Tesla bloque le doigt à cet endroit (message bref).
        // Calcul et ordre des commandes : TouchLayout (logique pure, testée).
        val want = TouchLayout.want(TouchLayout.Input(
            kind = prefs.teslaTouch,
            ready = started && root.connected && root.wantCarActions && resumed(),
            sourceSom = source == Protocol.SOURCE_SOM,
            stopped = parkedConfirmed() || asleepStill(),
            touchDriving = prefs.teslaTouchDriving,
            // Panneau retenu au réveil ([wakeHold]) : rien de Cockpit n'est affiché, sa zone n'est donc pas bloquée (13/12 :
            // elle l'était, la moitié droite de l'image Tesla ne répondait plus au doigt).
            mode = if (wakeHold) Mode.TESLA else mode,
            mapLeft = prefs.mapRect.left,
            panel = box(panelRect()),
            overlays = listOfNotNull(viewBox(snack)),
        ))
        if (want == teslaTouchApplied) return
        // Enchaînement STRICT, une commande après la réponse de la précédente : nouvelles zones bloquées, PUIS miroir,
        // PUIS anciennes zones libérées. Au premier échec : miroir coupé (plus aucun doigt ne passe), état oublié,
        // nouvel essai dans 3 s. L'état « appliqué » n'est retenu qu'une fois tout confirmé par l'assistant.
        val steps = TouchLayout.steps(teslaTouchApplied, want)
        touchBusy = true
        fun run(i: Int) {
            // Fin de séquence : l'état voulu a pu changer entre-temps (Cockpit passé en arrière-plan, panneau redimensionné) ;
            // on repasse aussitôt, sans attendre le prochain relevé (qui n'existe plus si l'activité est arrêtée).
            if (i >= steps.size) { teslaTouchApplied = want; touchBusy = false; ui.post { syncTeslaTouch() }; return }
            root.send(steps[i]) { r ->
                val e = r.exceptionOrNull()
                // Une zone déjà absente côté MCU n'est pas un échec (l'assistant a pu tout retirer entre-temps).
                if (e == null || (steps[i].startsWith("UNBLOCK") && e.message?.contains("not found") == true)) { run(i + 1); return@send }
                Log.w(RootManager.TAG, "tactile Tesla, ${steps[i]} → $e")
                root.send("MIRROR_STOP")
                teslaTouchApplied = null
                touchRetryAt = SystemClock.elapsedRealtime() + 3000
                touchBusy = false
                ui.postDelayed({ syncTeslaTouch() }, 3100)
            }
        }
        run(0)
    }

    private fun pollVehicle() {
        if (!root.connected || vehicleInFlight) return
        vehicleInFlight = true
        val asked = SystemClock.elapsedRealtime()
        root.send("VEHICLE") { r ->
            vehicleInFlight = false
            var turnRead: Pair<Int?, Int?> = null to null
            r.onSuccess { s ->
                turnRead = TurnWatch.parse(s)
                val read = ParkLogic.parseVehicle(s).let { c -> fakeGear?.let { c.copy(gear = it, failed = c.failed - ParkLogic.GEAR) } ?: c }
                car = read
                gear = read.gear
                speed = read.speed
                vspeed = read.vspeed
                // Voiture « muette » : deux réponses de suite sans aucune donnée ni lecture en échec (revue S2).
                silentReads = if (ParkLogic.silent(read)) silentReads + 1 else 0
                vehicleAt = asked
            }
            // P confirmé : fin du trajet (sauf essai simulé, sinon Passager serait inessayable à l'arrêt).
            syncReverse()
            // Lecture en échec : clignotant illisible (compté allumé selon [TurnWatch.unknownCounts]).
            turn.reading(turnRead.first, turnRead.second, TurnWatch.unknownCounts(car, vehicleFresh()), SystemClock.elapsedRealtime())
            syncTurn()
            // Réveil : panneau rendu seulement par une lecture DEMANDÉE après le retour qui confirme « pas en R » (en R,
            // ReverseLogic vient d'effacer Cockpit : la retenue n'a plus d'objet).
            // Sans confirmation, la retenue est bornée ([Standby.WAKE_MAX_MS]) : voir [syncWakeHold].
            syncWakeHold()
            syncTeslaTouch()
        }
    }

    // ------------------------------------------------------------------ à l'arrêt / en roulant

    /** Arrêt CONFIRMÉ : rapport P lu il y a moins de [VEHICLE_FRESH_MS] et chaque vitesse connue nulle. */
    private fun parkedConfirmed(): Boolean = vehicleFresh() && ParkLogic.parked(car)

    /** Tout le reste (rapport inconnu, R/N/D, assistant déconnecté, données périmées) compte comme « en roulant ». */
    private fun moving(): Boolean = !parkedConfirmed()

    /** Zone où peuvent se poser les bandeaux de Cockpit : toujours dans le rectangle de la carte. */
    private fun zoneRect(): Rect {
        val map = prefs.mapRect
        return when (mode) {
            Mode.CONDUITE -> Rect(map.left, map.top + prefs.stripHeight, map.right, map.bottom)   // sous la bande d'état et l'en-tête
            Mode.TESLA -> Rect(map.left, map.top + 92, map.right, map.bottom)   // sous le haut de la carte (boussole, voyants)
        }
    }

    // ------------------------------------------------------------------ notifications dans la zone

    /**
     * « Notifications dans Cockpit » : l'assistant autorise notre écouteur (une fois), puis coupe les
     * bandeaux tête haute d'Android (valeur d'origine mémorisée). Désactivé : valeur d'origine rendue.
     * Les bandeaux ne sont coupés que si l'écouteur est bien autorisé (sinon plus rien ne s'afficherait).
     */
    private fun syncNotifSetup(retry: Boolean = true) {
        NotifHub.enabled = prefs.notifInCockpit
        if (!root.connected) return
        if (!prefs.notifInCockpit) root.send("HEADS_UP_RESTORE") { logErr("HEADS_UP_RESTORE", it) }
        // L'écouteur sert aussi, CarPlay en arrière-plan, à lire les sessions média (pause du podcast pendant un appel).
        if (!prefs.notifInCockpit && prefs.carPlayBackground != true) return
        fun headsUpOff() { if (prefs.notifInCockpit) root.send("HEADS_UP_OFF") { logErr("HEADS_UP_OFF", it) } }
        if (listenerGranted()) { headsUpOff(); return }
        root.send("NOTIF_LISTENER_ALLOW") { r ->
            when {
                listenerGranted() -> headsUpOff()
                retry -> ui.postDelayed({ syncNotifSetup(retry = false) }, 1500)
                prefs.notifInCockpit -> toast(tr("Notifications: access denied to Cockpit, Android banners stay on", "Notifications : accès refusé à Cockpit, les bandeaux d'Android restent"))
                else -> toast(tr("Notifications: access denied, playback won't pause during calls", "Notifications : accès refusé, le podcast ne se mettra pas en pause pendant les appels"))
            }
        }
    }

    private fun logErr(cmd: String, r: Result<String>) { r.exceptionOrNull()?.let { Log.w(RootManager.TAG, "$cmd → $it") } }

    private fun listenerGranted(): Boolean = runCatching {
        getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(this, NotifListener::class.java))
    }.getOrDefault(false)

    private fun onNotifEvent(e: NotifHub.Event) {
        if (!prefs.notifInCockpit) return
        val now = SystemClock.elapsedRealtime()
        when (e) {
            is NotifHub.Event.Posted -> with(e.item) { notifQueue.post(key, pkg, label, title, text, this, now); unread.posted(key, pkg) }
            is NotifHub.Event.Removed -> { notifQueue.remove(e.key, now); unread.removed(e.key) }
        }
        renderNotif()
    }

    /** Bandeaux affichés en Conduite et Plein écran, Cockpit au premier plan ; sinon ils s'accumulent. */
    private fun syncNotifPause() {
        notifQueue.setPaused(!started || mode == Mode.TESLA, SystemClock.elapsedRealtime())
        renderNotif()
    }

    /** État « en roulant » avec lequel le bandeau a été rendu la dernière fois. */
    private var notifMoving = false

    private fun renderNotif() {
        val cur = notifQueue.current
        val mov = moving()
        notifMoving = mov
        // Place du bandeau sur l'accueil : décidée à son apparition, tenue jusqu'à sa disparition.
        notifSlot.update(cur, mov)
        // Contenu complet tout le temps, en roulant aussi (15/12/2026). `mov` ne sert plus qu'à la place
        // du bandeau sur l'accueil.
        if (cur == null) banner.hide()
        else {
            banner.setBodyLines(2)
            banner.show(cur, cur.payload?.icon, moving = false,
                message = cur.payload?.message == true)
        }
        renderBadges()
        syncPanelSize()   // la place du bandeau au-dessus des icônes
    }

    /** Pastilles rouges de non-lus : sur les icônes de l'accueil et des récents (par appli). */
    private fun renderBadges() {
        if (!::grid.isInitialized) return
        for (t in appTiles) t.badge.set(unread.countAny(t.pkgs))
        for ((pkg, b) in recentButtons) b.badge.set(unread.count(pkg))
    }

    /**
     * Bandeau touché : la notification est ouverte (son contentIntent) DIRECTEMENT dans l'écran virtuel
     * (ActivityOptions.launchDisplayId = son identifiant, rendu par VD_ATTACH ; écran public et « trusted »,
     * donc permis à toute appli). Si Android refuse, elle s'ouvre sur l'écran réel et la capture
     * automatique de l'assistant la range dans l'écran virtuel (~1,2 s).
     */
    private fun openNotif() {
        val e = notifQueue.current ?: return
        val item = e.payload
        notifQueue.dismissCurrent(SystemClock.elapsedRealtime())
        renderNotif()
        if (e.summary || item == null) return
        val pi = item.contentIntent ?: return
        if (!root.connected) {
            // Comme pour les tuiles : sans écran virtuel, l'appli s'ouvrirait sur l'écran réel, barres Android comprises.
            toast(NOT_READY)
            root.ensure(); return
        }
        val vd = if (pane.attached) pane.vdId else -1
        val sent = sendNotif(pi, vd) || (vd > 0 && sendNotif(pi, -1))
        if (!sent) { toast(tr("This notification can no longer be opened", "Cette notification ne peut plus être ouverte")); return }
        if (item.autoCancel) NotifHub.cancel(item.key)
        openIfClosed()
        if (PackagePolicy.allowedInPane(item.pkg)) showPane(true, item.pkg)
    }

    /**
     * POST /ouvrir du service média : lien YouTube DÉJÀ validé ([io.github.lebruntho.cockpit.media.MediaApi.youtubeLink]), ouvert
     * par un Intent explicite vers YouTube (ReVanced s'il est installé, sinon l'officiel), directement dans l'écran virtuel (jamais sur l'écran réel, jamais
     * par une ligne de commande). Marche en veille : la source d'écran ne change pas, la vidéo démarre sur le boîtier.
     */
    private fun openYoutubeLink(url: String, done: (Boolean) -> Unit) {
        val yt = AppCatalog.YOUTUBE.firstOrNull { packageManager.getLaunchIntentForPackage(it) != null }
            ?: run { Log.w(RootManager.TAG, "service média : YouTube absent"); done(false); return }
        if (!io.github.lebruntho.cockpit.media.MediaApi.youtubeLink(url) || !root.connected) { done(false); return }
        root.send("VD_INFO") { r ->
            val id = r.getOrNull()?.let { Regex("""\bid=(\d+)""").find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: -1
            if (id <= 0) { Log.w(RootManager.TAG, "service média : écran virtuel absent, lien non ouvert"); done(false); return@send }
            val ok = runCatching {
                val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(yt)
                    .addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i, ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle())
            }.onFailure { Log.w(RootManager.TAG, "service média : ouverture refusée ($it)") }.isSuccess
            if (ok) {
                Log.i(RootManager.TAG, "service média : lien YouTube ouvert dans l'écran virtuel $id")
                if (recents.touch(yt)) { saveRecents(); renderRecents() }
            }
            done(ok)
        }
    }

    private fun sendNotif(pi: PendingIntent, displayId: Int): Boolean = try {
        val o = ActivityOptions.makeBasic()
        // Android 14 : l'expéditeur (Cockpit, au premier plan) prête explicitement son droit d'ouvrir une activité.
        o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        if (displayId > 0) o.launchDisplayId = displayId
        pi.send(this, 0, null, null, null, null, o.toBundle())
        true
    } catch (e: PendingIntent.CanceledException) {
        false
    } catch (e: RuntimeException) {
        Log.w(RootManager.TAG, "ouverture de notification (écran $displayId)", e)
        false
    }

    /** Ouverture du dernier menu d'appui long ([appMenu]), pour le refermer s'il est né d'une bascule. */
    private var appMenuAt = 0L

    /**
     * L'écran Screenmate vient d'être quitté : un doigt posé au moment de la bascule ne sera jamais levé côté
     * Android (la Tesla cesse d'envoyer le tactile). On annule le geste en cours et on referme le menu d'appui
     * long s'il vient d'apparaître : sinon il attend, ouvert, au retour sur Cockpit.
     */
    private fun dropSwitchTouch(now: Long) {
        val t = SystemClock.uptimeMillis()
        val ev = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        runCatching { window.decorView.dispatchTouchEvent(ev) }
        ev.recycle()
        if (appMenuAt != 0L && now - appMenuAt < SWITCH_TOUCH_MS + 1000) {
            Log.i(RootManager.TAG, "menu d'appui long refermé (ouvert juste avant la bascule d'écran)")
            appMenuAt = 0L
            sheet.close()
        }
    }

    /** Message posé sur la zone Tesla quand il n'y a pas d'image à montrer. */
    private fun refreshNotice() {
        val msg = when {
            // Mots simples, jamais de jargon : le détail technique est dans les infos de contrôle.
            !root.connected -> tr("Cockpit is starting…", "Cockpit démarre…")
            source == null -> tr("Waiting for the Tesla image…", "Image Tesla en attente…")   // assistant là mais source pas encore lue : jamais d'écran noir muet
            source != Protocol.SOURCE_SOM -> null   // écran Tesla natif ou autre source : la sortie du Screenmate n'est pas affichée (noir)
            viewer.frameAgeMs > 2000 -> tr("Waiting for the Tesla image…", "Image Tesla en attente…")
            else -> null
        }
        val nv = if (msg == null) View.GONE else View.VISIBLE
        if (notice.visibility != nv) notice.visibility = nv
        if (msg != null && notice.text.toString() != msg) notice.text = msg
    }

    /** ⚠ orange dans l'en-tête, seulement si l'assistant root est déconnecté depuis plus de [HELPER_ALERT_MS] : ouvre les réglages avancés. */
    private fun syncHelperAlert() {
        if (!::alertButton.isInitialized) return
        val now = SystemClock.elapsedRealtime()
        if (root.connected) helperDownSince = 0L else if (helperDownSince == 0L) helperDownSince = now
        val show = helperDownSince != 0L && now - helperDownSince > HELPER_ALERT_MS
        val v = if (show) View.VISIBLE else View.GONE
        if (alertButton.visibility != v) alertButton.visibility = v
    }

    /** Infos de contrôle : jamais hors de l'arrêt (elles couvrent le panneau gauche Tesla, vitesse comprise). */
    private fun debugAllowed() = prefs.debugOverlay && (parkedConfirmed() || asleepStill())

    private fun syncDebugVisibility() {
        val v = if (debugAllowed()) View.VISIBLE else View.GONE
        if (debug.visibility != v) { debug.visibility = v; if (v == View.VISIBLE) refreshDebug() }
    }

    private fun refreshDebug() {
        debug.visibility = if (debugAllowed()) View.VISIBLE else View.GONE
        if (debug.visibility != View.VISIBLE) return
        val gap = viewer.maxGapMs; viewer.maxGapMs = 0f
        val age = viewer.frameAgeMs
        val dataAge = if (vehicleAt == 0L) "—" else "${SystemClock.elapsedRealtime() - vehicleAt} ms"
        debug.text = buildString {
            append("Cockpit ${BuildConfig.VERSION_NAME} · mode ${mode.label}\n")
            append("caméra : ${viewer.status} · %.1f i/s · %d images\n".format(fps, viewer.frames.get()))
            append("dernière image : ${if (age == Long.MAX_VALUE) "—" else "$age ms"} · écart max %.0f ms\n".format(gap))
            append("assistant : ${root.state.label}${root.lastError?.let { " ($it)" } ?: ""}\n")
            append("source ${Protocol.sourceName(source)} · rapport ${Protocol.gearName(gear)} · vitesse ${speed ?: "?"} · ${vspeed ?: "?"} m/s (lu il y a $dataAge)${car?.failed?.takeIf { it.isNotEmpty() }?.let { " · lecture en échec : ${it.joinToString()}" } ?: ""}\n")
            append(if (moving()) "en roulant" else "arrêt confirmé (P)").append('\n')
            append("gardien : battement ${lastBeat?.let { if (it < 0) "vivant sans image" else "$it ms" } ?: "aucun"}\n")
            append("clignotant : ${if (turn.lastOnAt == 0L) "jamais vu" else if (turn.active(SystemClock.elapsedRealtime())) "actif" else "éteint"}${if (turn.lastWasUnknown) " (illisible)" else ""}${if (turn.hidden) " · Cockpit effacé" else ""}${if (wakeHold) " · réveil en attente" else ""}\n")
            append("fenêtre Tesla : ${if (twPct < 0) "—" else "$twPct % des rangées"} · ${when (tw.seen) { null -> "pas de référence"; true -> "ouverte"; false -> "absente" }}\n")
            append("zone : ${if (showingPane) "appli ${paneApp ?: "?"}" else "tuiles"} · écran virtuel ${if (pane.attached) "branché ${pane.vdWidth}x${pane.vdHeight}" else "non branché"}")
            append('\n')
            append("notifications : ${if (!prefs.notifInCockpit) "désactivées" else if (NotifHub.listenerConnected) "écouteur connecté" else "écouteur non connecté"} · ${notifQueue.count} en attente/affichées\n")
            append("thème : ${prefs.themePref.label} → ${if (themeLogic.isDark(prefs.themePref)) "sombre" else "clair"} · Tesla ${themeLogic.teslaDark?.let { if (it) "sombre" else "clair" } ?: "?"}${if (themeLogic.live) "" else " (non lu)"} · Android ${themeReading?.androidNight ?: "?"} · lum. Tesla ${themeReading?.teslaBrightness ?: "?"} %\n")
            if (splitGuard.blocked) append("\nCarte à droite : glissement suspendu (mise en page Tesla non reconnue)")
            append("\nCarPlay : ${if (carPlayOn) "session active" else "arrêté"} · arrière-plan ${prefs.carPlayBackground ?: "jamais mis en service"}\n")
            append("médias : ${if (media.available) "lisibles" else "non lisibles (écouteur ?)"}" +
                " · en lecture=$boxPlaying (suivi ${if (mediaWatched) "direct" else "5 s"})\n")
            append("WEB Audio : ${webAudio?.let { io.github.lebruntho.cockpit.audio.WebAudio.encode(it) } ?: "inconnu"} · pastille Son=${soundHint.showing}")
        }
    }

    // ------------------------------------------------------------------ essai visuel (adb)

    /**
     * Montre un bandeau tel qu'il apparaîtrait, pour vérifier l'apparence sans appel ni notification réels.
     * Affichage seul : les boutons retombent sur les chemins normaux, qui ne trouvent aucun appel et ne font rien.
     */
    private fun demo(kind: String) {
        val now = SystemClock.elapsedRealtime()
        when (kind) {
            "notif" -> {
                val item = NotifItem("demo-$now", DEMO_PKG, "Messenger", tr("Demo", "Démo"), tr("Demo message: the banner takes two lines at most, with no picture.", "Message de démonstration : le bandeau tient sur deux lignes au plus, sans image."), null, null, false, message = true)
                notifQueue.post(item.key, item.pkg, item.label, item.title, item.text, item, now)
                renderNotif()
            }
            "toast" -> toast(tr("Short demo message", "Message bref de démonstration"))
        }
    }

    // ------------------------------------------------------------------ apparence jour / nuit

    /** Toutes les secondes, Cockpit devant : mode sombre de la Tesla (lecture seule, VHAL par l'assistant). */
    private fun pollTheme() {
        if (!root.connected || themeInFlight) return
        themeInFlight = true
        root.send("THEME") { r ->
            themeInFlight = false
            val t = r.getOrNull()?.let { ThemeLogic.parse(it) }
            if (t == null) { themeLogic.onReading(null); return@send }
            onThemeReading(t)
        }
    }

    private fun onThemeReading(t: ThemeReading) {
        // La luminosité de sortie du Screenmate n'est demandée qu'à l'ouverture des réglages : on la garde.
        themeReading = t.copy(mcuBrightness = t.mcuBrightness ?: themeReading?.mcuBrightness)
        themeAt = SystemClock.elapsedRealtime()
        if (themeLogic.onReading(t.dark)) {
            prefs.teslaDark = themeLogic.teslaDark
            Log.i(RootManager.TAG, "thème Tesla : ${if (themeLogic.teslaDark == true) "sombre" else "clair"}")
            applyTheme(animate = true)
            sheet.refresh()
        }
    }

    /** Thème effectif (réglage ⚙ + état Tesla) appliqué à tout Cockpit, en fondu de 180 ms. */
    private fun applyTheme(animate: Boolean) {
        themer.set(Palette.of(themeLogic.isDark(prefs.themePref)), animate && started)
    }

    private fun themeStatus(): String {
        val fresh = themeAt != 0L && SystemClock.elapsedRealtime() - themeAt < 5000 && themeLogic.live
        val dark = themeLogic.teslaDark
        fun name(d: Boolean) = if (d) "sombre" else "clair"
        return when (prefs.themePref) {
            ThemePref.CLAIR -> "Toujours clair, quel que soit le thème de la Tesla"
            ThemePref.SOMBRE -> "Toujours sombre, quel que soit le thème de la Tesla"
            ThemePref.TESLA -> when {
                fresh && dark != null -> "La Tesla est en thème ${name(dark)} : Cockpit suit"
                dark != null -> "Thème de la Tesla illisible pour l'instant : dernier état connu, ${name(dark)}"
                else -> "Thème de la Tesla jamais lu : sombre en attendant"
            }
        }
    }

    /** Thème des applis Android : déjà calé sur la Tesla par le Screenmate (mode nuit « custom_car ») ? */
    private fun androidThemeStatus(): String = when (themeReading?.androidFollowsCar) {
        true -> "Elles suivent la Tesla : le Screenmate règle le thème sombre d'Android d'après elle (réglage Screenmate « Thème du système : Auto »)"
        false -> "Thème fixe (« ${nightName(themeReading?.androidNight)} ») choisi dans les réglages Screenmate : elles ne suivent pas la Tesla"
        null -> "État inconnu (assistant root non connecté)"
    }

    private fun nightName(n: String?) = when (n) { "yes" -> tr("Dark", "Sombre"); "no" -> tr("Light", "Clair"); "auto" -> "Auto (heure)"; null -> "?"; else -> n }

    private fun brightnessStatus(): String {
        val t = themeReading
        val parts = listOfNotNull(
            t?.teslaBrightness?.let { "écran Tesla %.0f %%".format(it) },
            t?.mcuBrightness?.let { "sortie Screenmate $it/255" },
        )
        return "Réglée par le Screenmate lui-même (« Auto » : elle suit l'écran Tesla ; remise sur Auto à chaque démarrage)." +
            if (parts.isEmpty()) "" else "\n" + parts.joinToString(" · ").replaceFirstChar { it.uppercase() }
    }

    /** Toutes les couleurs de l'écran principal (les éléments dynamiques se repeignent eux-mêmes). */
    private fun paintAll(p: Palette) {
        column.setBackgroundColor(p.bg)
        statusBand.paint(p)
        stripFill.setColor(p.strip); stripLine.setColor(p.line)
        tiles.setBackgroundColor(p.bg)
        drawer.setBackgroundColor(p.bg)
        for (t in tileLooks) t(p)
        soundRowState = -1; syncSoundRow()
        syncHeader()   // cases de l'en-tête et récents (surlignage selon ce qui est affiché)
        alertButton.paint(p); alertButton.image.tint(p.orange)
        soundButton.paint(p, p.orange); soundButton.tintContent(0xFF1E1E1F.toInt())   // texte sombre : le blanc sur orange se lit mal
        stripSep.setBackgroundColor(p.line)
        resumeBg.paint(p.card, p.cardPressed)
        resumeTitle.setTextColor(p.text); resumeSub.setTextColor(p.text2)
        resumePlayBg.setColor(p.cardPressed); resumePlay.paint(p); resumePrev.paint(p); resumeNext.paint(p)
        banner.paint(p)
        drawerTitle.setTextColor(p.text); drawerBack.paint(p); drawerAndroid?.apply { paint(p, base = p.bg, stroke = p.line); tintContent(p.text2) }
        if (::drawerAdapter.isInitialized) drawerAdapter.notifyDataSetChanged()
    }

    // ------------------------------------------------------------------ interface

    private val tileLooks = ArrayList<(Palette) -> Unit>()
    private val stripFill = GradientDrawable()
    private val stripLine = GradientDrawable()
    private lateinit var stripSep: View
    private lateinit var drawerBack: HeadButton
    private lateinit var drawerTitle: TextView

    private fun buildUi() {
        // Pas de fond ici : le noir vient du fond de la fenêtre (style « Cockpit »). Un second fond plein écran était
        // peint puis percé par l'image Tesla à chaque redessin.
        val rootView = FrameLayout(this)

        // Image Tesla : 1920×1200 exactement, calée en haut à gauche, jamais mise à l'échelle.
        surface = SurfaceView(this)
        rootView.addView(surface, FrameLayout.LayoutParams(Prefs.TESLA_W, Prefs.TESLA_H))

        notice = text(17f, Fonts.regular, lines = 3).apply {
            gravity = Gravity.CENTER; setTextColor(0xFF8A8F9C.toInt()); visibility = View.GONE; setLineSpacing(6f, 1f)
        }
        rootView.addView(notice, FrameLayout.LayoutParams(700, 200).apply { leftMargin = 20; topMargin = 500 })

        panel = FrameLayout(this)
        // Coins droits depuis le 08/12/2026 : le panneau monte jusqu'en haut de l'écran (bande d'état redessinée) ; des
        // coins hauts arrondis y laisseraient voir deux pointes de carte Tesla.
        statusBand = StatusBand(this).apply { onTesla = { backToTesla() } }
        panel.addView(statusBand, FrameLayout.LayoutParams(-1, maxOf(prefs.mapRect.top, 0)))
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        strip = buildStrip()
        column.addView(strip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, prefs.stripHeight))
        content = FrameLayout(this)
        pane = AppPane(this, root).apply {
            dpi = prefs.dpiFor(paneApp)
            // L'assistant coupe la capture automatique si la connexion de l'écran virtuel tombe : on la
            // réactive à chaque branchement.
            // Branchement (ou redimensionnement) : les cadres vidéo ont pu bouger, relevé aussitôt.
            onAttached = { this@MainActivity.root.send("VD_ADOPT 1") }
            onTouchUp = { checkOrientationSoon() }
        }
        // Taille EXACTE en multiples de 16, centrée : voir [CarPlayRes] (pas de redimensionnement de la vidéo CarPlay).
        appZone().let { (zw, zh) -> content.addView(pane, FrameLayout.LayoutParams(zw, zh, Gravity.CENTER)) }
        tiles = buildHome()   // fond opaque : recouvre la zone d'applis sans l'éteindre
        drawer = buildDrawer()
        // Tuiles et tiroir consomment TOUS les doigts (entre les tuiles, marges…) : rien ne doit
        // atteindre l'appli cachée dessous.
        tiles.isClickable = true
        drawer.isClickable = true
        content.addView(tiles, FrameLayout.LayoutParams(-1, -1))
        content.addView(drawer, FrameLayout.LayoutParams(-1, -1))
        drawer.visibility = View.GONE
        // Bandeau de notification : en haut de la zone d'applis, au-dessus de tout le reste de la zone.
        banner = NotifBanner(this).apply {
            onOpen = { openNotif() }
            onDismiss = { notifQueue.dismissCurrent(SystemClock.elapsedRealtime()); renderNotif() }
        }
        content.clipChildren = false
        content.addView(banner, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { setMargins(BANNER_SIDE, BANNER_TOP, BANNER_SIDE, 0) })
        column.addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
        panel.addView(column, FrameLayout.LayoutParams(-1, -1).apply { topMargin = maxOf(prefs.mapRect.top, 0) })
        // Réglages et confirmations : panneaux maison DANS le panneau de Cockpit (jamais sur le panneau gauche Tesla).
        sheet = SheetHost(this, themer).apply {
            onOpened = { sheetOpen = true; settingsShowing = false; syncPanelSize(); syncFocus() }
            onClosed = { sheetOpen = false; settingsShowing = false; syncPanelSize(); syncFocus(); immersive(); syncHeader() }
        }
        panel.addView(sheet, FrameLayout.LayoutParams(-1, -1).apply { topMargin = maxOf(prefs.mapRect.top, 0) })
        rootView.addView(panel)
        // Repli automatique : un doigt posé sur l'icône voiture ou sur une appli de la barre du bas Tesla ouvre une
        // fenêtre Tesla sur la zone de la carte ; Cockpit se range pour la laisser voir (si Android reçoit bien ce doigt).
        rootView.setOnTouchListener { _, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) onTeslaBarTouch(e.x, e.y)
            false
        }

        snack = Snack(this, themer)
        rootView.addView(snack, FrameLayout.LayoutParams(1100, SNACK_H))

        debug = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFF7CFC9A.toInt())
            setBackgroundColor(0xB0000000.toInt())
            setPadding(12, 8, 12, 8)
        }
        rootView.addView(debug, FrameLayout.LayoutParams(716, -2).apply { leftMargin = 12; topMargin = 70 })

        setContentView(rootView)
        themer.on { paintAll(it) }
        AppCatalog.cached?.let { onCatalog(it) }
    }

    /**
     * En-tête de 64 px ([Prefs.stripHeight]), dans le prolongement du panneau (même fond, filet en dessous, comme
     * l'en-tête d'un panneau Tesla ouvert sur la carte) : ⊞ accueil, ‹ retour (appli affichée), séparateur,
     * applis récentes (5 au plus), puis à droite ⚠ (assistant en panne seulement), Passager (vidéo masquée),
     * ⤢ / ⤡ (agrandir : Plein écran) et ⚙ (accueil seulement). Cases de 72 × 64 au moins.
     */
    private fun buildStrip(): LinearLayout {
        val s = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 0, 8, 0)
            background = android.graphics.drawable.LayerDrawable(arrayOf(stripFill, stripLine)).apply {
                setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL); setLayerHeight(1, 1)
            }
        }
        val lp = { LinearLayout.LayoutParams(HEAD_W, ViewGroup.LayoutParams.MATCH_PARENT) }
        homeButton = HeadButton(this, R.drawable.ic_home, 38).apply {
            setOnClickListener { sheet.close(); goHome() }   // ⊞ referme aussi les réglages
        }
        s.addView(homeButton, lp())
        backButton = HeadButton(this, R.drawable.ic_back, 38).apply { setOnClickListener { paneBack() }; visibility = View.GONE }
        s.addView(backButton, lp())
        stripSep = View(this)
        s.addView(stripSep, LinearLayout.LayoutParams(1, 28).apply { setMargins(8, 0, 8, 0) })
        recentBox = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        s.addView(recentBox, LinearLayout.LayoutParams(-2, ViewGroup.LayoutParams.MATCH_PARENT))
        s.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        // Côté droit de l'en-tête = témoins d'état (⚠ aujourd'hui ; place logique d'un futur témoin « WEB Audio »), avant ⚙.
        alertButton = HeadButton(this, R.drawable.ic_warning, 34).apply {
            visibility = View.GONE
            setOnClickListener { showSettings(tab = 3) }
        }
        s.addView(alertButton, lp())
        // Pastille « Son » : un média du boîtier joue mais rien n'écoute le WEB Audio (appli iPhone non connectée).
        soundButton = PillButton(this, tr("Sound", "Son"), 16f).withIcon(R.drawable.ic_sound, 24).apply {
            visibility = View.GONE
            pressScale()
            setOnClickListener { showSoundHelp() }
        }
        s.addView(soundButton, LinearLayout.LayoutParams(-2, 52).apply { setMargins(6, 0, 6, 0) })
        gearButton = HeadButton(this, R.drawable.ic_gear, 36).apply {
            setOnClickListener { if (settingsShowing) sheet.close() else showSettings() }
        }
        s.addView(gearButton, lp())
        return s
    }

    /** Accueil (tuiles ou tiroir) affiché, Cockpit ouvert et devant. */
    private fun homeVisible() = started && mode != Mode.TESLA && !showingPane && drawer.visibility != View.VISIBLE

    /** Ce que montre l'en-tête selon l'état : ‹ et ⤢ avec une appli, ⚙ sur l'accueil, ⤡ en Plein écran, surlignages. */
    private fun syncHeader() {
        if (!::gearButton.isInitialized) return
        val p = themer.p
        fun vis(v: View, show: Boolean) { val x = if (show) View.VISIBLE else View.GONE; if (v.visibility != x) v.visibility = x }
        vis(backButton, showingPane)
        vis(gearButton, !showingPane)
        homeButton.paint(p, on = !showingPane && !settingsShowing)
        backButton.paint(p, on = false)
        gearButton.paint(p, on = settingsShowing)
        renderRecents()
    }

    private fun saveRecents() { prefs.recents = recents.encode() }

    /** Récents de l'en-tête : reconstruits seulement quand la liste change ; l'appli affichée est surlignée. */
    private fun renderRecents() {
        if (!::recentBox.isInitialized) return
        val items = recents.items
        if (items != recentShown) {
            recentShown = items
            recentBox.removeAllViews(); recentButtons.clear()
            for (pkg in items) {
                val b = HeadButton(this, 0, 52).apply {
                    setIcon(appIcon(pkg))
                    setOnClickListener { openRecent(pkg) }
                    setOnLongClickListener { closeAppSheet(pkg); true }
                }
                recentButtons += pkg to b
                recentBox.addView(b, LinearLayout.LayoutParams(HEAD_W, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
        val p = themer.p
        // Filet après ⌂ : seulement s'il sépare quelque chose (retour, applis récentes).
        val sep = if (showingPane || recentButtons.isNotEmpty()) View.VISIBLE else View.INVISIBLE
        if (stripSep.visibility != sep) stripSep.visibility = sep
        for ((pkg, b) in recentButtons) b.paint(p, on = showingPane && pkg == paneApp)
        renderBadges()
    }

    /** Récent touché : bascule directement vers l'appli (sans passer par l'accueil). */
    private fun openRecent(pkg: String) {
        if (pkg == AppCatalog.CARPLAY) { showCarPlayScreen(); return }
        val app = AppCatalog.find(this, pkg)
        if (app == null) {
            if (recents.remove(pkg)) { saveRecents(); renderRecents() }
            toast(tr("App not found", "Appli introuvable")); return
        }
        launchApp(app.component)
    }

    /** Appui long sur un récent (ou réglages › Avancé) : fermer l'appli. CarPlay n'est que rangé (sa session reste). */
    private fun closeAppSheet(pkg: String) {
        val name = appLabel(pkg) ?: pkg
        val carPlay = pkg == AppCatalog.CARPLAY
        sheet.open(sheetWidth(760)) {
            header(name)
            if (carPlay) message(tr("CarPlay stays connected in the background.", "CarPlay reste connecté en arrière-plan."))
            val cancel = PillButton(this@MainActivity, tr("Cancel", "Annuler")).apply { setOnClickListener { sheet.close() } }
            val go = PillButton(this@MainActivity, if (carPlay) tr("Put away", "Ranger") else tr("Close", "Fermer")).apply {
                setOnClickListener { sheet.close(); closeApp(pkg) }
            }
            on { p -> cancel.paint(p); go.paint(p, p.accent) }
            buttons(cancel, go)
        }
    }

    private fun closeApp(pkg: String) {
        if (recents.remove(pkg)) { saveRecents(); renderRecents() }
        // Fermer l'écran CarPlay arrêterait sa session : on le range seulement.
        if (pkg == AppCatalog.CARPLAY) { if (paneApp == pkg) goHome(); toast(tr("CarPlay stays connected", "CarPlay reste connecté")); return }
        if (!root.connected) { toast(NOT_READY); root.ensure(); return }
        root.send("VD_CLOSE $pkg") { r ->
            logErr("VD_CLOSE", r)
            if (paneApp == pkg) goHome()
        }
    }

    /** Icône d'une appli (copie : une même image ne se partage pas entre deux vues). */
    private fun appIcon(pkg: String): android.graphics.drawable.Drawable? {
        val d = iconCache.getOrPut(pkg) {
            AppCatalog.cached?.firstOrNull { it.component.packageName == pkg }?.icon
                ?: runCatching { AppCatalog.iconOf(packageManager, pkg) }.getOrNull()
        }
        return d?.constantState?.newDrawable(resources)?.mutate() ?: d
    }

    private fun appLabel(pkg: String): String? = labelCache.getOrPut(pkg) {
        runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
    }

    // ------------------------------------------------------------------ accueil

    /** Accueil : carte « Reprendre » (s'il y a un média), puis grille 4 × 2 d'icônes sans fond, centrée. */
    private fun buildHome(): LinearLayout {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, HOME_PAD_T, 32, HOME_PAD_B); clipChildren = false; clipToPadding = false }
        resumeCard = buildResumeCard()
        // Lecteur du boîtier en tête : ce qu'on vient faire ici neuf fois sur dix (pause, suivant, rouvrir le podcast).
        col.addView(resumeCard, LinearLayout.LayoutParams(4 * CELL_W, RESUME_H).apply { bottomMargin = RESUME_GAP; gravity = Gravity.CENTER_HORIZONTAL })
        grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.TOP; clipChildren = false }
        col.addView(grid, LinearLayout.LayoutParams(4 * CELL_W, 0, 1f).apply { gravity = Gravity.CENTER_HORIZONTAL })
        // État du son, toujours au même endroit : « sur l'iPhone » quand l'appli iPhone écoute, sinon quoi faire.
        soundDot = View(this).apply { background = soundDotBg }
        soundLine = text(20f, Fonts.medium)
        soundRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(8, 0, 8, 0)
            isClickable = true; setOnClickListener { showSoundHelp() }
            addView(soundDot, LinearLayout.LayoutParams(14, 14).apply { rightMargin = 14 })
            addView(soundLine, LinearLayout.LayoutParams(0, -2, 1f))
        }
        col.addView(soundRow, LinearLayout.LayoutParams(4 * CELL_W, SOUND_ROW_H).apply { gravity = Gravity.CENTER_HORIZONTAL })
        rebuildGrid()
        syncSoundRow()
        return col
    }

    private lateinit var soundRow: LinearLayout
    private lateinit var soundDot: View
    private lateinit var soundLine: TextView
    private val soundDotBg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    /** Dernier état peint de la ligne « Son » (rien n'est retouché s'il ne change pas). */
    private var soundRowState = -1

    /** Ligne « Son » de l'accueil : l'appli iPhone écoute le boîtier (port 8888) ou non. État inconnu = rien d'affirmé. */
    private fun syncSoundRow() {
        if (!::soundRow.isInitialized) return
        val st = webAudio
        val state = when { st == null -> 0; st.page -> 2; else -> 1 }
        if (state == soundRowState) return
        soundRowState = state
        val p = themer.p
        soundLine.text = when (state) { 2 -> tr("Sound on the iPhone", "Son sur l'iPhone"); 1 -> tr("No sound: open $SOUND_APP on the iPhone", "Pas de son : ouvre $SOUND_APP sur l'iPhone"); else -> tr("Sound: unknown", "Son : état inconnu") }
        soundLine.setTextColor(if (state == 2) p.text2 else if (state == 1) p.text else p.text3)
        soundDotBg.setColor(when (state) { 2 -> p.green; 1 -> p.orange; else -> p.text3 })
    }

    /**
     * Carte « Reprendre » = mini-lecteur du boîtier : vignette (ou icône de l'appli), titre, « Appli · chaîne », puis
     * ⏮ ⏯ ⏭ (gros boutons de 72 px, utilisables en roulant). Toucher la carte = ouvrir l'appli. Avec WEB Audio, la
     * carte média Tesla ne montre pas ce que joue le boîtier : c'est ici qu'on le voit et qu'on le pilote.
     */
    private fun buildResumeCard(): LinearLayout {
        resumeArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 8f) }
            }
            clipToOutline = true
        }
        resumeTitle = text(28f, Fonts.semibold)
        resumeSub = text(20f, Fonts.regular)
        resumePrev = HeadButton(this, R.drawable.ic_prev, 44).apply { setOnClickListener { skipResume(next = false) } }
        resumePlay = HeadButton(this, R.drawable.ic_play, 48).apply {
            background = resumePlayBg
            setOnClickListener { toggleResume() }
        }
        resumeNext = HeadButton(this, R.drawable.ic_next, 44).apply { setOnClickListener { skipResume(next = true) } }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
            addView(resumeTitle, LinearLayout.LayoutParams(-1, -2))
            addView(resumeSub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6 })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 16, 20, 16); background = resumeBg.drawable
            isClickable = true; setOnClickListener { openResume() }
            pressScale(4 * CELL_W)
            visibility = View.GONE
            addView(resumeArt, LinearLayout.LayoutParams(124, 124).apply { rightMargin = 24 })
            addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            addView(resumePrev, LinearLayout.LayoutParams(108, 108).apply { leftMargin = 16 })
            addView(resumePlay, LinearLayout.LayoutParams(112, 112).apply { leftMargin = 8; rightMargin = 8 })
            addView(resumeNext, LinearLayout.LayoutParams(108, 108))
        }
    }

    /** Suivi en direct des sessions média (lecture, pause, titre) ; sans droit d'écouteur, sondage de repli (5 s). */
    private fun watchMedia() {
        if (mediaWatched) return
        mediaWatched = media.watch(ui) { ui.removeCallbacks(mediaPump); ui.postDelayed(mediaPump, 150) }
    }

    /** Sessions changées (ou relevé de repli) : témoin de la barre, carte de l'accueil, pastille « Son ». */
    private fun onMediaChanged() {
        if (standbyOn) { mediaDirty = true; return }   // relu au réveil
        val playing = runCatching { MiniPlayer.anyPlaying(media.playing()) }.getOrDefault(false)
        if (playing != boxPlaying) {
            boxPlaying = playing
            // Plus rien ne joue : la pastille tombe tout de suite ; un média qui démarre déclenche un relevé WEB Audio.
            if (!playing) { if (soundHint.reset()) syncSoundHint() } else pollWebAudio()
        }
        // Toujours relire, même accueil caché : sinon le « dernier média » n'était mémorisé que si l'accueil était
        // visible pendant la lecture (YouTube ouvert dans le panneau → la carte restait sur une vieille vidéo, 17/12).
        refreshResume()
    }

    /**
     * Relevé « WEB_AUDIO » de l'assistant (lecture seule), toutes les 5 s au plus et seulement si utile : Cockpit
     * devant ou un média du boîtier qui joue ([io.github.lebruntho.cockpit.audio.SoundHint.shouldPoll]).
     */
    private fun pollWebAudio() {
        if (!root.connected || webAudioInFlight) return
        if (!io.github.lebruntho.cockpit.audio.SoundHint.shouldPoll(started && mode != Mode.TESLA, boxPlaying)) return
        webAudioInFlight = true
        root.send("WEB_AUDIO") { r ->
            webAudioInFlight = false
            webAudio = io.github.lebruntho.cockpit.audio.WebAudio.decode(r.getOrNull())
            if (soundHint.update(webAudio, boxPlaying, teslaAudioConnected())) syncSoundHint()
            syncSoundRow()
        }
    }

    /** Pastille « Son » de l'en-tête et teinte du témoin de la barre, d'après [soundHint]. */
    private fun syncSoundHint() {
        if (!::soundButton.isInitialized) return
        val v = if (soundHint.showing) View.VISIBLE else View.GONE
        if (soundButton.visibility != v) soundButton.visibility = v
        Log.i(RootManager.TAG, "WEB Audio : ${webAudio?.let { io.github.lebruntho.cockpit.audio.WebAudio.encode(it) } ?: "inconnu"}, pastille Son=${soundHint.showing}")
    }

    /**
     * Pastille « Son » touchée : le son du boîtier part vers l'iPhone (WEB Audio du fabricant, port 8888) par l'appli
     * iPhone [SOUND_APP] ; une phrase courte, lisible même en roulant. Aucune action sur la Tesla ni sur l'iPhone.
     */
    private fun showSoundHelp() = toast(SOUND_HELP)

    /**
     * Relit les sessions média (accueil affiché : toutes les secondes, et à chaque changement) ; aucune session
     * lisible ni mémorisée = pas de carte.
     */
    private fun refreshResume() {
        if (!::resumeCard.isInitialized) return
        // Lecture des sessions HORS du fil principal (plusieurs appels au système par session) ; une seule à la fois,
        // une demande arrivée entre-temps en relance une à la fin ([LatestOnly], testé).
        if (!resumeReads.request()) return
        val posted = runCatching {
            mediaReader.execute {
                val live = runCatching { media.candidates() }.getOrDefault(emptyList())
                ui.post {
                    val again = resumeReads.done()
                    if (!isDestroyed) applyResume(live)
                    if (again && !isDestroyed) refreshResume()
                }
            }
        }.isSuccess
        if (!posted) resumeReads.done()
    }
    private val resumeReads = io.github.lebruntho.cockpit.call.LatestOnly()
    private val mediaReader = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "sessions-media").apply { isDaemon = true } }

    /** Carte « Reprendre » d'après les sessions lues par [refreshResume] (fil principal). */
    private fun applyResume(live: List<Pair<io.github.lebruntho.cockpit.home.MediaCandidate, Bitmap?>>) {
        val card = ResumePick.pick(live.map { it.first }, prefs.lastMedia, { AppCatalog.find(this, it) != null })
        val art = card?.let { c -> live.firstOrNull { it.first.pkg == c.pkg }?.second }
        if (MiniPlayer.shouldRemember(card, prefs.lastMedia)) prefs.lastMedia = card
        // Une seule tentative par média (savedArt) : un fichier impossible à écrire n'est pas réessayé chaque seconde.
        if (card != null && card.live && art != null && prefs.lastMediaArt != card.key && savedArt?.first != card.key) rememberArt(card.key, art)
        resume = card
        if (card == null) { if (resumeCard.visibility != View.GONE) { resumeCard.visibility = View.GONE; syncPanelSize() }; return }
        if (resumeTitle.text.toString() != card.title) resumeTitle.text = card.title
        // Carte d'un média mémorisé : où la reprise se fera (« reprise à 12:34 »), quand on le sait.
        val at = if (card.live) null else io.github.lebruntho.cockpit.media.ResumeLink.resumeLabel(prefs.resumePoint, card.key)
        val sub = listOfNotNull(appLabel(card.pkg), card.subtitle, at).joinToString(" · ")
        if (resumeSub.text.toString() != sub) resumeSub.text = sub
        val shown = art ?: if (!card.live) savedArtFor(card.key) else null
        // Clé = média affiché, pas l'objet image (neuf à chaque relecture) : la vignette n'est reposée qu'au changement.
        val key: Any = Triple(card.pkg, card.title, shown != null)
        if (key != resumeArtKey) {
            resumeArtKey = key
            if (shown != null) resumeArt.setImageBitmap(shown) else resumeArt.setImageDrawable(appIcon(card.pkg))
        }
        val b = MiniPlayer.buttons(card)
        if (resumeShowsPause != b.showPause) {
            resumeShowsPause = b.showPause
            resumePlay.image.setImageResource(if (b.showPause) R.drawable.ic_pause else R.drawable.ic_play)
            resumePlay.paint(themer.p)
        }
        for ((v, on) in listOf(resumePrev to b.prev, resumeNext to b.next)) if (v.isEnabled != on) {
            v.isEnabled = on; v.alpha = if (on) 1f else 0.3f
        }
        if (resumeCard.visibility != View.VISIBLE) { resumeCard.visibility = View.VISIBLE; resumeCard.fadeIn(dy = 8f); syncPanelSize() }
    }


    /** Vignette du média en cours gardée dans files/reprendre.png (176 px, hors du fil principal) pour la carte d'après. */
    private fun rememberArt(key: String, art: android.graphics.Bitmap) {
        val small = runCatching {
            val side = minOf(art.width, art.height).coerceAtLeast(1)
            val sq = android.graphics.Bitmap.createBitmap(art, (art.width - side) / 2, (art.height - side) / 2, side, side)
            android.graphics.Bitmap.createScaledBitmap(sq, ART_PX, ART_PX, true)
        }.getOrNull()
        savedArt = key to small
        if (small == null) return   // la clé n'est enregistrée qu'avec une image : jamais la vignette d'un autre média
        prefs.lastMediaArt = key
        // Écritures dans l'ordre (un seul fil) : le fichier finit toujours sur le DERNIER média ; en échec, la clé est
        // retirée pour qu'un fichier resté sur un média précédent ne soit pas montré sous ce titre.
        artWriter.execute {
            runCatching {
                val f = java.io.File(filesDir, ART_FILE); val tmp = java.io.File(filesDir, "$ART_FILE.tmp")
                tmp.outputStream().use { small.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                if (!tmp.renameTo(f)) { tmp.delete(); error("renommage impossible") }
            }.onFailure {
                Log.w(RootManager.TAG, "vignette du dernier média non gardée", it)
                ui.post { if (prefs.lastMediaArt == key) prefs.lastMediaArt = null }
            }
        }
    }
    private val artWriter = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "vignette-reprendre").apply { isDaemon = true } }

    /** Vignette mémorisée pour [key] (null si aucune ou pour un autre média). Lue du fichier une seule fois. */
    private fun savedArtFor(key: String): android.graphics.Bitmap? {
        if (prefs.lastMediaArt != key) return null
        savedArt?.let { if (it.first == key) return it.second }
        val bmp = runCatching { android.graphics.BitmapFactory.decodeFile(java.io.File(filesDir, ART_FILE).path) }.getOrNull()
        savedArt = key to bmp
        return bmp
    }

    /**
     * ⏯ de la carte : sur la session si elle existe ; sinon l'appli est relancée dans la zone puis la lecture demandée
     * (à sa session si elle l'a recréée, sinon touche « lecture » dans l'écran virtuel).
     */
    private fun toggleResume() {
        val c = resume ?: return
        if (c.live) {
            if (c.playing) media.pause(c.pkg) else media.play(c.pkg)
            ui.postDelayed({ refreshResume() }, 400)
            return
        }
        if (resumeYoutube(c)) return
        val app = AppCatalog.find(this, c.pkg) ?: return
        launchApp(app.component)
        ui.postDelayed({
            if (media.has(c.pkg)) media.play(c.pkg)
            else if (root.connected && paneApp == c.pkg) root.send("VD_KEY 126") { logErr("VD_KEY 126", it) }
        }, 2000)
    }

    /** ⏮ / ⏭ de la carte (session vivante qui les annonce seulement : sinon le bouton est grisé). */
    private fun skipResume(next: Boolean) {
        val c = resume ?: return
        if (!c.live) return
        if (next) media.next(c.pkg) else media.previous(c.pkg)
        ui.postDelayed({ refreshResume() }, 400)
    }

    private fun openResume() {
        val c = resume ?: return
        if (!c.live && resumeYoutube(c)) return
        AppCatalog.find(this, c.pkg)?.let { launchApp(it.component) }
    }

    /**
     * Carte YouTube mémorisée (plus de session : boîtier redémarré) : la vidéo est rouverte à l'endroit quitté (moins
     * 5 s), ou, sans identifiant connu, la recherche de son titre ([io.github.lebruntho.cockpit.media.ResumeLink]). Même chemin
     * que POST /ouvrir du service média ([openYoutubeLink], lien validé de la même façon). Écran virtuel pas encore né :
     * YouTube est lancé normalement (il le fait naître), puis le lien est rouvert. Faux : pas une carte YouTube.
     */
    private fun resumeYoutube(c: ResumeCard): Boolean {
        val pkg = c.pkg
        if (c.live || pkg !in AppCatalog.YOUTUBE) return false
        val app = AppCatalog.find(this, pkg) ?: return false
        val url = io.github.lebruntho.cockpit.media.ResumeLink.resumeUrl(c.key, c.title, c.subtitle, prefs.resumePoint) ?: return false
        if (!root.connected) { toast(NOT_READY); root.ensure(); return true }
        Log.i(RootManager.TAG, "reprendre : $url")
        showDrawer(false)
        openIfClosed()
        syncPaneDpi(pkg)
        showPane(true, pkg)
        val gen = paneGen
        openYoutubeLink(url) { ok ->
            if (ok || isDestroyed || gen != paneGen) return@openYoutubeLink
            launchApp(app.component)
            ui.postDelayed({ if (showingPane && paneApp == pkg) openYoutubeLink(url) { ok2 -> if (!ok2) Log.w(RootManager.TAG, "reprendre : lien non ouvert") } }, 1500)
        }
        return true
    }

    /**
     * Grille de l'accueil d'après les épingles ([HomePins], 7 au plus) puis « Toutes » : cases 279 × 200 SANS fond
     * (fond seulement pendant l'appui), icône 112, nom dessous, pastille rouge de non-lus en haut à droite de l'icône.
     * L'ordre ne change jamais tout seul.
     */
    private fun rebuildGrid() {
        grid.removeAllViews(); appTiles.clear(); tileLooks.clear()
        data class T(val label: String?, val pkgs: List<String>, val glyph: Int, val action: () -> Unit)
        val defs = pins.mapNotNull { pin ->
            val pkgs = HomePins.alternatives(pin).filter { PackagePolicy.allowedInPane(it) }
            when {
                pkgs.isEmpty() -> null
                pkgs.contains(AppCatalog.CARPLAY) -> T("CarPlay", listOf(AppCatalog.CARPLAY), 0, { showCarPlayScreen() })
                else -> T(PIN_LABELS[pin], pkgs, 0, { openPackage(pkgs) })
            }
        } + listOfNotNull(
            // Dossier « Jeux » : seulement s'il y a au moins un jeu ou un émulateur installé.
            if (drawerGames.isNotEmpty()) T(tr("Games", "Jeux"), emptyList(), R.drawable.ic_gamepad, { showDrawer(true, folder = true) }) else null,
            T(tr("All apps", "Toutes"), emptyList(), R.drawable.ic_grid, { showDrawer(true) }),
        )
        // Les deux premières épingles (YouTube et CarPlay par défaut) en grand : c'est pour elles qu'on vient ici.
        // Les autres, et « Toutes », en dessous par rangées de 5. Tout est calé à gauche, sur les mêmes marges.
        fun makeTile(d: T, big: Boolean): View {
            val iconPx = if (big) 148 else 96
            val surface = Surface(if (big) 28f else 20f)
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                background = surface.drawable
                pressScale()
                setOnClickListener { d.action() }
            }
            val icon = ImageView(this)
            val glyphBg = GradientDrawable().apply { cornerRadius = if (big) 34f else 24f }
            val glyph = icon(if (d.glyph != 0) d.glyph else R.drawable.ic_download).apply {
                visibility = if (d.glyph != 0) View.VISIBLE else View.GONE
                val pad = iconPx / 4
                if (d.glyph != 0) { background = glyphBg; setPadding(pad, pad, pad, pad) }
            }
            val badge = Badge(this, 12f)
            val box = FrameLayout(this).apply {
                clipChildren = false
                addView(icon, FrameLayout.LayoutParams(iconPx, iconPx, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
                addView(glyph, FrameLayout.LayoutParams(iconPx, iconPx, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
                addView(badge, FrameLayout.LayoutParams(32, 32, Gravity.TOP or Gravity.END))
            }
            tile.addView(box, LinearLayout.LayoutParams(iconPx + 24, iconPx + 12))
            val fallback = d.pkgs.firstOrNull()?.let { appLabel(it) } ?: d.pkgs.firstOrNull() ?: ""
            val label = text(if (big) 30f else 19f, if (big) Fonts.semibold else Fonts.medium).apply { text = d.label ?: fallback; gravity = Gravity.CENTER }
            tile.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (big) 16 else 10 })
            val missingLabel = text(14f, Fonts.regular).apply {
                text = tr("not installed", "non installée"); gravity = Gravity.CENTER; visibility = View.GONE
            }
            tile.addView(missingLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 2 })
            if (d.pkgs.isNotEmpty()) {
                appTiles.add(Tile(d.pkgs, icon, glyph, label, d.label != null, missingLabel, tile, badge))
                tile.setOnLongClickListener { appMenu(d.pkgs.first(), d.label ?: fallback, fromDrawer = false); true }
            }
            tileLooks += { p ->
                // Grande tuile : carte pleine (cible évidente) ; petite : transparente, fond au toucher seulement.
                surface.paint(if (big) p.card else 0, p.cardPressed)
                label.setTextColor(p.text); missingLabel.setTextColor(p.text3)
                glyph.tint(if (d.glyph != 0) p.icon else p.text3)
                glyphBg.setColor(p.card)
                badge.paint(p)
            }
            return tile
        }
        val bigRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START; clipChildren = false }
        defs.take(2).forEachIndexed { i, d ->
            bigRow.addView(makeTile(d, big = true), LinearLayout.LayoutParams(BIG_W, BIG_H).apply { if (i == 0) rightMargin = BIG_GAP })
        }
        grid.addView(bigRow, LinearLayout.LayoutParams(-1, BIG_H).apply { bottomMargin = 20 })
        defs.drop(2).chunked(SMALL_PER_ROW).forEach { rowDefs ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START; clipChildren = false }
            rowDefs.forEach { d -> row.addView(makeTile(d, big = false), LinearLayout.LayoutParams(SMALL_W, SMALL_H)) }
            grid.addView(row, LinearLayout.LayoutParams(-1, SMALL_H))
        }
        val p = themer.p
        for (t in tileLooks) t(p)
        AppCatalog.cached?.let { applyCatalogToTiles(it) }
        syncTileDim()   // tuiles neuves : voile « son seul » reposé
        renderBadges()
        syncPanelSize()   // nombre de rangées changé
    }

    /** Catalogue (re)chargé hors du fil principal : icônes et état « non installée » des tuiles, tiroir trié. */
    private var catalogShown: List<AppCatalog.App>? = null
    private fun onCatalog(apps: List<AppCatalog.App>) {
        if (apps === catalogShown) return   // rien de nouveau : on ne reconstruit rien
        catalogShown = apps
        iconCache.clear()
        applyCatalogToTiles(apps)
        val hidden = hiddenApps(apps)
        val kept = apps.filter { it.component.packageName !in hidden }
        val hadGames = drawerGames.isNotEmpty()
        drawerAll = kept.filter { !it.game }
        drawerGames = kept.filter { it.game }
        if (drawerFolder && drawerGames.isEmpty()) { drawerFolder = false; drawerTitle.text = tr("All apps", "Toutes"); drawerAndroid?.visibility = View.VISIBLE }
        val shown = if (drawerFolder) drawerGames else drawerAll
        if (shown != drawerApps) { drawerApps = shown; drawerAdapter.notifyDataSetChanged(); syncPanelSize() }
        if (hadGames != drawerGames.isNotEmpty()) rebuildGrid()   // la tuile « Jeux » apparaît ou disparaît
        // Une appli récente désinstallée sort de l'en-tête.
        val installed = apps.map { it.component.packageName }.toSet()
        if (apps.isNotEmpty() && recents.retain { it in installed || it == AppCatalog.CARPLAY }) { saveRecents(); renderRecents() }
        else if (recentShown != null) { recentShown = null; renderRecents() }   // icônes rechargées
    }

    private fun applyCatalogToTiles(apps: List<AppCatalog.App>) {
        val byPkg = apps.associateBy { it.component.packageName }
        for (t in appTiles) {
            val app = t.pkgs.firstNotNullOfOrNull { byPkg[it] }
            t.icon.setImageDrawable(app?.icon?.let { d -> d.constantState?.newDrawable(resources)?.mutate() ?: d })
            if (!t.fixedLabel && app != null) t.label.text = app.label
            t.glyph.visibility = if (app == null) View.VISIBLE else View.GONE   // appli absente : flèche de téléchargement
            t.missingLabel.visibility = if (app == null) View.VISIBLE else View.GONE
            t.missing = app == null
            t.openPkg = app?.component?.packageName ?: t.pkgs.firstOrNull()
        }
        syncTileDim()
    }

    /** Opacité des tuiles : estompée (0,55) si l'appli est absente. */
    private fun syncTileDim() {
        for (t in appTiles) {
            val a = if (t.missing) 0.55f else 1f
            if (t.view.alpha != a) t.view.alpha = a
        }
    }

    /** Vues d'une case de « Toutes », gardées dans son étiquette (la case est réutilisée par la grille). */
    private class DrawerCell(val surface: Surface, val icon: ImageView, val name: TextView)

    /** Ouvre le premier paquet installé de la liste ; si aucun, montre la fiche Play Store du préféré. */
    private fun openPackage(pkgs: List<String>) {
        val app = pkgs.firstNotNullOfOrNull { AppCatalog.find(this, it) }
        if (app != null) { launchApp(app.component); return }
        // Appli absente : on montre seulement sa fiche (l'installation reste un geste de l'utilisateur).
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${pkgs.first()}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { toast(tr("App not installed", "Appli non installée")) }
    }

    /** Applis masquées du tiroir d'après le catalogue (YouTube officiel masqué par défaut s'il y a ReVanced). */
    private fun hiddenApps(apps: List<AppCatalog.App> = AppCatalog.cached ?: emptyList()): Set<String> =
        HiddenApps.current(prefs.hiddenApps, apps.map { it.component.packageName }.toSet())

    /**
     * Appui long sur une icône (tiroir « Toutes » ou accueil) : petit menu maison « Ajouter à l'accueil » /
     * « Retirer de l'accueil » et, dans le tiroir, « Masquer » (Réglages › Avancé › Applis masquées pour revenir).
     * Une seule façon visible de fermer (✕ du titre), plus le toucher à côté de la carte : pas de bouton « Annuler ».
     * Accueil complet : « Remplacer… » mène au choix de la tuile à remplacer ([replacePinSheet]).
     */
    private fun appMenu(pkg: String, label: String, fromDrawer: Boolean) {
        // Bascule d'écran : la Tesla coupe le doigt en plein appui (aucun « levé » transmis), Android croit à un
        // appui long. Un appui long n'est cru que si l'écran Screenmate était déjà affiché quand il a commencé.
        val now = SystemClock.elapsedRealtime()
        if (source != Protocol.SOURCE_SOM || now - somSince < SWITCH_TOUCH_MS) {
            Log.i(RootManager.TAG, "appui long ignoré (bascule d'écran récente) : $pkg")
            return
        }
        appMenuAt = now
        val offer = HomePins.offer(pins, pkg)
        val pinned = offer == HomePins.Offer.REMOVE
        sheet.open(sheetWidth(760)) {
            header(label)
            val pinLabel = when (offer) {
                HomePins.Offer.REMOVE -> tr("Remove from Home", "Retirer de l'accueil")
                HomePins.Offer.ADD -> tr("Add to Home", "Ajouter à l'accueil")
                HomePins.Offer.REPLACE -> tr("Replace on Home…", "Remplacer sur l'accueil…")
            }
            val pin = PillButton(this@MainActivity, pinLabel).apply {
                setOnClickListener {
                    if (offer == HomePins.Offer.REPLACE) { replacePinSheet(pkg, label, fromDrawer); return@setOnClickListener }
                    sheet.close()
                    val next = HomePins.toggle(pins, pkg) ?: return@setOnClickListener
                    pins = next
                    prefs.pins = HomePins.encode(next)
                    rebuildGrid()
                    toast(if (pinned) tr("Removed from Home", "Retirée de l'accueil") else tr("Added to Home", "Ajoutée à l'accueil"))
                }
            }
            val hide = if (fromDrawer) PillButton(this@MainActivity, tr("Hide", "Masquer")).apply {
                setOnClickListener {
                    sheet.close()
                    prefs.hiddenApps = HiddenApps.encode(HiddenApps.hide(hiddenApps(), pkg))
                    AppCatalog.cached?.let { onCatalog(it) }
                    toast(tr("Hidden (Settings › Advanced › Hidden apps)", "Masquée (Réglages › Avancé › Applis masquées)"))
                }
            } else null
            on { p -> hide?.paint(p); pin.paint(p, p.accent) }
            if (hide != null) buttons(hide, pin) else buttons(pin)
        }
    }

    /** Nom affiché d'une épingle de l'accueil (nom court connu, sinon celui de l'appli installée). */
    private fun pinName(pin: String): String =
        PIN_LABELS[pin] ?: HomePins.alternatives(pin).firstNotNullOfOrNull { appLabel(it) } ?: HomePins.alternatives(pin).firstOrNull() ?: pin

    /**
     * Accueil complet : page « Remplacer par … » qui liste les tuiles de l'accueil ; celle qu'on touche cède sa place
     * (même position, [HomePins.replace]). ‹ revient au menu de l'appli, ✕ ferme sans rien changer.
     */
    private fun replacePinSheet(pkg: String, label: String, fromDrawer: Boolean) {
        sheet.open(pageWidth(), fill = true) {
            header(tr("Replace with $label", "Remplacer par $label"), back = { appMenu(pkg, label, fromDrawer) })
            section(tr("Home app to replace", "Appli de l'accueil à remplacer"))
            for (old in pins) {
                val name = pinName(old)
                row(name, null, icon(R.drawable.ic_chevron_right).also { i -> on { i.tint(it.text3) } }, controlW = 40) {
                    val next = HomePins.replace(pins, old, pkg)
                    sheet.close()
                    if (next == pins) return@row
                    pins = next
                    prefs.pins = HomePins.encode(next)
                    rebuildGrid()
                    toast(tr("$label replaces $name on Home", "$label remplace $name sur l'accueil"))
                }
            }
        }
    }

    /** Réglages › Avancé › Applis masquées : les faire revenir dans « Toutes ». */
    private fun showHiddenApps() {
        val apps = AppCatalog.cached ?: emptyList()
        sheet.open(pageWidth(), fill = true) {
            header(tr("Hidden apps", "Applis masquées"), back = { showSettings(tab = 3) })
            val hidden = hiddenApps(apps)
            val list = apps.filter { it.component.packageName in hidden }
            if (list.isEmpty()) message(tr("None", "Aucune"))
            for (a in list) {
                val pkg = a.component.packageName
                val b = PillButton(this@MainActivity, tr("Show", "Afficher"), 16f).apply {
                    setOnClickListener {
                        prefs.hiddenApps = HiddenApps.encode(HiddenApps.show(hiddenApps(), pkg))
                        AppCatalog.cached?.let { onCatalog(it) }
                        sheet.refresh()
                    }
                }
                on { b.paint(it) }
                row(a.label, null, b)
            }
        }
    }

    /** Tiroir « Toutes » : applis non masquées ([HiddenApps]), icônes sans fond, appui long = menu (accueil, masquer). */
    /** Bouton « Android » de l'en-tête du tiroir (repeint avec le thème). */
    private var drawerAndroid: PillButton? = null
    private fun buildDrawer(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(DRAWER_PAD, 8, DRAWER_PAD, 0) }
        drawerBack = HeadButton(this, R.drawable.ic_back, 30).apply { setOnClickListener { showDrawer(false) } }
        drawerTitle = text(24f, Fonts.semibold).apply { text = tr("All apps", "Toutes") }
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(drawerBack, LinearLayout.LayoutParams(HEAD_W, HEAD_H).apply { rightMargin = 8 })
            addView(drawerTitle, LinearLayout.LayoutParams(-2, -2))
            addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            // Sortie de secours toujours visible : l'accueil Android d'origine (Tailscale, réglages…), retour par « ‹ Retour ».
            // Pastille discrète en fin d'en-tête (contour fin, texte gris) : elle ne concurrence plus le titre.
            addView(PillButton(context, "Android", 15f).apply {
                label.typeface = Fonts.medium
                pressScale()
                setOnClickListener { showDrawer(false); openOutside(stockHome(), returnPill = true) }
                drawerAndroid = this
            }, LinearLayout.LayoutParams(-2, HEAD_H - 16).apply { rightMargin = 8 })
        }, LinearLayout.LayoutParams(-1, HEAD_H).apply { bottomMargin = 6 })
        drawerAdapter = object : BaseAdapter() {
            override fun getCount() = drawerApps.size
            override fun getItem(p: Int) = drawerApps[p]
            override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
                val cell = (convert as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                    // Calée en haut : les icônes d'une rangée restent alignées, que le nom tienne sur 1 ou 2 lignes.
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    val s = Surface(20f)
                    background = s.drawable; setPadding(8, 16, 8, 12)
                    pressScale()
                    // Hauteur FIXE : toutes les cases d'une rangée ont la même.
                    minimumHeight = DRAWER_CELL_H
                    layoutParams = android.widget.AbsListView.LayoutParams(-1, DRAWER_CELL_H)
                    val image = ImageView(context)
                    addView(image, LinearLayout.LayoutParams(96, 96))
                    // Nom sur 2 lignes au plus (« WebView Browser Tester » n'est plus coupé en « WebView Brow… »).
                    val name = text(17f, Fonts.medium, lines = 2).apply { gravity = Gravity.CENTER_HORIZONTAL; setLineSpacing(2f, 1f) }
                    addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 12 })
                    tag = DrawerCell(s, image, name)
                }
                val pal = themer.p
                val c = cell.tag as DrawerCell
                c.surface.paint(0, pal.cardPressed)
                val app = drawerApps[p]
                c.icon.setImageDrawable(app.icon)
                c.name.apply { text = app.label; setTextColor(pal.text) }
                cell.setOnClickListener { launchApp(app.component) }
                cell.setOnLongClickListener { appMenu(app.component.packageName, app.label, fromDrawer = true); true }
                return cell
            }
        }
        val grid = GridView(this).apply {
            columnWidth = DRAWER_COL; numColumns = GridView.AUTO_FIT; stretchMode = GridView.STRETCH_COLUMN_WIDTH
            verticalSpacing = DRAWER_GAP; horizontalSpacing = DRAWER_GAP
            setPadding(0, 0, 0, DRAWER_PAD_B); clipToPadding = false   // la dernière rangée n'est plus coupée par le bas
            overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false
            selector = android.graphics.drawable.ColorDrawable(0)   // pas de surbrillance système : la case réagit elle-même
            adapter = drawerAdapter
        }
        box.addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        return box
    }

    private fun showDrawer(show: Boolean, folder: Boolean = false) {
        if (show) {
            drawerFolder = folder && drawerGames.isNotEmpty()
            drawerTitle.text = if (drawerFolder) tr("Games", "Jeux") else tr("All apps", "Toutes")
            drawerAndroid?.visibility = if (drawerFolder) View.GONE else View.VISIBLE
            val shown = if (drawerFolder) drawerGames else drawerAll
            if (shown != drawerApps) { drawerApps = shown; drawerAdapter.notifyDataSetChanged() }
        }
        if (show) AppCatalog.load(this) { onCatalog(it) }   // liste en cache affichée tout de suite, rafraîchie ensuite
        val appear = show && drawer.visibility != View.VISIBLE
        drawer.visibility = if (show) View.VISIBLE else View.GONE
        if (appear) drawer.fadeIn(dy = 10f)
        tiles.visibility = if (show || showingPane) View.GONE else View.VISIBLE
        if (show) {
            showingPane = false
            paneGen++
            paneChangedAt = SystemClock.elapsedRealtime()
        } else if (!showingPane) refreshResume()
        syncPanelSize()
        syncHeader()
        syncPane()
    }

    /** Largeur d'un panneau de réglages : jamais plus large que le panneau de Cockpit. */
    private fun sheetWidth(w: Int): Int {
        val pw = prefs.mapRect.width()
        return minOf(w, pw - 48)
    }

    /** Largeur d'une page de réglages : tout le panneau de Cockpit, plafonnée en Plein écran (rangées lisibles). */
    private fun pageWidth(): Int {
        val pw = prefs.mapRect.width()
        return minOf(SheetHost.PAGE_MAX_W, pw)
    }

    /**
     * Les réglages sont une PAGE qui occupe tout le panneau de Cockpit (comme la fenêtre de réglages Tesla) : hauteur
     * fixe quel que soit l'onglet, colonne de gauche immobile, plus de carte flottante sur un voile.
     *
     * Réglages ⚙ en deux colonnes, comme ceux de la Tesla et du Screenmate : à gauche Général, Appels, Notifications,
     * Avancé ; à droite des rangées courtes, sans sous-titre (une ⓘ donne l'explication en message bref). Aucun réglage
     * existant n'a disparu sauf « Fermer l'appli affichée » (appui long sur l'appli dans l'en-tête).
     */
    private fun showSettings(tab: Int = settingsTab) {
        if (!prefs.accepted) { showWarning(); return }
        val ctx = this
        settingsTab = tab.coerceIn(0, SETTINGS_TABS.size - 1)
        // La luminosité de sortie du Screenmate (lecture plus lente) n'est relevée qu'ici.
        if (root.connected) root.send("THEME 1") { r -> r.getOrNull()?.let { ThemeLogic.parse(it) }?.let { onThemeReading(it); sheet.refresh() } }
        sheet.onInfo = { toast(it) }
        sheet.open(pageWidth(), fill = true) {
            header(tr("Settings", "Réglages"))
            menu(SETTINGS_TABS, settingsTab) { i -> settingsTab = i; sheet.refresh() }
            fun toggle(checked: Boolean, f: (Boolean) -> Unit) = TeslaToggle(ctx).apply { setOn(checked); onChange = f }.also { t -> on { t.paint(it) } }
            fun seg(labels: List<String>, sel: Int, f: (Int) -> Unit) = Segmented(ctx, labels, 16f).apply { select(sel); onSelect = f }.also { s -> on { s.paint(it) } }
            fun button(label: String, f: () -> Unit) = PillButton(ctx, label, 16f).apply { setOnClickListener { f() } }.also { b -> on { b.paint(it) } }
            fun chevron(res: Int = R.drawable.ic_chevron_right) = icon(res).also { i -> on { i.tint(it.text3) } }
            // Valeur à droite puis chevron (« 9 › »), comme une rangée de réglages Tesla.
            fun count(n: Int): View = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                val t = text(20f, Fonts.regular).apply { text = n.toString() }
                addView(t, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = 14 })
                addView(chevron(), LinearLayout.LayoutParams(40, Dim.TOUCH))
                on { t.setTextColor(it.text2) }
            }
            val follows = themeReading?.androidFollowsCar

            when (settingsTab) {
                0 -> {
                    // Ligne d'alerte, seulement en cas d'anomalie.
                    // (Jamais sur le banc émulateur : Android d'origine, sans le mode « custom_car » du Screenmate.)
                    if (follows == false && !io.github.lebruntho.cockpit.emu.Emu.ON) row(tr("Apps no longer follow the Tesla theme", "Les applis ne suivent plus le thème de la Tesla"), null, button(tr("Fix", "Corriger")) { followCarAndroid() })
                    row(tr("Theme", "Thème"), null, seg(listOf("Auto", tr("Light", "Clair"), tr("Dark", "Sombre")), prefs.themePref.ordinal) { i ->
                        prefs.themePref = ThemePref.values()[i]
                        applyTheme(animate = true)
                        sheet.refresh()
                    }, controlW = 380, info = tr("Auto: Cockpit follows the Tesla's day or night theme.", "Auto : Cockpit suit le thème jour ou nuit de la Tesla."))
                    row(tr("Home apps", "Applis de l'accueil"), null, chevron(), controlW = 40) {
                        sheet.close(); showDrawer(true)
                        toast(tr("Long-press an app to add it to Home or hide it", "Appui long sur une appli : l'ajouter à l'accueil ou la masquer"))
                    }
                    row(tr("App size", "Taille des applis"), null, seg(listOf(tr("Normal", "Normale"), tr("Large", "Grande"), tr("Larger", "Très grande")), prefs.appScale) { i ->
                        prefs.appScale = i
                        pane.dpi = prefs.dpiFor(paneApp)
                        // Appliqué tout de suite : l'écran virtuel est redimensionné (les applis se redessinent).
                        val (zw, zh) = appZone()
                        root.sendPane("VD_ATTACH $zw $zh ${prefs.dpiFor(paneApp)} ${android.os.Process.myUid() / 100_000}") { pane.markDetached(); pane.reattach() }
                        sheet.refresh()
                    }, controlW = 560, info = tr("Large: apps use their phone layout with big buttons; YouTube keeps the full width with medium buttons. Normal: denser tablet layout.", "Grande : les applis prennent leur présentation téléphone, avec de gros boutons ; YouTube garde toute la largeur avec des boutons moyens. Normale : présentation tablette, plus dense."))
                    row(tr("Hide for Tesla popups", "S'effacer devant une fenêtre Tesla"), null, toggle(prefs.teslaWindowClose) { on -> prefs.teslaWindowClose = on },
                        info = tr("When a Tesla window opens over the map (alert, settings, music…), Cockpit hides while it is open, then comes back.", "Une fenêtre Tesla s'ouvre sur la carte (alerte, réglages, musique…) : Cockpit s'efface le temps qu'elle est ouverte, puis revient."))
                    row(tr("Hide on turn signal", "S'effacer au clignotant"), null, toggle(prefs.turnHide) { on -> prefs.turnHide = on; syncTurn() },
                        info = tr("While driving, a turn signal hides Cockpit (Tesla blind spot camera); it comes back 2 s later. Not needed if the blind spot view is set to the left.", "En roulant, un clignotant efface Cockpit (caméra d'angle mort de la Tesla) ; il revient 2 s après. Inutile si la vignette d'angle mort est réglée à gauche."))
                }
                1 -> {
                    row(tr("CarPlay in background", "CarPlay en arrière-plan"), null,
                        toggle(prefs.carPlayBackground == true) { on -> setCarPlay(on); ui.postDelayed({ sheet.refresh() }, 300) },
                        info = tr("CarPlay stays connected even when its screen is not shown.", "CarPlay reste connecté même quand son écran n'est pas affiché."))
                }
                2 -> {
                    row(tr("Show notifications", "Afficher les notifications"), null,
                        toggle(prefs.notifInCockpit) { on ->
                            prefs.notifInCockpit = on
                            if (!on) { notifQueue.clear(); unread.clear(); renderNotif() }
                            syncNotifSetup()
                            if (!root.connected) toast(tr("Takes effect in a few seconds", "Pris en compte dans quelques secondes"))
                            sheet.refresh()
                        }, info = tr("Notifications from Screenmate apps appear in Cockpit; a red badge counts messages on their icon.", "Les notifications des applis du Screenmate s'affichent dans Cockpit ; une pastille rouge compte les messages sur leur icône."))
                }
                else -> {
                    row("Wi-Fi", null, chevron(), controlW = 40) {
                        sheet.close(); launchApp(ComponentName("com.android.settings", "com.android.settings.Settings\$WifiSettingsActivity"))
                    }
                    row(tr("Screenmate settings", "Réglages Screenmate"), null, chevron(), controlW = 40) { sheet.close(); openOutside(screenmateSettings(), returnPill = true) }
                    row(tr("Stock Android", "Android d'origine"), null, chevron(), controlW = 40) { sheet.close(); openOutside(stockHome(), returnPill = true) }
                    val hiddenCount = hiddenApps().let { h -> (AppCatalog.cached ?: emptyList()).count { it.component.packageName in h } }
                    row(tr("Hidden apps", "Applis masquées"), null, count(hiddenCount), controlW = -2) { showHiddenApps() }
                    row(tr("Companion code", "Code du Compagnon"), io.github.lebruntho.cockpit.media.Pairing.pretty(prefs.pairingCode), button(tr("Change", "Changer")) {
                        prefs.pairingCode = io.github.lebruntho.cockpit.media.Pairing.newCode(); sheet.refresh()
                    }, info = tr("Enter it once in the Cockpit Companion iPhone app (Settings). Changing the code unpairs iPhones already paired.", "À saisir une fois dans l'appli iPhone Cockpit Compagnon (Réglages). Changer le code dissocie les iPhone déjà associés."))
                    row(tr("System tweaks", "Optimiser le boîtier"), null, toggle(prefs.systemTweaks) { on ->
                        prefs.systemTweaks = on; root.systemTweaks = on
                        toast(tr("Takes effect the next time the box starts", "Pris en compte au prochain démarrage du boîtier"))
                    }, info = tr("Changes system settings: smoother, but turns off the Wi-Fi client during CarPlay (Internet through the SIM) and hides the camera indicator. Details and how to undo: docs/SYSTEM-CHANGES.md.", "Modifie des réglages du système : plus fluide, mais coupe le Wi-Fi client pendant CarPlay (Internet par la SIM) et le voyant caméra. Détail et retour arrière : docs/SYSTEM-CHANGES.md."))
                    row(tr("Tesla touch", "Tactile Tesla"), null,
                        seg(listOf(tr("Off", "Coupé"), tr("Left", "Gauche"), tr("Everywhere", "Partout")), prefs.teslaTouch) { i ->
                            prefs.teslaTouch = i
                            syncTeslaTouch()
                            ui.postDelayed({ sheet.refresh() }, 1500)
                        }, controlW = 430, info = tr("Where touch reaches the Tesla UI: nowhere, on the left panel, or everywhere outside Cockpit.", "Où le doigt agit sur l'écran Tesla : nulle part, sur le panneau gauche, ou partout hors de Cockpit."))
                    row(tr("Tesla touch while driving", "Tactile Tesla en roulant"), null,
                        toggle(prefs.teslaTouchDriving) { on -> prefs.teslaTouchDriving = on; syncTeslaTouch() })
                    row(tr("Map on the right in P", "Carte à droite en P"), null,
                        toggle(prefs.splitInPark) { on ->
                            prefs.splitInPark = on
                            splitTries = 0; splitNextAt = 0L; splitGuard.newEpisode()
                        }, info = tr("When parked, the Tesla shows the car full size: Cockpit brings the map back to the right.", "À l'arrêt, la Tesla montre la voiture en grand : Cockpit ramène la carte à droite."))
                    row(tr("CarPlay image", "Image CarPlay"), null,
                        seg(listOf(tr("Fixed", "Fixe"), tr("Fitted", "Adaptée")), if (prefs.carPlayFixedRes) 0 else 1) { i ->
                            prefs.carPlayFixedRes = i == 0
                            toast(tr("Takes effect the next time CarPlay starts", "Pris en compte au prochain lancement de CarPlay"))
                            sheet.refresh()
                        }, controlW = 300, info = tr("Fixed: no interruption when going full screen. Fitted: exact image size, but CarPlay restarts on every change.", "Fixe : pas de coupure en passant en plein écran. Adaptée : image à la taille exacte, mais CarPlay redémarre à chaque changement."))
                    row(tr("CarPlay quality", "Qualité CarPlay"), null, button(tr("Measure", "Mesurer")) {
                        val (w, h) = carPlayRes()
                        root.send("CARPLAY_STATS ${w}x$h") { r -> val t = r.getOrNull() ?: tr("measurement failed", "mesure impossible"); Log.i(RootManager.TAG, "CarPlay : $t"); toast(t) }
                    }, info = tr("Tap after a minute of CarPlay: frames per second shown and sent by the iPhone, late frames, image size, Wi-Fi band.", "À toucher après une minute de CarPlay : images par seconde affichées et envoyées par l'iPhone, images en retard, taille de l'image, bande du Wi-Fi."))
                    row(tr("Mobile network", "Réseau mobile"), null, button(tr("View", "Voir")) {
                        root.send("RADIO") { r -> val t = r.getOrNull() ?: tr("reading failed", "relevé impossible"); Log.i(RootManager.TAG, "réseau mobile : $t"); toast(t) }
                    }, info = tr("Current state: carrier, band, reception, last measured speed and the raw figures. Logged every 30 s.", "État du moment : opérateur, bande, réception (bonne, moyenne, faible), dernier débit mesuré et les chiffres. Relevé toutes les 30 s dans un journal."))
                    row(tr("Speed tests", "Mesures de débit"), null, toggle(prefs.radioTests) { on -> prefs.radioTests = on; root.send("RADIO_TEST ${if (on) 1 else 0}") },
                        info = tr("A small download (1 MB) every 5 minutes when parked, every 2 minutes while driving, over the SIM only: 12 to 30 MB per hour.", "Un petit téléchargement (1 Mo) toutes les 5 minutes à l'arrêt, toutes les 2 minutes en roulant, par la carte SIM seulement : 12 à 30 Mo par heure."))
                    row(tr("Map area", "Zone de la carte"), null, chevron(), controlW = 40) { editMapRect() }
                    if (follows == false && !io.github.lebruntho.cockpit.emu.Emu.ON) row(tr("App theme", "Thème des applis"), null, button(tr("Follow the Tesla", "Suivre la Tesla")) { followCarAndroid() })
                    row(tr("Brightness", "Luminosité"), null, button(tr("Back to Auto", "Remettre sur Auto")) { brightnessAuto() }, info = tr("The Screenmate follows the Tesla screen. Only needed if brightness was set by hand.", "Le Screenmate suit l'écran Tesla. À utiliser seulement si elle a été réglée à la main."))
                    row(tr("Debug info", "Infos de contrôle"), null, toggle(prefs.debugOverlay) { on -> prefs.debugOverlay = on; refreshDebug() },
                        info = tr("Technical details on the left panel, only when parked.", "Détails techniques sur le panneau gauche, voiture à l'arrêt seulement."))
                    row(tr("Cockpit service", "Service de Cockpit"), helperWord(), button(tr("Restart", "Relancer")) { root.ensure(); ui.postDelayed({ sheet.refresh() }, 800) },
                        info = tr("It shows the Tesla image and opens apps. Restart it if the image or the apps stop responding.", "Il affiche l'image Tesla et ouvre les applis. Le relancer si l'image ou les applis ne répondent plus."))
                    footnote(tr("Cockpit ${BuildConfig.VERSION_NAME} · Inter font (SIL Open Font License 1.1)", "Cockpit ${BuildConfig.VERSION_NAME} · police Inter (SIL Open Font License 1.1)"))
                }
            }
        }
        settingsShowing = true
        syncHeader()
    }

    /**
     * Premier lancement : rien n'est démarré (ni assistant root, ni service réseau) tant que ceci n'est pas accepté.
     * Fermé sans accepter : reproposé au prochain passage devant et à l'ouverture des réglages.
     */
    private fun showWarning() {
        if (prefs.accepted) return
        sheet.open(sheetWidth(980)) {
            header(tr("Before you start", "Avant de commencer"))
            message(tr("Cockpit is a personal project, not affiliated with Tesla or Screenmate. This public version has never been tested in a car; it comes from one used in a single car (Model Y 2022, system 1.1.0h).\n\n", "Cockpit est un projet personnel, sans lien avec Tesla ni Screenmate. Cette version publique n'a jamais été essayée en voiture ; elle vient d'une version utilisée dans une seule voiture (Model Y 2022, système 1.1.0h).\n\n") +
                tr("It runs as root, covers part of the car's screen and may stop working after an update. Use it at your own risk.\n\n", "Il tourne en root, remplace une partie de l'écran de la voiture et peut cesser de marcher après une mise à jour. Tu l'utilises à tes risques.\n\n") +
                tr("First try: parked. The 4-finger swipe brings back the native Tesla screen. While driving, don't watch video and follow the law.\n\n", "Fais le premier essai à l'arrêt. Le geste à 4 doigts ramène l'écran Tesla d'origine. En roulant, ne regarde pas de vidéo et respecte la loi.\n\n") +
                tr("Tesla touch and system tweaks are off: turn them on in ⚙ > Advanced.", "Le tactile vers la Tesla et les optimisations du système sont coupés : ⚙ > Avancé pour les activer."))
            val later = PillButton(this@MainActivity, tr("Later", "Plus tard")).apply { setOnClickListener { sheet.close() } }
            val ok = PillButton(this@MainActivity, tr("I understand, start", "J'ai compris, démarrer")).apply {
                setOnClickListener {
                    prefs.accepted = true
                    root.allowed = true
                    sheet.close()
                    io.github.lebruntho.cockpit.media.MediaServer.start(this@MainActivity)
                    root.ensure()
                }
            }
            on { p -> later.paint(p); ok.paint(p, p.accent) }
            buttons(later, ok)
        }
    }

    /** Onglet des réglages affiché (gardé d'une ouverture à l'autre). */
    private var settingsTab = 0

    /** État de l'assistant en mots simples. */
    private fun helperWord(): String = when (root.state) {
        RootManager.State.CONNECTED -> tr("Running", "En marche")
        RootManager.State.CONNECTING, RootManager.State.STARTING -> tr("Starting…", "Démarrage…")
        else -> tr("Stopped", "Arrêté")
    }

    /** Réglages du constructeur (Wi-Fi…) : exclus de la zone par [PackagePolicy], donc ouverts sur l'écran réel. */
    private fun screenmateSettings(): Intent? =
        listOf("co.screenmate.settings", "co.teslogic.screenmate").firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }

    /** Accueil Android d'origine (Cockpit reste l'appli d'accueil : le bouton d'accueil y ramène). */
    private fun stockHome(): Intent? {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val a = packageManager.queryIntentActivities(i, 0).map { it.activityInfo }
            .firstOrNull { it.packageName == "com.android.launcher3" } ?: return null
        return Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(ComponentName(a.packageName, a.name))
    }

    /** Ouvre une appli HORS de la zone, sur l'écran réel (barres Android comprises) : à l'arrêt, pour régler le boîtier. */
    private var returnPill: View? = null
    private var holding = false

    /** Pastille « ‹ Retour » par-dessus l'accueil Android (fenêtre superposée) : un appui ramène Cockpit. */
    private fun showReturnPill() {
        if (returnPill != null || !android.provider.Settings.canDrawOverlays(this)) return
        val v = PillButton(this, tr("Back", "Retour"), 18f).withIcon(R.drawable.ic_back, 26).apply {
            label.typeface = Fonts.medium
            themer.p.let { paint(it, base = it.card, stroke = it.floatStroke); elevation = 12f }
            setOnClickListener {
                hideReturnPill()
                runCatching {
                    applicationContext.startActivity(Intent(applicationContext, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                }
            }
        }
        val lp = WindowManager.LayoutParams(PILL_W, Dim.TOUCH, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START; x = 1650; y = 1114 }   // partie libre de la barre du bas de l'accueil Android
        runCatching { applicationContext.getSystemService(WindowManager::class.java).addView(v, lp); returnPill = v }
            .onFailure { Log.w(RootManager.TAG, "pastille de retour → $it") }
    }

    private fun hideReturnPill() {
        val v = returnPill ?: return
        returnPill = null
        runCatching { applicationContext.getSystemService(WindowManager::class.java).removeView(v) }
    }

    private fun openOutside(i: Intent?, returnPill: Boolean = false, force: Boolean = false) {
        if (i == null) { toast(tr("Not found on this box", "Introuvable sur ce boîtier")); return }
        // L'image Tesla (vitesse, alertes) n'est plus affichée pendant ce temps : en roulant, seulement sur confirmation.
        val stopped = parkedConfirmed() || asleepStill()
        if (!stopped && !force) { confirmOutside(i, returnPill); return }
        fun go() = runCatching { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onSuccess { if (returnPill) showReturnPill() }
            .onFailure { holding = false; toast(tr("Couldn't open: ${it.message}", "Ouverture impossible : ${it.message}")) }   // les battements reprennent
        // Gardien réel : le faire patienter, sinon il rendrait l'écran Tesla natif. À l'arrêt il se réveille si la
        // voiture repart ; en passage en force il se tait jusqu'au retour de Cockpit.
        if (root.connected && root.wantCarActions) {
            holding = true   // plus aucun battement à partir de maintenant
            ui.postDelayed({
                root.send(if (stopped) "HOLD" else "HOLD 1") { r ->
                    if (r.isSuccess) go() else { holding = false; toast(tr("Opening refused: ${r.exceptionOrNull()?.message}", "Ouverture refusée : ${r.exceptionOrNull()?.message}")) }
                }
            }, 300)          // laisse partir un éventuel battement déjà en route avant la mise en attente
        } else go()
    }

    /** Voiture pas à l'arrêt : l'ouverture reste possible, mais le conducteur la confirme en connaissance de cause. */
    private fun confirmOutside(i: Intent, returnPill: Boolean) {
        sheet.open(sheetWidth(760)) {
            header(tr("Show Android full screen?", "Afficher Android en plein écran ?"))
            message(tr("Tesla speed and alerts will be hidden.", "La vitesse et les alertes Tesla seront cachées."))
            val cancel = PillButton(this@MainActivity, tr("Cancel", "Annuler")).apply { setOnClickListener { sheet.close() } }
            val go = PillButton(this@MainActivity, tr("Show", "Afficher")).apply {
                setOnClickListener { sheet.close(); openOutside(i, returnPill, force = true) }
            }
            on { p -> cancel.paint(p, p.accent); go.paint(p) }
            buttons(cancel, go)
        }
    }

    /** Remet Android sur « suivre la Tesla » (réglage Screenmate « Thème du système : Auto »). */
    private fun followCarAndroid() {
        if (!root.connected) { toast(NOT_READY); root.ensure(); return }
        root.send("UIMODE_CAR") { r ->
            r.onSuccess { toast(tr("Apps follow the Tesla theme again", "Les applis suivent de nouveau le thème de la Tesla")) }
                .onFailure { toast(tr("Android theme unchanged: ${it.message}", "Thème d'Android inchangé : ${it.message}")) }
            root.send("THEME") { t -> t.getOrNull()?.let { ThemeLogic.parse(it) }?.let { onThemeReading(it) }; sheet.refresh() }
        }
    }

    /** Luminosité « Auto » du Screenmate (son propre réglage, comme son bouton Auto) : rien n'est envoyé à la voiture. */
    private fun brightnessAuto() {
        if (!root.connected) { toast(NOT_READY); root.ensure(); return }
        root.send("BRIGHTNESS_AUTO") { r ->
            r.onSuccess { toast(tr("Automatic brightness", "Luminosité automatique")) }
                .onFailure { toast(tr("Brightness unchanged: ${it.message}", "Luminosité inchangée : ${it.message}")) }
            ui.postDelayed({ root.send("THEME 1") { t -> t.getOrNull()?.let { ThemeLogic.parse(it) }?.let { onThemeReading(it) }; sheet.refresh() } }, 1500)
        }
    }

    private fun editMapRect() {
        val r = prefs.mapRect
        val field = EditText(this).apply {
            setText("${r.left},${r.top},${r.right},${r.bottom}")
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 20f; typeface = Fonts.medium
            setPadding(24, 0, 24, 0)
            background = GradientDrawable().apply { cornerRadius = Dim.R_BUTTON }
        }
        fun apply(nr: Rect?) {
            hideKeyboard(field)
            if (nr == null) { toast(tr("Invalid area", "Zone incorrecte")); return }
            prefs.mapRect = nr; sheet.close(); applyMode(relaunch = true)
        }
        sheet.open(pageWidth(), fill = true) {
            header(tr("Map area", "Zone de la carte"), back = { hideKeyboard(field); showSettings() })
            message(tr("Left, top, right and bottom edges in screen pixels (“Default” restores the original Tesla map area).", "Bords gauche, haut, droit et bas en pixels de l'écran (« Défaut » remet la carte Tesla d'origine)."))
            view(field, 84)
            val def = PillButton(this@MainActivity, tr("Default", "Défaut")).apply { setOnClickListener { apply(Rect(Prefs.DEFAULT_MAP)) } }
            val cancel = PillButton(this@MainActivity, tr("Cancel", "Annuler")).apply { setOnClickListener { hideKeyboard(field); sheet.close() } }
            val ok = PillButton(this@MainActivity, tr("Apply", "Appliquer")).apply { setOnClickListener { apply(Prefs.parseRect(field.text.toString(), prefs.stripHeight)) } }
            on { p ->
                (field.background as GradientDrawable).setColor(p.card); field.setTextColor(p.text)
                def.paint(p); cancel.paint(p); ok.paint(p, p.accent)
            }
            buttons(def, cancel, ok)
        }
    }

    private fun hideKeyboard(v: View) {
        runCatching { getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0) }
    }

    /**
     * Message bref : dans la zone de Cockpit (jamais sur la barre du bas Tesla) quand Cockpit est devant ;
     * sinon Toast d'Android (seul moyen de prévenir Cockpit en arrière-plan).
     */
    private fun toast(s: String) {
        if (!started || !::snack.isInitialized) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); return }
        val z = zoneRect()
        (snack.layoutParams as FrameLayout.LayoutParams).apply {
            width = z.width() - 48; leftMargin = z.left + 24
            topMargin = z.bottom - SNACK_H - 12
        }
        snack.requestLayout()
        snack.show(s)
    }

    companion object {
        const val EXTRA_MODE = "mode"
        /** Appli iPhone qui joue le son du boîtier (affichée « Compagnon » sous son icône ; nom à changer ici seulement). */
        val SOUND_APP = tr("Cockpit Companion", "Cockpit Compagnon")
        /** Aide de la pastille « Son ». */
        val SOUND_HELP = tr("Open the $SOUND_APP app on the iPhone", "Ouvre l'appli $SOUND_APP sur l'iPhone")
        /** Message bref quand l'assistant (service de Cockpit) n'est pas encore joint. */
        val NOT_READY = tr("Cockpit is starting, try again in a moment", "Cockpit démarre, réessayer dans un instant")
        /** Après une bascule vers l'écran Screenmate, délai pendant lequel un appui long n'est pas cru. */
        const val SWITCH_TOUCH_MS = 1500L
        /** Colonne de gauche des réglages : libellé et icône. */
        val SETTINGS_TABS = listOf(tr("General", "Général") to R.drawable.ic_gear, "CarPlay" to R.drawable.ic_phone,
            "Notifications" to R.drawable.ic_mail, tr("Advanced", "Avancé") to R.drawable.ic_apps)
        /** Pastille « ‹ Retour » posée sur l'accueil Android d'origine (px). */
        const val PILL_W = 230
        /** Fondu du panneau qui revient après un effacement (marche arrière, fenêtre Tesla), ms. */
        const val REAPPEAR_MS = 160L
        /** ⚠ de l'en-tête : assistant root déconnecté depuis au moins ce délai. */
        const val HELPER_ALERT_MS = 10_000L
        /** Case de l'en-tête (px) : 92 de large, toute la hauteur de l'en-tête (80) : visable d'un doigt en roulant. */
        const val HEAD_W = 92
        const val HEAD_H = 80
        /** Case de la grille d'accueil (4 × 279 = 1116 = panneau de 1180 moins 2 × 32 de marge). */
        const val CELL_W = 279
        const val CELL_H = 200
        /** Accueil du 05/12 : deux grandes tuiles (les deux premières épingles), puis les autres par rangées de 5. */
        const val BIG_GAP = 24
        const val BIG_W = (4 * CELL_W - BIG_GAP) / 2
        const val BIG_H = 272
        const val SMALL_PER_ROW = 5
        const val SMALL_W = 4 * CELL_W / SMALL_PER_ROW
        const val SMALL_H = 184
        /** Ligne d'état du son, en bas de l'accueil. */
        const val SOUND_ROW_H = 64
        /** Tiroir « Toutes » : marge latérale, colonne visée, écart entre cases, hauteur d'une case, marge basse (px). */
        const val DRAWER_PAD = 18
        const val DRAWER_COL = 220
        const val DRAWER_GAP = 8
        const val DRAWER_CELL_H = 206   // 16 + icône 96 + 12 + deux lignes de nom (2 × 33) + 12, arrondi
        const val DRAWER_PAD_B = 24
        /** Bandeau de notification : marges latérales et haute dans la zone (px). */
        const val BANNER_SIDE = 16
        const val BANNER_TOP = 12
        /** Hauteur de la carte « Reprendre ». */
        const val RESUME_H = 156
        /** Vignette du dernier média (carte « Reprendre » sans session) : fichier dans files/, côté en pixels. */
        const val ART_FILE = "reprendre.png"
        const val ART_PX = 176
        /** Accueil : marges haute et basse du contenu, écart sous la carte « Reprendre ». */
        const val HOME_PAD_T = 24
        const val HOME_PAD_B = 24
        const val RESUME_GAP = 24
        /** Noms courts des épingles par défaut (les autres prennent le nom de l'appli). */
        val PIN_LABELS: Map<String, String> = mapOf(
            HomePins.YOUTUBE to "YouTube", "com.apple.android.music" to "Apple Music", HomePins.JELLYFIN to "Jellyfin",
            "com.facebook.orca" to "Messenger", "com.google.android.gm" to "Gmail", "co.screenmate.carplay" to "CarPlay",
        )
        /** Message bref (hauteur de la bande où il se pose), px. */
        const val SNACK_H = 200

        /** Données voiture plus vieilles que ça = périmées = « en roulant ». */
        const val VEHICLE_FRESH_MS = 2000L
        /** Carte à droite constatée : prochain coup d'œil sur la mise en page Tesla. */
        const val SPLIT_WATCH_MS = 3000L
        /** Deux glissements sans effet : prochain essai. */
        const val SPLIT_RETRY_MS = 15000L
        /** Durée pendant laquelle la dernière source connue est retenue quand sa lecture échoue. */
        const val SOURCE_HOLD_MS = 3000L
        /** Après un changement de la zone, VD_TOP attend que l'écran virtuel ait suivi. */
        const val PANE_SETTLE_MS = 1500L
        /** Après une action sur CarPlay, son état lu n'est pas pris en compte (service en cours de démarrage/arrêt). */
        const val CARPLAY_SETTLE_MS = 5000L
        /** Données de la bande conduite plus vieilles que ça : affichées « — ». */
        /** Délai pendant lequel un écran CarPlay qui s'ouvre est tenu pour demandé par l'utilisateur. */
        const val CARPLAY_ASKED_MS = 15_000L
        /** Paquet fictif du bandeau de démonstration (aucune appli Android derrière). */
        const val DEMO_PKG = "cockpit.demo"
        /** Démarrage automatique de CarPlay déjà tenté depuis le lancement de l'appli. */
        private var autoStartDone = false
    }
}
