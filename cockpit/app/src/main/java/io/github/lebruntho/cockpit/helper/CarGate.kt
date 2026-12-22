package io.github.lebruntho.cockpit.helper

import io.github.lebruntho.cockpit.root.Protocol
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Les seules actions « voiture » du projet (source vidéo + tactile). Implémentées par [ScreenmateCar]. */
interface CarActions {
    fun getCurrentSourceType(): Int
    fun setSourceType(type: Int)
    fun startMirroringTouchscreen(x: Int, y: Int, w: Int, h: Int)
    fun stopMirroringTouchscreen()
    fun blockTouchscreenRegion(x: Int, y: Int, w: Int, h: Int)
    fun unblockTouchscreenRegion(x: Int, y: Int, w: Int, h: Int)
    fun setTouchscreenPoints(points: List<IntArray>)
    fun emulateTouchSwipe(xStart: Int, yStart: Int, xEnd: Int, yEnd: Int, durationMs: Int)
}

/**
 * Verrou des actions qui touchent l'écran ou le tactile réels de la voiture.
 *
 * Tant que l'assistant n'est pas lancé avec « --allow-car-actions », toutes ces actions sont
 * refusées (commandes) ou simulées (gardien : simple trace « ECU demandé »). L'appli ne passe
 * jamais ce drapeau pour l'instant.
 *
 * Le verrou MÉMORISE ce qu'il a laissé passer (zone miroir, zones bloquées, points posés) pour
 * pouvoir tout défaire : [cleanupTouch] est appelé à chaque retour ECU et à la fermeture de toute
 * connexion ayant émis une action voiture.
 *
 * Chaque appel au service du constructeur part sur un fil jetable, avec délai : un binder qui ne
 * répond pas ne bloque ni la boucle du gardien ni les autres connexions. Aucun verrou n'est tenu
 * pendant un appel.
 */
class CarGate(val allowCarActions: Boolean, private val car: CarActions, private val log: (String) -> Unit) {

    /** Délai avant relecture de la source après une bascule (réduit dans les tests). */
    @Volatile var confirmDelayMs = 150L
    /** Délai maximal d'un appel au service constructeur. */
    @Volatile var callTimeoutMs = 1500L
    /** Retour ECU : pause après un essai manqué, doublée à chaque fois jusqu'à [retryMaxMs]. */
    @Volatile var retryBaseMs = 200L
    @Volatile var retryMaxMs = 5000L

    class Refused : Exception("actions voiture désactivées (assistant lancé sans --allow-car-actions)")

    data class Region(val x: Int, val y: Int, val w: Int, val h: Int)

    @Volatile var lastEcuRequest: String = "aucune"
        private set
    private val ecuCount = AtomicInteger(0)
    val ecuRequests: Int get() = ecuCount.get()

    // Mémoire de ce qui a été posé sur le tactile de la voiture. [lock] ne protège QUE ces champs.
    private val lock = Any()
    private var mirrorOn = false
    private val blocked = LinkedHashSet<Region>()
    private var pointsOn = false
    private var ecuJob: CountDownLatch? = null

    /** Vrai tant qu'un retour ECU n'est pas confirmé. */
    val ecuPending: Boolean get() = synchronized(lock) { ecuJob != null }

    fun touchState(): String = synchronized(lock) { "miroir=$mirrorOn zonesBloquées=${blocked.size} points=$pointsOn" }

    private fun ensureAllowed() { if (!allowCarActions) throw Refused() }
    private fun ensureNoEcuPending() = check(!ecuPending) { "retour ECU en cours : action refusée" }

    /** Exécute [f] sur un fil jetable ; abandonne (le fil reste seul) après [callTimeoutMs]. */
    private fun <T> bounded(f: () -> T): T {
        val r = AtomicReference<Result<T>?>(null)
        val t = Thread({ r.set(runCatching(f)) }, "appel-voiture")
        t.isDaemon = true
        t.start()
        t.join(callTimeoutMs)
        return (r.get() ?: throw TimeoutException("service voiture sans réponse après $callTimeoutMs ms")).getOrThrow()
    }

    private fun region(x: Int, y: Int, w: Int, h: Int): Region {
        // Repère MCU : x = axe vertical (0…1200), y = axe horizontal (0…1920).
        require(x in 0 until Protocol.MCU_X_MAX && y in 0 until Protocol.MCU_Y_MAX && w > 0 && h > 0 &&
            x.toLong() + w <= Protocol.MCU_X_MAX && y.toLong() + h <= Protocol.MCU_Y_MAX) {
            "zone hors de la dalle (x vertical 0…${Protocol.MCU_X_MAX}, y horizontal 0…${Protocol.MCU_Y_MAX}) : $x $y $w $h"
        }
        return Region(x, y, w, h)
    }

