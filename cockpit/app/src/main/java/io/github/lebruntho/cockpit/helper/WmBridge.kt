package io.github.lebruntho.cockpit.helper

import android.app.ActivityManager
import android.graphics.Rect

/**
 * Accès direct (réflexion) au gestionnaire de fenêtres : liste des tâches, déplacement d'une tâche
 * vers l'écran virtuel, fermeture. Réservé à root.
 */
class WmBridge {
    private val atm: Any by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }
    private val taskInfo by lazy { Class.forName("android.app.TaskInfo") }
    private val wctClass by lazy { Class.forName("android.window.WindowContainerTransaction") }
    private val tokenClass by lazy { Class.forName("android.window.WindowContainerToken") }
    private val organizer: Any by lazy { Class.forName("android.window.WindowOrganizer").getDeclaredConstructor().newInstance() }

    private inline fun <T> unwrap(f: () -> T): T =
        try { f() } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException ?: e }

    fun runningTasks(): List<ActivityManager.RunningTaskInfo> {
        val m = atm.javaClass.methods.first { it.name == "getTasks" && it.parameterTypes.size == 4 }
        @Suppress("UNCHECKED_CAST")
        return unwrap { m.invoke(atm, 100, false, false, -1) } as List<ActivityManager.RunningTaskInfo>
    }

    fun taskOf(pkg: String): ActivityManager.RunningTaskInfo? =
        runningTasks().firstOrNull { it.baseActivity?.packageName == pkg || it.topActivity?.packageName == pkg }

    /** Écran (displayId) qui porte la tâche. */
    fun displayOf(t: ActivityManager.RunningTaskInfo): Int = taskInfo.getField("displayId").getInt(t)

    /** Type d'activité de la tâche (1 = standard, 2 = accueil…). */
    fun activityType(t: ActivityManager.RunningTaskInfo): Int =
        runCatching { taskInfo.getMethod("getActivityType").invoke(t) as Int }.getOrDefault(1)

    /** Déplace une tâche racine vers un autre écran (IActivityTaskManager.moveRootTaskToDisplay). */
    fun moveTaskToDisplay(taskId: Int, displayId: Int) {
        val m = atm.javaClass.methods.first { it.name == "moveRootTaskToDisplay" && it.parameterTypes.size == 2 }
        unwrap { m.invoke(atm, taskId, displayId) }
    }

    /** Ferme une tâche (IActivityTaskManager.removeTask — ce que fait « am stack remove »). */
    fun removeTask(taskId: Int): Boolean {
        val m = atm.javaClass.methods.first { it.name == "removeTask" && it.parameterTypes.size == 1 }
        return unwrap { m.invoke(atm, taskId) } as? Boolean ?: true
    }

    /**
     * Remet une tâche en fenêtrage « hérité de l'écran », sans bornes ni « toujours au-dessus »
     * (état propre avant son déplacement dans l'écran virtuel).
     */
    fun resetWindowing(t: ActivityManager.RunningTaskInfo) {
        val wct = wctClass.getDeclaredConstructor().newInstance()
        val tok = taskInfo.getField("token").get(t)!!
        wctClass.getMethod("setWindowingMode", tokenClass, Int::class.javaPrimitiveType).invoke(wct, tok, 0)
        wctClass.getMethod("setBounds", tokenClass, Rect::class.java).invoke(wct, tok, Rect())
        wctClass.getMethod("setAlwaysOnTop", tokenClass, Boolean::class.javaPrimitiveType).invoke(wct, tok, false)
        unwrap { organizer.javaClass.getMethod("applyTransaction", wctClass).invoke(organizer, wct) }
    }
}
