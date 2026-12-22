package io.github.lebruntho.cockpit.ui

import io.github.lebruntho.cockpit.tr
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/**
 * Bande d'état de Cockpit (08/12/2026), en haut de son panneau, à la place exacte de celle de la Tesla (y 0 à
 * [io.github.lebruntho.cockpit.Prefs.mapRect].top) :
 *  - à gauche, le bouton « écran Tesla » (silhouette de voiture, cible de [BUTTON_W] × toute la hauteur) puis le cadenas ;
 *  - à droite, Sentinelle (si active), réseau de la VOITURE, heure, température extérieure.
 * Profil, HomeLink et SOS ne sont pas lisibles : absents (accepté par l'utilisateur).
 *
 * Dessinée à la main (une vue, aucun enfant) : un redessin seulement quand une valeur affichée change. L'heure et la
 * température sont aux places relevées sur une capture réelle de la bande Tesla (emu-captures/2026-12-06-passe3b/e-14)
 * pour que l'heure ne « saute » pas quand Cockpit apparaît ou s'efface : heure finissant à x 1562, température
 * commençant vers x 1590 (repère écran, panneau de 740 à 1920). Consomme TOUS les doigts : rien ne part vers la Tesla.
 */
@SuppressLint("ViewConstructor")
class StatusBand(ctx: Context) : View(ctx) {
    /** Appui sur le bouton « écran Tesla » (doigt levé sur le bouton). */
    var onTesla: (() -> Unit)? = null

    private var car = CarStatus.NONE
    private var temp: String? = null
    private var time: String = ""

