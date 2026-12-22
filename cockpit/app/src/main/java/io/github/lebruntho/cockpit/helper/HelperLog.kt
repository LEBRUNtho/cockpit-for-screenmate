package io.github.lebruntho.cockpit.helper

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Journal de l'assistant : une ligne horodatée par message, écriture synchronisée (sûre entre fils),
 * fichier plafonné — au-delà de [maxBytes], le fichier passe en « .1 » (l'ancien « .1 » est écrasé).
 * Écrire ne lève jamais : une panne du journal ne doit rien casser d'autre.
 *
 * Règle d'usage dans tout l'assistant : l'ACTION d'abord, la trace ensuite (une écriture lente ne
 * doit jamais retarder un retour à l'écran Tesla).
 */
object HelperLog {
    // DateTimeFormatter est immuable et sûr entre fils (contrairement à SimpleDateFormat).
    private val fmt = DateTimeFormatter.ofPattern("dd/MM HH:mm:ss.SSS", Locale.ROOT)
    private val lock = Any()
    private var file: File? = null
    private var out: OutputStream? = null
    private var size = 0L
    @Volatile var maxBytes = 1_000_000L

    /** Dirige le journal vers [path] (ajout en fin de fichier). Sans appel : sortie standard. */
    fun open(path: String) = synchronized(lock) {
        runCatching { out?.close() }
        val f = File(path)
        file = f
        size = runCatching { f.length() }.getOrDefault(0L)
        out = runCatching { FileOutputStream(f, true) }.getOrNull()
    }

    fun log(msg: String) {
        val line = try {
            "${LocalDateTime.now().format(fmt)} [${Thread.currentThread().name}] ${msg.replace('\n', ' ')}\n"
        } catch (_: Throwable) { return }
        val bytes = line.toByteArray(Charsets.UTF_8)
        synchronized(lock) {
            try {
                val f = file
                if (f == null) { System.out.write(bytes); System.out.flush(); return }
                if (size + bytes.size > maxBytes) rotate(f)
                val o = out ?: return
                o.write(bytes); o.flush()
                size += bytes.size
            } catch (_: Throwable) {
            }
        }
    }

    private fun rotate(f: File) {
        runCatching { out?.close() }
        out = null
        val old = File(f.path + ".1")
        runCatching { old.delete() }
        if (!f.renameTo(old)) runCatching { f.delete() }
        out = runCatching { FileOutputStream(f, false) }.getOrNull()
        size = 0
    }

    /** Pour les tests. */
    fun close() = synchronized(lock) { runCatching { out?.close() }; out = null; file = null; size = 0 }
}
