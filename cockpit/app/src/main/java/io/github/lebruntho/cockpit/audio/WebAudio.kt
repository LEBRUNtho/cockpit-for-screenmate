package io.github.lebruntho.cockpit.audio

/**
 * « WEB Audio » du fabricant (réglages Son › sortie audio par navigateur) : la Tesla se connecte en Wi-Fi au point
 * d'accès du boîtier (partage de connexion Android, boîtier 100.64.1.1, UN seul client 100.64.1.2) et le navigateur
 * Tesla ouvre http://audio.screenmate.co:8888 (serveur du fabricant sur 0.0.0.0:8888, code décompilé 1.1.0h :
 * co.screenmate.miscutils/audio, C0115h et C0126t).
 *
 * Cockpit ne fait que REGARDER (lecture seule, logique pure testée ici) :
 *  - point d'accès en marche = une interface du boîtier porte 100.64.1.1 ;
 *  - client associé = 100.64.1.2 présent et complet dans la table ARP (/proc/net/arp) ;
 *  - serveur du fabricant = écoute TCP sur le port 8888 (/proc/net/tcp, tcp6) ;
 *  - page ouverte = connexion TCP ÉTABLIE sur le port 8888 depuis une adresse non locale.
 * Aucune commande vers la Tesla, aucun réglage du fabricant touché.
 */
object WebAudio {
    const val PORT = 8888
    const val BOX_IP = "100.64.1.1"
    const val CLIENT_IP = "100.64.1.2"

    /** État relevé par l'assistant root. */
    data class State(val ap: Boolean, val client: Boolean, val server: Boolean, val page: Boolean) {
        /** WEB Audio semble en service : point d'accès allumé ou serveur du fabricant à l'écoute. */
        val inUse: Boolean get() = ap || server
    }

    val OFF = State(ap = false, client = false, server = false, page = false)

    fun encode(s: State): String =
        "ap=${b(s.ap)} client=${b(s.client)} serveur=${b(s.server)} page=${b(s.page)}"

    /** Réponse de l'assistant → état ; null si la réponse n'a pas la forme attendue (ancien assistant, erreur). */
    fun decode(reply: String?): State? {
        val kv = reply?.trim()?.split(Regex("\\s+"))?.mapNotNull {
            val i = it.indexOf('='); if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
        }?.toMap() ?: return null
        fun f(k: String): Boolean? = when (kv[k]) { "1" -> true; "0" -> false; else -> null }
        return State(f("ap") ?: return null, f("client") ?: return null, f("serveur") ?: return null, f("page") ?: return null)
    }

    private fun b(v: Boolean) = if (v) "1" else "0"

    /**
     * /proc/net/arp : « IP address  HW type  Flags  HW address  Mask  Device ». Vrai si [ip] y figure avec le
     * drapeau « complet » (0x2) : une entrée incomplète (0x0) est une adresse qui n'a jamais répondu.
     */
    fun arpHas(arp: String, ip: String = CLIENT_IP): Boolean = arp.lineSequence().drop(1).any { l ->
        val c = l.trim().split(Regex("\\s+"))
        c.size >= 4 && c[0] == ip && (c[2].removePrefix("0x").toIntOrNull(16) ?: 0) and 0x2 != 0 && c[3] != "00:00:00:00:00:00"
    }

    /** Une ligne de /proc/net/tcp ou tcp6 réduite à ce qui sert. */
    data class Sock(val localPort: Int, val remoteIp: String?, val state: Int)

    /** Lignes de /proc/net/tcp ou /proc/net/tcp6 (l'en-tête et les lignes illisibles sont ignorés). */
    fun parseTcp(text: String): List<Sock> = text.lineSequence().mapNotNull { l ->
        val c = l.trim().split(Regex("\\s+"))
        if (c.size < 4 || !c[0].endsWith(":")) return@mapNotNull null
        val local = c[1].split(':'); val remote = c[2].split(':')
        if (local.size != 2 || remote.size != 2) return@mapNotNull null
        val port = local[1].toIntOrNull(16) ?: return@mapNotNull null
        val st = c[3].toIntOrNull(16) ?: return@mapNotNull null
        Sock(port, ipv4(remote[0]), st)
    }.toList()

