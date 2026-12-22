package io.github.lebruntho.cockpit.helper

import android.os.IBinder
import io.github.lebruntho.cockpit.root.Protocol

/**
 * CarPlay : état, démarrage « en arrière-plan » (le service de session seul, sans son écran), arrêt
 * propre, extinction du point d'accès Wi-Fi qu'il a allumé, et réglages privés de l'appli ([CarPlayPrefs]).
 */
class WindowControl(private val wm: WmBridge, private val log: (String) -> Unit) {
    private val prefs = CarPlayPrefs(log)

    private fun processAlive(): Boolean =
        Shell.run("pidof", Protocol.CARPLAY_PACKAGE, timeoutMs = 2000).out.trim().isNotEmpty()

    /**
     * Vrai si le processus de l'appli CarPlay est arrêté — condition pour retoucher ses réglages.
     * S'il ne fait plus rien (ni session, ni écran), on demande à Android de le libérer (« am kill »
     * ne touche qu'un processus en cache, jamais une appli active).
     */
    private fun processGone(): Boolean {
        if (!processAlive()) return true
        if (carPlayRunning()) return false
        Shell.run("cmd", "activity", "kill", "--user", "current", Protocol.CARPLAY_PACKAGE)
        Thread.sleep(300)
        return !processAlive()
    }

    private fun applyPrefs(user: Int, changes: List<CarPlayPrefs.Change>): String =
        if (!processGone()) "réglages CarPlay différés (appli encore ouverte)"
        else runCatching { prefs.apply(user, changes) }
            .getOrElse { log("réglages CarPlay : $it"); "réglages CarPlay non écrits (${it.message})" }

    /**
     * Démarre la session CarPlay SANS afficher son écran : l'action START de son service, exactement
     * ce que fait son propre récepteur de démarrage. La session (Bluetooth, point d'accès Wi-Fi,
     * reconnexion de l'iPhone, son, appels) vit dans ce service ; l'écran n'est qu'une vue, qu'on ouvre
     * plus tard à la demande. Avant le démarrage, si l'appli est arrêtée : démarrage automatique [auto]
     * et résolution fixe [w]×[h] (0 = résolution adaptative d'origine).
     */
    fun carPlayStart(user: Int, auto: Boolean, w: Int, h: Int): String {
        wifiClientOff()
        if (carPlayRunning()) return "déjà en marche"
        val p = applyPrefs(user, CarPlayPrefs.changes(auto, w, h))
        val r = Shell.run("cmd", "activity", "start-foreground-service", "--user", "current",
            "-n", Protocol.CARPLAY_SERVICE, "-a", Protocol.CARPLAY_START_ACTION)
        check(r.code == 0 && !r.out.contains("Error")) { r.out.trim().lines().lastOrNull() ?: "échec du démarrage" }
        log("CarPlay démarré en arrière-plan ($p)")
        wifiClientOffAfterStart()
        return "démarré ; $p"
    }

    /**
     * Wi-Fi CLIENT du boîtier coupé (05/12/2026). Le boîtier n'a qu'une radio : tant qu'il est
     * client d'un Wi-Fi 2,4 GHz (maison, bureau), son point d'accès « Cockpit » est forcé sur le même canal, et CarPlay
     * sans fil y saccade (constaté : canal 6, 20 à 24 i/s). Client coupé, l'appli CarPlay ouvre le point d'accès en
     * 5 GHz (canal 36, 80 MHz). Internet passe par la carte SIM. Retour : `svc wifi enable` (ou Réglages > Wi-Fi).
     * Idempotent, sans effet si déjà coupé ; un échec n'empêche pas CarPlay de démarrer.
     */
    fun wifiClientOff() {
        if (!SystemTweaks.on) return
        runCatching {
            if (Shell.run("settings", "get", "global", "wifi_on").out.trim() == "0") return
            val r = Shell.run("cmd", "wifi", "set-wifi-enabled", "disabled")
            log(if (r.code == 0) "Wi-Fi client coupé : point d'accès CarPlay libre de passer en 5 GHz" else "Wi-Fi client : ${r.out.trim()}")
        }.onFailure { log("Wi-Fi client : $it") }
    }

