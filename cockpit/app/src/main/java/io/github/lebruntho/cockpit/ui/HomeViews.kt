package io.github.lebruntho.cockpit.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import io.github.lebruntho.cockpit.R
import io.github.lebruntho.cockpit.home.UnreadCounter

/** Pastille rouge de non-lus (cercle, chiffre blanc ; « 9+ » au-delà de 9). Cachée à 0. */
@SuppressLint("ViewConstructor")
class Badge(ctx: Context, size: Float = 11f) : TextView(ctx) {
    private val bg = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    init {
        textSize = size; typeface = Fonts.semibold; includeFontPadding = false
        gravity = Gravity.CENTER; background = bg; maxLines = 1
        visibility = View.GONE
    }
    fun paint(p: Palette) { bg.setColor(p.red); setTextColor(p.onAccent) }
    fun set(n: Int) {
        val t = UnreadCounter.badgeText(n)
        visibility = if (t == null) View.GONE else View.VISIBLE
        if (t != null && text != t) text = t
    }
}

/**
 * Case de l'en-tête (72 × 64 au moins) : glyphe au trait (teinté) ou icône d'appli (couleurs d'origine).
 * Surlignage 56 × 52 arrondi quand elle désigne ce qui est affiché (accueil, appli courante, réglages ouverts).
 */
@SuppressLint("ViewConstructor")
class HeadButton(ctx: Context, res: Int = 0, iconPx: Int = 30) : FrameLayout(ctx) {
    private val surface = Surface(Dim.R_BUTTON)
    val image: ImageView = if (res != 0) ctx.icon(res) else ImageView(ctx).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val glyph = res != 0
    val badge = Badge(ctx, 10f)
    var on = false; private set

    init {
        isClickable = true
        pressScale()
        background = InsetDrawable(surface.drawable, 8, 6, 8, 6)
        addView(image, LayoutParams(iconPx, iconPx, Gravity.CENTER))
        addView(badge, LayoutParams(22, 22, Gravity.TOP or Gravity.END).apply { topMargin = 4; rightMargin = 6 })
    }

    fun setIcon(d: Drawable?) { image.setImageDrawable(d) }

    /** Icône voilée à [alpha] (appli « son seul » en roulant), 1 = normale. Le surlignage et la pastille ne changent pas. */
    fun setIconAlpha(alpha: Float) { if (image.alpha != alpha) image.alpha = alpha }

    fun paint(p: Palette, on: Boolean = this.on) {
        this.on = on
        surface.paint(if (on) p.segOn else 0, p.cardPressed)
        if (glyph) image.tint(p.icon)
        badge.paint(p)
    }
}
