package io.github.lebruntho.cockpit.emu

import android.os.Build

/**
 * Banc d'essai sur émulateur Android (outils/emu) : fausse image Tesla, fausse voiture, faux service screenmate_car.
 *
 * Tout ce qui dépend de [ON] est INERTE sur le boîtier : il faut à la fois la propriété d'émulateur de QEMU
 * (ro.boot.qemu ou ro.kernel.qemu = 1) ET un matériel d'émulateur (ranchu ou goldfish). Le Screenmate ONE
 * (Qualcomm bengal) n'a ni l'une ni l'autre ; aucune règle de sécurité (CarGate, gardien, marche arrière,
 * zones tactiles) n'en dépend.
 */
object Emu {
    val ON: Boolean by lazy { decide(prop("ro.boot.qemu"), prop("ro.kernel.qemu"), Build.HARDWARE) }

    /**
     * Décision pure (testée) : propriété QEMU à « 1 » ET matériel d'émulateur. Toute valeur inconnue, vide ou
     * illisible (propriété refusée à l'appli) donne faux : le banc ne s'active jamais par défaut.
     */
    fun decide(bootQemu: String?, kernelQemu: String?, hardware: String?): Boolean =
        (bootQemu?.trim() == "1" || kernelQemu?.trim() == "1") && hardware?.trim() in setOf("ranchu", "goldfish")

    /** Propriété système (chaîne vide si absente ou illisible). */
    fun prop(name: String): String = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, name) as String
    }.getOrDefault("")
}
