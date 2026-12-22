package io.github.lebruntho.cockpit.helper

import android.app.ActivityManager
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import io.github.lebruntho.cockpit.root.PackagePolicy
import io.github.lebruntho.cockpit.root.Protocol
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Écran virtuel « cockpit-apps » : c'est LUI qui héberge les applis Android (YouTube, Messenger,
 * CarPlay…), et Cockpit l'affiche dans sa zone. Cockpit garde ainsi le focus de l'écran réel, donc
 * Android ne réaffiche jamais sa barre d'état ni la barre des tâches du bas (qui recouvrait la barre
 * Tesla en phase 1). Validé sur le boîtier le 29/11/2026 (sonde VdProbe) : navigation interne des
 * applis, ouverture d'une autre appli, clavier dans l'écran virtuel, écran réel intact.
 *
 * Image : Cockpit prête à l'assistant la Surface de sa SurfaceView, via son ContentProvider privé
 * (accessible à root seulement). Quand Cockpit n'affiche pas l'écran (mode Tesla, appli en arrière-plan),
 * l'écran virtuel bascule sur une surface « poubelle » : il reste allumé, donc les applis continuent de
 * tourner (un podcast YouTube ne s'arrête pas quand on regarde la carte Tesla).
 *
 * Aucune action voiture ici : uniquement des fenêtres Android.
 */
class VirtualScreen(private val log: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val sink = HandlerThread("vd-poubelle").apply { start() }
    // Écrits sur le fil principal de l'assistant seulement, lus de partout (connexions, adoption).
    @Volatile private var vd: VirtualDisplay? = null
    @Volatile private var dummy: ImageReader? = null
    @Volatile private var attached: Surface? = null
    @Volatile var width = 0; private set
    @Volatile var height = 0; private set
    @Volatile var dpi = Protocol.VD_DPI; private set

    val displayId: Int get() = vd?.display?.displayId ?: -1
    val exists: Boolean get() = vd != null
    val showing: Boolean get() = attached != null

    private val ctx: Context by lazy { systemContext() }

    /** Exécute [f] sur le fil principal de l'assistant (DisplayManager y est chez lui) et attend. */
    private fun <T> onMain(f: () -> T): T {
        if (Looper.myLooper() == Looper.getMainLooper()) return f()
        val r = java.util.concurrent.atomic.AtomicReference<Result<T>?>(null)
        val l = CountDownLatch(1)
        main.post { r.set(runCatching(f)); l.countDown() }
        if (!l.await(5, TimeUnit.SECONDS)) throw IllegalStateException("fil principal bloqué")
        return r.get()!!.getOrThrow()
    }

    /**
     * Cockpit montre sa zone : on récupère sa Surface et on y branche l'écran virtuel (créé au premier
     * appel, redimensionné si la taille a changé). [user] = utilisateur Android de Cockpit (10 sur le boîtier).
     */
    fun attach(w: Int, h: Int, d: Int, user: Int): Int = onMain {
        require(w in 320..1920 && h in 240..1200 && d in 120..480 && user in 0..999) { "taille invalide" }
        val s = try {
            fetchSurface(user)
        } catch (e: Throwable) {
            // Cockpit n'a pas (ou plus) de surface : celle qu'on tenait est sans doute morte elle aussi.
            // L'écran virtuel repasse sur la poubelle plutôt que de rester branché sur une surface détruite.
            if (vd == null) {
                // Pas encore d'écran virtuel et Cockpit ne montre pas sa zone d'applis (accueil réduit, Cockpit
                // fermé) : on le crée quand même, sur la poubelle. Sans lui, une appli qui s'ouvre toute seule par-dessus
                // Cockpit (CarPlay au démarrage du boîtier) n'était jamais rangée, Cockpit restait caché et le gardien
                // rendait l'écran Tesla natif (constaté le 30/11/2026 au redémarrage).
                val (sw, sh) = VdSink.size(w, h, sinkDiv)
                val r = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 2)
                r.setOnImageAvailableListener({ rd -> runCatching { rd.acquireLatestImage()?.close() } }, Handler(sink.looper))
                try { create(w, h, d, r.surface) } catch (e2: Throwable) { r.close(); throw e2 }
                dummy = r
                attached = null
                log("écran virtuel $displayId créé sans surface de Cockpit ${w}x$h@$d (zone d'applis non affichée)")
                return@onMain displayId
            }
            runCatching { toDummy() }
            throw e
        }
        try {
            val v = vd
            if (v == null) {
                create(w, h, d, s)
            } else {
                if (w != width || h != height || d != dpi) { v.resize(w, h, d); width = w; height = h; dpi = d }
                v.surface = s
            }
        } catch (e: Throwable) {
            // Création ou redimensionnement refusé : ne pas laisser fuir la surface reçue.
            runCatching { toDummy() }
            runCatching { s.release() }
            throw e
        }
        val old = attached
        attached = s
        if (old !== s) runCatching { old?.release() }
        log("écran virtuel $displayId branché sur Cockpit ${w}x$h@$d")
        displayId
    }

    /**
     * Diviseur de la surface poubelle ([VdSink]) : 8 par défaut depuis le 05/12/2026 (banc : aucun saut au retour de
     * l'appli, captures à 0,15 s) ; 1 = taille de l'écran virtuel (comportement d'origine, « VD_SINK 1 » pour y revenir).
     */
    @Volatile var sinkDiv = 8; private set

    /**
     * ESSAI de fluidité (commande VD_SINK, à la main) : change la taille de la surface poubelle. Appliqué tout de suite
     * si l'écran virtuel est sur la poubelle, sinon à la prochaine bascule. Jamais d'effet sur la surface de Cockpit.
     */
    fun setSinkDiv(div: Int): String = onMain {
        require(div in VdSink.DIVS) { "diviseur invalide (1, 2, 4 ou 8)" }
        sinkDiv = div
        if (vd != null && attached == null) toDummy()
        val (sw, sh) = VdSink.size(width, height, div)
        log("surface poubelle de l'écran virtuel : diviseur $div (${sw}x$sh)")
        "diviseur=$div poubelle=${sw}x$sh affiché=$showing"
    }

    /** Cockpit ne montre plus sa zone : l'écran virtuel continue sur la surface poubelle. */
    fun detach() = onMain {
        if (vd == null) return@onMain
        val was = attached != null
        toDummy()
        if (was) log("écran virtuel $displayId détaché (applis toujours actives)")
    }

    /**
     * Bascule l'écran virtuel sur la surface poubelle et rend la surface de Cockpit. Ordre voulu :
     * brancher la nouvelle surface, PUIS fermer l'ancien lecteur (jamais fermer une surface encore branchée).
     */
    private fun toDummy() {
        val v = vd
        if (v != null) {
            val cur = dummy
            val (sw, sh) = VdSink.size(width, height, sinkDiv)
            if (cur != null && cur.width == sw && cur.height == sh) {
                v.surface = cur.surface
            } else {
                val r = ImageReader.newInstance(sw, sh, PixelFormat.RGBA_8888, 2)
                r.setOnImageAvailableListener({ rd -> runCatching { rd.acquireLatestImage()?.close() } }, Handler(sink.looper))
                try { v.surface = r.surface } catch (e: Throwable) { r.close(); throw e }
                dummy = r
                runCatching { cur?.close() }
            }
        }
        val a = attached
        attached = null
        runCatching { a?.release() }
    }

    private fun create(w: Int, h: Int, d: Int, s: Surface) {
        val dm = ctx.getSystemService(DisplayManager::class.java)
        val v = dm.createVirtualDisplay(Protocol.VD_NAME, w, h, d, s, FLAGS)
            ?: throw IllegalStateException("création de l'écran virtuel refusée")
        vd = v; width = w; height = h; dpi = d
        // Clavier : dans l'écran virtuel (sinon il s'ouvrirait sur l'écran réel, par-dessus la barre Tesla).
        runCatching {
            val wms = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
            wms.javaClass.getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(wms, v.display.displayId, 0 /* DISPLAY_IME_POLICY_LOCAL */)
        }.onFailure { log("politique clavier : $it") }
        log("écran virtuel créé : id=${v.display.displayId}")
    }

    /** Demande à Cockpit (son ContentProvider privé, réservé à root) la Surface de sa zone d'applis. */
    private fun fetchSurface(user: Int): Surface {
        val iam = Class.forName("android.app.IActivityManager")
        val am = ActivityManager::class.java.getMethod("getService").invoke(null)!!
        val token = android.os.Binder()
        val get = iam.methods.first { it.name == "getContentProviderExternal" && it.parameterTypes.size == 4 }
        val holder = unwrap { get.invoke(am, Protocol.PANE_AUTHORITY, user, token, "cockpit_helper") }
            ?: throw IllegalStateException("fournisseur de Cockpit introuvable")
        try {
            val provider = holder.javaClass.getField("provider").get(holder)!!
            val icp = Class.forName("android.content.IContentProvider")
            val call = icp.getMethod("call", android.content.AttributionSource::class.java, String::class.java,
                String::class.java, String::class.java, Bundle::class.java)
            val attr = android.content.AttributionSource.Builder(android.os.Process.myUid()).setPackageName("root").build()
            val b = unwrap { call.invoke(provider, attr, Protocol.PANE_AUTHORITY, Protocol.PANE_METHOD, null, null) } as Bundle?
                ?: throw IllegalStateException("Cockpit n'a pas répondu")
            b.classLoader = Surface::class.java.classLoader
            @Suppress("DEPRECATION")
            val s = b.getParcelable<Surface>("surface") ?: throw IllegalStateException("Cockpit n'a pas de surface prête")
            if (!s.isValid) throw IllegalStateException("surface de Cockpit invalide")
            return s
        } finally {
            runCatching {
                iam.methods.first { it.name == "removeContentProviderExternalAsUser" }
                    .invoke(am, Protocol.PANE_AUTHORITY, token, user)
            }
        }
    }

    // ------------------------------------------------------------------ tâches dans l'écran virtuel

    /**
     * Ouvre (ou ramène) une appli dans l'écran virtuel. Si sa tâche existe déjà sur l'écran réel,
     * elle est d'abord déplacée ici. Refusé pour tout paquet hors [PackagePolicy].
     */
    fun launch(component: String, wm: WmBridge): String {
        require(componentOk.matches(component)) { "composant invalide : $component" }
        val pkg = component.substringBefore('/')
        if (!PackagePolicy.allowedInPane(pkg)) throw IllegalStateException("$pkg n'est pas autorisé dans la zone d'applis")
        val id = displayId
        check(id > 0) { "écran virtuel absent" }
        wm.taskOf(pkg)?.let { t -> if (wm.displayOf(t) != id) adopt(t, wm) }
        val r = Shell.run("cmd", "activity", "start-activity", "--user", "current", "--display", id.toString(), "-n", component)
        if (r.code == -1 || r.out.contains("Error")) throw IllegalStateException(r.out.trim().lines().lastOrNull() ?: "échec du lancement")
        return "affichage=$id"
    }

    /**
     * Déplace une tâche de l'écran réel vers l'écran virtuel, en plein cadre. SEUL point de passage
     * d'une tâche vers l'écran virtuel : la liste d'exclusion y est donc vérifiée, sur l'appli de base
     * de la tâche ET sur celle de son activité visible.
     */
    fun adopt(t: ActivityManager.RunningTaskInfo, wm: WmBridge) {
        val id = displayId
        check(id > 0) { "écran virtuel absent" }
        if (!allowed(t)) throw IllegalStateException("tâche ${t.taskId} (${t.baseActivity?.packageName}) non autorisée dans la zone d'applis")
        runCatching { wm.resetWindowing(t) }
        wm.moveTaskToDisplay(t.taskId, id)
        log("tâche ${t.taskId} (${t.baseActivity?.packageName}) déplacée dans l'écran virtuel")
    }

    /**
     * Filet de sécurité : ferme toute tâche de l'écran virtuel qui montre une appli exclue (par
     * exemple Tesla Interface ouverte PAR une appli de la zone, sans passer par nous).
     */
    fun evictForbidden(wm: WmBridge) {
        val id = displayId
        if (id <= 0) return
        for (t in wm.runningTasks()) {
            if (wm.displayOf(t) != id) continue
            val pkgs = listOfNotNull(t.baseActivity?.packageName, t.topActivity?.packageName)
            if (pkgs.all { PackagePolicy.allowedInPane(it) }) continue
            val ok = runCatching { wm.removeTask(t.taskId) }
            log("tâche ${t.taskId} (${t.baseActivity?.packageName} / ${t.topActivity?.packageName}) interdite dans l'écran virtuel : fermée ($ok)")
        }
    }

    /**
     * Paquet de l'appli au premier plan de l'écran virtuel (ou « - ») ; avec [pkg], suivi de « 1 » ou « 0 » : ce
     * paquet y a encore une tâche vivante. Une tâche sans plus aucune activité (appli tuée) ne compte pas ([VdTop]).
     */
    fun topPackage(wm: WmBridge, pkg: String? = null): String {
        val id = displayId
        if (id <= 0) return VdTop.answer(emptyList(), id, pkg)
        val tasks = wm.runningTasks().map {
            VdTop.Task(wm.displayOf(it), it.baseActivity?.packageName, it.topActivity?.packageName, it.isVisible,
                live = it.numActivities > 0 && it.topActivity != null)
        }
        return VdTop.answer(tasks, id, pkg)
    }

    companion object {
        /** Paquet de Cockpit (sa zone d'applis est une SurfaceView, sur l'écran réel). */
        const val OWN_PACKAGE = "io.github.lebruntho.cockpit"
        /** Après tant de « --list » inexploitables de suite, on n'essaie plus le raccourci. */
        const val LIST_GIVE_UP = 5
        // PUBLIC | OWN_CONTENT_ONLY | SUPPORTS_TOUCH | DESTROY_CONTENT_ON_REMOVAL | TRUSTED
        // | OWN_DISPLAY_GROUP | ALWAYS_UNLOCKED | TOUCH_FEEDBACK_DISABLED | OWN_FOCUS  (= 32073, la sonde).
        // DESTROY_CONTENT_ON_REMOVAL : si l'assistant meurt, les applis de l'écran virtuel sont fermées
        // proprement au lieu de surgir en plein écran par-dessus Cockpit (barres système comprises).
        const val FLAGS = 1 or 8 or 64 or 256 or 1024 or 2048 or 4096 or 8192 or 16384

        private val componentOk = Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")

        /** Vrai si ni l'appli de base de la tâche ni celle de son activité visible n'est exclue. */
        fun allowed(t: ActivityManager.RunningTaskInfo): Boolean {
            val base = t.baseActivity?.packageName ?: return false
            val top = t.topActivity?.packageName ?: base
            return PackagePolicy.allowedInPane(base) && PackagePolicy.allowedInPane(top)
        }

        /** Contexte système minimal pour un processus app_process (pas d'ActivityThread attaché). */
        fun systemContext(): Context {
            val at = Class.forName("android.app.ActivityThread")
            var thread = runCatching { at.getMethod("currentActivityThread").invoke(null) }.getOrNull()
            if (thread == null) {
                val k = at.getDeclaredConstructor(); k.isAccessible = true
                thread = k.newInstance()
                val f = at.getDeclaredField("sCurrentActivityThread"); f.isAccessible = true
                f.set(null, thread)
            }
            return at.getDeclaredMethod("getSystemContext").invoke(thread) as Context
        }

        private inline fun unwrap(f: () -> Any?): Any? = try { f() } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException ?: e }
    }
}
