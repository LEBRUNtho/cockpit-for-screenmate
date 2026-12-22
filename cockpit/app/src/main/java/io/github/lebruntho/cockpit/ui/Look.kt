package io.github.lebruntho.cockpit.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lebruntho.cockpit.R

/**
 * Langage visuel de Cockpit, calé sur l'interface Tesla : police Inter (OFL, proche des sans-serif
 * géométriques de Tesla — pas de police propriétaire), cartes aux coins arrondis, icônes au trait
 * teintées, interrupteur et sélecteur segmenté façon Tesla, transitions ≤ 200 ms.
 *
 * [Themer] tient la palette courante et ré-applique chaque élément quand elle change (fondu de 180 ms
 * entre jour et nuit).
 */
object Fonts {
    lateinit var regular: Typeface; private set
    lateinit var medium: Typeface; private set
    lateinit var semibold: Typeface; private set
    private var ready = false

    fun init(ctx: Context) {
        if (ready) return
        regular = runCatching { ctx.resources.getFont(R.font.inter_regular) }.getOrDefault(Typeface.DEFAULT)
        medium = runCatching { ctx.resources.getFont(R.font.inter_medium) }.getOrDefault(Typeface.DEFAULT)
        semibold = runCatching { ctx.resources.getFont(R.font.inter_semibold) }.getOrDefault(Typeface.DEFAULT_BOLD)
        ready = true
    }
}

/** Mesures communes (px, écran 1920×1200 à 240 ppp). */
object Dim {
    /** Rayon des cartes (Tesla : ~10–12 px mesurés). */
    const val R_CARD = 14f
    const val R_BUTTON = 12f
    /** Cible tactile minimale en voiture. */
    const val TOUCH = 72
    const val FADE_MS = 160L
    const val THEME_MS = 180L
}

/** Palette courante + éléments à repeindre quand elle change. */
class Themer(initial: Palette) {
    var p: Palette = initial; private set
    /** Palette visée (fin du fondu en cours). */
    var target: Palette = initial; private set
    private val appliers = ArrayList<(Palette) -> Unit>()
    private var anim: ValueAnimator? = null

    /** Enregistre un élément et le peint aussitôt. */
    fun on(f: (Palette) -> Unit) { appliers += f; f(p) }

    fun set(next: Palette, animate: Boolean) {
        if (next == target && anim == null && next == p) return
        target = next
        anim?.cancel(); anim = null
        if (!animate) { p = next; paintAll(); return }
        val from = p
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = Dim.THEME_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { a ->
                p = Palette.lerp(from, next, a.animatedValue as Float)
                paintAll()
            }
            start()
        }
    }

    private fun paintAll() { for (f in appliers) f(p) }
}

/** Fond arrondi à deux états (repos / touché), recoloré par le thème. */
class Surface(radius: Float = Dim.R_CARD, radii: FloatArray? = null) {
    private val normal = GradientDrawable()
    private val pressed = GradientDrawable()
    val drawable: Drawable

    init {
        for (g in listOf(normal, pressed)) if (radii != null) g.cornerRadii = radii else g.cornerRadius = radius
        drawable = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
            setExitFadeDuration(120)
        }
    }

    fun paint(color: Int, pressedColor: Int = color, stroke: Int = 0, strokeW: Int = 2) {
        normal.setColor(color); pressed.setColor(pressedColor)
        if (stroke != 0) { normal.setStroke(strokeW, stroke); pressed.setStroke(strokeW, stroke) }
        else { normal.setStroke(0, 0); pressed.setStroke(0, 0) }
    }
}

// ---------------------------------------------------------------- fabriques

fun Context.text(size: Float, font: Typeface = Fonts.regular, lines: Int = 1): TextView = TextView(this).apply {
    textSize = size; typeface = font; includeFontPadding = false
    if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
}

fun Context.icon(res: Int): ImageView = ImageView(this).apply {
    setImageResource(res); scaleType = ImageView.ScaleType.FIT_CENTER
}

fun ImageView.tint(color: Int) { imageTintList = ColorStateList.valueOf(color) }

/** Bouton icône carré (cible ≥ 72 px), fond discret visible seulement quand on le touche. */
@SuppressLint("ViewConstructor")
class IconButton(ctx: Context, res: Int, iconPx: Int = 34) : LinearLayout(ctx) {
    val image = ctx.icon(res)
    val surface = Surface(Dim.R_BUTTON)
    init {
        gravity = Gravity.CENTER
        isClickable = true
        background = surface.drawable
        addView(image, LayoutParams(iconPx, iconPx))
    }
    fun paint(p: Palette, filled: Boolean = false) {
        surface.paint(if (filled) p.card else 0, p.cardPressed)
        image.tint(p.icon)
    }
}

