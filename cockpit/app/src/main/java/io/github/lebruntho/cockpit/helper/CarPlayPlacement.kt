package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.root.PackagePolicy

/**
 * Écran CarPlay posé DIRECTEMENT dans l'écran virtuel de Cockpit au démarrage de sa session (logique pure, testée).
 *
 * Avant : le démarrage automatique de l'appli CarPlay (son récepteur BOOT_COMPLETED) ouvrait son écran sur l'écran
 * RÉEL ; pendant ~2 s, le temps que l'assistant le range, la barre d'état Android et la Taskbar s'affichaient
 * par-dessus la Tesla (étude barres-et-bascule-carplay du 01/12/2026, A3-1). Désormais c'est Cockpit qui démarre la
 * session (démarrage automatique de l'appli coupé) et l'assistant ouvre l'écran CarPlay d'emblée dans l'écran
 * virtuel. CarPlay est en « singleTask » : tant que sa tâche existe là, une relance (notification, icône) la ramène
 * là où elle est (SUPPOSÉ, comportement standard d'Android, à vérifier voiture garée).
 */
object CarPlayPlacement {
    /** Argument de CARPLAY_START : 0 = rien, 1 = posé DERRIÈRE l'appli affichée, 2 = posé devant. */
    enum class Place { NONE, BEHIND, FRONT }

    fun parse(arg: String?): Place = when (arg) {
        null, "0" -> Place.NONE
        "1" -> Place.BEHIND
        "2" -> Place.FRONT
        else -> throw IllegalArgumentException("placement invalide : $arg")
    }

    /** Une tâche Android, réduite à ce qui compte ici. [component] : activité racine (« paquet/.Activité »). */
    data class Task(val id: Int, val display: Int, val basePkg: String?, val topPkg: String?, val component: String?, val visible: Boolean)

    sealed class Plan {
        data class Skip(val why: String) : Plan()
        /** Ouvrir CarPlay dans l'écran [display], puis remettre [refront] devant (null = CarPlay reste devant). */
        data class Launch(val display: Int, val refront: String?) : Plan()
    }

    /** [tasks] dans l'ordre d'Android (la plus récente d'abord), [vdId] = écran virtuel (≤ 0 : absent). */
    fun plan(place: Place, vdId: Int, tasks: List<Task>, carPlayPkg: String): Plan {
        if (place == Place.NONE) return Plan.Skip("placement non demandé")
        if (vdId <= 0) return Plan.Skip("écran virtuel absent")
        // Tâche déjà là (n'importe quel écran) : sur l'écran réel, la capture automatique s'en charge comme avant.
        tasks.firstOrNull { it.basePkg == carPlayPkg || it.topPkg == carPlayPkg }
            ?.let { return Plan.Skip("tâche CarPlay déjà ouverte (écran ${it.display})") }
        val refront = if (place == Place.BEHIND) tasks.firstOrNull { it.display == vdId && it.visible }?.let { t ->
            val pkg = t.basePkg ?: return@let null
            val c = t.component ?: return@let null
            c.takeIf { pkg != carPlayPkg && c.startsWith("$pkg/") && PackagePolicy.allowedInPane(pkg) &&
                (t.topPkg == null || PackagePolicy.allowedInPane(t.topPkg)) }
        } else null
        return Plan.Launch(vdId, refront)
    }
}
