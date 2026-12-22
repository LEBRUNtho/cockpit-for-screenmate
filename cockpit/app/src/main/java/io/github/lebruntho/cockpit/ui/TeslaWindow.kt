package io.github.lebruntho.cockpit.ui

/**
 * Une fenêtre Tesla (réglages, musique, téléphone, clim…) est-elle ouverte sur la zone de la carte, derrière Cockpit ?
 * Lu dans l'image Tesla. Règle refaite le 06/12/2026 sur deux VRAIES fenêtres Réglages :
 *  - de jour (01/12) : fond 59,59,61, cartes 68 ;
 *  - de nuit (05/12, 17 h 55) : fond 36,32,30, cartes 45,42,37. Le fond d'une fenêtre est translucide (il suit ce
 *    qu'il y a derrière) et la Tesla réchauffe l'image le soir (bleu −24 %, vert −12 %, mesuré sur les icônes
 *    blanches de la barre) : aucun niveau de gris fixe ne tient, l'ancienne règle (gris neutre 48…76) ne voyait PAS
 *    la fenêtre de nuit.
 * Ce qui ne change pas : une fenêtre est un grand aplat gris, alors que la carte satellite est texturée et colorée et
 * que la vue « voiture » est un dégradé. Un point est « gris de fenêtre » s'il est gris, neutre ou chaud
 * ([isWindowGrey]) ; une rangée est « de fenêtre » si au moins [ROW_PCT] % de sa largeur tient dans UNE bande de
 * [BAND] niveaux (fond + cartes) ; il y a fenêtre quand au moins [ROWS_PCT] % des rangées en sont (une fenêtre à
 * mi-hauteur compte donc aussi ; une carte d'itinéraire ou la carte média, étroites, jamais).
 * Le LANCEUR d'applis (essai en direct du 06/12) est un panneau NOIR franc qui ne couvre que la gauche de la zone : une
 * rangée compte aussi quand sa moitié gauche est noire à 75 % et que son quart droit ne l'est pas (un écran éteint,
 * noir partout, ne compte donc jamais).
 * Thème clair : gris très clair neutre, NON validé (aucune capture de jour). Logique pure, testée sur JVM avec les
 * images réelles (test/resources).
 */
object TeslaWindow {
    const val ROW_PCT = 85
    /**
     * 26 depuis les essais en direct du 06/12 : le panneau clim n'atteint que 35 % (son intérieur est un dégradé animé),
     * les écrans sans fenêtre ne dépassent pas 17 % (vue voiture de nuit).
     */
    const val ROWS_PCT = 26
    /** Noir franc de l'interface Tesla (fond du lanceur d'applis), en niveaux bruts. */
    const val BLACK_MAX = 20
    /** Niveaux (bruts, sur le rouge) entre lesquels se tient le gris d'une fenêtre sombre : au-dessus du noir, sous le gris moyen. */
    const val GREY_MIN = 26
    const val GREY_MAX = 80
    /** Écart de niveau admis dans une rangée entre le fond de la fenêtre et ses cartes. */
    const val BAND = 12

    private fun raw(v: Int, expanded: Boolean) = if (expanded) 16 + v * 219 / 255 else v

    /**
     * Gris de fenêtre sombre : niveau entre [GREY_MIN] et [GREY_MAX], neutre ou réchauffé (bleu en retrait d'au plus
     * 30 % du niveau au-dessus du noir, vert entre les deux), jamais bleuté de plus de 4. [expanded] : l'image a été
     * lue en niveaux ÉTENDUS (noir à 0) ; le point est ramené en niveaux vidéo bruts (noir à 16) avant d'être jugé.
     */
    fun isWindowGrey(rgb: Int, expanded: Boolean = false): Boolean = greyLevel(rgb, expanded) >= 0 || isLight(rgb, expanded)

    /** Niveau (rouge, brut) du point s'il est un gris de fenêtre sombre, sinon −1. */
    private fun greyLevel(rgb: Int, expanded: Boolean): Int {
        val r = raw((rgb shr 16) and 0xFF, expanded); val g = raw((rgb shr 8) and 0xFF, expanded); val b = raw(rgb and 0xFF, expanded)
        if (r < GREY_MIN || r > GREY_MAX) return -1
        if (b > r + 4 || (r - b) * 10 > 60 + (r - 16) * 3) return -1
        if (g < minOf(r, b) - 3 || g > maxOf(r, b) + 3) return -1
        return r
    }

