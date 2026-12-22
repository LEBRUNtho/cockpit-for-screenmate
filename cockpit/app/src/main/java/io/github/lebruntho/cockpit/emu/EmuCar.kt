package io.github.lebruntho.cockpit.emu

import io.github.lebruntho.cockpit.helper.HelperMain
import io.github.lebruntho.cockpit.root.Protocol

/**
 * Faux Screenmate pour l'assistant root, sur émulateur SEULEMENT ([Emu.ON]) : remplace le service constructeur
 * « screenmate_car » (absent) et le VHAL (absent de l'image Android ordinaire).
 *
 *  - Source vidéo : retenue en mémoire, « SOM » au démarrage de l'assistant ; forcée par debug.cockpit.emu.source. Les appels tactiles vers le MCU sont
 *    seulement notés dans le journal de l'assistant (rien n'existe derrière).
 *  - Voiture : valeurs lues dans des propriétés système réglables par adb root, par exemple
 *    `setprop debug.cockpit.emu.gear 4` (0 invalide, 1 P, 2 R, 3 N, 4 D), `debug.cockpit.emu.speed 50`,
 *    `debug.cockpit.emu.dark 0` (Tesla en thème clair). Valeur « null » = propriété non publiée.
 *    Sans réglage : P, vitesses nulles, km/h, Tesla sombre, luminosité 100 %, aides à la conduite non publiées.
 *  - Bande d'état : faux vidage du VHAL ([statusDump]) à partir de debug.cockpit.emu.lock / temp / wifi / cell / bars /
 *    sentry (vides = signal absent du vidage).
 */
object EmuCar {
    @Volatile private var source = Protocol.SOURCE_SOM

    /** Appel au faux service screenmate_car (mêmes noms que la liste blanche de ScreenmateCar). */
    fun call(name: String, args: Array<out Any?>): Any? {
        if (name != "setTouchscreenPoints" && name != "getCurrentSourceType") HelperMain.log("émulateur : $name(${args.joinToString()})")
        return when (name) {
            // Geste à 4 doigts simulé : debug.cockpit.emu.source 0 (écran Tesla natif) ou 1 ; vide = source retenue.
            "getCurrentSourceType" -> (Emu.prop("debug.cockpit.emu.source").toIntOrNull() ?: source).toByte()
            "setSourceType" -> { source = (args[0] as Number).toInt(); null }
            else -> null
        }
    }

    private val NAMES: Map<Int, String> by lazy {
        mapOf(
            Protocol.PROP_GEAR to "gear", Protocol.PROP_SPEED to "speed", Protocol.PROP_SPEED_UNIT to "unit",
            Protocol.PROP_VEHICLE_SPEED to "vspeed", Protocol.PROP_DARK_MODE to "dark",
            Protocol.PROP_UI_BRIGHTNESS to "lum",
        ) + Protocol.DRIVE_INT_PROPS.associate { (k, id) -> id to k } + Protocol.DRIVE_FLOAT_PROPS.associate { (k, id) -> id to k }
    }
    private val FLOATS by lazy {
        setOf(Protocol.PROP_VEHICLE_SPEED, Protocol.PROP_UI_BRIGHTNESS) + Protocol.DRIVE_FLOAT_PROPS.map { it.second }
    }
    private val DEFAULTS = mapOf("gear" to "1", "speed" to "0", "unit" to "1", "vspeed" to "0", "dark" to "1", "lum" to "100", "tl" to "0", "tr" to "0")

    /** Valeur d'une propriété véhicule, comme VehicleProps.read (null = non publiée). */
    fun vehicle(propId: Int): Any? {
        val name = NAMES[propId] ?: return null
        val raw = Emu.prop("debug.cockpit.emu.$name").ifEmpty { DEFAULTS[name] ?: "null" }
        if (raw == "null") return null
        return if (propId in FLOATS) raw.toFloatOrNull() else raw.toIntOrNull()
    }

    /** Faux vidage du VHAL pour STATUS_BAR, au format réel (6 espaces, « nom: valeur »), doublon compris (second bus). */
    fun statusDump(): String {
        val names = mapOf("lock" to "VCSEC_vehicleLockStatus", "temp" to "VCFRONT_tempAmbientFiltered", "wifi" to "UI_wifiConnected",
            "cell" to "UI_cellConnected", "bars" to "UI_cellSignalBars", "sentry" to "UI_sentryModeState")
        val lines = names.mapNotNull { (k, n) -> Emu.prop("debug.cockpit.emu.$k").takeIf { it.isNotEmpty() }?.let { "      $n: $it" } }
        return "Latest messages:\n" + lines.joinToString("\n") + "\n      VCSEC_vehicleLockStatus: 0\n"
    }
}