    /** Lecture seule (toujours permise). null si le service ne répond pas. */
    fun currentSource(): Int? = runCatching { bounded { car.getCurrentSourceType() } }.getOrNull()

    fun setSource(type: Int) {
        ensureAllowed()
        require(type == Protocol.SOURCE_ECU || type == Protocol.SOURCE_SOM) { "source non gérée : $type" }
        if (type == Protocol.SOURCE_SOM) ensureNoEcuPending()
        bounded { car.setSourceType(type) }
        // Écran Tesla natif demandé : plus rien de nous ne doit rester sur son tactile.
        if (type == Protocol.SOURCE_ECU) cleanupTouch("source ECU demandée")
    }

    fun mirror(x: Int, y: Int, w: Int, h: Int) {
        ensureAllowed()
        val r = region(x, y, w, h)
        ensureNoEcuPending()
        synchronized(lock) { mirrorOn = true }      // mémorisé AVANT l'appel : au pire on défera pour rien
        bounded { car.startMirroringTouchscreen(r.x, r.y, r.w, r.h) }
    }

    fun mirrorStop() {
        ensureAllowed()
        bounded { car.stopMirroringTouchscreen() }
        synchronized(lock) { mirrorOn = false }
    }

    fun block(x: Int, y: Int, w: Int, h: Int) {
        ensureAllowed()
        val r = region(x, y, w, h)
        ensureNoEcuPending()
        synchronized(lock) {
            require(r in blocked || blocked.size < MAX_BLOCKED) { "trop de zones bloquées (max $MAX_BLOCKED)" }
            blocked.add(r)
        }
        bounded { car.blockTouchscreenRegion(r.x, r.y, r.w, r.h) }
    }

    fun unblock(x: Int, y: Int, w: Int, h: Int) {
        ensureAllowed()
        val r = region(x, y, w, h)
        bounded { car.unblockTouchscreenRegion(r.x, r.y, r.w, r.h) }
        synchronized(lock) { blocked.remove(r) }
    }

    /**
     * Glissement simulé UNIQUE et FIXE sur l'écran Tesla : du bord droit vers la gauche, à mi-hauteur. C'est
     * celui que Tesla Interface (fpd 1.1.14) envoie de lui-même 1 s après un passage D → P ; constaté le
     * 30/11/2026 : en P, il ramène la carte à droite et resserre la voiture à gauche. Aucun paramètre libre.
     */
    fun splitSwipe() {
        ensureAllowed()
        ensureNoEcuPending()
        bounded { car.emulateTouchSwipe(SPLIT_SWIPE[0], SPLIT_SWIPE[1], SPLIT_SWIPE[2], SPLIT_SWIPE[3], SPLIT_SWIPE[4]) }
    }

    /**
     * Appui simulé en ([x], [y]) pixels d'écran (1920×1200) : glissement du constructeur SANS déplacement, [TAP_MS].
     * Pour les essais à l'arrêt (l'appelant vérifie l'arrêt). Repère MCU = (y, x).
     */
    fun tap(x: Int, y: Int) {
        ensureAllowed()
        ensureNoEcuPending()
        require(x in 0..Protocol.MCU_Y_MAX && y in 0..Protocol.MCU_X_MAX) { "point hors écran : $x $y" }
        bounded { car.emulateTouchSwipe(y, x, y, x, TAP_MS) }
    }

