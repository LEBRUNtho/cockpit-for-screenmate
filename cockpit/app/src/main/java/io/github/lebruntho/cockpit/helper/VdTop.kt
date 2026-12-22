package io.github.lebruntho.cockpit.helper

/**
 * Réponse de VD_TOP (logique pure, testée sur JVM) : quelle appli est au premier plan de l'écran virtuel, et, si
 * Cockpit le demande (« VD_TOP <paquet> »), ce paquet y a-t-il encore une tâche VIVANTE.
 *
 * Une tâche dont l'appli vient d'être tuée (arrêt forcé, plantage) peut rester un instant dans la liste d'Android,
 * encore marquée visible mais sans plus aucune activité : elle ne compte plus ([Task.live] faux). Sans cela Cockpit
 * gardait sa zone ouverte sur une appli morte.
 */
object VdTop {
    /** Une tâche Android réduite à ce qui compte ici. [live] : elle a encore au moins une activité qui tourne. */
    data class Task(val display: Int, val basePkg: String?, val topPkg: String?, val visible: Boolean, val live: Boolean)

    /** Paquet au premier plan de l'écran [vdId] ([tasks] dans l'ordre d'Android, la plus récente d'abord), ou « - ». */
    fun top(tasks: List<Task>, vdId: Int): String {
        if (vdId <= 0) return "-"
        return tasks.firstOrNull { it.display == vdId && it.visible && it.live && it.topPkg != null }?.topPkg ?: "-"
    }

    /** [pkg] a encore une tâche vivante dans l'écran [vdId] (devant ou recouverte par une autre). */
    fun alive(tasks: List<Task>, vdId: Int, pkg: String): Boolean =
        vdId > 0 && tasks.any { it.display == vdId && it.live && (it.basePkg == pkg || it.topPkg == pkg) }

    /** Réponse complète : « <premier plan> » ou, avec [pkg], « <premier plan> <1|0> ». */
    fun answer(tasks: List<Task>, vdId: Int, pkg: String?): String =
        if (pkg == null) top(tasks, vdId) else "${top(tasks, vdId)} ${if (alive(tasks, vdId, pkg)) 1 else 0}"
}
