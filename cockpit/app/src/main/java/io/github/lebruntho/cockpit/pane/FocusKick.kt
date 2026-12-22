package io.github.lebruntho.cockpit.pane

import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * Rend le clavier à l'appli de l'écran virtuel (06/12/2026).
 *
 * Constat sur le boîtier : le service de saisie d'Android retient LA fenêtre qui lui a annoncé le focus en dernier.
 * Sur l'accueil, c'est celle de Cockpit. Quand la zone montre une appli, Cockpit rend sa fenêtre non focalisable et le
 * focus d'écran passe à l'écran virtuel, mais la fenêtre de l'appli y avait DÉJÀ le focus (chaque écran garde le
 * sien) : elle ne reçoit aucun « focus gagné » et n'annonce rien. Le service de saisie croit toujours que Cockpit a
 * le focus et refuse d'ouvrir le clavier (« isInputMethodClientFocus: display ID mismatch. from client: 2 from
 * window: 0 », « Ignoring showSoftInput »). Seule une appli fraîchement lancée y échappait.
 *
 * Remède : une fenêtre de 1 px, transparente et focalisable, posée un instant sur l'écran virtuel. Elle prend le
 * focus, on la retire, la fenêtre de l'appli le REGAGNE pour de bon et l'annonce au service de saisie. Aucun cycle
 * de vie d'activité n'est touché (pas de pause de la vidéo). Demande le droit « superposition » (déjà accordé).
 */
object FocusKick {
    private const val TAG = "Cockpit"
    private val ui = Handler(Looper.getMainLooper())
    private var pending: View? = null

    fun kick(ctx: Context, displayId: Int) {
        if (displayId <= 0 || pending != null) return
        runCatching {
            val display = ctx.getSystemService(DisplayManager::class.java).getDisplay(displayId) ?: return
            val wctx = ctx.createDisplayContext(display).createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
            val wm = wctx.getSystemService(WindowManager::class.java)
            fun remove(v: View) { if (pending === v) { pending = null; runCatching { wm.removeViewImmediate(v) } } }
            val v = object : View(wctx) {
                override fun onWindowFocusChanged(has: Boolean) {
                    super.onWindowFocusChanged(has)
                    if (has) post { remove(this) }
                }
            }
            val lp = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.START
                title = "cockpit-focus"
            }
            pending = v
            wm.addView(v, lp)
            ui.postDelayed({ remove(v) }, 800)   // jamais plus longtemps, focus pris ou non
        }.onFailure { pending = null; Log.w(TAG, "focus de l'écran virtuel : $it") }
    }
}
