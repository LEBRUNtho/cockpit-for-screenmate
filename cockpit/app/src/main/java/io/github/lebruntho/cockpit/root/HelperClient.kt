package io.github.lebruntho.cockpit.root

import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.Writer
import java.net.InetSocketAddress
import java.net.Socket

class HelperException(msg: String) : Exception(msg)

/**
 * Client du canal local vers l'assistant root (une connexion = un fil d'exécution).
 * L'authentification mutuelle ([Auth]) se fait dans [connect] : le jeton ne quitte jamais l'appli,
 * et un faux assistant (autre processus qui aurait pris le port) est refusé.
 */
class HelperClient(private val token: String, private val port: Int = Protocol.PORT) : Closeable {
    private var socket: Socket? = null
    private var reader: BufferedReader? = null
    private var writer: Writer? = null

    val connected: Boolean get() = socket?.isConnected == true && socket?.isClosed == false

    /**
     * @throws java.net.ConnectException personne n'écoute (assistant absent)
     * @throws HelperException l'assistant répond mais l'authentification échoue (autre version, faux assistant)
     */
    @Synchronized
    fun connect(timeoutMs: Int = 400, readTimeoutMs: Int = 10_000) {
        close()
        val s = Socket()
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(Protocol.LOOPBACK, port), timeoutMs)
            s.soTimeout = 3000                      // poignée de main : l'assistant coupe lui aussi à 3 s
            val r = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
            val w = s.getOutputStream().bufferedWriter(Charsets.UTF_8)
            val nonceA = Auth.nonce()
            w.write("HELLO $nonceA\n"); w.flush()
            val chal = (LineIO.readLine(r) ?: throw IOException("assistant muet")).split(' ')
            if (chal.size != 3 || chal[0] != "CHAL" || !Auth.isNonce(chal[1]) ||
                !Auth.same(chal[2], Auth.serverProof(token, nonceA, chal[1]))) {
                throw HelperException("assistant non reconnu (autre version ou faux assistant)")
            }
            w.write("AUTH ${Auth.clientProof(token, nonceA, chal[1])}\n"); w.flush()
            val hello = LineIO.readLine(r) ?: throw IOException("assistant muet")
            if (!hello.startsWith("OK")) throw HelperException(hello)
            s.soTimeout = readTimeoutMs
            socket = s; reader = r; writer = w
        } catch (e: Throwable) {
            runCatching { s.close() }
            throw e
        }
    }

    /** Envoie une commande ; renvoie la charge utile après « OK ». */
    @Synchronized
    fun request(cmd: String): String {
        val w = writer ?: throw IOException("non connecté")
        val r = reader!!
        try {
            w.write(cmd); w.write("\n"); w.flush()
            // Réponses plus longues que les commandes (VIDEO_RECTS, VD_INFO) : borne large, mais borne.
            val line = LineIO.readLine(r, 16 * LineIO.MAX_LINE) ?: throw IOException("connexion fermée")
            if (line.startsWith("OK")) return line.removePrefix("OK").trim()
            throw HelperException(line.removePrefix("ERR").trim())
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    /** Mode flux (après « TOUCHSTREAM ») : écrit une ligne sans attendre de réponse. */
    @Synchronized
    fun write(line: String) {
        val w = writer ?: throw IOException("non connecté")
        try {
            w.write(line); w.write("\n"); w.flush()
        } catch (e: IOException) {
            close(); throw e
        }
    }

    @Synchronized
    override fun close() {
        runCatching { socket?.close() }
        socket = null; reader = null; writer = null
    }
}