    private var fg = 0xFFF9FAF8.toInt()
    private var iconColor = 0xFFE6E7E5.toInt()
    private var bg = 0xFF2E2E2F.toInt()
    private var pressedBg = 0xFF444547.toInt()
    private var red = 0xFFE5373A.toInt()
    private var pressed = false

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = TEXT_PX }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private val rect = RectF()
    private val arc = RectF()

    init {
        isClickable = true   // la bande Tesla cachée dessous ne doit jamais recevoir un doigt par Cockpit
        contentDescription = tr("Back to the Tesla screen", "Revenir à l'écran Tesla")
    }

    fun paint(p: Palette) {
        bg = p.strip; setBackgroundColor(bg)
        fg = p.text; iconColor = p.icon; pressedBg = p.cardPressed; red = p.red
        textPaint.typeface = runCatching { Fonts.regular }.getOrNull()
        invalidate()
    }

    fun setCar(s: CarStatus) {
        if (s == car) return
        car = s; temp = StatusBandLogic.tempLabel(s.tempC); invalidate()
    }

    fun setTime(s: String) { if (s != time) { time = s; invalidate() } }

    // ---------------------------------------------------------------- doigts

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val onButton = e.x < BUTTON_W + SLOP && e.y >= -SLOP && e.y < height + SLOP
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> setPressedButton(e.x < BUTTON_W)
            MotionEvent.ACTION_MOVE -> if (pressed && !onButton) setPressedButton(false)
            MotionEvent.ACTION_UP -> { if (pressed && onButton) performClick(); setPressedButton(false) }
            MotionEvent.ACTION_CANCEL -> setPressedButton(false)
        }
        return true   // tout le reste de la bande avale aussi le doigt
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTesla?.invoke()
        return true
    }

    private fun setPressedButton(v: Boolean) { if (v != pressed) { pressed = v; invalidate() } }

    // ---------------------------------------------------------------- dessin

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cy = h * 0.57f

        if (pressed) {
            fill.color = pressedBg
            rect.set(6f, 4f, BUTTON_W - 6f, h - 4f)
            c.drawRoundRect(rect, Dim.R_BUTTON, Dim.R_BUTTON, fill)
        }
        drawCar(c, BUTTON_W / 2f, cy)
        car.lock?.let { drawLock(c, LOCK_CX, cy, it == LockState.LOCKED) }

        // Panneau aux mesures de la carte Tesla (≥ 900 px) : mêmes places que la bande Tesla ; sinon serré à droite.
        val wide = w >= 900f
        val tempLeft = if (wide) w - TEMP_FROM_RIGHT else w - 24f - (temp?.let { textPaint.measureText(it) } ?: 0f)
        val timeRight = if (wide) w - TIME_FROM_RIGHT else tempLeft - GAP
        val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        textPaint.color = fg
        temp?.let { c.drawText(it, tempLeft, baseline, textPaint) }
        var x = timeRight
        if (time.isNotEmpty()) {
            val tw = textPaint.measureText(time)
            c.drawText(time, timeRight - tw, baseline, textPaint)
            x = timeRight - tw
        }
        car.net?.let { n ->
            x -= GAP
            if (n.kind == NetKind.WIFI) { drawWifi(c, x - WIFI_W / 2f, cy); x -= WIFI_W }
            else { drawBars(c, x - BARS_W, cy, n.level); x -= BARS_W }
        }
        if (car.sentry) drawSentry(c, x - GAP + 2f - SENTRY_R, cy)
    }

    private fun withAlpha(color: Int, a: Float) = (color and 0x00FFFFFF) or ((((color ushr 24) and 0xFF) * a).toInt() shl 24)

    /** Silhouette de voiture de profil (bouton « écran Tesla ») : caisse, pavillon, deux roues détachées par le fond. */
    private fun drawCar(c: Canvas, cx: Float, cy: Float) {
        fill.color = iconColor
        path.reset()
        path.moveTo(cx - 9f, cy - 3f)
        path.lineTo(cx - 4f, cy - 9f)
        path.lineTo(cx + 7f, cy - 9f)
        path.lineTo(cx + 13f, cy - 3f)
        path.close()
        c.drawPath(path, fill)
        rect.set(cx - 18f, cy - 4f, cx + 18f, cy + 5f)
        c.drawRoundRect(rect, 4f, 4f, fill)
        stroke.color = bg; stroke.strokeWidth = 2.5f
        for (wx in floatArrayOf(cx - 10f, cx + 10f)) {
            c.drawCircle(wx, cy + 5f, 4f, fill)
            c.drawCircle(wx, cy + 5f, 5.2f, stroke)
        }
    }

    /** Cadenas au trait plein, comme la Tesla : corps arrondi, anse fermée ou ouverte (décalée à gauche). */
    private fun drawLock(c: Canvas, cx: Float, cy: Float, closed: Boolean) {
        fill.color = iconColor
        rect.set(cx - 10f, cy - 3f, cx + 10f, cy + 12f)   // corps : 20 × 15
        c.drawRoundRect(rect, 3f, 3f, fill)
        stroke.color = iconColor; stroke.strokeWidth = 3f
        path.reset()
        path.moveTo(cx - 6f, cy - 3f)
        path.lineTo(cx - 6f, cy - 7f)
        if (closed) {
            arc.set(cx - 6f, cy - 13f, cx + 6f, cy - 1f)
            path.arcTo(arc, 180f, 180f)
            path.lineTo(cx + 6f, cy - 3f)
        } else {
            // Anse ouverte : sa jambe droite entre dans le corps, la gauche pend dans le vide.
            arc.set(cx - 18f, cy - 13f, cx - 6f, cy - 1f)
            path.arcTo(arc, 0f, -180f)
            path.lineTo(cx - 18f, cy - 5f)
        }
        c.drawPath(path, stroke)
    }

    /** Wi-Fi de la voiture : point et trois arcs. */
    private fun drawWifi(c: Canvas, cx: Float, cy: Float) {
        val oy = cy + 10f
        fill.color = iconColor
        c.drawCircle(cx, oy - 1.5f, 2.5f, fill)
        stroke.strokeWidth = 3f; stroke.color = iconColor
        for (i in 1..StatusBandLogic.WIFI_LEVELS) {
            val r = 6f * i
            arc.set(cx - r, oy - r, cx + r, oy + r)
            c.drawArc(arc, 225f, 90f, false, stroke)
        }
    }

    /** Réseau mobile : cinq barres croissantes, celles non atteintes estompées. */
    private fun drawBars(c: Canvas, left: Float, cy: Float, level: Int) {
        val off = withAlpha(iconColor, 0.25f)
        val bottom = cy + 9f
        for (i in 1..StatusBandLogic.CELL_LEVELS) {
            fill.color = if (i <= level) iconColor else off
            val x = left + (i - 1) * (BAR_W + BAR_GAP)
            rect.set(x, bottom - 3f - 3.4f * i, x + BAR_W, bottom)
            c.drawRoundRect(rect, 1.5f, 1.5f, fill)
        }
    }

    /** Sentinelle active : point rouge cerclé, discret. */
    private fun drawSentry(c: Canvas, cx: Float, cy: Float) {
        stroke.color = iconColor; stroke.strokeWidth = 2f
        c.drawCircle(cx, cy + 1f, SENTRY_R, stroke)
        fill.color = red
        c.drawCircle(cx, cy + 1f, SENTRY_R - 4.5f, fill)
    }

    companion object {
        /** Texte de la bande (px) : chiffres de ~16 px de haut, comme l'heure Tesla. */
        const val TEXT_PX = 23f
        /** Cible du bouton « écran Tesla » (px, toute la hauteur de la bande, ≥ 80 × 52 demandé). */
        const val BUTTON_W = 96f
        /** Doigt qui glisse un peu hors du bouton avant de se lever : l'appui compte encore (en roulant). */
        const val SLOP = 24f
        /** Centre du cadenas (px depuis le bord gauche du panneau), juste après le bouton. */
        const val LOCK_CX = 124f
        /** Fin de l'heure : x 1562 à l'écran pour un panneau finissant à 1920. */
        const val TIME_FROM_RIGHT = 358f
        /** Début de la température (place du pictogramme météo Tesla, que Cockpit ne connaît pas). */
        const val TEMP_FROM_RIGHT = 330f
        const val GAP = 30f
        const val WIFI_W = 36f
        const val BAR_W = 4f
        const val BAR_GAP = 3f
        val BARS_W = StatusBandLogic.CELL_LEVELS * BAR_W + (StatusBandLogic.CELL_LEVELS - 1) * BAR_GAP
        const val SENTRY_R = 10f
    }
}
