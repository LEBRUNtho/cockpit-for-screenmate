package io.github.lebruntho.cockpit.notif

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import io.github.lebruntho.cockpit.R
import io.github.lebruntho.cockpit.ui.Fonts
import io.github.lebruntho.cockpit.ui.Palette
import io.github.lebruntho.cockpit.ui.fadeIn
import io.github.lebruntho.cockpit.ui.icon
import io.github.lebruntho.cockpit.ui.text
import io.github.lebruntho.cockpit.ui.tint
import kotlin.math.abs

/**
 * Bandeau de notification de Cockpit, posé en haut de la zone d'applis (donc toujours dans le
 * rectangle de la carte en Conduite, à droite de la bande conduite en Plein écran).
 * Icône de l'appli + « Appli · titre » + texte sur 2 lignes (à l'arrêt ; en roulant « Nouveau message » pour un
 * message, sinon le nom de l'appli seul et « Nouvelle notification »), compteur si plusieurs. Toucher = ouvrir,
 * glisser sur le côté ou vers le haut = fermer. Il absorbe tous les doigts (rien ne traverse vers l'appli).
 */
@SuppressLint("ViewConstructor")
class NotifBanner(ctx: Context) : LinearLayout(ctx) {
    private val icon = ImageView(ctx)
    private val glyph = ctx.icon(R.drawable.ic_mail)
    private val title = ctx.text(20f, Fonts.semibold)
    private val body = ctx.text(18f, Fonts.regular, lines = 2)
    private val badge = ctx.text(15f, Fonts.semibold)
    private val bg = GradientDrawable().apply { cornerRadius = 16f }
    private val badgeBg = GradientDrawable().apply { cornerRadius = 20f }

    var onOpen: (() -> Unit)? = null
    var onDismiss: (() -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(24, 18, 24, 18)
        minimumHeight = 104
        background = bg
        val iconBox = FrameLayout(ctx).apply {
            addView(icon, FrameLayout.LayoutParams(-1, -1))
            addView(glyph, FrameLayout.LayoutParams(40, 40, Gravity.CENTER))
        }
        addView(iconBox, LayoutParams(64, 64).apply { rightMargin = 22 })
        val texts = LinearLayout(ctx).apply { orientation = VERTICAL }
        body.setLineSpacing(4f, 1f)
        texts.addView(title, LayoutParams(-1, -2))
        texts.addView(body, LayoutParams(-1, -2).apply { topMargin = 6 })
        addView(texts, LayoutParams(0, -2, 1f))
        badge.apply {
            gravity = Gravity.CENTER; background = badgeBg
            setPadding(14, 0, 14, 0)
            visibility = GONE
        }
        addView(badge, LayoutParams(-2, 40).apply { leftMargin = 16 })
        visibility = GONE
    }

    /** Couleurs du thème (carte flottante Tesla : fond de carte, ombre discrète de jour, filet de nuit). */
    fun paint(p: Palette) {
        bg.setColor(p.card)
        if (p.floatStroke != 0) bg.setStroke(2, p.floatStroke) else bg.setStroke(0, 0)
        elevation = p.elevation * 1.5f
        title.setTextColor(p.text); body.setTextColor(p.text2)
        glyph.tint(p.icon)
        badgeBg.setColor(p.accent); badge.setTextColor(p.onAccent)
    }

    /** Bandeau actuellement montré (un même bandeau mis à jour garde sa position pendant un glissé). */
    private var entry: Any? = null

    /**
     * [moving] : en roulant, le contenu du message est remplacé par « Nouveau message » ([NotifFilter.bodyFor]) ;
     * [keepText] : texte qui n'est pas un contenu de message (appelant d'un appel manqué), gardé ;
     * [message] : message d'une personne, seul cas où le titre (expéditeur) reste en roulant ([NotifFilter.linesFor]).
     */
    fun show(e: NotifQueue.Entry<*>, appIcon: Drawable?, moving: Boolean = false, keepText: Boolean = false, message: Boolean = false) {
        if (e.summary) {
            title.text = "${e.count} notifications"
            body.text = e.labels.joinToString(", ")
            icon.setImageDrawable(null); glyph.visibility = VISIBLE
        } else {
            val l = NotifFilter.linesFor(moving, e.label, e.title, e.text, message, keepText)
            title.text = l.head
            body.text = l.body
            icon.setImageDrawable(appIcon); glyph.visibility = if (appIcon == null) VISIBLE else GONE
        }
        body.visibility = if (body.text.isNullOrEmpty()) GONE else VISIBLE
        badge.visibility = if (e.count > 1 && !e.summary) VISIBLE else GONE
        badge.text = "${e.count}"
        val fresh = e !== entry || visibility != VISIBLE
        if (fresh) {
            animate().cancel()
            translationX = 0f; translationY = 0f; alpha = 1f
            dragging = false
        }
        val appear = visibility != VISIBLE
        entry = e
        visibility = VISIBLE
        if (appear) fadeIn(dy = -16f)
    }

    fun hide() { visibility = GONE; entry = null }

    /** Texte sur 1 ligne en roulant (coup d'œil), 2 lignes à l'arrêt. */
    fun setBodyLines(n: Int) { if (body.maxLines != n) body.maxLines = n }

    /** Pas plus de [MAX_W] px de large, même dans la zone pleine largeur du mode Plein écran. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        super.onMeasure(if (w > MAX_W) MeasureSpec.makeMeasureSpec(MAX_W, MeasureSpec.EXACTLY) else widthMeasureSpec, heightMeasureSpec)
    }

    // ---- doigts : toucher = ouvrir, glisser = fermer

    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; dragging = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downX; val dy = ev.rawY - downY
                if (!dragging && (abs(dx) > SLOP || dy < -SLOP)) dragging = true
                if (dragging) {
                    translationX = dx
                    translationY = dy.coerceAtMost(0f)
                    alpha = (1f - abs(dx) / (width.coerceAtLeast(1) * 0.8f)).coerceIn(0.2f, 1f)
                }
            }
            MotionEvent.ACTION_UP -> {
                val dx = ev.rawX - downX; val dy = ev.rawY - downY
                when {
                    abs(dx) > DISMISS_X || dy < -DISMISS_Y -> {
                        val gone = entry
                        animate().translationX(if (dx < 0) -width.toFloat() else width.toFloat())
                            .alpha(0f).setDuration(140).withEndAction { if (entry === gone) onDismiss?.invoke() }.start()
                    }
                    !dragging -> onOpen?.invoke()
                    else -> animate().translationX(0f).translationY(0f).alpha(1f).setDuration(120).start()
                }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                animate().translationX(0f).translationY(0f).alpha(1f).setDuration(120).start()
            }
        }
        return true
    }

    private companion object {
        const val SLOP = 18f
        const val DISMISS_X = 160f
        const val DISMISS_Y = 50f
        const val MAX_W = 1100
    }
}
