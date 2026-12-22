package io.github.lebruntho.cockpit.helper

import java.util.concurrent.TimeUnit

/** Exécution de commandes système par l'assistant (il tourne en root). */
object Shell {
    data class Result(val code: Int, val out: String)

    fun run(vararg argv: String, timeoutMs: Long = 8000): Result {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        val p = ProcessBuilder(*argv).redirectErrorStream(true).start()
        runCatching { p.outputStream.close() }
        val sb = StringBuilder()
        val reader = Thread({ runCatching { p.inputStream.bufferedReader().forEachLine { sb.appendLine(it) } } }, "shell-lecture")
        reader.isDaemon = true
        reader.start()
        fun late(): Result {
            p.destroyForcibly()
            return Result(-1, "délai dépassé : ${argv.joinToString(" ")}")
        }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) return late()
        // Attendre la fin RÉELLE du lecteur avant de lire le tampon : sinon la sortie peut être tronquée
        // (ou lue pendant qu'il écrit encore). Seule borne : le délai global de la commande.
        val left = (deadline - System.nanoTime()) / 1_000_000
        reader.join(left.coerceAtLeast(1))
        if (reader.isAlive) return late()
        return Result(p.exitValue(), sb.toString())
    }
}
