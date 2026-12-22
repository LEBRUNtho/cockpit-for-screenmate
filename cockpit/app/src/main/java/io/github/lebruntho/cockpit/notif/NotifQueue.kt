package io.github.lebruntho.cockpit.notif

/**
 * File des bandeaux de notification (logique pure, testée ; l'heure est passée par l'appelant).
 *
 *  - Un bandeau à la fois ([current]) ; il dure [showMs], ramené à [shortMs] quand d'autres attendent ou en roulant,
 *    compté depuis son apparition ou depuis sa dernière mise à jour, sans dépasser [maxShowMs].
 *  - Regroupement : une notification de la même appli qu'un bandeau affiché ou en attente s'y fond
 *    (compteur, dernier titre/texte). Au-delà de [maxWaiting] bandeaux en attente, le dernier devient un
 *    bandeau « résumé » (N notifications de plusieurs applis) qui absorbe la suite de la rafale.
 *  - [paused] (mode Tesla, Cockpit en arrière-plan) : rien n'est affiché, tout s'accumule ; le bandeau
 *    affiché retourne en tête de file.
 *  - Un bandeau qui attend depuis plus de [staleMs] est oublié (il reste dans le volet Android).
 *
 * [T] : charge utile opaque (de quoi ouvrir la notification) ; celle d'un bandeau = la plus récente.
 */
class NotifQueue<T>(
    val showMs: Long = 6000,
    val shortMs: Long = 3500,
    val maxShowMs: Long = 15_000,
    val maxWaiting: Int = 3,
    val staleMs: Long = 5 * 60_000,
) {
    class Entry<T> internal constructor(
        val pkg: String,
        var label: String,
        var title: String,
        var text: String,
        var payload: T?,
        var postedAt: Long,
    ) {
        /** Clés Android des notifications fondues dans ce bandeau. */
        val keys = LinkedHashSet<String>()
        /** Nombre de notifications représentées. */
        var count = 1; internal set
        /** Bandeau « résumé » de rafale (plusieurs applis) : [labels] les énumère, pas de charge utile. */
        var summary = false; internal set
        val labels = LinkedHashSet<String>()
        internal var shownAt = -1L
        internal var touchedAt = -1L
    }

    private val waiting = ArrayDeque<Entry<T>>()
    var current: Entry<T>? = null; private set
    var paused = false; private set

    /** Nombre de notifications en attente ou affichées (pastille du mode Tesla). */
    val count: Int get() = (current?.count ?: 0) + waiting.sumOf { it.count }
    val waitingSize: Int get() = waiting.size

    fun post(key: String, pkg: String, label: String, title: String, text: String, payload: T?, now: Long) {
        // 1. Même clé ou même appli : on fond dans le bandeau existant (affiché d'abord, sinon en attente).
        val target = listOfNotNull(current).plus(waiting).firstOrNull { !it.summary && (key in it.keys || it.pkg == pkg) }
        if (target != null) {
            target.keys += key
            target.count++
            target.label = label; target.title = title; target.text = text; target.payload = payload
            target.postedAt = now
            if (target === current) target.touchedAt = now
            return
        }
        val e = Entry(pkg, label, title, text, payload, now).also { it.keys += key; it.labels += label }
        // 2. Trop de bandeaux en attente : le dernier devient (ou est déjà) un résumé qui absorbe la rafale.
        if (waiting.size >= maxWaiting) {
            val last = waiting.last()
            if (!last.summary) { last.summary = true; last.payload = null }
            last.keys += key; last.labels += label; last.count++
            last.postedAt = now
            return
        }
        waiting.addLast(e)
        if (current == null && !paused) advance(now)
    }

    /** La notification a été retirée (lue ailleurs, annulée par l'appli). */
    fun remove(key: String, now: Long) {
        for (e in listOfNotNull(current) + waiting) {
            if (!e.keys.remove(key)) continue
            if (e.keys.isEmpty()) {
                if (e === current) { current = null; if (!paused) advance(now) } else waiting.remove(e)
            } else e.count = (e.count - 1).coerceAtLeast(e.keys.size)
        }
    }

    /** Bandeau fermé (glissé, ou ouvert) : le suivant s'affiche aussitôt. */
    fun dismissCurrent(now: Long) {
        current = null
        if (!paused) advance(now)
    }

    fun setPaused(p: Boolean, now: Long) {
        if (p == paused) return
        paused = p
        if (p) {
            current?.let { it.shownAt = -1; it.touchedAt = -1; waiting.addFirst(it) }
            current = null
        } else advance(now)
    }

    /**
     * À appeler régulièrement ; vrai si le bandeau affiché a changé. [brief] (en roulant) : chaque bandeau ne reste
     * que [shortMs], même seul, le temps d'un coup d'œil.
     */
    fun tick(now: Long, brief: Boolean = false): Boolean {
        if (paused) return false
        val c = current
        if (c == null) {
            if (waiting.isEmpty()) return false
            advance(now); return current != null
        }
        val since = maxOf(c.shownAt, c.touchedAt)
        val dur = if (waiting.isEmpty() && !brief) showMs else shortMs
        // Une rafale de la même appli prolonge le bandeau, mais jamais au-delà de maxShowMs.
        val ended = now - since >= dur || now - c.shownAt >= maxShowMs
        if (!ended) return false
        current = null
        advance(now)
        return true
    }

    fun clear() { waiting.clear(); current = null }

    private fun advance(now: Long) {
        while (waiting.isNotEmpty()) {
            val e = waiting.removeFirst()
            if (now - e.postedAt > staleMs) continue
            e.shownAt = now; e.touchedAt = now
            current = e
            return
        }
        current = null
    }
}
