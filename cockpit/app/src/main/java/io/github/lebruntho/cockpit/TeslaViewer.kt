package io.github.lebruntho.cockpit

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.SurfaceHolder
import android.view.SurfaceView
import io.github.lebruntho.cockpit.emu.Emu
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * Visionneuse de l'écran Tesla : caméra « 0 » (entrée FPD-Link du boîtier) → SurfaceView, à
 * l'échelle 1:1 (tampon 1920×1200 fixe, aucune mise à l'échelle, composition matérielle).
 *
 * ATTENTION — constat du 29/11/2026 sur le boîtier : diffuser la caméra 0 SANS signal vidéo (source
 * MCU = ECU, donc désérialiseur muet) fait planter le service caméra du constructeur toutes les ~7 s
 * (il redémarre seul). D'où deux protections :
 *  1. la caméra n'est ouverte que si la source est confirmée « SOM » par l'assistant ([setSourceOk]) ;
 *  2. si aucune image n'arrive (3 s après l'ouverture, ou 1,5 s en cours de route), on referme tout de
 *     suite et on n'essaie de nouveau qu'après une pause croissante (5 s → 60 s). Toute autre erreur
 *     (ouverture refusée, erreur caméra, session refusée) passe par la même pause croissante.
 *
 * La caméra n'a qu'un client à la fois : on la relâche dès que [stop] est appelé (onStop de
 * l'activité, mode Plein écran) pour que Tesla Interface (fpd) puisse la reprendre. Quand fpd nous la
 * reprend (onDisconnected : recul, clignotant…), on attend au moins [AFTER_DISCONNECT] avant de la
 * rouvrir, et seulement quand Android la signale de nouveau libre.
 */
class TeslaViewer(private val ctx: Context, private val view: SurfaceView) : SurfaceHolder.Callback {
    private val cm = ctx.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("camera-tesla").apply { start() }
    private val handler = Handler(thread.looper)

    // État manipulé uniquement sur le fil caméra
    private var wanted = false
    private var surfaceReady = false
    private var opening = false
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var lastSensorNs = 0L
    private var sourceOk = false
    private var openedAt = 0L
    private var flowingSince = 0L
    private var backoffMs = BACKOFF_MIN
    private var notBefore = 0L
    /** Pas de réouverture avant cet instant après une reprise par fpd (non remis à zéro par [setSourceOk]). */
    private var disconnectedUntil = 0L

    /** Nombre d'images produites par la caméra depuis le lancement. */
    val frames = AtomicLong()
    /** Instant (elapsedRealtime, ms) de la dernière image ; 0 = aucune depuis l'ouverture. */
    @Volatile var lastFrameAt = 0L; private set
    /** Plus grand écart entre deux images (ms, horodatage capteur) depuis la dernière lecture. */
    @Volatile var maxGapMs = 0f
    @Volatile var status = "arrêtée"; private set

    /**
     * Instant (elapsedRealtime, ms) de la dernière image reçue depuis le lancement, NON remis à zéro à la
     * fermeture de la caméra : c'est l'âge réel de l'image affichée, transmis au gardien.
     */
    @Volatile var lastFrameEverAt = 0L; private set

    val frameAgeMs: Long get() = if (lastFrameAt == 0L) Long.MAX_VALUE else SystemClock.elapsedRealtime() - lastFrameAt

    private val availability = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(id: String) { if (id == CAMERA_ID) maybeOpen() }
    }

    init {
        view.holder.setFixedSize(Prefs.TESLA_W, Prefs.TESLA_H)
        view.holder.addCallback(this)
        cm.registerAvailabilityCallback(availability, handler)
    }

    fun start() = handler.post { wanted = true; maybeOpen() }
    fun stop() = handler.post { wanted = false; closeCamera("arrêtée") }

    /** Feu vert de l'assistant : vrai seulement quand la source vidéo du MCU est « SOM ». */
    fun setSourceOk(ok: Boolean) = handler.post {
        if (sourceOk == ok) return@post
        sourceOk = ok
        if (ok) { backoffMs = BACKOFF_MIN; notBefore = 0; maybeOpen() }
        else closeCamera("en attente : la source vidéo n'est pas le Screenmate")
    }

    fun release() {
        runCatching { cm.unregisterAvailabilityCallback(availability) }
        stop()
        thread.quitSafely()
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        handler.post { surfaceReady = true; maybeOpen() }
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Bloquant : la surface ne doit plus être utilisée au retour de cet appel.
        val done = java.util.concurrent.CountDownLatch(1)
        handler.post { surfaceReady = false; closeCamera("surface détruite"); done.countDown() }
        done.await(1500, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    @SuppressLint("MissingPermission")
    private fun maybeOpen() {
        if (!wanted || !surfaceReady || opening || camera != null || emuRunning) return
        if (!sourceOk) { status = "en attente : la source vidéo n'est pas le Screenmate"; return }
        if (Emu.ON) { emuStart(); return }   // banc d'essai : fausse image Tesla, jamais la caméra
        val wait = maxOf(notBefore, disconnectedUntil) - SystemClock.elapsedRealtime()
        if (wait > 0) { handler.removeCallbacks(retry); handler.postDelayed(retry, wait); return }
        if (ctx.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            status = "permission caméra manquante"; return
        }
        opening = true
        status = "ouverture…"
        try {
            cm.openCamera(CAMERA_ID, deviceCallback, handler)
        } catch (e: Exception) {
            opening = false
            Log.w(TAG, "openCamera", e)
            failLater("ouverture impossible : ${e.message}")
        }
    }

    /** Échec : on referme et on ne réessaie qu'après la pause croissante (5 s → 60 s). */
    private fun failLater(why: String) {
        closeCamera(why)
        val now = SystemClock.elapsedRealtime()
        notBefore = now + backoffMs
        status = "$why : nouvel essai dans ${backoffMs / 1000} s"
        backoffMs = (backoffMs * 2).coerceAtMost(BACKOFF_MAX)
        handler.postDelayed(retry, notBefore - now)
    }
    private val retry = Runnable { maybeOpen() }

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(device: CameraDevice) {
            opening = false
            if (!wanted || !surfaceReady || !sourceOk) { device.close(); return }
            camera = device
            openedAt = SystemClock.elapsedRealtime()
            flowingSince = 0
            handler.removeCallbacks(stallCheck)
            handler.postDelayed(stallCheck, 500)
            try {
                val surface = view.holder.surface
                val config = SessionConfiguration(
                    SessionConfiguration.SESSION_REGULAR,
                    listOf(OutputConfiguration(surface)),
                    { handler.post(it) },
                    object : CameraCaptureSession.StateCallback() {
                        override fun onConfigured(s: CameraCaptureSession) {
                            if (camera !== device) return
                            session = s
                            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }
                            runCatching { s.setRepeatingRequest(req.build(), captureCallback, handler) }
                                .onSuccess { status = "en marche" }
                                .onFailure { failLater("flux refusé : ${it.message}") }
                        }
                        override fun onConfigureFailed(s: CameraCaptureSession) {
                            if (camera === device) failLater("configuration refusée")
                        }
                    })
                device.createCaptureSession(config)
            } catch (e: Exception) {
                Log.w(TAG, "session", e)
                failLater("session impossible : ${e.message}")
            }
        }
        override fun onDisconnected(device: CameraDevice) {
            opening = false
            if (camera === device) closeCamera("caméra reprise par une autre appli")
            else { runCatching { device.close() }; status = "caméra occupée" }
            // Réouverture par onCameraAvailable quand l'autre client la relâche, et pas avant AFTER_DISCONNECT.
            disconnectedUntil = SystemClock.elapsedRealtime() + AFTER_DISCONNECT
        }
        override fun onError(device: CameraDevice, error: Int) {
            opening = false
            if (camera !== device) runCatching { device.close() }
            failLater("erreur caméra $error")
        }
    }

    /** Protection du service caméra : pas d'image = on referme vite, puis pause croissante. */
    private val stallCheck = object : Runnable {
        override fun run() {
            if (camera == null) return
            val now = SystemClock.elapsedRealtime()
            val last = lastFrameAt
            val stalled = if (last == 0L) now - openedAt > FIRST_FRAME_TIMEOUT else now - last > STALL_TIMEOUT
            if (stalled) { failLater("pas de signal vidéo"); return }
            if (last != 0L) {
                if (flowingSince == 0L) flowingSince = now
                if (now - flowingSince > 10_000) backoffMs = BACKOFF_MIN   // flux stable : on oublie les échecs passés
            }
            handler.postDelayed(this, 500)
        }
    }

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            frames.incrementAndGet()
            lastFrameAt = SystemClock.elapsedRealtime()
            lastFrameEverAt = lastFrameAt
            val ts = result.get(CaptureResult.SENSOR_TIMESTAMP) ?: 0L
            if (lastSensorNs != 0L && ts > lastSensorNs) {
                val gap = (ts - lastSensorNs) / 1e6f
                if (gap > maxGapMs) maxGapMs = gap
            }
            lastSensorNs = ts
        }
    }

    private fun closeCamera(why: String) {
        emuRunning = false
        handler.removeCallbacks(emuTick)
        handler.removeCallbacks(retry)
        handler.removeCallbacks(stallCheck)
        runCatching { session?.close() }
        runCatching { camera?.close() }
        session = null
        camera = null
        lastFrameAt = 0
        lastSensorNs = 0
        status = why
    }

    // ---------- Banc d'essai sur émulateur (outils/emu) : jamais actif sur le boîtier ([Emu.ON]) ----------

    private var emuRunning = false
    private var emuBmp: Bitmap? = null
    private var emuLoaded = ""        // chemin + date du fichier affiché
    private var emuDrawnAt = 0L

    /** Fichier de la fausse image : [emuPath] (extra « emu_tesla »), sinon emu_tesla.png du dossier privé de l'appli. */
    private fun emuFile(): File = emuPath?.let { File(it) } ?: File(ctx.filesDir, "emu_tesla.png")

    private fun emuStart() {
        emuRunning = true
        emuDrawnAt = 0L
        status = "émulateur : fausse image Tesla"
        handler.removeCallbacks(emuTick)
        handler.post(emuTick)
    }

    /**
     * Fausse image Tesla, 1920×1200, dessinée dans la même surface que la caméra : PixelCopy (bande d'état recopiée,
     * fenêtre Tesla, carte à droite) la lit comme la vraie. Redessinée chaque seconde ou quand le fichier change ;
     * chaque tour (10 par seconde) compte pour une image, comme un flux caméra vivant.
     */
    private val emuTick = object : Runnable {
        override fun run() {
            if (!emuRunning) return
            if (!wanted || !surfaceReady || !sourceOk) { emuRunning = false; return }
            val f = emuFile()
            val key = "${f.path}@${f.lastModified()}"
            if (key != emuLoaded) {
                emuBmp?.recycle(); emuBmp = null
                emuBmp = f.takeIf { it.canRead() }?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }
                emuLoaded = key
                emuDrawnAt = 0L
                status = if (emuBmp != null) "émulateur : fausse image ${f.name}" else "émulateur : image absente (${f.path})"
            }
            val now = SystemClock.elapsedRealtime()
            val bmp = emuBmp
            if (bmp != null) {
                if (now - emuDrawnAt >= 1000) {
                    runCatching {
                        val c = view.holder.lockHardwareCanvas()
                        try {
                            c.drawColor(android.graphics.Color.BLACK)
                            c.drawBitmap(bmp, null, android.graphics.Rect(0, 0, Prefs.TESLA_W, Prefs.TESLA_H), null)
                        } finally { view.holder.unlockCanvasAndPost(c) }
                        emuDrawnAt = now
                    }.onFailure { Log.w(TAG, "émulateur : dessin impossible", it) }
                }
                frames.incrementAndGet()
                lastFrameAt = now
                lastFrameEverAt = now
            }
            handler.postDelayed(this, 100)
        }
    }

    companion object {
        /** Banc d'essai sur émulateur : chemin de la fausse image Tesla (null = files/emu_tesla.png de l'appli). */
        @Volatile var emuPath: String? = null

        const val CAMERA_ID = "0"
        const val TAG = "Cockpit"
        const val FIRST_FRAME_TIMEOUT = 3000L
        const val STALL_TIMEOUT = 1500L
        const val BACKOFF_MIN = 5000L
        const val BACKOFF_MAX = 60_000L
        /** Délai minimal avant de rouvrir la caméra après que fpd l'a reprise. */
        const val AFTER_DISCONNECT = 5000L
    }
}
