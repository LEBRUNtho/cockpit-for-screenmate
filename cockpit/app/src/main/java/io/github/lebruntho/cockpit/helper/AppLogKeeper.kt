package io.github.lebruntho.cockpit.helper

import java.io.File

/**
 * Journal de l'APPLI gardé d'un démarrage du boîtier à l'autre (13/12/2026). Le journal Android ne tient que 256 Ko,
 * inondé par le fabricant (une minute d'historique) et perdu à chaque redémarrage : la panne « image Tesla sans
 * panneau » du matin n'y était déjà plus. L'assistant (root) laisse tourner un `logcat` filtré sur les étiquettes de
 * Cockpit, dont la sortie est AJOUTÉE à [FILE], à côté du journal de l'assistant. Sortie redirigée et non `logcat -f` :
 * `-f` n'écrit que par blocs de 4 Ko (essai du 13/12 : les dernières minutes manquaient), or le boîtier est coupé net
 * avec la voiture. Au lancement, un fichier de plus de [MAX_BYTES] passe en « .1 » (l'ancien « .1 » est écrasé).
 * Un seul à la fois : celui d'un assistant précédent est arrêté d'abord (numéro de processus noté dans [PID], vérifié
 * dans /proc avant tout arrêt : après un redémarrage du boîtier ce numéro peut être celui d'un autre programme).
 */
object AppLogKeeper {
    const val FILE = "cockpit_app.log"
    const val PID = "cockpit_app_logcat.pid"
    const val MAX_BYTES = 4_000_000
    val TAGS = listOf("Cockpit:V", "CockpitNotif:V", "AndroidRuntime:E")

    /** Ligne de commande (sh) : arrêt de l'ancien logcat s'il en est bien un, puis lancement détaché du nouveau. */
    fun script(dir: String): String {
        val f = "$dir/$FILE"; val p = "$dir/$PID"
        return "old=\$(cat $p 2>/dev/null); " +
            "if [ -n \"\$old\" ] && grep -q logcat /proc/\$old/cmdline 2>/dev/null; then kill \$old; fi; " +
            "if [ \"\$(stat -c %s $f 2>/dev/null || echo 0)\" -gt $MAX_BYTES ]; then mv -f $f $f.1; fi; " +
            "logcat -v time -s ${TAGS.joinToString(" ")} >> $f 2>/dev/null & echo \$! > $p"
    }

    fun start(dir: File, log: (String) -> Unit) {
        val r = runCatching { Shell.run("sh", "-c", script(dir.path), timeoutMs = 5000) }
        log(r.fold({ if (it.code == 0) "journal de l'appli : ${dir.path}/$FILE (gardé d'un démarrage à l'autre)" else "journal de l'appli non lancé : ${it.out.trim()}" },
            { "journal de l'appli non lancé : $it" }))
    }
}
