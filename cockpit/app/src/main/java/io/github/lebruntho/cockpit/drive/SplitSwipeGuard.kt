package io.github.lebruntho.cockpit.drive

/**
 * Garde-fou du glissement « carte à droite » (SPLIT_SWIPE), logique pure testée sur JVM. Cockpit reconnaît la mise en
 * page Tesla sur l'image (trois points de la carte média) et glisse quand il voit « voiture en grand ». Si une mise à
 * jour Tesla change cette mise en page, il ne la reconnaît plus jamais et glisserait à chaque ouverture et à chaque
 * arrivée en P, pour rien.
 *
 * Règle : un glissement est un ÉCHEC si le coup d'œil suivant (4 s après) ne montre toujours pas la carte à droite.
 * Après [MAX_FAILS] échecs DE SUITE, plus aucun glissement jusqu'au prochain démarrage de Cockpit. Un coup d'œil qui
 * voit la carte à droite remet le compte à zéro (la reconnaissance marche). Ne comptent pas : une image illisible, un
 * glissement refusé par l'assistant (rien n'est parti vers l'écran), un glissement qu'on n'a pas pu juger (Cockpit
 * fermé ou voiture repartie avant le coup d'œil).
 */
class SplitSwipeGuard {
    /** Échecs de suite. */
    var fails = 0; private set
    private var pending = false

    /** Plus aucun glissement jusqu'au prochain démarrage. */
    val blocked: Boolean get() = fails >= MAX_FAILS

    /** Un glissement vient d'être demandé à l'assistant. */
    fun swipeSent() { pending = true }

    /** L'assistant a refusé ou raté le glissement : rien à juger. */
    fun swipeNotDone() { pending = false }

    /** La situation a changé (voiture repartie, Cockpit rouvert, réglage changé) : le dernier glissement ne sera pas jugé. */
    fun newEpisode() { pending = false }

    /**
     * Coup d'œil sur l'image : [split] vrai = carte à droite, faux = voiture en grand, null = illisible.
     * Vrai si ce coup d'œil vient de faire tomber le garde-fou (à signaler une fois dans le journal).
     */
    fun look(split: Boolean?): Boolean {
        split ?: return false
        if (split) { fails = 0; pending = false; return false }
        if (!pending) return false
        pending = false
        if (blocked) return false
        fails++
        return blocked
    }

    companion object {
        const val MAX_FAILS = 3
    }
}

/**
 * Lecture de la mise en page Tesla à l'arrêt, sur l'image (logique pure, testée sur de vraies valeurs).
 *
 * Trois points dans le bas du panneau gauche (x 100, 360, 650 ; y 1066) et, sous chacun, un point du sol (y 1086) :
 *  - « carte à droite » (voiture repliée à gauche) : la carte média occupe x 20…720, les TROIS points sont sur elle,
 *    nettement plus clairs que le sol juste dessous ;
 *  - « voiture sur tout l'écran » : la carte média est centrée (x 385…1084), seuls le point de droite est sur elle,
 *    les deux autres sont du sol, comme le point dessous ;
 *  - tout le reste (écran éteint, autre écran Tesla, thème inconnu) : ILLISIBLE, on ne glisse jamais à l'aveugle.
 *
 * On compare chaque point à SON sol, jamais à un seuil absolu : la copie d'image rend les mêmes pixels tantôt en
 * niveaux vidéo bruts (16…235), tantôt étendus (0…255). Constaté le 05/12/2026 sur la voiture : la carte lue 0x29
 * puis 0x1D d'un coup d'œil à l'autre, de part et d'autre de l'ancien seuil fixe (0x1C) ; Cockpit croyait la voiture
 * « en grand » une fois sur deux et glissait pour rien, ou ne glissait pas (le « une fois sur deux » de l'utilisateur).
 */
object SplitLook {
    /** Écart de luminance (0…255) à partir duquel un point est « sur la carte » ; en deçà de [SAME] il est « du sol ». */
    const val CARD = 10
    const val SAME = 6

    fun lum(rgb: Int): Int = (((rgb shr 16) and 0xFF) * 3 + ((rgb shr 8) and 0xFF) * 6 + (rgb and 0xFF)) / 10

    /** [card] et [floor] : couleurs RGB des trois points et de leur sol. Vrai = carte à droite, faux = voiture en grand, null = illisible. */
    fun judge(card: IntArray, floor: IntArray): Boolean? {
        if (card.size != 3 || floor.size != 3) return null
        val d = IntArray(3) { kotlin.math.abs(lum(card[it]) - lum(floor[it])) }
        return when {
            d.all { it >= CARD } -> true
            d[0] <= SAME && d[1] <= SAME && d[2] >= CARD -> false
            else -> null
        }
    }
}
