package io.github.lebruntho.cockpit.ui

import kotlin.math.roundToInt

/** Cadenas de la voiture tel que la bande d'état l'affiche. */
enum class LockState { LOCKED, UNLOCKED }

/** Liaison réseau de la VOITURE : Wi-Fi ou réseau mobile (LTE). */
enum class NetKind { WIFI, CELL }

/** Réseau à dessiner : [level] = barres du réseau mobile (0…[StatusBandLogic.CELL_LEVELS]) ; Wi-Fi : toujours plein. */
data class NetState(val kind: NetKind, val level: Int)

/** Ce que la bande d'état affiche de la voiture (null = rien à afficher). */
data class CarStatus(
    val lock: LockState? = null,
    val tempC: Float? = null,
    val net: NetState? = null,
    /** Sentinelle active (valeur non nulle SUPPOSÉE « active ») ; faux ou inconnu = pas d'icône. */
    val sentry: Boolean = false,
) {
    companion object { val NONE = CarStatus() }
}

/**
 * Bande d'état redessinée par Cockpit en haut de son panneau, à la place de celle de la Tesla. Logique pure, sans
 * dépendance Android (testée sur JVM), partagée par l'assistant (extraction) et l'appli (décodage).
 *
 * SOURCE UNIQUE (08/12/2026) : le vidage du service VHAL du boîtier (`dumpsys android.hardware.automotive.vehicle.
 * IVehicle/default`, LECTURE SEULE, lancé par l'assistant root, ~80 ms, ~6 000 lignes) imprime les derniers messages
 * du bus CAN décodés, une ligne par signal : « `      UI_cellSignalBars: 5` ». Un même nom peut paraître plusieurs
 * fois (plusieurs bus) : la PREMIÈRE occurrence fait foi. Seule une liste blanche fixe ([SIGNALS]) en sort.
 * Relevé réel du 08/12 (voiture garée) : UI_cellConnected: true, UI_cellSignalBars: 5, UI_wifiConnected: true,
 * VCSEC_vehicleLockStatus: 5, VCFRONT_tempAmbientFiltered: 2.000000, UI_sentryModeState: 0.
 */
object StatusBandLogic {
    /** Nom du signal dans le vidage → clé de la réponse STATUS_BAR. Liste blanche FIXE. */
    val SIGNALS: Map<String, String> = linkedMapOf(
        "VCSEC_vehicleLockStatus" to "lock",
        "VCFRONT_tempAmbientFiltered" to "temp",
        "UI_wifiConnected" to "wifi",
        "UI_cellConnected" to "cell",
        "UI_cellSignalBars" to "bars",
        "UI_sentryModeState" to "sentry",
    )

    /** VCSEC_vehicleLockStatus : valeurs « verrouillée » (table transmise par l'utilisateur). */
    val LOCKED_VALUES = setOf(2, 5, 8, 10, 12, 15)
    /** VCSEC_vehicleLockStatus : valeurs « déverrouillée ». Toute autre valeur : rien. */
    val UNLOCKED_VALUES = setOf(1, 3, 4, 6, 7, 9, 11, 13, 14)

    /** Bornes de vraisemblance de la température extérieure (°C) : au-delà, valeur tenue pour fausse. */
    const val TEMP_MIN = -60f
    const val TEMP_MAX = 70f

    /** Barres du réseau mobile : 0…5 SUPPOSÉ (5 relevé le 08/12), borné. */
    const val CELL_LEVELS = 5
    const val WIFI_LEVELS = 3

    /** Valeur gardée telle quelle seulement si elle est courte et sage (jamais de texte libre vers l'appli). */
    private val SAFE = Regex("[A-Za-z0-9._+-]{1,24}")

    /**
     * Côté assistant : extrait du vidage les signaux de la liste blanche (première occurrence de chacun) et renvoie la
     * réponse « clé=valeur » (ordre fixe ; signal absent = clé absente). S'arrête dès que tout est trouvé.
     */
    fun extract(dump: Sequence<String>): String {
        val found = HashMap<String, String>()
        for (line in dump) {
            val i = line.indexOf(": ")
            if (i <= 0) continue
            val name = line.substring(0, i).trim()
            val key = SIGNALS[name] ?: continue
            if (key in found) continue
            val v = line.substring(i + 2).trim()
            if (SAFE.matches(v)) found[key] = v
            if (found.size == SIGNALS.size) break
        }
        return SIGNALS.values.filter { it in found }.joinToString(" ") { "$it=${found[it]}" }
    }

    fun extract(dump: String): String = extract(dump.lineSequence())

    fun lock(v: Int?): LockState? = when (v) {
        null -> null
        in LOCKED_VALUES -> LockState.LOCKED
        in UNLOCKED_VALUES -> LockState.UNLOCKED
        else -> null
    }

    /** « 5°C », arrondi à l'unité (comme la Tesla) ; null = rien. */
    fun tempLabel(c: Float?): String? {
        if (c == null || !c.isFinite() || c < TEMP_MIN || c > TEMP_MAX) return null
        val n = c.roundToInt()
        return "${if (n == 0) 0 else n}°C"   // jamais « -0°C »
    }

    /** Booléen du vidage : « true »/« false » (ou 1/0) ; autre = inconnu. */
    fun bool(s: String?): Boolean? = when (s?.lowercase()) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }

    /** Entier, éventuellement écrit en flottant (« 5.000000 ») ; illisible = null. */
    private fun int(s: String?): Int? = s?.toIntOrNull() ?: s?.toFloatOrNull()?.takeIf { it.isFinite() && it == Math.floor(it.toDouble()).toFloat() }?.toInt()

    /** Wi-Fi connecté d'abord, sinon réseau mobile connecté (barres bornées), sinon rien. */
    fun net(wifi: Boolean?, cell: Boolean?, bars: Int?): NetState? = when {
        wifi == true -> NetState(NetKind.WIFI, WIFI_LEVELS)
        cell == true -> NetState(NetKind.CELL, (bars ?: CELL_LEVELS).coerceIn(0, CELL_LEVELS))
        else -> null
    }

    /** Côté appli : réponse à STATUS_BAR ; champ absent ou illisible = rien pour lui. */
    fun parse(s: String?): CarStatus {
        if (s.isNullOrBlank()) return CarStatus.NONE
        val kv = s.trim().split(Regex("\\s+")).mapNotNull { t ->
            val i = t.indexOf('='); if (i <= 0) null else t.substring(0, i) to t.substring(i + 1)
        }.toMap()
        return CarStatus(
            lock = lock(int(kv["lock"])),
            tempC = kv["temp"]?.toFloatOrNull()?.takeIf { tempLabel(it) != null },
            net = net(bool(kv["wifi"]), bool(kv["cell"]), int(kv["bars"])),
            sentry = int(kv["sentry"])?.let { it != 0 } ?: false,
        )
    }

    /** Heure au format 24 h « 14:31 » (« 09:05 » le matin). */
    fun clock(hour: Int, minute: Int): String = String.format(java.util.Locale.ROOT, "%02d:%02d", hour, minute)

    /** Dernier relevé gardé tant qu'il a moins de [STALE_MS] (relevé toutes les 3 s) ; au-delà, plus rien. */
    const val STALE_MS = 15_000L
    fun shown(last: CarStatus, lastAt: Long, now: Long): CarStatus =
        if (lastAt == 0L || now - lastAt > STALE_MS) CarStatus.NONE else last
}
