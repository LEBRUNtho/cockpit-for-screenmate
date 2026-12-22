package io.github.lebruntho.cockpit.ui

/**
 * Palettes et choix du thème — logique pure, sans dépendance Android (testée sur JVM).
 *
 * Palette SOMBRE : couleurs MESURÉES sur une capture de l'interface Tesla de la voiture (diag/ecran2.png,
 * réglages Bluetooth, thème sombre). Palette CLAIRE : pas de capture de jour disponible — valeurs du
 * nuancier public de Tesla (#171A20, #393C41, #5C5E62, #D0D1D2, #EEEEEE, #3E6AE1), à recaler sur une
 * capture de jour si besoin.
 */
data class Palette(
    val dark: Boolean,
    /** Fond du panneau (zone d'applis, tuiles, tiroir, bandeau) — Tesla : fond d'un panneau ouvert sur la carte. */
    val bg: Int,
    /** Bandeau du haut (se fond avec le panneau, filet en dessous comme l'en-tête des réglages Tesla). */
    val strip: Int,
    /** Filet de séparation. */
    val line: Int,
    /** Carte (tuiles, rangées de réglages, bandeaux flottants). */
    val card: Int,
    /** Carte touchée / segment choisi. */
    val cardPressed: Int,
    /** Rail d'un sélecteur segmenté. */
    val segTrack: Int,
    /** Segment choisi d'un sélecteur segmenté. */
    val segOn: Int,
    /** Rail d'un interrupteur éteint. */
    val toggleOff: Int,
    val text: Int,
    val text2: Int,
    val text3: Int,
    /** Icônes au trait. */
    val icon: Int,
    val accent: Int,
    /** Texte sur fond d'accent / de couleur. */
    val onAccent: Int,
    val green: Int,
    val red: Int,
    val orange: Int,
    /** Voile derrière un panneau de réglages. */
    val scrim: Int,
    /** Élévation des éléments flottants (px) : ombre discrète de jour, quasi nulle de nuit (Tesla). */
    val elevation: Float,
    /** Filet autour des éléments flottants (le sombre n'a pas d'ombre visible : un filet les détache). */
    val floatStroke: Int,
) {
    companion object {
        val DARK = Palette(
            dark = true,
            bg = 0xFF2E2E2F.toInt(),             // 30/11 : relevé sur l'écran réel, cartes Tesla (média, navigation) #2E2E2E…#323232 ; barre du bas #101010 ; champ Navigation #393B3A
            strip = 0xFF2E2E2F.toInt(),
            line = 0xFF3A3B3C.toInt(),
            card = 0xFF38393B.toInt(),
            cardPressed = 0xFF444547.toInt(),
            segTrack = 0xFF252526.toInt(),
            segOn = 0xFF4E4F52.toInt(),
            toggleOff = 0xFF58595C.toInt(),
            text = 0xFFF9FAF8.toInt(),        // mesuré
            text2 = 0xFFA9AAA9.toInt(),       // mesuré (entrées de menu, textes longs)
            text3 = 0xFF6E6F71.toInt(),       // mesuré #59595B (texte indicatif), éclairci pour la lecture en voiture
            icon = 0xFFE6E7E5.toInt(),        // mesuré (icône de téléphone dans les cartes)
            accent = 0xFF3569F0.toInt(),      // mesuré (interrupteur #3468F0, lien #3569F0)
            onAccent = 0xFFFFFFFF.toInt(),
            green = 0xFF04DC50.toInt(),       // mesuré (pastille « Connecté », icône Téléphone)
            red = 0xFFE5373A.toInt(),         // mesuré #FF3132 (pastille rouge), assombri pour un fond de bouton
            orange = 0xFFFF9B00.toInt(),      // mesuré (étoile)
            scrim = 0x99000000.toInt(),
            elevation = 4f,
            floatStroke = 0xFF474849.toInt(),
        )
        val LIGHT = Palette(
            dark = false,
            bg = 0xFFF2F2F2.toInt(),
            strip = 0xFFF2F2F2.toInt(),
            line = 0xFFDADADC.toInt(),
            card = 0xFFFFFFFF.toInt(),
            cardPressed = 0xFFE4E4E6.toInt(),
            segTrack = 0xFFE4E4E6.toInt(),
            segOn = 0xFFFFFFFF.toInt(),
            toggleOff = 0xFFC9CACC.toInt(),
            text = 0xFF171A20.toInt(),
            text2 = 0xFF5C5E62.toInt(),
            text3 = 0xFF8E8F93.toInt(),
            icon = 0xFF393C41.toInt(),
            accent = 0xFF3E6AE1.toInt(),
            onAccent = 0xFFFFFFFF.toInt(),
            green = 0xFF12A548.toInt(),
            red = 0xFFE31937.toInt(),
            orange = 0xFFF08C00.toInt(),
            scrim = 0x59000000,
            elevation = 10f,
            floatStroke = 0,
        )

        fun of(dark: Boolean) = if (dark) DARK else LIGHT

        /** Mélange de deux palettes (fondu de bascule jour/nuit), t borné à 0…1. */
        fun lerp(a: Palette, b: Palette, t: Float): Palette {
            val k = t.coerceIn(0f, 1f)
            fun c(x: Int, y: Int) = mix(x, y, k)
            return Palette(
                dark = if (k < 0.5f) a.dark else b.dark,
                bg = c(a.bg, b.bg), strip = c(a.strip, b.strip), line = c(a.line, b.line),
                card = c(a.card, b.card), cardPressed = c(a.cardPressed, b.cardPressed),
                segTrack = c(a.segTrack, b.segTrack), segOn = c(a.segOn, b.segOn), toggleOff = c(a.toggleOff, b.toggleOff),
                text = c(a.text, b.text), text2 = c(a.text2, b.text2), text3 = c(a.text3, b.text3), icon = c(a.icon, b.icon),
                accent = c(a.accent, b.accent), onAccent = c(a.onAccent, b.onAccent),
                green = c(a.green, b.green), red = c(a.red, b.red), orange = c(a.orange, b.orange),
                scrim = c(a.scrim, b.scrim),
                elevation = a.elevation + (b.elevation - a.elevation) * k,
                floatStroke = c(a.floatStroke, b.floatStroke),
            )
        }

        /** Mélange ARGB composante par composante. */
        fun mix(x: Int, y: Int, t: Float): Int {
            fun ch(v: Int, s: Int) = (v ushr s) and 0xFF
            fun m(s: Int) = (ch(x, s) + ((ch(y, s) - ch(x, s)) * t)).toInt().coerceIn(0, 255)
            return (m(24) shl 24) or (m(16) shl 16) or (m(8) shl 8) or m(0)
        }

        /** Même couleur, opacité remplacée (0…255). */
        fun alpha(color: Int, a: Int): Int = (color and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)
    }
}

