package io.github.lebruntho.cockpit.root

/**
 * Liste d'exclusion UNIQUE de la zone d'applis (écran virtuel), partagée par l'appli (tiroir, tuiles)
 * et par l'assistant root (lancement, capture automatique, tout déplacement de tâche).
 *
 * Raison de sécurité : Tesla Interface (co.screenmate.fpd), une fois affichée — même dans l'écran
 * virtuel — envoie d'elle-même startMirroringTouchscreen au MCU et transmettrait des doigts à la
 * Tesla sans passer par CarGate. Aucune appli du constructeur n'entre donc dans la zone, sauf CarPlay.
 */
object PackagePolicy {
    private const val COCKPIT = "io.github.lebruntho.cockpit"
    private const val CARPLAY = "co.screenmate.carplay"
    private val exclus = setOf(COCKPIT, "com.android.systemui", "com.android.launcher3")
    private val prefixesExclus = listOf("co.teslogic", "co.screenmate")

    /** Vrai si le paquet a le droit d'être affiché dans la zone d'applis de Cockpit. */
    fun allowedInPane(pkg: String): Boolean {
        val p = pkg.trim()
        if (p.isEmpty() || p in exclus) return false
        if (p == CARPLAY) return true
        // « co.screenmate » lui-même et tout « co.screenmate.* » (pas « co.screenmatex »).
        return prefixesExclus.none { p == it || p.startsWith("$it.") }
    }
}
