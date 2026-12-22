package io.github.lebruntho.cockpit.watchdog

/**
 * Logique pure du gardien (aucune dépendance Android, testée sur JVM).
 *
 * Règle : tant que le gardien est armé, l'appli envoie un battement régulier ([beat]) qui dit soit
 * l'âge de la dernière image Tesla affichée, soit « aucune image attendue » (âge négatif : mode
 * Plein écran, seul le battement compte). Le gardien « déclenche » — c'est-à-dire demande le retour
 * à l'écran Tesla natif (source ECU) — si :
 *  - une image est attendue et la dernière a plus de [frameTimeoutMs] (image figée, caméra perdue) ;
 *  - plus aucun battement depuis [heartbeatTimeoutMs] (appli bloquée) ;
 *  - la connexion de l'appli tombe alors qu'il est armé (appli morte).
 *
 * Échéance « première image » : à l'armement, et chaque fois qu'on recommence à attendre une image
 * (retour du mode Plein écran), l'image a [firstFrameGraceMs] pour arriver. La tolérance cesse dès
 * la première image fraîche. Armé d'office ([armFirstFrame] : démarrage de l'assistant sur source
 * SOM, bascule vers SOM), le gardien laisse aussi ce délai au premier battement.
 *
 * Un déclenchement n'a lieu qu'une fois : le gardien se désarme ; le battement suivant le réarme.
 */
class WatchdogLogic(
    val frameTimeoutMs: Long = 1000,
    val heartbeatTimeoutMs: Long = 2500,
    val firstFrameGraceMs: Long = 5000,
) {
    enum class Reason { NO_FRAME, HEARTBEAT_LOST, CLIENT_GONE }

    var armed = false
        private set
    var lastTrip: Reason? = null
        private set
    var tripCount = 0
        private set
    /** Vrai si une image est attendue (dernier battement avec un âge ≥ 0, ou armement d'office). */
    var frameExpected = false
        private set
    private var beatSeen = false
    private var lastBeatAt = 0L
    private var lastFrameAt = 0L
    private var graceUntil = Long.MIN_VALUE

    /**
     * Battement de l'appli ; arme le gardien s'il ne l'est pas.
     * [frameAgeMs] ≥ 0 : âge de la dernière image affichée. < 0 : vivant, aucune image attendue.
     */
    @Synchronized fun beat(now: Long, frameAgeMs: Long) {
        if (!armed) { armed = true; frameExpected = false; graceUntil = Long.MIN_VALUE }
        beatSeen = true
        lastBeatAt = now
        if (frameAgeMs < 0) {
            frameExpected = false
            graceUntil = Long.MIN_VALUE
            return
        }
        if (!frameExpected) { frameExpected = true; graceUntil = now + firstFrameGraceMs }
        lastFrameAt = now - frameAgeMs
        if (frameAgeMs <= frameTimeoutMs) graceUntil = Long.MIN_VALUE   // image fraîche : fin de la tolérance
    }

    /** Armement d'office, sans battement : une première image (ou un « aucune image attendue ») est due sous [firstFrameGraceMs]. */
    @Synchronized fun armFirstFrame(now: Long) {
        armed = true
        frameExpected = true
        beatSeen = false
        lastBeatAt = now
        lastFrameAt = now
        graceUntil = now + firstFrameGraceMs
    }

    /** Désarmement volontaire (appli en pause…). */
    @Synchronized fun disarm() { armed = false }

    /** Vérification périodique. Renvoie la raison si le gardien vient de déclencher, sinon null. */
    @Synchronized fun check(now: Long): Reason? {
        if (!armed) return null
        val grace = now <= graceUntil
        return when {
            frameExpected && !grace && now - lastFrameAt > frameTimeoutMs -> trip(Reason.NO_FRAME)
            (beatSeen || !grace) && now - lastBeatAt > heartbeatTimeoutMs -> trip(Reason.HEARTBEAT_LOST)
            else -> null
        }
    }

    /** La connexion de l'appli propriétaire est tombée. */
    @Synchronized fun clientGone(): Reason? = if (armed) trip(Reason.CLIENT_GONE) else null

    private fun trip(r: Reason): Reason {
        armed = false
        lastTrip = r
        tripCount++
        return r
    }
}
