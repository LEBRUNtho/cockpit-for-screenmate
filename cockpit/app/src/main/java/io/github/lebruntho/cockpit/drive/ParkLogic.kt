package io.github.lebruntho.cockpit.drive

import kotlin.math.abs

/**
 * Une lecture des données voiture (VHAL) réduite à ce qui décide « à l'arrêt ». Une propriété peut être :
 *  - lue avec une valeur ;
 *  - NON PUBLIÉE (null, absente de [failed]) : le service voiture a répondu « pas de valeur » (mode Camping…) ;
 *  - EN ÉCHEC (null ET présente dans [failed]) : la lecture elle-même a raté (service voiture pas prêt ou tombé).
 * Seul le premier cas est une information ; le dernier n'en est jamais une (revue du 30/11/2026, S2).
 */
data class CarReading(
    val gear: Int?,
    val speed: Int?,
    val vspeed: Float?,
    val failed: Set<String> = emptySet(),
) {
    companion object {
        /** Lecture entièrement EN ÉCHEC (service voiture sans réponse dans le délai) : jamais un arrêt, jamais « muette ». */
        val FAILED = CarReading(null, null, null, setOf(ParkLogic.GEAR, ParkLogic.SPEED, ParkLogic.VSPEED))
    }
}

/**
 * Logique « à l'arrêt » partagée par l'appli et l'assistant (sans dépendance Android : testée sur JVM).
 * Règle générale : une lecture en échec n'est JAMAIS un arrêt.
 */
object ParkLogic {
    /** Rapport VHAL : 0 invalide, 1 P, 2 R, 3 N, 4 D, 7 indisponible. */
    const val GEAR_P = 1
    const val GEAR_R = 2
    const val GEAR_N = 3
    const val GEAR_D = 4
    /** Vitesse véhicule (m/s) en deçà de laquelle elle est tenue pour nulle (bruit de mesure, 0,36 km/h). */
    const val STOPPED_MS = 0.1f

    /** Noms des propriétés dans la réponse VEHICLE de l'assistant (et dans [CarReading.failed]). */
    const val GEAR = "gear"
    const val SPEED = "speed"
    const val VSPEED = "vspeed"

    /**
     * Arrêt CONFIRMÉ (règle du masquage vidéo) : rapport P lu, et chaque vitesse connue nulle. Une vitesse non lue
     * (absente ou en échec) n'empêche pas l'arrêt : le rapport P lu suffit (comportement d'origine).
     */
    fun parked(r: CarReading?): Boolean {
        r ?: return false
        if (GEAR in r.failed || r.gear != GEAR_P) return false
        r.speed?.let { if (it != 0) return false }
        r.vspeed?.let { if (abs(it) > STOPPED_MS) return false }
        return true
    }

    /**
     * Voiture garée « endormie » (mode Camping) : rapport NON PUBLIÉ, vitesses toutes deux lues à 0, aucune lecture en échec.
     * En roulant le rapport est toujours publié (R/N/D) : ce cas ne peut pas s'y confondre.
     */
    fun asleep(r: CarReading?): Boolean {
        r ?: return false
        return r.gear == null && r.failed.isEmpty() && r.speed == 0 && r.vspeed == 0f
    }

    /**
     * Voiture « muette » (écran allumé à distance) : AUCUNE des trois données publiée, et aucune lecture en échec.
     * Une panne du service voiture (lectures en échec) n'est donc jamais prise pour une voiture muette.
     */
    fun silent(r: CarReading?): Boolean {
        r ?: return false
        return r.gear == null && r.speed == null && r.vspeed == null && r.failed.isEmpty()
    }

    /**
     * Arrêt vu par l'assistant (HOLD, glissement « carte à droite ») : P confirmé ([parked]), ou rapport non publié
     * avec au moins une vitesse lue, toutes nulles, et aucune lecture en échec.
     */
    fun stopped(r: CarReading?): Boolean {
        r ?: return false
        if (parked(r)) return true
        if (r.gear != null || r.failed.isNotEmpty()) return false
        if (r.speed == null && r.vspeed == null) return false
        return (r.speed ?: 0) == 0 && abs(r.vspeed ?: 0f) <= STOPPED_MS
    }

    /**
     * Code d'erreur renvoyé par le service voiture (ServiceSpecificException) qui veut dire « propriété non disponible
     * pour l'instant » (VehicleHalStatusCode NOT_AVAILABLE et ses variantes 6 à 10) : c'est une RÉPONSE sans valeur,
     * pas un échec. TRY_AGAIN, INTERNAL_ERROR, ACCESS_DENIED… restent des échecs.
     */
    fun unavailableCode(code: Int): Boolean = (code and 0xFFFF).let { it == 3 || it in 6..10 }

    /** Champ « err=… » de la réponse VEHICLE (vide si aucune lecture en échec). */
    fun encodeFailed(failed: Set<String>): String =
        if (failed.isEmpty()) "" else " err=" + failed.sorted().joinToString(",")

    /** Réponse VEHICLE de l'assistant pour la lecture [c] ([unit] : unité de vitesse, null = non lue). vspeed en m/s. */
    fun encodeVehicle(c: CarReading, unit: Int?): String =
        "gear=${c.gear ?: "null"} speed=${c.speed ?: "null"} unit=${unit ?: "null"} vspeed=${c.vspeed ?: "null"}" + encodeFailed(c.failed)

    /** Réponse VEHICLE de l'assistant (« gear=1 speed=0 unit=1 vspeed=0.0 [err=gear,…] ») → lecture. */
    fun parseVehicle(s: String): CarReading {
        val m = s.trim().split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }
        val failed = m["err"]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
        return CarReading(m[GEAR]?.toIntOrNull(), m[SPEED]?.toIntOrNull(), m[VSPEED]?.toFloatOrNull()?.takeIf { it.isFinite() }, failed)
    }
}