    private fun isBlack(rgb: Int, expanded: Boolean): Boolean =
        maxOf(raw((rgb shr 16) and 0xFF, expanded), raw((rgb shr 8) and 0xFF, expanded), raw(rgb and 0xFF, expanded)) <= BLACK_MAX

    /** Fond de fenêtre du thème clair (non validé) : gris très clair neutre. */
    private fun isLight(rgb: Int, expanded: Boolean): Boolean {
        val r = raw((rgb shr 16) and 0xFF, expanded); val g = raw((rgb shr 8) and 0xFF, expanded); val b = raw(rgb and 0xFF, expanded)
        return maxOf(r, g, b) - minOf(r, g, b) <= 8 && g >= 0xEC
    }

    /** Part des rangées « de fenêtre », en pour cent, sur une image [w] × [h] (ARGB, alpha ignoré). */
    fun rowsPct(px: IntArray, w: Int, h: Int, expanded: Boolean = false): Int {
        if (w <= 0 || h <= 0) return 0
        val hist = IntArray(GREY_MAX + 2)
        var rows = 0
        for (y in 0 until h) {
            hist.fill(0)
            var light = 0; var blackLeft = 0; var litRight = 0
            val o = y * w
            for (x in 0 until w) {
                val l = greyLevel(px[o + x], expanded)
                if (l >= 0) hist[l]++ else if (isLight(px[o + x], expanded)) light++
                val black = isBlack(px[o + x], expanded)
                if (x < w / 2) { if (black) blackLeft++ } else if (x >= w - w / 4 && !black) litRight++
            }
            // La bande de BAND niveaux la plus peuplée (fenêtre glissante sur l'histogramme de la rangée).
            var sum = 0; var best = 0
            for (v in GREY_MIN..GREY_MAX) {
                sum += hist[v]
                if (v - BAND - 1 >= GREY_MIN) sum -= hist[v - BAND - 1]
                if (sum > best) best = sum
            }
            if (maxOf(best, light) * 100 >= w * ROW_PCT) rows++
            else if (w >= 8 && blackLeft * 100 >= (w / 2) * 75 && litRight * 100 >= (w / 4) * 50) rows++   // lanceur
        }
        return rows * 100 / h
    }

    /**
     * Noir de référence : le point le plus sombre (2e centile du vert) des rangées [from] jusqu'à [to] exclu, prises dans
     * la barre du bas de la Tesla (fond noir en thème sombre), copiée DANS LA MÊME image que la zone de la carte.
     *
     * Pourquoi : la copie d'image rend les mêmes pixels tantôt en niveaux vidéo bruts (noir ≈ 16), tantôt étendus
     * (noir ≈ 0), d'une copie à l'autre (vu le 05/12/2026 sur le volet, [io.github.lebruntho.cockpit.drive.SplitLook]). Les
     * bornes de [isWindowGrey] sont en niveaux bruts : il faut savoir dans quel domaine l'image a été lue. On le lit
     * sur le noir de la barre.
     */
    fun blackOf(px: IntArray, w: Int, from: Int, to: Int): Int {
        if (w <= 0 || to <= from) return -1
        val hist = IntArray(256)
        var n = 0
        for (i in from * w until minOf(to * w, px.size)) { hist[(px[i] shr 8) and 0xFF]++; n++ }
        if (n == 0) return -1
        var acc = 0
        for (v in 0..255) { acc += hist[v]; if (acc * 50 >= n) return v }
        return 255
    }

    /** Vrai = niveaux étendus, faux = bruts, null = pas de noir franc dans la barre (thème clair, autre écran). */
    fun expandedFrom(black: Int): Boolean? = when (black) {
        in 0..8 -> true
        in 12..24 -> false
        else -> null
    }

    /**
     * Relevé complet : [mapRows] premières rangées = zone de la carte, le reste = barre du bas (référence de noir).
     * Sans noir franc, on garde les niveaux bruts (comportement d'avant).
     */
    fun read(px: IntArray, w: Int, h: Int, mapRows: Int): Int {
        if (mapRows <= 0 || mapRows > h) return -1
        val expanded = if (mapRows < h) expandedFrom(blackOf(px, w, mapRows, h)) ?: false else false
        return rowsPct(px, w, mapRows, expanded)
    }

    fun present(px: IntArray, w: Int, h: Int): Boolean = rowsPct(px, w, h) >= ROWS_PCT
}
