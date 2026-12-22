package io.github.lebruntho.cockpit.ui

import io.github.lebruntho.cockpit.Mode
import io.github.lebruntho.cockpit.root.Protocol

/** Rectangle en pixels de l'écran 1920×1200 (gauche, haut, droite, bas), sans dépendance Android. */
data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
    val w: Int get() = r - l
    val h: Int get() = b - t
    fun contains(o: Box) = o.l >= l && o.t >= t && o.r <= r && o.b <= b
}

/**
 * Tactile vers la Tesla (sans dépendance Android : testé sur JVM). Calcule ce qui doit être posé sur le MCU
 * (« m x y w h » = zone miroir où les doigts passent à la Tesla, « b x y w h » = zones bloquées, repère MCU :
 * x vertical, y horizontal) puis la suite STRICTE de commandes pour passer d'un état à l'autre.
 *
 * Garanties (vérifiées par les tests) :
 *  - aucun MIRROR tant que les nouvelles zones bloquées ne sont pas posées ;
 *  - rien de voulu : MIRROR_STOP d'abord ;
 *  - aucun UNBLOCK d'une zone qui chevauche une zone voulue pendant que le miroir est actif : quel que soit le
 *    fonctionnement du MCU (liste par identité ou libération « par surface »), une zone voulue n'est jamais trouée.
 */
object TouchLayout {
    /** Hauteur utile retenue par Tesla Interface pour la Model Y. */
    const val MIRROR_H = Protocol.MCU_X_MAX - 20

    data class Input(
        /** Réglage « Tactile Tesla » : 0 coupé, 1 panneau gauche seul, 2 partout sauf Cockpit. */
        val kind: Int,
        /** Cockpit devant, assistant connecté, actions voiture permises. */
        val ready: Boolean,
        /** Source vidéo = Screenmate. */
        val sourceSom: Boolean,
        /** Voiture à l'arrêt (P confirmé ou endormie). */
        val stopped: Boolean,
        /** Réglage « Tactile Tesla en roulant ». */
        val touchDriving: Boolean,
        val mode: Mode,
        /** Bord gauche de la carte (fin du panneau gauche Tesla). */
        val mapLeft: Int,
        /** Panneau de Cockpit (seule source : panelRect() de l'activité). */
        val panel: Box,
        /** Ce que Cockpit dessine hors du panneau : bouton de la barre, bandeaux, message bref. */
        val overlays: List<Box>,
    )

    /** Écran → repère MCU (« x y w h »). */
    fun mcu(r: Box): String = "${r.t} ${r.l} ${minOf(r.h, Protocol.MCU_X_MAX - r.t)} ${r.w}"

    /** État voulu (« m …|b …|b … ») ; null = rien (miroir coupé, aucune zone). */
    fun want(i: Input): String? {
        val shown = i.overlays.filter { it.w > 0 && it.h > 0 && it.t < Protocol.MCU_X_MAX && it.l < Protocol.MCU_Y_MAX }
        val full = "m 0 0 $MIRROR_H ${Protocol.MCU_Y_MAX}"
        return when {
            i.kind == 0 || !i.ready -> null
            !i.sourceSom || !(i.stopped || i.touchDriving) -> null
            i.mode == Mode.TESLA -> (listOf(full) + shown.map { "b ${mcu(it)}" }).distinct().joinToString("|")
            i.mode == Mode.CONDUITE && i.kind == 1 && i.mapLeft > 0 -> "m 0 0 $MIRROR_H ${i.mapLeft}"
            // Un bandeau ou un message DANS le panneau est déjà bloqué par lui : pas de zone en plus (elle trouerait le
            // panneau en disparaissant si le MCU libère « par surface », revue du 30/11, T1).
            i.mode == Mode.CONDUITE && i.kind == 2 ->
                (listOf(full, "b ${mcu(i.panel)}") + shown.filter { !i.panel.contains(it) }.map { "b ${mcu(it)}" })
                    .distinct().joinToString("|")
            else -> null
        }
    }

    /** Parties d'un état : zones de type [tag] (« m » ou « b »), sans le préfixe. */
    fun parts(s: String?, tag: Char): List<String> =
        s?.split('|')?.filter { it.startsWith("$tag ") }?.map { it.substring(2) } ?: emptyList()

    /** « x y w h » (repère MCU) → rectangle, pour les chevauchements. */
    private fun mcuBox(s: String): Box? {
        val p = s.split(' ').mapNotNull { it.toIntOrNull() }
        return if (p.size == 4) Box(p[0], p[1], p[0] + p[2], p[1] + p[3]) else null
    }

    private fun overlaps(a: String, b: String): Boolean {
        val x = mcuBox(a) ?: return true
        val y = mcuBox(b) ?: return true
        return x.l < y.r && y.l < x.r && x.t < y.b && y.t < x.b
    }

    /** Commandes pour passer de [old] (posé) à [want], une après l'autre. */
    fun steps(old: String?, want: String?): List<String> {
        if (old == want) return emptyList()
        val oldB = parts(old, 'b'); val newB = parts(want, 'b')
        val oldM = parts(old, 'm').firstOrNull(); val newM = parts(want, 'm').firstOrNull()
        val addB = newB - oldB.toSet(); val delB = oldB - newB.toSet()
        val steps = ArrayList<String>()
        val pierce = delB.any { d -> newB.any { overlaps(d, it) } }
        if (oldM != null && newM != null && delB.isNotEmpty() && (addB.isNotEmpty() || pierce)) {
            // Les zones bloquées CHANGENT et une ancienne chevauche une voulue (le panneau grandit ou rétrécit). On ignore
            // si le MCU libère « par surface » : libérer l'ancienne pourrait trouer la voulue. Ordre sûr quel que soit son
            // comportement : plus aucun doigt transmis, on défait, on refait (les zones gardées qui chevauchent comprises),
            // on retransmet. La Tesla est intouchable une fraction de seconde, jamais l'inverse.
            val redo = newB.filter { k -> k in oldB && delB.any { overlaps(it, k) } }
            steps += "MIRROR_STOP"
            for (b in delB + redo) steps += "UNBLOCK $b"
            for (b in addB + redo) steps += "BLOCK $b"
            steps += "MIRROR $newM"
        } else {
            for (b in addB) steps += "BLOCK $b"
            if (newM == null) { if (oldM != null) steps += "MIRROR_STOP" } else if (newM != oldM) steps += "MIRROR $newM"
            for (b in delB) steps += "UNBLOCK $b"
        }
        return steps
    }
}
