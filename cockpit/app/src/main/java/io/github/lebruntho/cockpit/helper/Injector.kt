package io.github.lebruntho.cockpit.helper

import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent

/**
 * Injection d'événements tactiles et de touches dans l'écran VIRTUEL des applis (jamais dans l'écran
 * réel, jamais vers la voiture). Cockpit capte les doigts sur sa zone et les transmet ici, coordonnées
 * déjà ramenées à l'écran virtuel.
 */
class Injector {
    private val im: Any by lazy {
        runCatching { Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null) }
            .getOrNull() ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)!!
    }
    private val inject by lazy { im.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType) }
    private val setDisplayId by lazy { InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType) }

    private fun send(ev: InputEvent, displayId: Int) {
        setDisplayId.invoke(ev, displayId)
        try {
            inject.invoke(im, ev, 0 /* INJECT_INPUT_EVENT_MODE_ASYNC */)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    /**
     * Injecte un événement du flux. L'heure fournie par l'appli est respectée (vitesse des gestes
     * exacte) tant qu'elle est plausible : ni dans le futur, ni vieille de plus de 2 s (Android
     * jette les événements périmés).
     */
    fun touch(displayId: Int, e: TouchEvent, actionOverride: Int? = null) {
        require(displayId > 0) { "écran virtuel absent" }
        val now = SystemClock.uptimeMillis()
        val t = e.eventTime?.takeIf { actionOverride == null && it <= now && now - it <= 2000 } ?: now
        val props = Array(e.count) { i ->
            MotionEvent.PointerProperties().apply { id = e.ids[i]; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(e.count) { i ->
            MotionEvent.PointerCoords().apply { x = e.xs[i]; y = e.ys[i]; pressure = 1f; size = 1f }
        }
        val action = actionOverride ?: (e.action or (e.index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
        val ev = MotionEvent.obtain(minOf(e.downTime, t), t, action, e.count, props, coords,
            0, 0, 1f, 1f, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { send(ev, displayId) } finally { ev.recycle() }
    }

    /** Annule le geste en cours (flux tactile fermé en plein geste) à partir de son dernier événement. */
    fun cancel(displayId: Int, last: TouchEvent) = touch(displayId, last, MotionEvent.ACTION_CANCEL)

    /** Appui bref sur une touche (Retour, lecture/pause…) dans l'écran virtuel. */
    fun key(displayId: Int, code: Int) {
        require(displayId > 0) { "écran virtuel absent" }
        require(code in ALLOWED_KEYS) { "touche non autorisée" }
        val now = SystemClock.uptimeMillis()
        for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            val ev = KeyEvent(now, now, a, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
            send(ev, displayId)
        }
    }

    companion object {
        val ALLOWED_KEYS = setOf(
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT,
            KeyEvent.KEYCODE_MEDIA_PREVIOUS,
        )
    }
}
