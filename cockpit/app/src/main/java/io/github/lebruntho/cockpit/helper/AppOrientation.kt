package io.github.lebruntho.cockpit.helper

/**
 * Orientation que DEMANDE une appli (logique pure, testée sur JVM), lue dans « dumpsys activity activities ».
 *
 * Sert à YouTube en présentation téléphone (06/12/2026) : son bouton « plein écran » ne fait que demander une
 * rotation en paysage, son bouton de sortie une rotation en portrait. L'écran virtuel ne tourne pas ; c'est Cockpit
 * qui élargit ou resserre la zone en conséquence. Le relevé coûte ~80 ms : jamais en boucle, seulement après un appui.
 */
object AppOrientation {
    const val LANDSCAPE = "paysage"
    const val PORTRAIT = "portrait"
    const val OTHER = "libre"
    const val NONE = "-"

    private val hist = Regex("""Hist\s+#\d+: ActivityRecord\{\S+ \S+ ([A-Za-z0-9_.]+)/""")
    private val req = Regex("""requestedOrientation=SCREEN_ORIENTATION_([A-Z_]+)""")

    /** Demande de l'activité la plus haute de [pkg] (les activités sont listées de haut en bas). */
    fun requested(dump: Sequence<String>, pkg: String): String {
        var cur: String? = null
        for (l in dump) {
            hist.find(l)?.let { cur = it.groupValues[1] }
            if (cur != pkg) continue
            val o = req.find(l)?.groupValues?.get(1) ?: continue
            return when {
                "LANDSCAPE" in o -> LANDSCAPE
                "PORTRAIT" in o -> PORTRAIT
                else -> OTHER
            }
        }
        return NONE
    }
}
