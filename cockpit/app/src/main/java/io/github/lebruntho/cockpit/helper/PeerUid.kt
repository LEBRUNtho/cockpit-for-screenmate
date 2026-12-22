package io.github.lebruntho.cockpit.helper

import java.io.File

/**
 * Identité du pair d'une connexion locale, lue dans /proc/net/tcp6 et /proc/net/tcp (l'assistant est
 * root : il voit toutes les sockets). Sert à refuser d'emblée toute connexion qui ne vient pas de
 * Cockpit, avant même la poignée de main HMAC.
 *
 * Format d'une ligne (noyau Linux) :
 *   « sl: adresse_locale:port adresse_distante:port état tx:rx tr:quand retrans UID délai inode … »
 * Les sockets Java d'Android sont IPv6 « double pile » : une connexion vers 127.0.0.1 apparaît dans
 * tcp6 avec l'adresse …FFFF00000100007F ; on lit donc les deux fichiers.
 */
object PeerUid {
    /**
     * uid du processus propriétaire de la socket cliente (port local [clientPort], connectée à notre
     * port [serverPort] en boucle locale), ou null si la ligne est introuvable.
     */
    fun parse(procNetTcp: String, clientPort: Int, serverPort: Int): Int? {
        for (line in procNetTcp.lineSequence()) {
            val f = line.trim().split(Regex("\\s+"))
            if (f.size < 8 || !f[0].endsWith(":")) continue
            val local = f[1]; val remote = f[2]
            if (!local.substringBeforeLast(':').endsWith("0100007F", ignoreCase = true)) continue
            val lp = local.substringAfterLast(':').toIntOrNull(16) ?: continue
            val rp = remote.substringAfterLast(':').toIntOrNull(16) ?: continue
            if (lp == clientPort && rp == serverPort) return f[7].toIntOrNull()
        }
        return null
    }

    fun lookup(clientPort: Int, serverPort: Int): Int? {
        for (path in arrayOf("/proc/net/tcp6", "/proc/net/tcp")) {
            val uid = runCatching { parse(File(path).readText(), clientPort, serverPort) }.getOrNull()
            if (uid != null) return uid
        }
        return null
    }
}