    /** Glissement simulé libre, en pixels d'écran, pour les essais à l'arrêt (l'appelant vérifie l'arrêt). */
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Int) {
        ensureAllowed()
        ensureNoEcuPending()
        for ((x, y) in listOf(x1 to y1, x2 to y2)) require(x in 0..Protocol.MCU_Y_MAX && y in 0..Protocol.MCU_X_MAX) { "point hors écran : $x $y" }
        require(ms in 100..800) { "durée hors plage (100…800 ms)" }
        bounded { car.emulateTouchSwipe(y1, x1, y2, x2, ms) }
    }

    /** Points tactiles bruts (x, y, pression) ; liste vide = doigts levés. */
    fun points(p: List<IntArray>) {
        ensureAllowed()
        require(p.size <= Protocol.MCU_MAX_POINTS) { "trop de points (max ${Protocol.MCU_MAX_POINTS})" }
        for (q in p) {
            require(q.size == 3 && q[0] in 0..Protocol.MCU_X_MAX && q[1] in 0..Protocol.MCU_Y_MAX &&
                q[2] in 0..Protocol.MCU_PRESSURE_MAX) { "point hors plage : ${q.joinToString(" ")}" }
        }
        if (p.isNotEmpty()) {
            ensureNoEcuPending()
            synchronized(lock) { pointsOn = true }
        }
        val copy = p.map { it.copyOf() }
        bounded { car.setTouchscreenPoints(copy) }
        if (p.isEmpty()) synchronized(lock) { pointsOn = false }
    }

    /**
     * Défait tout ce qui a été posé sur le tactile de la voiture : doigts levés, chaque zone
     * débloquée, miroir arrêté. Ne fait rien de ce qui n'a jamais été posé — sauf l'arrêt du miroir
     * si [forceMirrorStop] (retour ECU : appel anodin, celui que fait Tesla Interface en pause).
     * Sans effet (et sans appel) si les actions voiture sont désactivées.
     */
    fun cleanupTouch(why: String, forceMirrorStop: Boolean = false) {
        if (!allowCarActions) return
        val pts: Boolean; val zones: List<Region>; val mir: Boolean
        synchronized(lock) { pts = pointsOn; zones = blocked.toList(); mir = mirrorOn }
        if (!pts && zones.isEmpty() && !mir && !forceMirrorStop) return
        val errs = ArrayList<String>()
        if (pts) runCatching { bounded { car.setTouchscreenPoints(emptyList()) } }
            .onSuccess { synchronized(lock) { pointsOn = false } }.onFailure { errs += "points : $it" }
        for (z in zones) runCatching { bounded { car.unblockTouchscreenRegion(z.x, z.y, z.w, z.h) } }
            .onSuccess { synchronized(lock) { blocked.remove(z) } }.onFailure { errs += "zone $z : $it" }
        if (mir || forceMirrorStop) runCatching { bounded { car.stopMirroringTouchscreen() } }
            .onSuccess { synchronized(lock) { mirrorOn = false } }.onFailure { errs += "miroir : $it" }
        log("nettoyage du tactile ($why) : points=$pts zones=${zones.size} miroir=$mir" +
            if (errs.isEmpty()) "" else " — ÉCHECS : ${errs.joinToString(" ; ")}")
    }

    /**
     * Retour à l'écran Tesla natif (gardien, QUIT, plantage). NE BLOQUE PAS : le travail part sur
     * son propre fil, qui réessaie avec un intervalle croissant JUSQU'À ce que la source ECU soit
     * confirmée (getCurrentSourceType), puis nettoie le tactile. Une seule tentative à la fois.
     * En mode simulé (sans --allow-car-actions) : ne fait qu'enregistrer la demande.
     */
    fun requestEcu(reason: String) {
        ecuCount.incrementAndGet()
        GpuBoost.set(false)
        if (!allowCarActions) {
            lastEcuRequest = "SIMULÉ ($reason)"
            log("gardien : retour ECU demandé ($reason) — SIMULÉ, aucune action sur la voiture")
            return
        }
        val started = synchronized(lock) {
            if (ecuJob != null) false else {
                val done = CountDownLatch(1)
                ecuJob = done
                lastEcuRequest = "EN COURS ($reason)"
                val t = Thread({ ecuLoop(reason, done) }, "retour-ecu")
                t.isDaemon = true
                t.start()
                true
            }
        }
        log("retour ECU demandé ($reason)" + if (started) "" else " — déjà en cours")
    }

    /** Attend la fin du retour ECU en cours. Vrai s'il est confirmé (ou s'il n'y en avait pas). */
    fun awaitEcu(timeoutMs: Long): Boolean {
        val job = synchronized(lock) { ecuJob } ?: return true
        return job.await(timeoutMs, TimeUnit.MILLISECONDS)
    }

    private fun ecuLoop(reason: String, done: CountDownLatch) {
        var wait = retryBaseMs
        var essai = 0
        while (true) {
            essai++
            // L'action d'abord (source, puis tactile), la trace ensuite.
            val r = runCatching {
                bounded { car.setSourceType(Protocol.SOURCE_ECU) }
                cleanupTouch("retour ECU", forceMirrorStop = true)
                Thread.sleep(confirmDelayMs)
                bounded { car.getCurrentSourceType() } == Protocol.SOURCE_ECU
            }
            if (r.getOrDefault(false)) break
            if (r.isFailure) runCatching { cleanupTouch("retour ECU", forceMirrorStop = true) }
            lastEcuRequest = "EN COURS ($reason, $essai essais sans confirmation)"
            if (essai <= 5 || essai % 20 == 0) log("retour ECU essai $essai : ${r.exceptionOrNull() ?: "source non confirmée"}")
            runCatching { Thread.sleep(wait) }
            wait = (wait * 2).coerceAtMost(retryMaxMs)
        }
        lastEcuRequest = "RÉUSSI ($reason, essai $essai)"
        synchronized(lock) { ecuJob = null }
        done.countDown()
        log("retour ECU confirmé ($reason, essai $essai)")
    }

    companion object {
        const val MAX_BLOCKED = 16
        /** Repère MCU (x vertical, y horizontal) : départ (600, 1910), arrivée (600, 1750), 150 ms. */
        val SPLIT_SWIPE = intArrayOf(600, 1910, 600, 1750, 150)
        const val TAP_MS = 100
    }
}
