package io.github.lebruntho.cockpit.helper

import java.io.File

/**
 * Processeur tant que Cockpit est À L'ÉCRAN (source Screenmate), en complément de [GpuBoost] (19/12/2026).
 *
 * Deux constats sur le boîtier :
 *  - le compositeur d'écran (surfaceflinger) et le service d'affichage sont rangés dans le groupe
 *    « system-background », que le fabricant limite aux 4 PETITS cœurs (0-3) : c'est lui qui assemble chaque image
 *    (image Tesla à 50 i/s + panneau + appli), et il en manquait ;
 *  - le régulateur laisse retomber les cœurs à 0,9 / 1,05 GHz entre deux gestes : la première image d'un geste part
 *    de trop bas.
 * Mesure (scénario fixe `usage.sh`, 82 s, 5 passes d'origine, 4 et 2 passes ensuite) : images manquées par le
 * compositeur 12 à 27 → 2 à 9 (groupe ouvert aux 8 cœurs) → 1 à 2 (planchers relevés en plus) ; image médiane de
 * Cockpit 13-16 ms → 7-9 ms.
 *
 * Écritures dans /dev/cpuset et /sys seulement, valeurs d'origine relues avant d'écrire et rendues dès que la source
 * n'est plus le Screenmate, au retour ECU du gardien et à l'arrêt de l'assistant ; rien de persistant (un redémarrage
 * du boîtier remet tout d'origine). La protection thermique du noyau reste maîtresse.
 */
object CpuBoost {
    private data class Knob(val path: String, val on: String, val fallback: String)

    /** Petits cœurs : 1,52 GHz sur 1,90 ; gros cœurs : 1,77 GHz sur 2,40 (paliers existants du boîtier). */
    private val knobs = listOf(
        Knob("/dev/cpuset/system-background/cpus", "0-7", "0-3"),
        Knob("/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq", "1516800", "940800"),
        Knob("/sys/devices/system/cpu/cpufreq/policy4/scaling_min_freq", "1766400", "1056000"),
    )
    private val original = HashMap<String, String>()
    @Volatile private var on = false
    /** Faux tant que rien n'a été écrit : le premier « rendre » remet les valeurs connues (assistant précédent tué). */
    private var touched = false

    @Synchronized fun set(want: Boolean) {
        if (want == on && touched) return
        touched = true
        for (k in knobs) runCatching {
            val f = File(k.path)
            if (want) {
                // Valeur d'origine lue une seule fois, et jamais notre propre valeur (assistant précédent tué en plein
                // relèvement) : dans ce cas, la valeur connue du boîtier.
                if (k.path !in original) original[k.path] = f.readText().trim().let { if (it == k.on) k.fallback else it }
                f.writeText(k.on)
            } else f.writeText(original[k.path] ?: k.fallback)
        }.onFailure { HelperMain.log("processeur : ${k.path} : $it") }
        on = want
        HelperMain.log(if (want) "processeur : compositeur sur tous les cœurs, planchers relevés (Cockpit à l'écran)" else "processeur : réglages d'origine rendus")
    }
}
