package io.github.lebruntho.cockpit.helper

import java.io.File

/**
 * Voyant système « caméra / micro en cours d'utilisation » (device_config privacy camera_mic_icons_enabled).
 *
 * L'image Tesla ARRIVE par la caméra 0 : le voyant vert serait allumé en permanence, et surtout sa fenêtre
 * (ScreenDecorOverlay, 1920×36) ajoute une couche à l'écran. Constaté le 30/11/2026 : image Tesla + appli
 * affichée + fenêtre Cockpit + cette couche = 4 couches, une de trop pour l'affichage direct du boîtier, qui
 * repasse alors TOUT par sa puce graphique (image Tesla 47 i/s) ; sans elle, 3 couches en affichage direct
 * (55 i/s). La valeur d'origine est mémorisée avant la coupure et rendue par [restore].
 */
class PrivacyDot(private val log: (String) -> Unit, private val saveFile: File = File("/data/local/tmp/cockpit_privacy_dot.orig")) {

    fun off() {
        if (!saveFile.exists()) {
            val cur = normalize(Shell.run("device_config", "get", NS, KEY).out)
            val tmp = File(saveFile.path + ".tmp")
            tmp.writeText(cur)
            if (!tmp.renameTo(saveFile)) { tmp.delete(); throw IllegalStateException("mémorisation impossible") }
            log("voyant caméra/micro : valeur d'origine « $cur » mémorisée")
        }
        val r = Shell.run("device_config", "put", NS, KEY, "false")
        check(r.code == 0) { "device_config put : ${r.out.trim()}" }
    }

    fun restore() {
        if (!saveFile.exists()) return
        val r = Shell.run(*restoreArgv(saveFile.readText()).toTypedArray())
        check(r.code == 0) { "device_config : ${r.out.trim()}" }
        saveFile.delete()
        log("voyant caméra/micro rétabli")
    }

    companion object {
        const val NS = "privacy"
        const val KEY = "camera_mic_icons_enabled"

        fun normalize(s: String): String = when (s.trim().lineSequence().firstOrNull()?.trim()) { "true" -> "true"; "false" -> "false"; else -> "null" }

        /** « null » = la clé n'existait pas → on la supprime. */
        fun restoreArgv(orig: String): List<String> = when (val v = normalize(orig)) {
            "null" -> listOf("device_config", "delete", NS, KEY)
            else -> listOf("device_config", "put", NS, KEY, v)
        }
    }
}
