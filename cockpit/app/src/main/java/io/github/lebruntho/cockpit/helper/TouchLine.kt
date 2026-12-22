package io.github.lebruntho.cockpit.helper

/** Un événement tactile du flux, validé. [eventTime] null = ancien format « T » (heure d'injection). */
class TouchEvent(
    val action: Int, val index: Int, val downTime: Long, val eventTime: Long?,
    val ids: IntArray, val xs: FloatArray, val ys: FloatArray,
) {
    val count get() = ids.size
}

/**
 * Analyse (pure, testée sur JVM) des lignes du flux tactile vers l'écran virtuel :
 *   « U <action masquée> <index> <downTime> <eventTime> <n> (<id> <x> <y>)×n »   (format courant)
 *   « T <action masquée> <index> <downTime> <n> (<id> <x> <y>)×n »               (ancien, sans eventTime)
 * Temps = SystemClock.uptimeMillis() de l'appli (horloge commune à tous les processus).
 */
object TouchLine {
    const val MAX_POINTERS = 10
    // DOWN 0, UP 1, MOVE 2, CANCEL 3, POINTER_DOWN 5, POINTER_UP 6. Jamais 4 (OUTSIDE).
    private val actions = setOf(0, 1, 2, 3, 5, 6)

    fun parse(p: List<String>): TouchEvent {
        val withTime = when (p.getOrNull(0)) { "U" -> true; "T" -> false; else -> throw IllegalArgumentException("ligne tactile inconnue") }
        val head = if (withTime) 6 else 5
        require(p.size >= head) { "ligne tactile tronquée" }
        val action = p[1].toInt()
        val index = p[2].toInt()
        val downTime = p[3].toLong()
        val eventTime = if (withTime) p[4].toLong() else null
        val n = p[head - 1].toInt()
        require(action in actions) { "action invalide : $action" }
        require(n in 1..MAX_POINTERS && p.size == head + n * 3) { "pointeurs invalides" }
        require(index in 0 until n) { "index hors des pointeurs" }
        require(action == 5 || action == 6 || index == 0) { "index sans objet pour cette action" }
        require(downTime >= 0 && (eventTime == null || eventTime >= downTime)) { "temps invalides" }
        val ids = IntArray(n) { p[head + it * 3].toInt() }
        val xs = FloatArray(n) { p[head + 1 + it * 3].toFloat() }
        val ys = FloatArray(n) { p[head + 2 + it * 3].toFloat() }
        require(ids.all { it in 0..31 } && ids.toSet().size == n) { "identifiants de pointeur invalides" }
        require(xs.all { it.isFinite() && it in -10000f..10000f } && ys.all { it.isFinite() && it in -10000f..10000f }) { "coordonnées invalides" }
        return TouchEvent(action, index, downTime, eventTime, ids, xs, ys)
    }
}
