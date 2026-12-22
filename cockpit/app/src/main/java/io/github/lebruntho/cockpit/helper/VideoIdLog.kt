package io.github.lebruntho.cockpit.helper

import java.io.File

/**
 * Identifiant de la vidéo YouTube en cours (19/12/2026), pour que la carte « Reprendre » relance VRAIMENT la vidéo
 * après un redémarrage du boîtier. La session média de YouTube ReVanced ne donne que titre, artiste, durée, position ;
 * son journal de débogage (activé dans ReVanced) écrit, à chaque nouvelle vidéo et environ 1 s avant que le titre change
 * dans la session :
 *   revanced: VideoInformation: New video ID: aqz-KE-bpKQ
 * (« New player response video ID: … » est aussi émis pour des préchargements : ignoré).
 *
 * Le tampon du journal Android du boîtier ne tient qu'une minute : on le SUIT en continu (un `logcat` enfant de
 * l'assistant, filtré sur le texte « New video ID: », nouvelles lignes seulement) au lieu de le relire après coup.
 * LECTURE SEULE. Démarré dans le processus Java de l'assistant (comme [RadioLog]), JAMAIS dans la ligne de commande
 * qui le lance (leçon du 17/12 : un processus durable là-dedans a bloqué Cockpit au démarrage).
 *
 * `logcat` mort : relancé après [RETRY_MIN_MS], puis une attente qui double jusqu'à [RETRY_MAX_MS] ; jamais de boucle
 * serrée. Le `logcat` enfant est tué quand l'assistant s'arrête (crochet d'arrêt) ; un assistant tué net le laisse
 * vivant, mais il meurt à sa ligne suivante (tuyau fermé) et le suivant est de toute façon arrêté au démarrage.
 * L'analyse des lignes et la réponse de `YT_ID` sont pures et testées sur JVM ([parse], [reply]).
 */
object VideoIdLog {
    const val TAG = "revanced"
    /**
     * Filtre par expression sur le MESSAGE, pas par étiquette : l'étiquette réelle est « revanced: VideoInformation »
     * (avec un espace), que `logcat -s revanced:D` ne retient pas (constaté sur le boîtier le 19/12 : aucune ligne).
     */
    val ARGV = listOf("logcat", "-v", "epoch", "-T", "1", "-e", "New video ID: ")
    const val RETRY_MIN_MS = 5_000L
    const val RETRY_MAX_MS = 60_000L
    /** Un `logcat` resté vivant au moins ce temps est jugé sain : l'attente avant relance revient au minimum. */
    const val HEALTHY_MS = 60_000L

    private val ID_LINE = Regex("""\bVideoInformation: New video ID: ([A-Za-z0-9_-]{11})\s*$""")
    private val EPOCH = Regex("""^\s*(\d{9,11})(?:\.(\d{1,3}))?\s""")

    /** Une ligne vue : identifiant et heure (horloge murale, ms). */
    data class Seen(val id: String, val atMs: Long)

    /**
     * Ligne de `logcat -v epoch` → identifiant et heure, ou null (autre message, préchargement, identifiant invalide).
     * Heure : celle de la ligne si lisible, sinon [nowMs] (heure de réception).
     */
    fun parse(line: String, nowMs: Long): Seen? {
        val m = ID_LINE.find(line) ?: return null
        val at = EPOCH.find(line)?.let { e ->
            val s = e.groupValues[1].toLongOrNull() ?: return@let null
            val frac = e.groupValues[2].padEnd(3, '0').take(3).toLongOrNull() ?: 0L
            s * 1000 + frac
        } ?: nowMs
        return Seen(m.groupValues[1], at)
    }

    /** Réponse de `YT_ID` : « id=<id> age_ms=<n> » (âge jamais négatif), ou « id=null » si rien n'a été vu. */
    fun reply(last: Seen?, nowMs: Long): String =
        if (last == null) "id=null" else "id=${last.id} age_ms=${(nowMs - last.atMs).coerceAtLeast(0L)}"

    /** Attente avant la relance suivante : double, bornée ; revient au minimum après un `logcat` resté sain. */
    fun nextWait(prevWaitMs: Long, aliveMs: Long): Long =
        if (aliveMs >= HEALTHY_MS) RETRY_MIN_MS else (prevWaitMs * 2).coerceIn(RETRY_MIN_MS, RETRY_MAX_MS)

    // ---------- boucle (assistant) ----------

    @Volatile var last: Seen? = null; private set
    @Volatile private var child: Process? = null

    /** Pour `YT_ID`. */
    fun reply(): String = reply(last, System.currentTimeMillis())

    /** Boucle sans fin, sur son propre fil démon. Ne lève jamais. */
    fun loop(log: (String) -> Unit) {
        runCatching { Runtime.getRuntime().addShutdownHook(Thread { child?.let { runCatching { it.destroy() } } }) }
        runCatching { killStale(log) }
        var wait = 0L
        var announced = false
        while (true) {
            val started = android.os.SystemClock.elapsedRealtime()
            runCatching {
                val p = ProcessBuilder(ARGV).redirectErrorStream(true).start()
                child = p
                runCatching { p.outputStream.close() }
                if (!announced) { announced = true; log("identifiant YouTube : journal « $TAG » suivi") }
                p.inputStream.bufferedReader().forEachLine { l ->
                    parse(l, System.currentTimeMillis())?.let { last = it }
                }
                runCatching { p.destroy() }
                child = null
            }.onFailure { runCatching { log("identifiant YouTube : logcat en échec ($it)") } }
            val alive = android.os.SystemClock.elapsedRealtime() - started
            wait = nextWait(wait, alive)
            runCatching { log("identifiant YouTube : logcat arrêté après ${alive / 1000} s, relance dans ${wait / 1000} s") }
            runCatching { Thread.sleep(wait) }
        }
    }

    /** Arrête un `logcat` laissé par un assistant précédent tué net (ligne de commande EXACTEMENT la nôtre). */
    private fun killStale(log: (String) -> Unit) {
        val want = ARGV.joinToString("\u0000")
        val me = android.os.Process.myPid()
        File("/proc").listFiles()?.forEach { d ->
            val pid = d.name.toIntOrNull() ?: return@forEach
            if (pid == me) return@forEach
            val cmd = runCatching { File(d, "cmdline").readText().trimEnd('\u0000') }.getOrNull() ?: return@forEach
            if (cmd == want) { android.os.Process.killProcess(pid); log("identifiant YouTube : ancien logcat $pid arrêté") }
        }
    }
}