/** Réglage ⚙ « Thème » de Cockpit. */
enum class ThemePref(val label: String) { TESLA("Suivre la Tesla"), CLAIR("Clair"), SOMBRE("Sombre") }

/**
 * Choix du thème de Cockpit.
 *
 * « Suivre la Tesla » : propriété VHAL 557843047 UI_DISPLAY_IN_DARK_MODE (booléen : vrai = l'écran Tesla
 * est en thème sombre), lue par l'assistant (THEME). Une nouvelle valeur n'est retenue qu'après
 * [confirmations] lectures identiques de suite (pas de clignotement sur une lecture isolée). Propriété
 * indisponible (voiture endormie, mode Camping, assistant absent) : dernier état connu, sinon SOMBRE —
 * le plus sûr la nuit (un panneau clair éblouit), et sans gêne de jour.
 */
class ThemeLogic(lastKnown: Boolean?, private val confirmations: Int = 2) {
    /** Dernier état Tesla retenu (persisté par l'appli) ; null = jamais lu. */
    var teslaDark: Boolean? = lastKnown; private set
    private var candidate: Boolean? = null
    private var streak = 0
    /** La dernière lecture a donné une valeur (vrai) ou « indisponible » (faux). */
    var live = false; private set
    /** Un changement est vu mais pas encore confirmé : relire sans attendre la cadence lente. */
    val pending: Boolean get() = candidate != null

    /**
     * Nouvelle lecture de la propriété (null = indisponible). Renvoie vrai si l'état Tesla RETENU a changé
     * (l'appli le persiste alors).
     */
    fun onReading(dark: Boolean?): Boolean {
        live = dark != null
        if (dark == null) { candidate = null; streak = 0; return false }
        if (dark == teslaDark) { candidate = null; streak = 0; return false }
        if (teslaDark == null) { teslaDark = dark; candidate = null; streak = 0; return true }   // tout premier état : aussitôt
        if (dark == candidate) streak++ else { candidate = dark; streak = 1 }
        if (streak < confirmations) return false
        teslaDark = dark; candidate = null; streak = 0
        return true
    }

    /** Thème effectif de Cockpit : vrai = sombre. */
    fun isDark(pref: ThemePref): Boolean = when (pref) {
        ThemePref.SOMBRE -> true
        ThemePref.CLAIR -> false
        ThemePref.TESLA -> teslaDark ?: true
    }

    companion object {
        /** Réponse de THEME : « dark=1 lum=31.5 night=custom_car [mcu=74] » → valeurs (null = indisponible). */
        fun parse(reply: String): ThemeReading {
            val m = reply.split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
            return ThemeReading(
                dark = when (m["dark"]) { "1", "true" -> true; "0", "false" -> false; else -> null },
                teslaBrightness = m["lum"]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 100f),
                androidNight = m["night"]?.takeIf { it.isNotEmpty() && it != "?" && it != "null" },
                mcuBrightness = m["mcu"]?.toIntOrNull()?.takeIf { it in 0..255 },
            )
        }

        /** Mode « nuit » d'Android dans lequel il suit la Tesla tout seul (réglage Screenmate « Thème du système : Auto »). */
        const val NIGHT_CAR = "custom_car"

        /** Lecture de « cmd uimode night » : « Night mode: custom_car » → « custom_car ». */
        fun parseNight(out: String): String? =
            out.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("Night mode:", ignoreCase = true) }
                ?.substringAfter(':')?.trim()?.takeIf { it.matches(Regex("[a-z_]{2,20}")) }
    }
}

/** Une réponse de THEME. */
data class ThemeReading(
    /** UI_DISPLAY_IN_DARK_MODE ; null = indisponible. */
    val dark: Boolean?,
    /** UI_DISPLAY_BRIGHTNESS_LEVEL de la Tesla, en % (0…100) ; null = indisponible. */
    val teslaBrightness: Float?,
    /** Mode nuit d'Android (« custom_car » = suit la Tesla), null = illisible. */
    val androidNight: String?,
    /** Luminosité de la sortie du Screenmate (HAL MCU, 0…255), seulement si demandée. */
    val mcuBrightness: Int?,
) {
    /** Android (et donc les applis : YouTube, Messenger, CarPlay…) suit déjà la Tesla. */
    val androidFollowsCar: Boolean? get() = androidNight?.let { it == ThemeLogic.NIGHT_CAR }
}
