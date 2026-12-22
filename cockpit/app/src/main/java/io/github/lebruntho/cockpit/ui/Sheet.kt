package io.github.lebruntho.cockpit.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.github.lebruntho.cockpit.R

/**
 * Panneau maison façon Tesla (remplace les boîtes de dialogue système) : voile + carte centrée, en-tête
 * avec titre et ✕, rangées sur cartes, boutons de 72 px. Il vit DANS le panneau de Cockpit (rectangle de
 * la carte en Conduite) : il ne recouvre jamais le panneau gauche ni la barre du bas Tesla.
 *
 * Deux présentations : la CARTE flottante sur un voile (confirmations, petit menu d'une appli), à la hauteur de son
 * contenu ; et la PAGE (`fill`, réglages et leurs sous-pages) qui occupe tout le panneau, sans voile, de hauteur
 * fixe : la colonne de gauche ne bouge pas d'un onglet à l'autre, seul le contenu de droite défile.
 */
@SuppressLint("ViewConstructor")
class SheetHost(ctx: Context, private val themer: Themer) : FrameLayout(ctx) {
    private val local = ArrayList<(Palette) -> Unit>()
    private val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; isClickable = true }
    private val cardBg = GradientDrawable().apply { cornerRadius = 18f }
    private val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    private val scroll = BoundedScroll(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
    private val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    /** Colonne de gauche des réglages ([menu]) : absente des autres panneaux. */
    private val menuCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = GONE }
    private val split = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    /** ⓘ d'une rangée touché : la phrase d'explication (affichée en message bref par l'activité). */
    var onInfo: ((String) -> Unit)? = null
    private var builder: (SheetHost.() -> Unit)? = null
    private var wantedW = 980
    /** Vrai pour une PAGE (réglages), faux pour une carte flottante ; connu dès [onOpened]. */
    var fill = false; private set
    /** Appelé à la fermeture (✕, voile, [close]). */
    var onClosed: (() -> Unit)? = null
    /** Appelé à chaque ouverture (avant l'affichage). */
    var onOpened: (() -> Unit)? = null

    val showing: Boolean get() = visibility == VISIBLE

    init {
        visibility = GONE
        isClickable = true                      // le voile absorbe les doigts (rien ne passe à l'appli)
        setOnClickListener { close() }          // toucher le voile = fermer
        card.background = cardBg
        card.setPadding(28, 12, 28, 28)
        card.addView(head, LinearLayout.LayoutParams(-1, 88))
        scroll.addView(body, LayoutParams(-1, -2))
        split.addView(menuCol, LinearLayout.LayoutParams(MENU_W, -2).apply { rightMargin = 24 })
        split.addView(scroll, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(split, LinearLayout.LayoutParams(-1, -2))
        addView(card, LayoutParams(wantedW, -2, Gravity.CENTER))
        themer.on { p ->
            paintFrame(p)
            for (f in local) f(p)
        }
    }

    /** Voile et carte flottante, ou page pleine sur le fond du panneau. */
    private fun paintFrame(p: Palette) {
        setBackgroundColor(if (fill) p.bg else p.scrim)
        cardBg.setColor(p.bg)
        cardBg.cornerRadius = if (fill) 0f else 18f
        if (!fill && p.floatStroke != 0) cardBg.setStroke(2, p.floatStroke) else cardBg.setStroke(0, 0)
        card.elevation = if (fill) 0f else p.elevation * 2
    }

    /** Peint [f] tout de suite puis à chaque changement de thème, tant que ce contenu est affiché. */
    fun on(f: (Palette) -> Unit) { local += f; f(themer.p) }

    fun open(width: Int, fill: Boolean = false, build: SheetHost.() -> Unit) {
        val first = !showing
        builder = build
        wantedW = width
        this.fill = fill
        onOpened?.invoke()
        rebuild(keepScroll = false)
        visibility = VISIBLE
        if (first) { alpha = 0f; card.scaleX = 0.97f; card.scaleY = 0.97f
            animate().alpha(1f).setDuration(Dim.FADE_MS).start()
            card.animate().scaleX(1f).scaleY(1f).setDuration(Dim.FADE_MS).start()
        }
    }

    /** Reconstruit le contenu affiché (après un changement d'état), position de défilement gardée. */
    fun refresh() { if (showing) rebuild(keepScroll = true) }

    private fun rebuild(keepScroll: Boolean) {
        val y = if (keepScroll) scroll.scrollY else 0
        local.clear(); head.removeAllViews(); body.removeAllViews()
        menuCol.removeAllViews(); menuCol.visibility = GONE
        (card.layoutParams as LayoutParams).apply { width = wantedW; height = if (fill) -1 else -2 }
        (split.layoutParams as LinearLayout.LayoutParams).apply { height = if (fill) 0 else -2; weight = if (fill) 1f else 0f }
        card.setPadding(28, if (fill) 4 else 12, 28, if (fill) 0 else 28)
        scroll.fill = fill
        body.setPadding(0, 0, 0, if (fill) 28 else 0)
        paintFrame(themer.p)
        builder?.invoke(this)
        card.requestLayout()
        post { scroll.scrollTo(0, y) }
    }

    /** La carte ne dépasse jamais le panneau : au-delà, le corps défile. */
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (h > 0) scroll.maxH = (h - 48 - 88 - 40).coerceAtLeast(200)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private class BoundedScroll(ctx: Context) : ScrollView(ctx) {
        var maxH = (1 shl 29)
        /** Page : toute la hauteur offerte par la carte (le contenu défile dedans). */
        var fill = false
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (fill) super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            else super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
        }
    }

    fun close() {
        if (!showing) return
        builder = null
        local.clear()
        visibility = GONE
        onClosed?.invoke()
    }

    // ---------------------------------------------------------------- éléments

    fun header(title: String, back: (() -> Unit)? = null) {
        if (back != null) {
            val b = IconButton(context, R.drawable.ic_back, 34).apply { setOnClickListener { back() } }
            head.addView(b, LinearLayout.LayoutParams(Dim.TOUCH, Dim.TOUCH).apply { rightMargin = 8 })
            on { b.paint(it) }
        }
        val t = context.text(22f, Fonts.semibold).apply { text = title }
        head.addView(t, LinearLayout.LayoutParams(0, -2, 1f))
        val x = IconButton(context, R.drawable.ic_close, 32).apply { setOnClickListener { close() } }
        head.addView(x, LinearLayout.LayoutParams(Dim.TOUCH, Dim.TOUCH))
        on { p -> t.setTextColor(p.text); x.paint(p) }
    }

    /**
     * Colonne de gauche façon réglages Tesla : entrées de 72 px (icône 28 + libellé 20), l'entrée [selected] sur fond
     * de carte. Le contenu de droite est ce que le constructeur ajoute ensuite (rangées).
     */
    fun menu(items: List<Pair<String, Int>>, selected: Int, onSelect: (Int) -> Unit) {
        menuCol.visibility = VISIBLE
        items.forEachIndexed { i, (label, res) ->
            val surface = Surface(12f)
            val ic = context.icon(res)
            val t = context.text(20f, Fonts.medium).apply { text = label }
            val e = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(20, 0, 16, 0); background = surface.drawable; isClickable = true
                setOnClickListener { if (i != selected) onSelect(i) }
                addView(ic, LinearLayout.LayoutParams(28, 28).apply { rightMargin = 18 })
                addView(t, LinearLayout.LayoutParams(0, -2, 1f))
            }
            menuCol.addView(e, LinearLayout.LayoutParams(-1, 72).apply { bottomMargin = 6 })
            on { p ->
                surface.paint(if (i == selected) p.card else 0, p.cardPressed)
                t.setTextColor(if (i == selected) p.text else p.text2); ic.tint(if (i == selected) p.icon else p.text2)
            }
        }
    }

    /** Titre de section (gris, au-dessus d'un groupe de rangées). */
    fun section(title: String) {
        val t = context.text(15f, Fonts.medium).apply { text = title; setPadding(6, 22, 6, 10) }
        body.addView(t, LinearLayout.LayoutParams(-1, -2))
        on { t.setTextColor(it.text2) }
    }

    /**
     * Rangée sur carte : titre, sous-titre (jusqu'à 3 lignes), commande à droite. [onClick] : toute la
     * rangée réagit. Renvoie le sous-titre (pour le mettre à jour sans tout reconstruire).
     */
    fun row(title: String, sub: String? = null, control: View? = null, controlW: Int = -2, info: String? = null, onClick: (() -> Unit)? = null): TextView {
        val surface = Surface(Dim.R_CARD)
        val r = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 88; setPadding(26, 14, 18, 14); background = surface.drawable
            if (onClick != null) { isClickable = true; setOnClickListener { onClick() } }
        }
        val texts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val t = context.text(20f, Fonts.medium, lines = 2).apply { text = title }
        // ⓘ : explication à la demande, jamais de sous-titre bavard (style des réglages Tesla).
        val i = info?.let { msg -> IconButton(context, R.drawable.ic_info, 26).apply { setOnClickListener { onInfo?.invoke(msg) } } }
        val s = context.text(15f, Fonts.regular, lines = 3).apply {
            text = sub ?: ""; visibility = if (sub.isNullOrEmpty()) GONE else VISIBLE
            setLineSpacing(4f, 1f)
        }
        if (i == null) texts.addView(t, LinearLayout.LayoutParams(-1, -2))
        else texts.addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(t, LinearLayout.LayoutParams(-2, -2))
            addView(i, LinearLayout.LayoutParams(Dim.TOUCH, Dim.TOUCH).apply { setMargins(0, -8, 0, -8) })
        }, LinearLayout.LayoutParams(-1, -2))
        texts.addView(s, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 6 })
        r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (control != null) r.addView(control, LinearLayout.LayoutParams(controlW, Dim.TOUCH).apply { leftMargin = 20 })
        body.addView(r, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 })
        on { p ->
            surface.paint(p.card, if (onClick != null) p.cardPressed else p.card)
            r.elevation = if (p.dark) 0f else 1.5f
            t.setTextColor(p.text); s.setTextColor(p.text2)
            i?.paint(p); i?.image?.tint(p.text3)
        }
        return s
    }

    /** Paragraphe libre. */
    fun message(text: String) {
        val t = context.text(17f, Fonts.regular, lines = 0).apply { this.text = text; setLineSpacing(6f, 1f); setPadding(6, 8, 6, 18) }
        body.addView(t, LinearLayout.LayoutParams(-1, -2))
        on { t.setTextColor(it.text2) }
    }

    /** Vue libre (champ de saisie…). */
    fun view(v: View, h: Int = -2) { body.addView(v, LinearLayout.LayoutParams(-1, h).apply { bottomMargin = 14 }) }

    /** Rangée de boutons alignés à droite. */
    fun buttons(vararg b: View) {
        val r = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        for (x in b) r.addView(x, LinearLayout.LayoutParams(-2, Dim.TOUCH).apply { leftMargin = 14 })
        body.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = 10 })
    }

    /** Petit texte de pied (version…). */
    companion object {
        /** Largeur de la colonne de gauche des réglages (px). */
        const val MENU_W = 280
        /** Largeur maximale d'une page (Plein écran : au-delà les rangées s'étirent trop). */
        const val PAGE_MAX_W = 1280
    }

    fun footnote(text: String) {
        val t = context.text(13f, Fonts.regular, lines = 2).apply { this.text = text; gravity = Gravity.CENTER; setPadding(0, 14, 0, 0) }
        body.addView(t, LinearLayout.LayoutParams(-1, -2))
        on { t.setTextColor(it.text3) }
    }
}