    /**
     * L'appli CarPlay RALLUME le Wi-Fi client à son démarrage (setWifiEnabled, vu au journal le 05/12) : le boîtier
     * rejoint alors un réseau connu en 2,4 GHz et le point d'accès y redescend 5 s plus tard. On recoupe donc pendant
     * les deux minutes qui suivent ; le point d'accès remonte seul en 5 GHz (constaté : 2437 → 5180 MHz).
     */
    private fun wifiClientOffAfterStart() {
        if (!SystemTweaks.on) return
        Thread({
            repeat(24) { runCatching { Thread.sleep(5000) }; wifiClientOff() }
        }, "wifi-client").apply { isDaemon = true }.start()
    }

    /** Démarrage automatique de CarPlay au démarrage du boîtier (réglage privé de l'appli). */
    fun carPlayAutostart(user: Int, auto: Boolean): String = applyPrefs(user, listOf(CarPlayPrefs.Change(CarPlayPrefs.AUTOSTART, auto.toString())))

    /** Vrai si le service de session CarPlay tourne (donc s'annonce à l'iPhone). */
    fun carPlayRunning(): Boolean =
        Shell.run("dumpsys", "activity", "services", Protocol.CARPLAY_PACKAGE).out.contains("ServiceRecord{")

    private fun closeCarPlayTask() {
        runCatching { wm.taskOf(Protocol.CARPLAY_PACKAGE)?.let { wm.removeTask(it.taskId) } }
            .onFailure { log("fermeture de la tâche CarPlay : $it") }
    }

    /** Arrêt propre de CarPlay (action STOP du service), seulement s'il tourne. */
    fun carPlayStop(): String {
        // Fermer la tâche suffit quand la session est déjà arrêtée (et libère l'appli pour ses réglages).
        if (!carPlayRunning()) { closeCarPlayTask(); return "déjà arrêté" }
        val r = Shell.run("cmd", "activity", "start-service", "--user", "current",
            "-n", Protocol.CARPLAY_SERVICE, "-a", Protocol.CARPLAY_STOP_ACTION)
        Thread.sleep(400)
        closeCarPlayTask()
        // CarPlay sans fil allume le point d'accès Wi-Fi du boîtier et le laisse allumé (constat phase 1).
        Thread.sleep(600)
        when (val ap = softApState()) {
            WIFI_AP_STATE_ENABLING, WIFI_AP_STATE_ENABLED -> {
                Shell.run("cmd", "wifi", "stop-softap")
                log("CarPlay arrêté : point d'accès Wi-Fi actif (état $ap) → éteint")
            }
            null -> {
                // État illisible : on retombe sur le comportement d'avant (extinction sans condition).
                Shell.run("cmd", "wifi", "stop-softap")
                log("CarPlay arrêté : état du point d'accès illisible → stop-softap par précaution")
            }
            else -> log("CarPlay arrêté : point d'accès Wi-Fi déjà éteint (état $ap), rien à faire")
        }
        return r.out.trim().lines().lastOrNull() ?: ""
    }

    /**
     * État du point d'accès Wi-Fi « partage » (WifiManager.WIFI_AP_STATE_* : 10 extinction, 11 éteint,
     * 12 allumage, 13 allumé, 14 échec), lu par IWifiManager.getWifiApEnabledState() sur le binder
     * « wifi ». null si illisible.
     *
     * HYPOTHÈSE (à vérifier sur le boîtier) : c'est le même point d'accès que celui qu'arrête
     * « cmd wifi stop-softap » (WifiServiceImpl.stopSoftAp ne touche que le point d'accès de partage,
     * celui dont getWifiApEnabledState rend l'état). On évite l'analyse de « dumpsys wifi » (texte
     * énorme, format non garanti).
     */
    private fun softApState(): Int? = runCatching {
        val b = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "wifi") as IBinder? ?: return null
        val wifi = Class.forName("android.net.wifi.IWifiManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, b)!!
        wifi.javaClass.getMethod("getWifiApEnabledState").invoke(wifi) as Int
    }.onFailure { log("état du point d'accès Wi-Fi illisible : $it") }.getOrNull()

    private companion object {
        const val WIFI_AP_STATE_ENABLING = 12
        const val WIFI_AP_STATE_ENABLED = 13
    }
}
