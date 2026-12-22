package io.github.lebruntho.cockpit.helper

import android.os.IBinder
import io.github.lebruntho.cockpit.emu.Emu
import io.github.lebruntho.cockpit.emu.EmuCar

/**
 * Accès au service constructeur « screenmate_car » (co.teslogic.IScreenmateCarService) par réflexion.
 *
 * Seules les méthodes de la liste blanche ci-dessous sont appelables : source vidéo et tactile.
 * Aucune API d'écriture sur le bus de la voiture n'est référencée dans ce projet, et la liste
 * blanche empêche d'en appeler une par accident.
 */
class ScreenmateCar : CarActions {
    private val allowed = setOf(
        "getCurrentSourceType",
        "setSourceType",
        "startMirroringTouchscreen", "stopMirroringTouchscreen",
        "blockTouchscreenRegion", "unblockTouchscreenRegion",
        "setTouchscreenPoints",
        "emulateTouchSwipe",
        // Réglage du Screenmate lui-même (bouton « Auto » de sa luminosité, appelé aussi à chaque démarrage
        // par miscutils StartupAutoBrightness) : pas une action sur le bus de la voiture, hors CarGate.
        "setAutoBrightness",
    )

    private val service: Any by lazy {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java)
            .invoke(null, "screenmate_car") as IBinder?
            ?: error("service screenmate_car introuvable")
        Class.forName("co.teslogic.IScreenmateCarService\$Stub")
            .getMethod("asInterface", IBinder::class.java)
            .invoke(null, binder) ?: error("interface screenmate_car indisponible")
    }

    private fun call(name: String, vararg args: Any?): Any? {
        check(name in allowed) { "méthode non autorisée : $name" }
        if (Emu.ON) return EmuCar.call(name, args)   // banc d'essai sur émulateur seulement (outils/emu)
        val m = service.javaClass.methods.first { it.name == name && it.parameterTypes.size == args.size }
        try {
            return m.invoke(service, *args)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException ?: e
        }
    }

    // ---- Lecture (sans effet) ----
    override fun getCurrentSourceType(): Int = (call("getCurrentSourceType") as Byte).toInt()

    /**
     * Luminosité « Auto » du Screenmate (sa sortie suit l'écran Tesla), exactement comme son bouton
     * Réglages › Affichage › Luminosité › Auto. Ne fait PAS partie de [CarActions] : aucune image ni
     * aucun doigt n'est envoyé à la voiture.
     */
    fun setAutoBrightness() { call("setAutoBrightness") }

    // ---- Actions sur l'écran / le tactile de la voiture : toujours passer par CarGate ----
    override fun setSourceType(type: Int) { call("setSourceType", type.toByte()) }

    /** Repère MCU : x = axe vertical de l'image (0…1200), y = axe horizontal (0…1920). */
    override fun startMirroringTouchscreen(x: Int, y: Int, w: Int, h: Int) { call("startMirroringTouchscreen", x, y, w, h) }
    override fun stopMirroringTouchscreen() { call("stopMirroringTouchscreen") }
    override fun blockTouchscreenRegion(x: Int, y: Int, w: Int, h: Int) { call("blockTouchscreenRegion", x, y, w, h) }
    override fun unblockTouchscreenRegion(x: Int, y: Int, w: Int, h: Int) { call("unblockTouchscreenRegion", x, y, w, h) }

    /** Glissement simulé (repère MCU). Seul appelant : [CarGate.splitSwipe], coordonnées fixes. */
    override fun emulateTouchSwipe(xStart: Int, yStart: Int, xEnd: Int, yEnd: Int, durationMs: Int) {
        call("emulateTouchSwipe", xStart, yStart, xEnd, yEnd, durationMs)
    }

    /** Points tactiles bruts (x, y, pression) dans le repère MCU. Liste vide = doigts levés. */
    override fun setTouchscreenPoints(points: List<IntArray>) {
        if (Emu.ON) { call("setTouchscreenPoints", points.size); return }   // émulateur : pas de classe constructeur
        val cls = Class.forName("co.teslogic.TouchscreenPoint")
        val arr = java.lang.reflect.Array.newInstance(cls, points.size)
        points.forEachIndexed { i, p ->
            val o = cls.getDeclaredConstructor().newInstance()
            cls.getField("x").setInt(o, p[0])
            cls.getField("y").setInt(o, p[1])
            cls.getField("pressure").setInt(o, p[2])
            java.lang.reflect.Array.set(arr, i, o)
        }
        call("setTouchscreenPoints", arr)
    }
}
