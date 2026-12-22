package io.github.lebruntho.cockpit.pane

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.SystemClock
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import io.github.lebruntho.cockpit.root.Protocol
import io.github.lebruntho.cockpit.root.RootManager

/**
 * Zone d'applis : affiche l'écran virtuel « cockpit-apps » (image 1:1, la taille du tampon suit celle
 * de la vue) et lui transmet les doigts. Placée AU-DESSUS de l'image Tesla (media overlay) mais sous
 * les vues de Cockpit (tuiles, masque vidéo), qui peuvent donc la recouvrir sans l'éteindre.
 *
 * Les doigts ne partent vers l'appli que si la zone la MONTRE ([showingApp]) : jamais vers une appli
 * cachée sous les tuiles ou le tiroir. Un geste commencé est suivi jusqu'au bout : sa fin (UP/CANCEL)
 * est toujours transmise, même si l'écran virtuel a été débranché entre-temps, et un CANCEL est envoyé
 * si la zone cesse de montrer l'appli ou si la surface disparaît en plein geste (sinon l'appli
 * croirait le doigt toujours posé).
 */
@SuppressLint("ViewConstructor")
class AppPane(ctx: Context, private val root: RootManager) : SurfaceView(ctx), SurfaceHolder.Callback {
    private val user = android.os.Process.myUid() / 100_000
    /** Densité de l'écran virtuel (réglage « Taille des applis ») ; un changement vaut au prochain branchement. */
    @Volatile var dpi = Protocol.VD_DPI
    @Volatile var vdWidth = 0; private set
    @Volatile var vdHeight = 0; private set
    /** Vrai quand l'écran virtuel est branché sur notre surface. */
    @Volatile var attached = false; private set
    /** Identifiant (displayId) de l'écran virtuel, rendu par le dernier VD_ATTACH réussi ; -1 = inconnu. */
    @Volatile var vdId = -1; private set
    /** Une demande VD_ATTACH est en cours (évite de les empiler depuis le sondage périodique). */
    private var attaching = false
    /** Numéro de la surface courante : une réponse VD_ATTACH pour une surface disparue est ignorée. */
    private var surfaceGen = 0
    /** Appelé (fil principal) quand l'écran virtuel vient d'être branché sur notre surface. */
    var onAttached: (() -> Unit)? = null
    /** Un doigt vient de quitter la zone (geste transmis à l'appli). */
    var onTouchUp: (() -> Unit)? = null
    /** Appelé (fil principal) au début ([end] faux) et à la fin ([end] vrai) d'un geste transmis à l'appli. */

    /** La zone montre l'appli (et non les tuiles / le tiroir / rien). Réglé par MainActivity. */
    var showingApp = false
        set(v) {
            if (field == v) return
            field = v
            if (!v) cancelGesture()
        }

    // Geste en cours (fil principal)
    private var gesture = false
    private var gestureDown = 0L
    /** Derniers pointeurs transmis « <n> (<id> <x> <y>)×n », pour un CANCEL synthétique. */
    private var lastPointers = ""

    init {
        holder.addCallback(this)
        // Opaque, 32 bits : la composition ne mélange pas la zone avec l'image Tesla dessous.
        holder.setFormat(PixelFormat.RGBX_8888)
        setZOrderMediaOverlay(true)
    }

    override fun surfaceCreated(h: SurfaceHolder) {
        PaneSurface.current = h.surface
    }

    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hh: Int) {
        PaneSurface.current = h.surface
        surfaceGen++
        vdWidth = w; vdHeight = hh
        attached = false
        attaching = false
        attach()
    }

    /** Rebranche l'écran virtuel sur notre surface s'il ne l'est pas (assistant (re)connecté après coup). */
    fun reattach() {
        if (attached || attaching) return
        attach()
    }

    /** L'assistant n'est plus joignable : notre branchement n'est plus garanti (rebranché à la reconnexion). */
    fun markDetached() {
        attached = false
    }

    private fun attach() {
        if (PaneSurface.current == null || vdWidth == 0 || !root.connected) return
        val gen = surfaceGen
        attaching = true
        root.sendPane("VD_ATTACH $vdWidth $vdHeight $dpi $user") { r ->
            if (gen != surfaceGen) return@sendPane      // surface changée ou détruite entre-temps
            attaching = false
            attached = r.isSuccess && PaneSurface.current != null
            if (attached) vdId = r.getOrNull()?.trim()?.toIntOrNull() ?: -1
            if (attached) onAttached?.invoke()
        }
    }

    override fun surfaceDestroyed(h: SurfaceHolder) {
        cancelGesture()
        // D'abord rebrancher l'écran virtuel ailleurs (surface poubelle), PUIS laisser détruire la nôtre.
        PaneSurface.current = null
        surfaceGen++
        attached = false
        attaching = false
        root.sendPaneBlocking("VD_DETACH", 600)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val action = e.actionMasked
        val end = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
        if (action == MotionEvent.ACTION_DOWN) {
            gesture = showingApp && attached && width > 0 && height > 0
            gestureDown = e.downTime
        }
        if (!gesture) return true
        // Fin de geste : toujours transmise. Le reste : seulement si l'appli est montrée et branchée.
        if (end || (showingApp && attached)) {
            val sx = if (width > 0) vdWidth.toFloat() / width else 1f
            val sy = if (height > 0) vdHeight.toFloat() / height else 1f
            val p = StringBuilder(48)
            p.append(e.pointerCount)
            for (i in 0 until e.pointerCount) {
                p.append(' ').append(e.getPointerId(i))
                    .append(' ').append("%.1f".format(java.util.Locale.ROOT, e.getX(i) * sx))
                    .append(' ').append("%.1f".format(java.util.Locale.ROOT, e.getY(i) * sy))
            }
            lastPointers = p.toString()
            send(action, e.actionIndex, e.eventTime, lastPointers)
        }
        if (end) { gesture = false; if (action == MotionEvent.ACTION_UP) onTouchUp?.invoke() }
        return true
    }

    /** Termine proprement un geste en cours (CANCEL avec les derniers pointeurs connus). */
    private fun cancelGesture() {
        if (!gesture) return
        gesture = false
        if (lastPointers.isNotEmpty()) send(MotionEvent.ACTION_CANCEL, 0, SystemClock.uptimeMillis(), lastPointers)
    }

    /** Ligne « U <action masquée> <index> <downTime> <eventTime> <n> (<id> <x> <y>)×n » (uptimeMillis). */
    private fun send(action: Int, index: Int, eventTime: Long, pointers: String) {
        root.touch("U $action $index $gestureDown $eventTime $pointers")
    }
}