/**
 * Message bref façon Tesla (remplace les Toast d'Android, qui s'affichaient en bas de l'écran réel, sur
 * la barre du bas Tesla) : carte posée en bas de la zone de Cockpit, 3,5 s, fondu. La vue elle-même est
 * une bande transparente de la largeur de la zone (les doigts la traversent) ; la carte y est centrée en bas.
 */
@SuppressLint("ViewConstructor")
class Snack(ctx: Context, themer: Themer) : FrameLayout(ctx) {
    private val t = ctx.text(16f, Fonts.medium, lines = 3).apply { setLineSpacing(4f, 1f); maxWidth = 844 }
    private val bg = GradientDrawable().apply { cornerRadius = Dim.R_CARD }
    private val card = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(28, 20, 28, 20); background = bg
        addView(t, LinearLayout.LayoutParams(-2, -2))
    }
    private val hideRun = Runnable { animate().alpha(0f).setDuration(Dim.FADE_MS).withEndAction { visibility = GONE }.start() }

    init {
        visibility = GONE
        clipToPadding = false; clipChildren = false
        setPadding(0, 0, 0, 12)
        addView(card, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        themer.on { p ->
            bg.setColor(p.card); if (p.floatStroke != 0) bg.setStroke(2, p.floatStroke) else bg.setStroke(0, 0)
            card.elevation = p.elevation * 1.5f
            t.setTextColor(p.text)
        }
    }

    fun show(msg: String) {
        t.text = msg
        removeCallbacks(hideRun)
        if (visibility != VISIBLE) { visibility = VISIBLE; fadeIn(dy = 12f) } else { animate().cancel(); alpha = 1f; translationY = 0f }
        postDelayed(hideRun, 3500)
    }
}
