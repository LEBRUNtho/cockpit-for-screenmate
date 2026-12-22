package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.root.Protocol
import java.io.File

/**
 * Réglages PRIVÉS de l'appli CarPlay du constructeur (carplay_prefs.xml). Rien d'extérieur ne permet
 * de les changer (ni intent, ni Settings.*) : l'assistant root retouche le fichier lui-même, avec ces
 * garde-fous :
 *  - JAMAIS quand l'appli CarPlay tourne (elle garde ses réglages en mémoire : elle ne verrait pas le
 *    changement et l'écraserait à sa prochaine écriture) — c'est l'appelant qui s'en assure ;
 *  - seules les clés de [ALLOWED] (démarrage automatique et affichage), jamais ses clés d'appairage ;
 *  - réécriture « sur place » (même fichier : propriétaire, droits et étiquette SELinux conservés),
 *    seulement si le contenu a la forme attendue, et relue ensuite ;
 *  - la valeur d'ORIGINE de chaque clé touchée est mémorisée une fois (fichier root) pour pouvoir la rendre.
 */
class CarPlayPrefs(
    private val log: (String) -> Unit,
    private val saveFile: File = File(Protocol.CARPLAY_PREFS_SAVE_FILE),
    private val prefsFile: (Int) -> File = { user -> File("/data/user/$user/${Protocol.CARPLAY_PACKAGE}/shared_prefs/carplay_prefs.xml") },
) {
    /** Une clé à poser ([value] non nul) ou à rendre à sa valeur d'origine ([value] nul). */
    data class Change(val name: String, val value: String?)

    /** Applique [changes] au fichier de l'utilisateur [user]. Renvoie un compte rendu d'une ligne. */
    fun apply(user: Int, changes: List<Change>): String {
        require(user in 0..999) { "utilisateur invalide" }
        require(changes.all { it.name in ALLOWED }) { "clé non autorisée" }
        val f = prefsFile(user)
        if (!f.isFile) return "réglages CarPlay absents (appli jamais ouverte) : rien d'écrit"
        // Une sauvegarde « .bak » signale une écriture interrompue de l'appli : Android la restaurerait par-dessus la nôtre.
        if (File(f.path + ".bak").exists()) return "réglages CarPlay en cours d'écriture par l'appli : rien d'écrit"
        val before = f.readText()
        check(PrefsXml.wellFormed(before)) { "carplay_prefs.xml : forme inattendue, rien d'écrit" }
        val orig = readSaved()
        var xml = before
        val done = ArrayList<String>()
        for (c in changes) {
            val cur = PrefsXml.get(xml, c.name)
            if (c.value != null) {
                if (cur == c.value) continue
                if (c.name !in orig) orig[c.name] = cur ?: ABSENT
                else if (orig[c.name] == c.value) orig.remove(c.name)      // retour à la valeur d'origine : plus rien à rendre
                xml = PrefsXml.set(xml, ALLOWED.getValue(c.name), c.name, c.value)
                done += "${c.name}=${c.value}"
            } else {
                val o = orig[c.name] ?: continue          // jamais touchée : rien à rendre
                if (o == ABSENT) { if (cur != null) { xml = PrefsXml.remove(xml, c.name); done += "${c.name} retirée" } }
                else if (cur != o) { xml = PrefsXml.set(xml, ALLOWED.getValue(c.name), c.name, o); done += "${c.name}=$o (origine)" }
                orig.remove(c.name)
            }
        }
        if (xml == before) { writeSaved(orig); return "réglages CarPlay déjà en place" }
        check(PrefsXml.wellFormed(xml)) { "carplay_prefs.xml : résultat invalide, rien d'écrit" }
        // Mémoire des valeurs d'origine AVANT l'écriture (jamais de changement sans valeur à rendre).
        writeSaved(orig)
        f.writeText(xml)
        check(f.readText() == xml) { "carplay_prefs.xml : relecture différente" }
        log("réglages CarPlay écrits : ${done.joinToString(", ")}")
        return "réglages CarPlay : ${done.joinToString(", ")}"
    }

    private fun readSaved(): MutableMap<String, String> {
        val m = LinkedHashMap<String, String>()
        if (saveFile.isFile) for (l in saveFile.readLines()) {
            val k = l.substringBefore('=', "").trim()
            if (k in ALLOWED) m[k] = l.substringAfter('=').trim()
        }
        return m
    }

    private fun writeSaved(m: Map<String, String>) {
        if (m.isEmpty()) { saveFile.delete(); return }
        val tmp = File(saveFile.path + ".tmp")
        tmp.writeText(m.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" })
        if (!tmp.renameTo(saveFile)) { tmp.delete(); throw IllegalStateException("mémorisation des réglages CarPlay impossible") }
    }

    companion object {
        const val ABSENT = "absent"
        const val AUTOSTART = "autostart_on_boot"
        const val KEEP_ASPECT = "keep_aspect_fullscreen"
        const val START_FULLSCREEN = "start_fullscreen"
        const val VIDEO_WIDTH = "video_width"
        const val VIDEO_HEIGHT = "video_height"

        /** Clés que l'assistant a le droit de toucher, avec leur type dans le fichier. */
        val ALLOWED = mapOf(
            AUTOSTART to "boolean", KEEP_ASPECT to "boolean", START_FULLSCREEN to "boolean",
            VIDEO_WIDTH to "int", VIDEO_HEIGHT to "int",
        )

        /**
         * Changements pour « CarPlay en arrière-plan » : démarrage automatique [auto], et — si [w] et [h]
         * sont donnés — résolution FIXE w×h (image entière sans déformation, pas de barre latérale).
         * Sans résolution : les clés d'affichage reviennent à leur valeur d'origine (résolution
         * adaptative du constructeur).
         *
         * Pourquoi fixe : en « résolution adaptative », un changement de taille de plus de 10 % (Conduite
         * ↔ Plein écran) fait redémarrer la session RTSP — plusieurs secondes d'écran noir et le son
         * coupé, appel compris. « keep_aspect_fullscreen » désactive cette adaptation dans l'appli.
         */
        fun changes(auto: Boolean?, w: Int, h: Int): List<Change> {
            val l = ArrayList<Change>()
            if (auto != null) l += Change(AUTOSTART, auto.toString())
            if (w > 0 && h > 0) {
                require(w in 320..1920 && h in 240..1080) { "résolution hors plage" }
                l += Change(VIDEO_WIDTH, w.toString()); l += Change(VIDEO_HEIGHT, h.toString())
                l += Change(KEEP_ASPECT, "true"); l += Change(START_FULLSCREEN, "true")
            } else {
                for (k in listOf(VIDEO_WIDTH, VIDEO_HEIGHT, KEEP_ASPECT, START_FULLSCREEN)) l += Change(k, null)
            }
            return l
        }
    }
}

/** Retouche du XML « SharedPreferences » d'Android, limitée aux entrées booléennes et entières (pur, testé). */
object PrefsXml {
    private fun entry(name: String) =
        Regex("""[ \t]*<(boolean|int) name="${Regex.escape(name)}" value="([^"<>]*)" ?/>[ \t]*\r?\n?""")

    fun wellFormed(xml: String): Boolean {
        val t = xml.trim()
        return t.startsWith("<?xml") && t.endsWith("</map>") && Regex("<map>").findAll(t).count() == 1 &&
            Regex("</map>").findAll(t).count() == 1
    }

    /** Valeur de l'entrée booléenne ou entière [name], ou null si elle est absente. */
    fun get(xml: String, name: String): String? = entry(name).find(xml)?.groupValues?.get(2)

    fun set(xml: String, type: String, name: String, value: String): String {
        require(type == "boolean" || type == "int") { "type non géré" }
        require(Regex("[a-z_]{1,40}").matches(name)) { "nom invalide" }
        require(if (type == "boolean") value == "true" || value == "false" else Regex("-?[0-9]{1,9}").matches(value)) { "valeur invalide" }
        val line = "    <$type name=\"$name\" value=\"$value\" />\n"
        val e = entry(name)
        if (e.containsMatchIn(xml)) return e.replaceFirst(xml, Regex.escapeReplacement(line))
        val end = xml.lastIndexOf("</map>")
        require(end >= 0) { "fin de <map> introuvable" }
        val head = xml.substring(0, end)
        return head + (if (head.endsWith("\n")) "" else "\n") + line + xml.substring(end)
    }

    fun remove(xml: String, name: String): String = entry(name).replaceFirst(xml, "")
}