    /**
     * Adresse IPv4 d'un champ hexadécimal de /proc/net/tcp (8 chiffres, octets dans l'ordre de la machine, petit
     * boutiste sur ARM) ou tcp6 (32 chiffres ; seules les adresses IPv4 « ::ffff:a.b.c.d » sont traduites).
     */
    fun ipv4(hex: String): String? {
        val h = when {
            hex.length == 8 -> hex
            hex.length == 32 && hex.substring(0, 24).uppercase() == "0000000000000000FFFF0000" -> hex.substring(24)
            hex.length == 32 && hex.all { it == '0' } -> return "0.0.0.0"
            else -> return null
        }
        val v = h.toLongOrNull(16) ?: return null
        return "${v and 0xFF}.${(v shr 8) and 0xFF}.${(v shr 16) and 0xFF}.${(v shr 24) and 0xFF}"
    }

    const val TCP_ESTABLISHED = 0x01
    const val TCP_LISTEN = 0x0A

    /** Le serveur du fabricant écoute sur [PORT]. */
    fun listening(socks: List<Sock>): Boolean = socks.any { it.localPort == PORT && it.state == TCP_LISTEN }

    /** Une connexion établie sur [PORT] depuis une adresse non locale (le navigateur Tesla). */
    fun pageConnected(socks: List<Sock>): Boolean = socks.any {
        it.localPort == PORT && it.state == TCP_ESTABLISHED && it.remoteIp != null && !it.remoteIp.startsWith("127.") && it.remoteIp != "0.0.0.0"
    }

    /** Assemble l'état à partir des lectures brutes (point d'accès lu à part : adresses des interfaces). */
    fun state(apUp: Boolean, arp: String, tcp: String): State {
        val socks = parseTcp(tcp)
        return State(ap = apUp, client = apUp && arpHas(arp), server = listening(socks), page = pageConnected(socks))
    }

    /** Faux état du banc émulateur (propriété debug.cockpit.emu.webaudio) : off, ap, client, ok. */
    fun emu(v: String): State = when (v.trim()) {
        "ap" -> State(ap = true, client = false, server = true, page = false)
        "client" -> State(ap = true, client = true, server = true, page = false)
        "ok" -> State(ap = true, client = true, server = true, page = true)
        else -> OFF
    }
}

/**
 * Pastille « Son » de l'en-tête : un média du boîtier JOUE, WEB Audio est en service, mais aucun lecteur n'est
 * connecté au port 8888 (appli iPhone, ou navigateur Tesla autrefois), donc le son ne sort nulle part. Logique pure.
 *
 * Rien n'est montré si WEB Audio n'est pas utilisé, si l'état est inconnu, si la Tesla est une sortie Bluetooth du
 * boîtier (le son passe alors par là), ou si rien ne joue. Il faut [misses] relevés de suite « non connecté » avant de
 * la montrer (un relevé isolé, page qui se reconnecte, ne fait pas clignoter) ; elle disparaît au premier relevé bon.
 */
class SoundHint(val misses: Int = 2) {
    private var bad = 0
    var showing = false; private set

    /** Renvoie vrai si l'affichage a changé. */
    fun update(state: WebAudio.State?, playing: Boolean, btToTesla: Boolean): Boolean {
        val problem = state != null && state.inUse && !state.page && playing && !btToTesla
        bad = if (problem) bad + 1 else 0
        val now = bad >= misses
        if (now == showing) return false
        showing = now
        return true
    }

    fun reset(): Boolean { bad = 0; if (!showing) return false; showing = false; return true }

    companion object {
        /** Relevé seulement si utile : Cockpit devant, ou un média du boîtier joue (sinon personne ne verrait rien). */
        fun shouldPoll(cockpitInFront: Boolean, playing: Boolean): Boolean = cockpitInFront || playing
    }
}
