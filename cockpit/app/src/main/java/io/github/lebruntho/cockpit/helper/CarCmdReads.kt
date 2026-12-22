package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.drive.CarReading
import io.github.lebruntho.cockpit.drive.ParkLogic
import io.github.lebruntho.cockpit.root.Protocol
import java.util.concurrent.TimeoutException

/**
 * Lectures voiture des COMMANDES de l'assistant, chacune bornée ([BoundedCall]) sur le fil de sa famille (sans
 * dépendance Android : testé sur JVM avec des propriétés factices lentes).
 *
 * Avant (relecture de fiabilité n° 2, 03/12/2026) : un seul fil pour tout. Une DRIVE_INFO lente (plus de [timeoutMs])
 * laissait le fil occupé, et le VEHICLE suivant échouait aussitôt (« err=… ») : au passage en R, la marche arrière
 * n'était pas vue. Désormais trois fils indépendants :
 *  - [vehicle] : VEHICLE seul (rapport, vitesses, unité). Rien d'autre ne peut l'occuper ; les clignotants, rendus dans
 *    la même réponse, sont lus sur un quatrième fil (calés : « null », jamais le rapport en échec) ;
 *  - [driveInfo] et [info] : DRIVE_INFO et THEME (affichage : une lecture ratée vieillit seulement à l'écran) ;
 *  - [stopCheck] : HOLD et SPLIT_SWIPE (rares, à la demande de l'utilisateur). Fil occupé ou sans réponse : lecture EN ÉCHEC,
 *    donc « pas à l'arrêt », la demande est refusée ; VEHICLE n'attend jamais derrière.
 */
class CarCmdReads(
    timeoutMs: Long,
    private val readCar: () -> CarReading,
    private val readInt: (Int) -> Int?,
    private val readFloat: (Int) -> Float?,
    /** Lecture sans réponse à temps (quoi, pourquoi) : pour le journal. */
    private val warn: (String, Throwable) -> Unit = { _, _ -> },
) {
    private val vehicleCall = BoundedCall("lecture-voiture-vehicle", timeoutMs)
    private val infoCall = BoundedCall("lecture-voiture-infos", timeoutMs)
    private val turnCall = BoundedCall("lecture-voiture-clignotants", timeoutMs)
    private val stopCall = BoundedCall("lecture-voiture-arret", timeoutMs)

    /**
     * Réponse à VEHICLE. Sans réponse à temps : les trois lectures EN ÉCHEC (« err=gear,speed,vspeed »), que ni
     * l'appli ni l'assistant ne prennent pour un arrêt.
     */
    fun vehicle(): String {
        val c = bounded(vehicleCall, "lecture voiture")
        if (c === CarReading.FAILED) return ParkLogic.encodeVehicle(c, null)
        val unit = runCatching { vehicleCall.call { readInt(Protocol.PROP_SPEED_UNIT) } }.getOrNull()
        // Clignotants (garde-fou « clignotant = Cockpit s'efface », [io.github.lebruntho.cockpit.drive.TurnWatch]) : lus ici,
        // avec le rapport, plutôt que par DRIVE_INFO (bande conduite seulement, et pas lue Cockpit ouvert).
        // Sur leur PROPRE fil : une propriété de clignotant calée ne doit jamais occuper celui du rapport (marche arrière).
        val turn = runCatching {
            turnCall.call {
                runCatching { readInt(Protocol.PROP_TURN_LEFT) }.getOrNull() to runCatching { readInt(Protocol.PROP_TURN_RIGHT) }.getOrNull()
            }
        }.getOrNull()
        return ParkLogic.encodeVehicle(c, unit) + " tl=${turn?.first ?: "null"} tr=${turn?.second ?: "null"}"
    }

    /** Réponse à DRIVE_INFO : liste FIXE de propriétés ([Protocol]), toute la liste dans le délai, sinon [TimeoutException]. */
    fun driveInfo(): String = try {
        infoCall.call {
            val ints = Protocol.DRIVE_INT_PROPS.map { (k, id) -> "$k=${runCatching { readInt(id) }.getOrNull() ?: "null"}" }
            val floats = Protocol.DRIVE_FLOAT_PROPS.map { (k, id) -> "$k=${runCatching { readFloat(id) }.getOrNull() ?: "null"}" }
            (ints + floats).joinToString(" ")
        }
    } catch (e: TimeoutException) { warn("lecture de la bande conduite", e); throw e }

    /** Lecture bornée pour THEME, sur le fil de DRIVE_INFO (jamais celui de VEHICLE). */
    fun <T> info(f: () -> T): T = infoCall.call(f)

    /** Rapport et vitesses pour HOLD et SPLIT_SWIPE. Sans réponse à temps : [CarReading.FAILED] (jamais un arrêt). */
    fun stopCheck(): CarReading = bounded(stopCall, "lecture voiture (arrêt)")

    private fun bounded(call: BoundedCall, what: String): CarReading = try {
        call.call { readCar() }
    } catch (e: TimeoutException) { warn(what, e); CarReading.FAILED }
}
