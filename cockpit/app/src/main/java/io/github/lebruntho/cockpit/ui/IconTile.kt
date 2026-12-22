package io.github.lebruntho.cockpit.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable

/**
 * Icône d'appli « nue » (un simple glyphe sur fond transparent, comme un triangle blanc) : posée telle quelle sur
 * le panneau ou dans un bandeau, elle ne ressemble pas à une icône. On lui donne une tuile arrondie, sombre sous un
 * glyphe clair, claire sous un glyphe sombre. Les icônes pleines (YouTube, CarPlay, Messenger…) ne sont pas touchées.
 * La décision ([IconShape]) est une logique pure, testée.
 */
object IconTile {
    private const val N = 32

    /** [d] telle quelle si elle est pleine, sinon posée sur une tuile. Peut être appelée hors du fil principal. */
    fun of(d: Drawable?): Drawable? {
        if (d == null) return null
        val px = runCatching {
            val b = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
            val copy = d.constantState?.newDrawable()?.mutate() ?: d
            val old = android.graphics.Rect(copy.bounds)
            copy.setBounds(0, 0, N, N); copy.draw(Canvas(b))
            if (copy === d) d.bounds = old
            IntArray(N * N).also { b.getPixels(it, 0, N, 0, 0, N, N); b.recycle() }
        }.getOrNull() ?: return d
        val tile = IconShape.tileFor(px) ?: return d
        // Tuile et glyphe cuits dans une image : se copie et se met à l'échelle comme n'importe quelle icône.
        return runCatching {
            val s = OUT
            val b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = tile }
            c.drawRoundRect(0f, 0f, s.toFloat(), s.toFloat(), s * 0.22f, s * 0.22f, paint)
            val copy = d.constantState?.newDrawable()?.mutate() ?: d
            val m = (s * 0.2f).toInt()
            copy.setBounds(m, m, s - m, s - m); copy.draw(c)
            android.graphics.drawable.BitmapDrawable(android.content.res.Resources.getSystem(), b).apply { setTargetDensity(b.density) } as Drawable
        }.getOrDefault(d)
    }

    private const val OUT = 192
}

/** Forme d'une icône d'après ses pixels ARGB (logique pure). */
object IconShape {
    /** Part de pixels visibles en deçà de laquelle l'icône est « nue ». Rond plein : 78 % ; carré arrondi : plus de 60 %. */
    const val SPARSE_PCT = 35
    const val TILE_DARK = 0xFF46474A.toInt()
    const val TILE_LIGHT = 0xFFE7E8EA.toInt()

    /** Couleur de la tuile à poser sous l'icône, ou null si elle est assez pleine (ou vide) pour s'en passer. */
    fun tileFor(px: IntArray): Int? {
        if (px.isEmpty()) return null
        var seen = 0; var lum = 0L
        for (c in px) {
            if ((c ushr 24) < 96) continue
            seen++
            lum += (((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10
        }
        if (seen == 0 || seen * 100 >= px.size * SPARSE_PCT) return null
        return if (lum / seen >= 128) TILE_DARK else TILE_LIGHT
    }
}
