package io.github.lebruntho.cockpit.root

import java.io.IOException
import java.io.Reader

/** Lecture de ligne BORNÉE : un pair qui n'envoie jamais de fin de ligne ne peut pas remplir la mémoire. */
object LineIO {
    const val MAX_LINE = 1024

    class LineTooLong(max: Int) : IOException("ligne de plus de $max caractères")

    /**
     * Lit une ligne (sans son « \n » ni « \r » final). null = fin de flux sans donnée.
     * Lève [LineTooLong] au-delà de [max] caractères : l'appelant ferme alors la connexion.
     * [r] doit être tamponné (lecture caractère par caractère).
     */
    fun readLine(r: Reader, max: Int = MAX_LINE): String? {
        val sb = StringBuilder(64)
        while (true) {
            val c = r.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) break
            if (sb.length >= max) throw LineTooLong(max)
            sb.append(c.toChar())
        }
        if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') sb.setLength(sb.length - 1)
        return sb.toString()
    }
}
