package io.github.lebruntho.cockpit.call

import io.github.lebruntho.cockpit.tr

/**
 * Résumé lisible de la qualité d'une session CarPlay, tiré du journal de l'appli du constructeur (lu par l'assistant,
 * commande CARPLAY_STATS). Lignes utiles :
 *  - « [RTSP-E] SESSION: uptime=…s fps=… iphFps=… loss=… rtt=… drops=… late=… … » (une toutes les quelques secondes) ;
 *  - « [Video] Surface changed: LxH » (taille réelle de la surface d'affichage) ;
 *  - « [SoftAP] Frequency: … 5180 MHz » (bande du point d'accès).
 * Logique pure, testée sur JVM. Sert à l'essai comparatif de l'utilisateur (2,4 / 5 GHz, avec / sans Cockpit).
 */
object CarPlayStats {
    private fun field(line: String, key: String): String? =
        Regex("""\b$key=([^\s]+)""").find(line)?.groupValues?.get(1)

    /** [raw] : lignes du journal, de la plus ancienne à la plus récente. [want] : taille vidéo demandée (« 1168x960 »). */
    fun summary(raw: List<String>, want: String? = null): String {
        val sessions = raw.filter { it.contains("SESSION: uptime=") }.takeLast(6)
        val surface = raw.lastOrNull { it.contains("Surface changed:") }?.substringAfter("Surface changed:")?.trim()
        val mhz = raw.lastOrNull { it.contains("[SoftAP] Frequency") }?.let { Regex("""(\d{4}) MHz""").findAll(it).lastOrNull()?.groupValues?.get(1) }
        val parts = ArrayList<String>()
        if (sessions.isEmpty()) parts += tr("no recent CarPlay session in the log", "aucune session CarPlay récente au journal")
        else {
            val last = sessions.last()
            val fps = sessions.mapNotNull { field(it, "fps")?.toFloatOrNull() }
            val avg = if (fps.isEmpty()) null else fps.sum() / fps.size
            parts += "${avg?.let { "%.0f".format(java.util.Locale.ROOT, it) } ?: "?"} ${tr("fps shown", "i/s affichées")} (iPhone ${field(last, "iphFps") ?: "?"})"
            parts += "${tr("late", "en retard")} ${field(last, "late") ?: "?"}, ${tr("dropped", "jetées")} ${field(last, "drops") ?: "?"}, ${tr("loss", "perte")} ${field(last, "loss") ?: "?"}, ${tr("delay", "délai")} ${field(last, "rtt") ?: "?"}"
            parts += "${tr("for", "depuis")} ${field(last, "uptime") ?: "?"}"
        }
        if (surface != null) parts += "image $surface" + when {
            want == null -> ""
            want == surface -> tr(" (exact)", " (exacte)")
            else -> tr(" (requested $want: resized)", " (demandée $want : redimensionnée)")
        }
        if (mhz != null) parts += "Wi-Fi ${if (mhz.startsWith("5")) "5 GHz" else tr("2.4 GHz", "2,4 GHz")} ($mhz MHz)"
        return parts.joinToString(" · ")
    }
}
