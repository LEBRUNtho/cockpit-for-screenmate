package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.root.Protocol
import java.io.File

/**
 * Bandeaux « tête haute » d'Android (Settings.Global heads_up_notifications_enabled). Android ne
 * permet pas de les déplacer : Cockpit les coupe et réaffiche lui-même les notifications dans sa zone.
 *
 * La valeur d'origine est mémorisée AVANT la coupure, dans un fichier root qui survit aux relances
 * de l'assistant ; [restore] la remet et efface le fichier. Seul réglage système écrit par l'assistant.
 */
class HeadsUp(private val log: (String) -> Unit, private val saveFile: File = File(Protocol.HEADS_UP_SAVE_FILE)) {

    fun off(): String {
        if (!saveFile.exists()) {
            val cur = normalize(settings("get").out)
            // Écrit d'abord la mémoire, ENSUITE la coupure : jamais de coupure sans valeur à rendre.
            val tmp = File(saveFile.path + ".tmp")
            tmp.writeText(cur)
            if (!tmp.renameTo(saveFile)) { tmp.delete(); throw IllegalStateException("mémorisation impossible") }
            log("bandeaux Android : valeur d'origine « $cur » mémorisée")
        }
        val r = settings("put", "0")
        check(r.code == 0) { "settings put : ${r.out.trim()}" }
        return "coupés (origine ${saveFile.readText().trim()})"
    }

    /** Remet la valeur d'origine si elle a été mémorisée ; sans effet sinon. */
    fun restore(): String {
        if (!saveFile.exists()) return "rien à restaurer"
        val orig = normalize(saveFile.readText())
        val r = Shell.run(*restoreArgv(orig).toTypedArray())
        check(r.code == 0) { "settings : ${r.out.trim()}" }
        saveFile.delete()
        log("bandeaux Android rétablis (valeur « $orig »)")
        return "rétablis ($orig)"
    }

    private fun settings(vararg a: String) = Shell.run("settings", a[0], "global", KEY, *a.drop(1).toTypedArray())

    companion object {
        const val KEY = "heads_up_notifications_enabled"

        /** Sortie de « settings get » ou contenu du fichier → nombre entier ou « null » (absent / illisible). */
        fun normalize(s: String): String {
            val v = s.trim().lineSequence().firstOrNull()?.trim() ?: ""
            return if (Regex("-?[0-9]{1,9}").matches(v)) v else "null"
        }

        /** Commande qui remet la valeur d'origine : « null » = la clé n'existait pas → on la supprime. */
        fun restoreArgv(orig: String): List<String> {
            val v = normalize(orig)
            return if (v == "null") listOf("settings", "delete", "global", KEY)
            else listOf("settings", "put", "global", KEY, v)
        }
    }
}
