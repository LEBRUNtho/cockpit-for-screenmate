package io.github.lebruntho.cockpit.helper

import android.os.SystemClock
import io.github.lebruntho.cockpit.root.Protocol
import io.github.lebruntho.cockpit.ui.ThemeLogic

/**
 * Jour / nuit et luminosité, côté assistant root.
 *
 *  - THEME [0|1] (lecture seule) : mode sombre de l'écran Tesla (VHAL 557843047), luminosité de l'écran
 *    Tesla en % (VHAL 559940198), mode nuit d'Android (« cmd uimode night », lu au plus toutes les 10 s) ;
 *    avec 1 : luminosité de la sortie du Screenmate (débogage du HAL MCU, `display get_brightness`).
 *  - UIMODE_CAR (sans argument) : remet Android en mode nuit « custom_car » = le réglage Screenmate
 *    « Thème du système : Auto », où Android (donc YouTube, Messenger, CarPlay…) suit le mode sombre de la
 *    Tesla par le service du constructeur (miscutils CarDarkModeObserver). Ne fait rien s'il y est déjà.
 *    Le dernier état Tesla est gardé en mémoire par le système : il s'applique aussitôt.
 *  - La luminosité « Auto » du Screenmate est appelée par HelperServer (BRIGHTNESS_AUTO), via [ScreenmateCar].
 *
 * Jamais `cmd uimode night yes|no` : cela sortirait Android du mode « custom_car » et il cesserait de suivre
 * la Tesla (et ce serait le réglage Screenmate qui passerait sur « Clair » ou « Sombre »).
 */
class Appearance(
    private val vehicle: VehicleProps, private val log: (String) -> Unit,
    /** Borne les lectures voiture (voir [BoundedCall]) ; sans réponse à temps, la valeur est « null » (inconnue). */
    private val bounded: (() -> Any?) -> Any? = { it() },
) {
    private val lock = Any()
    private var night: String? = null
    private var nightAt = 0L

    fun read(detail: Boolean): String {
        val dark = when (val v = runCatching { bounded { vehicle.read(Protocol.PROP_DARK_MODE) } }.getOrNull()) {
            is Boolean -> if (v) "1" else "0"
            is Number -> if (v.toInt() != 0) "1" else "0"
            else -> "null"
        }
        val lum = runCatching { bounded { vehicle.readFloat(Protocol.PROP_UI_BRIGHTNESS) } as Float? }.getOrNull()
        val sb = StringBuilder("dark=$dark lum=${lum?.let { "%.1f".format(java.util.Locale.ROOT, it) } ?: "null"} night=${androidNight(false) ?: "?"}")
        if (detail) sb.append(" mcu=").append(mcuBrightness() ?: "null")
        return sb.toString()
    }

    fun followCar(): String {
        val before = androidNight(true)
        if (before == ThemeLogic.NIGHT_CAR) return "déjà"
        val r = Shell.run("cmd", "uimode", "night", ThemeLogic.NIGHT_CAR, timeoutMs = 4000)
        check(r.code == 0 && !r.out.contains("Error", ignoreCase = true)) { r.out.trim().ifEmpty { "code ${r.code}" } }
        val after = androidNight(true)
        check(after == ThemeLogic.NIGHT_CAR) { "mode nuit d'Android : ${after ?: "?"} après la commande" }
        log("thème d'Android : ${before ?: "?"} → custom_car (suit la Tesla, réglage Screenmate « Thème du système : Auto »)")
        return "fait avant=${before ?: "?"}"
    }

    private fun androidNight(force: Boolean): String? = synchronized(lock) {
        val now = SystemClock.elapsedRealtime()
        if (force || night == null || now - nightAt > NIGHT_TTL_MS) {
            night = runCatching { ThemeLogic.parseNight(Shell.run("cmd", "uimode", "night", timeoutMs = 3000).out) }.getOrNull()
            nightAt = now
        }
        night
    }

    /** Commande de débogage du HAL MCU (lecture) : un entier 0…255, ou null. */
    private fun mcuBrightness(): Int? = runCatching {
        Shell.run("dumpsys", Protocol.MCU_HAL_SERVICE, "display", "get_brightness", timeoutMs = 2500).out
            .lineSequence().map { it.trim() }.firstNotNullOfOrNull { it.toIntOrNull() }?.takeIf { it in 0..255 }
    }.getOrNull()

    private companion object {
        const val NIGHT_TTL_MS = 10_000L
    }
}