/** Bouton à libellé : plein (accent / couleur) ou secondaire (carte). */
@SuppressLint("ViewConstructor")
class PillButton(ctx: Context, label: String, size: Float = 17f) : LinearLayout(ctx) {
    val label: TextView = ctx.text(size, Fonts.semibold).apply { text = label; gravity = Gravity.CENTER }
    private val surface = Surface(Dim.R_BUTTON)
    private var leading: ImageView? = null
    init {
        gravity = Gravity.CENTER
        isClickable = true
        background = surface.drawable
        setPadding(22, 0, 22, 0)
        addView(this.label, LayoutParams(-2, -2))
    }
    fun withIcon(res: Int, px: Int = 28): PillButton {
        val i = context.icon(res); leading = i
        addView(i, 0, LayoutParams(px, px).apply { rightMargin = 12 })
        return this
    }
    /** Teinte du texte et de l'icône après [paint] (texte sombre sur un fond clair comme l'orange d'alerte). */
    fun tintContent(c: Int) { label.setTextColor(c); leading?.tint(c) }
    /** [fill] = 0 : bouton secondaire (fond [base], texte normal). */
    fun paint(p: Palette, fill: Int = 0, base: Int = if (p.dark) p.cardPressed else p.segTrack, stroke: Int = 0) {
        if (fill == 0) {
            surface.paint(base, Palette.mix(base, p.text, 0.12f), stroke)
            label.setTextColor(p.text); leading?.tint(p.icon)
        } else {
            surface.paint(fill, Palette.mix(fill, 0xFF000000.toInt(), 0.18f))
            label.setTextColor(p.onAccent); leading?.tint(p.onAccent)
        }
    }
}

/**
 * Interrupteur façon Tesla (rail arrondi bleu quand il est allumé, pastille blanche), 150 ms de course.
 * [onChange] n'est appelé que pour un geste de l'utilisateur, jamais pour [setOn] (programmatique).
 */
class TeslaToggle(ctx: Context) : View(ctx) {
    var onChange: ((Boolean) -> Unit)? = null
    var isOn = false; private set
    private var pos = 0f
    private var anim: ValueAnimator? = null
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { setShadowLayer(3f, 0f, 1f, 0x40000000) }
    private val r = RectF()
    private var onColor = 0xFF3569F0.toInt()
    private var offColor = 0xFF5D5E61.toInt()

    init { isClickable = true }

    fun paint(p: Palette) { onColor = p.accent; offColor = p.toggleOff; invalidate() }

    fun setOn(on: Boolean, animate: Boolean = false) {
        if (on == isOn && anim == null) return
        isOn = on
        anim?.cancel(); anim = null
        val to = if (on) 1f else 0f
        if (!animate || !isAttachedToWindow) { pos = to; invalidate(); return }
        anim = ValueAnimator.ofFloat(pos, to).apply {
            duration = 150; interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
            addUpdateListener { pos = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    /** 96 × 72 px par défaut (cible tactile confortable autour du rail). */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(96, widthMeasureSpec), resolveSize(Dim.TOUCH, heightMeasureSpec))
    }

    override fun performClick(): Boolean {
        super.performClick()
        setOn(!isOn, animate = true)
        onChange?.invoke(isOn)
        return true
    }

    override fun onDraw(c: Canvas) {
        // Rail de 76×40 centré dans la vue (la vue elle-même reste une cible de 72 px de haut au moins).
        val w = 76f; val h = 40f
        val left = (width - w) / 2f; val top = (height - h) / 2f
        r.set(left, top, left + w, top + h)
        track.color = Palette.mix(offColor, onColor, pos)
        c.drawRoundRect(r, h / 2, h / 2, track)
        val k = h - 8f
        val cx = left + 4f + k / 2 + (w - 8f - k) * pos
        knob.color = 0xFFF9FAF8.toInt()
        c.drawCircle(cx, top + h / 2, k / 2, knob)
    }
}

/** Sélecteur segmenté façon Tesla : rail gris, segment choisi plus clair. */
@SuppressLint("ViewConstructor")
class Segmented(ctx: Context, private val labels: List<String>, size: Float = 16f) : LinearLayout(ctx) {
    var onSelect: ((Int) -> Unit)? = null
    var selected = -1; private set
    private val trackBg = GradientDrawable().apply { cornerRadius = Dim.R_BUTTON }
    private val items = labels.mapIndexed { i, l ->
        val surface = Surface(Dim.R_BUTTON - 3f)
        val t = ctx.text(size, Fonts.medium).apply {
            text = l; gravity = Gravity.CENTER; background = surface.drawable; isClickable = true
            setPadding(18, 0, 18, 0)
            setOnClickListener { select(i); onSelect?.invoke(i) }
        }
        t to surface
    }
    private var pal: Palette? = null

