package io.github.lebruntho.cockpit.call

/**
 * Taille de la zone d'applis (écran virtuel) et résolution CarPlay « fixe », qui sont LA MÊME (05/12/2026).
 *
 * L'iPhone encode la vidéo CarPlay en multiples de 16 px ; l'appli du constructeur arrondit donc la taille demandée
 * au multiple de 16 le plus proche (MainViewModel.e()), puis adapte l'image à l'écran en gardant ses proportions.
 * Avec une zone de 1180×984, la vidéo demandée était 1184×992 et affichée en 1174×984 (journal du 05/12, 16 h 50) :
 * chaque image redimensionnée d'un facteur 0,992, flou et travail pour rien. La zone d'applis est donc elle-même
 * taillée en multiples de 16 ([zone]) : 1180×968 disponibles → 1168×960, centrée dans le panneau (6 px de marge de
 * chaque côté). Vidéo demandée = écran virtuel = surface : chaque point de l'iPhone tombe sur un point de l'écran.
 */
object CarPlayRes {
    /** Plus grande zone en multiples de 16 qui tient dans [w]×[h] (jamais sous 320×240, limite de l'assistant). */
    fun zone(w: Int, h: Int): Pair<Int, Int> = maxOf(320, w and 15.inv()) to maxOf(240, h and 15.inv())

    /** Résolution demandée à l'iPhone pour une zone [w]×[h] : la zone elle-même, bornée à 1920×1080. */
    fun forZone(w: Int, h: Int): Pair<Int, Int> = zone(w, h).let { (zw, zh) -> zw.coerceAtMost(1920) to zh.coerceAtMost(1072) }

    /**
     * Applis montrées dans une zone CARRÉE quand les applis sont en présentation téléphone (densité ≥ 320) : YouTube.
     * En téléphone « paysage » (zone plus large que haute), YouTube met toute vidéo en plein écran et n'en sort qu'en
     * demandant une rotation en portrait, que l'écran virtuel ne fait pas : on reste coincé dans le lecteur (vu sur le
     * boîtier le 06/12/2026 : ni ⤡, ni ⌄, ni Retour). Carrée, la zone compte comme un téléphone tenu DEBOUT : vidéo en
     * haut, titre et liste dessous. Le plein écran : YouTube le DEMANDE (rotation en paysage), Cockpit élargit alors
     * la zone ([wide]) et la resserre quand YouTube relâche sa demande. Les autres applis gardent toute la largeur.
     */
    val SQUARE_APPS = setOf("app.revanced.android.youtube", "com.google.android.youtube")

    /** Zone de l'appli [pkg] à la densité [dpi], dans la place disponible [w]×[h] (multiples de 16, voir [zone]). */
    fun zoneFor(pkg: String?, dpi: Int, w: Int, h: Int, wide: Boolean = false): Pair<Int, Int> {
        val (zw, zh) = zone(w, h)
        return if (squared(pkg, dpi) && !wide && zw > zh) zh to zh else zw to zh
    }

    /** L'appli [pkg] à la densité [dpi] est de celles qu'on montre carrées (et qu'on élargit à sa demande). */
    fun squared(pkg: String?, dpi: Int) = pkg in SQUARE_APPS && dpi >= 320

    /**
     * Zone large après un relevé d'orientation demandée ([io.github.lebruntho.cockpit.helper.AppOrientation]) : paysage =
     * large ; portrait ou demande relâchée = carrée (constaté le 06/12 : YouTube garde « paysage » tout le temps du plein
     * écran et relâche sa demande en en sortant, sans jamais demander le portrait) ; relevé manqué = on ne change rien.
     */
    fun wideAfter(wide: Boolean, requested: String?): Boolean = when (requested) {
        "paysage" -> true
        "portrait", "libre" -> false
        else -> wide
    }
}
