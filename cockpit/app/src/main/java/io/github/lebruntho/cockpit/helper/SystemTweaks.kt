package io.github.lebruntho.cockpit.helper

/**
 * Réglages du système modifiés pour la fluidité (docs/SYSTEM-CHANGES.md). Éteints par défaut dans la version publique :
 * l'assistant ne les pose que lancé avec « --system-tweaks » (⚙ > Avancé > Optimiser le boîtier).
 */
object SystemTweaks {
    @Volatile var on = false
}