    init {
        orientation = HORIZONTAL
        background = trackBg
        setPadding(5, 5, 5, 5)
        // Largeur proportionnelle au libellé (« Plein écran », « Suivre la Tesla » ne sont pas tronqués).
        for ((t, _) in items) addView(t, LayoutParams(0, -1, (t.text.length + 6).toFloat()))
    }

    fun select(i: Int) { selected = i; pal?.let { paint(it) } }

    fun paint(p: Palette) {
        pal = p
        trackBg.setColor(p.segTrack)
        items.forEachIndexed { i, (t, s) ->
            val on = i == selected
            s.paint(if (on) p.segOn else 0, if (on) p.segOn else Palette.alpha(p.cardPressed, 0xCC))
            t.setTextColor(if (on) p.text else p.text2)
            t.typeface = if (on) Fonts.semibold else Fonts.medium
            t.elevation = if (on && !p.dark) 2f else 0f
        }
    }
}

// ---------------------------------------------------------------- transitions

/**
 * Retour au toucher : la vue se resserre ([Press.SCALE], 80 ms) tant qu'elle est touchée, puis revient (120 ms).
 * Porté par l'état « touché » de la vue (aucun écouteur de doigt ajouté, les clics et appuis longs sont inchangés) :
 * rien ne s'anime sans doigt posé. [widthPx] : largeur d'un élément large, pour borner le resserrement.
 */
fun View.pressScale(widthPx: Int = 0) {
    val s = Press.scaleFor(widthPx)
    fun to(scale: Float, ms: Long) = android.animation.AnimatorSet().apply {
        playTogether(
            android.animation.ObjectAnimator().apply { setProperty(View.SCALE_X); setFloatValues(scale) },
            android.animation.ObjectAnimator().apply { setProperty(View.SCALE_Y); setFloatValues(scale) },
        )
        duration = ms; interpolator = DecelerateInterpolator()
    }
    stateListAnimator = android.animation.StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed), to(s, Press.DOWN_MS))
        addState(intArrayOf(), to(1f, Press.UP_MS))
    }
}

/**
 * Apparition en fondu (+ léger glissé) ; la visibilité, elle, change tout de suite.
 * Le temps du fondu, la vue est dessinée UNE fois dans une texture que la puce graphique ne fait plus que mélanger
 * (withLayer) : sans cela tout son contenu est redessiné hors écran à chaque image du fondu. Exception : une vue qui
 * contient une surface affichée (zone d'applis), dont le « trou » dans la fenêtre n'a jamais été essayé dans une texture.
 */
fun View.fadeIn(dy: Float = 0f, ms: Long = Dim.FADE_MS) {
    animate().cancel()
    alpha = 0f; translationY = dy
    val a = animate().alpha(1f).translationY(0f).setDuration(ms).setInterpolator(DecelerateInterpolator())
    // Grand glissé (ouverture du doigt, ~180 px) : PAS de texture. Sur le boîtier, la texture + le glissé laissaient le
    // haut du panneau non dessiné à l'arrivée (bande de la hauteur du glissé, image Tesla visible : 02/12/2026).
    if (!holdsVisibleSurface() && kotlin.math.abs(dy) <= 20f) a.withLayer()
    // Arrivée : nouvelle mise en page. La zone « transparente » de la fenêtre (où l'image Tesla passe à travers,
    // à cause de la SurfaceView plein écran) n'est recalculée qu'à une mise en page, pas pendant un glissé : sans
    // cela elle restait celle du DÉPART (panneau décalé de dy) et le haut du panneau laissait voir la Tesla.
    a.withEndAction { requestLayout(); invalidate() }
    a.start()
}

/** Vrai si la vue est, ou contient, une SurfaceView visible. */
private fun View.holdsVisibleSurface(): Boolean {
    if (visibility != View.VISIBLE) return false
    if (this is android.view.SurfaceView) return true
    if (this is android.view.ViewGroup) for (i in 0 until childCount) if (getChildAt(i).holdsVisibleSurface()) return true
    return false
}

