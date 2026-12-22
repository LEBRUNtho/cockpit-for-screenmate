package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.ui.StatusBandLogic
import java.util.concurrent.TimeoutException

/**
 * Réponse à STATUS_BAR (bande d'état de Cockpit : cadenas, température, réseau de la voiture, Sentinelle), LECTURE
 * SEULE. Source : le vidage du service VHAL ([dump], `dumpsys android.hardware.automotive.vehicle.IVehicle/default`,
 * ~80 ms), dont seule la liste blanche [StatusBandLogic.SIGNALS] sort ([StatusBandLogic.extract]).
 *
 * Garde-fous (sans dépendance Android : testé sur JVM) :
 *  - fil à lui, borné à [timeoutMs] (1 s) : un vidage lent ou calé ne retient ni VEHICLE ni les autres lectures ;
 *  - au plus un vidage toutes les [minGapMs] (2 s) quel que soit le nombre de demandes : la réponse précédente est
 *    resservie entre-temps (l'appli en demande une toutes les 3 s, Cockpit affiché).
 * Échec (délai, sortie en erreur) : exception, l'appli garde son dernier relevé un moment puis n'affiche plus rien.
 */
class StatusBarRead(
    timeoutMs: Long,
    private val minGapMs: Long,
    private val dump: () -> String,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val warn: (String, Throwable) -> Unit = { _, _ -> },
) {
    private val call = BoundedCall("lecture-bande-etat", timeoutMs)
    private var last: String? = null
    private var lastAt = 0L

    @Synchronized
    fun read(): String {
        val now = clock()
        last?.let { if (now - lastAt < minGapMs) return it }
        val r = try {
            call.call { StatusBandLogic.extract(dump()) }
        } catch (e: TimeoutException) { warn("lecture de la bande d'état", e); throw e }
        last = r; lastAt = now
        return r
    }

    companion object {
        /** Service VHAL du boîtier : son vidage imprime les derniers messages CAN décodés (lecture seule). */
        const val VHAL_SERVICE = "android.hardware.automotive.vehicle.IVehicle/default"
    }
}
