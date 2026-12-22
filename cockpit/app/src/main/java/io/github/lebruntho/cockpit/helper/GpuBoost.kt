package io.github.lebruntho.cockpit.helper

import java.io.File

/**
 * Fréquence plancher de la puce graphique (Adreno 610) relevée tant que Cockpit est À L'ÉCRAN (source Screenmate).
 *
 * Mesuré le 05/12/2026 sur le boîtier : le fil d'interface de Cockpit rend une image en moins de 2 ms, mais la puce
 * graphique, laissée à son plancher de 320 MHz par son régulateur (les rafales d'interface sont trop courtes pour le
 * faire monter), met 15 ms à la finir : médiane 24 ms par image, 13 % de saccades. Plancher à 1025 MHz : médiane
 * 14 ms, 8 %. Écriture dans /sys seulement (rien de persistant : un redémarrage du boîtier remet tout d'origine),
 * rendue dès que la source n'est plus le Screenmate, au retour ECU du gardien et à l'arrêt de l'assistant.
 * La protection thermique du noyau (thermal_pwrlevel) reste maîtresse.
 */
object GpuBoost {
    private const val DIR = "/sys/class/kgsl/kgsl-3d0"
    /** Niveau 1 = 1025 MHz (0 = 1115 MHz, le maximum, laissé libre). */
    private const val LEVEL_ON = 1
    private var original: Int? = null
    @Volatile private var on = false

    @Synchronized fun set(want: Boolean) {
        if (SystemTweaks.on) CpuBoost.set(want)   // même condition : processeur et compositeur suivent la puce graphique
        if (want == on && original != null) return
        runCatching {
            val f = File(DIR, "min_pwrlevel")
            // Plancher d'origine = niveau par défaut du pilote (5 = 320 MHz ici) : lu là plutôt que dans min_pwrlevel,
            // qu'un assistant précédent, tué en plein relèvement, aurait pu laisser relevé.
            if (original == null) original = File(DIR, "default_pwrlevel").readText().trim().toInt()
            val o = original ?: return
            if (o <= LEVEL_ON) return   // déjà au moins aussi haut
            f.writeText(if (want) LEVEL_ON.toString() else o.toString())
            on = want
            HelperMain.log(if (want) "puce graphique : plancher relevé (Cockpit à l'écran)" else "puce graphique : plancher d'origine rendu")
        }.onFailure { HelperMain.log("puce graphique : $it") }
    }
}
