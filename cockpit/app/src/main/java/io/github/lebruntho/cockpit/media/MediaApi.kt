package io.github.lebruntho.cockpit.media

import java.net.URI

/**
 * Service média de Cockpit pour l'appli iPhone « Cockpit Compagnon » : partie PURE (routage, JSON, validation),
 * testée sur JVM. Le protocole est figé : voir docs/PROTOCOL.md. Le serveur : [MediaServer].
 */
object MediaApi {
    const val PORT = 8889
    const val MAX_BODY = 4096
    const val MAX_HEAD = 8192
    const val LONG_POLL_MS = 25_000L
    /** Écart (ms) entre la position attendue et la position annoncée au-delà duquel c'est un SAUT (version + 1). */
    const val JUMP_MS = 1500L
    const val YOUTUBE_PKG = "app.revanced.android.youtube"
    val YOUTUBE_HOSTS = setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be")

    /** État de la session média active, tel que relevé (position de base + instant du relevé, horloge monotone). */
    data class Etat(
        val lecture: Boolean = false,
        val titre: String? = null,
        val artiste: String? = null,
        val appli: String? = null,
        val dureeMs: Long? = null,
        val positionMs: Long? = null,
        /** Instant (horloge monotone du boîtier) auquel [positionMs] était vraie. */
        val positionAt: Long = 0L,
        val vitesse: Float = 1f,
        val pochette: String? = null,
        val peutSuivant: Boolean = false,
        val peutPrecedent: Boolean = false,
        val peutDeplacer: Boolean = false,
    ) {
        /** Position extrapolée à l'instant monotone [now] (bornée à la durée). */
        fun positionA(now: Long): Long? {
            val p = positionMs ?: return null
            val v = if (lecture) p + ((now - positionAt) * vitesse).toLong() else p
            return v.coerceIn(0L, dureeMs?.takeIf { it > 0 } ?: Long.MAX_VALUE)
        }
    }

    /** Faut-il augmenter la version en passant de [a] à [b] ? Titre, appli, lecture/pause, pochette, saut de position. */
    fun changed(a: Etat, b: Etat): Boolean {
        if (a.lecture != b.lecture || a.titre != b.titre || a.artiste != b.artiste || a.appli != b.appli ||
            a.pochette != b.pochette || a.dureeMs != b.dureeMs ||
            a.peutSuivant != b.peutSuivant || a.peutPrecedent != b.peutPrecedent || a.peutDeplacer != b.peutDeplacer) return true
        val pb = b.positionMs ?: return a.positionMs != null
        val expected = a.positionA(b.positionAt) ?: return true
        return kotlin.math.abs(pb - expected) > JUMP_MS
    }

    fun str(s: String?): String {
        if (s == null) return "null"
        val o = StringBuilder(s.length + 2).append('"')
        for (c in s) when {
            c == '"' -> o.append("\\\"")
            c == '\\' -> o.append("\\\\")
            c == '\n' -> o.append("\\n")
            c == '\r' -> o.append("\\r")
            c == '\t' -> o.append("\\t")
            c < ' ' || c == '\u2028' || c == '\u2029' -> o.append("\\u%04x".format(c.code))
            else -> o.append(c)
        }
        return o.append('"').toString()
    }

    /**
     * JSON de GET /etat. [now] : horloge monotone ; [wall] : horloge murale (ms depuis 1970) au même instant.
     * position_ms est extrapolée à cet instant et position_a_ms vaut [wall] : le client extrapole à partir de là.
     */
    fun json(version: Long, e: Etat, now: Long, wall: Long): String =
        "{\"version\":$version,\"lecture\":${e.lecture},\"titre\":${str(e.titre)},\"artiste\":${str(e.artiste)},\"appli\":${str(e.appli)}," +
            "\"duree_ms\":${e.dureeMs ?: "null"},\"position_ms\":${e.positionA(now) ?: "null"},\"position_a_ms\":$wall," +
            "\"vitesse\":${if (e.vitesse.isFinite()) "%.2f".format(java.util.Locale.ROOT, e.vitesse) else "1.00"},\"pochette\":${str(e.pochette)}," +
            "\"peut\":{\"suivant\":${e.peutSuivant},\"precedent\":${e.peutPrecedent},\"deplacer\":${e.peutDeplacer}}}"

    fun ok() = "{\"ok\":true}"
    fun refus(raison: String) = "{\"ok\":false,\"raison\":${str(raison)}}"

    // ---------------------------------------------------------------- routage

    sealed class Route {
        data class LireEtat(val depuis: Long?) : Route()
        object Pochette : Route()
        /** [kind] : lecture, pause, basculer, suivant, precedent, avancer, reculer, aller ; [n] : secondes ou millisecondes. */
        data class Commande(val kind: String, val n: Long = 0L) : Route()
        object Ouvrir : Route()
        /** Route connue, paramètre faux (409). */
        data class Refus(val raison: String) : Route()
        object Inconnue : Route()
    }

    private fun query(q: String?): Map<String, String> =
        q.orEmpty().split('&').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=', "") }

    /** [target] : cible de la ligne de requête (« /etat?depuis=3 »). Tout ce qui n'est pas dans la liste = [Route.Inconnue]. */
    fun route(method: String, target: String): Route {
        val path = target.substringBefore('?')
        val q = query(target.substringAfter('?', "").takeIf { '?' in target })
        fun num(k: String, def: Long?, max: Long): Long? = (q[k]?.let { it.toLongOrNull() ?: return null } ?: def)?.takeIf { it in 0..max }
        return when {
            method == "GET" && path == "/etat" -> {
                if ("depuis" in q) Route.LireEtat(q["depuis"]!!.toLongOrNull()?.takeIf { it >= 0 } ?: return Route.Refus("paramètre depuis invalide"))
                else Route.LireEtat(null)
            }
            method == "GET" && path == "/pochette" -> Route.Pochette
            method == "POST" && path == "/ouvrir" -> Route.Ouvrir
            method == "POST" && path.startsWith("/commande/") -> when (val k = path.removePrefix("/commande/")) {
                "lecture", "pause", "basculer", "suivant", "precedent" -> Route.Commande(k)
                "avancer", "reculer" -> num("s", 10, 3600)?.let { Route.Commande(k, it) } ?: Route.Refus("paramètre s invalide")
                "aller" -> num("ms", null, 86_400_000)?.let { Route.Commande(k, it) } ?: Route.Refus("paramètre ms invalide")
                else -> Route.Inconnue
            }
            else -> Route.Inconnue
        }
    }

    /** Position visée par avancer / reculer / aller, bornée à [0, durée]. */
    fun target(kind: String, n: Long, position: Long, duree: Long?): Long {
        val t = when (kind) { "avancer" -> position + n * 1000; "reculer" -> position - n * 1000; else -> n }
        return t.coerceIn(0L, duree?.takeIf { it > 0 } ?: Long.MAX_VALUE)
    }

    // ---------------------------------------------------------------- /ouvrir

    /**
     * Lien accepté par POST /ouvrir : https, hôte EXACTEMENT dans [YOUTUBE_HOSTS], sans identifiants ni port ; analyse
     * d'URI complète (jamais une recherche de sous-chaîne), aucun caractère de contrôle ni espace.
     */
    fun youtubeLink(url: String?): Boolean {
        if (url == null || url.length > 2048 || url.any { it <= ' ' || it == '\u007f' }) return false
        val u = runCatching { URI(url) }.getOrNull() ?: return false
        if (!u.isAbsolute || u.isOpaque) return false
        if (u.scheme != "https" || u.rawUserInfo != null || (u.port != -1 && u.port != 443)) return false
        val host = u.host ?: return false   // null si l'autorité n'est pas un nom d'hôte propre
        return host.lowercase() in YOUTUBE_HOSTS
    }

    /** Valeur de la clé « url » d'un petit objet JSON à plat ({"url":"…"}) ; null si absente ou mal formée. */
    fun jsonUrl(body: String): String? {
        var i = 0
        fun ws() { while (i < body.length && body[i].isWhitespace()) i++ }
        fun string(): String? {
            if (i >= body.length || body[i] != '"') return null
            i++
            val o = StringBuilder()
            while (i < body.length) {
                val c = body[i++]
                when {
                    c == '"' -> return o.toString()
                    c == '\\' -> {
                        if (i >= body.length) return null
                        when (val e = body[i++]) {
                            '"', '\\', '/' -> o.append(e)
                            'n' -> o.append('\n'); 't' -> o.append('\t'); 'r' -> o.append('\r'); 'b' -> o.append('\b'); 'f' -> o.append('\u000c')
                            'u' -> { if (i + 4 > body.length) return null; o.append((body.substring(i, i + 4).toIntOrNull(16) ?: return null).toChar()); i += 4 }
                            else -> return null
                        }
                    }
                    else -> o.append(c)
                }
            }
            return null
        }
        ws(); if (i >= body.length || body[i] != '{') return null
        i++
        var url: String? = null
        while (true) {
            ws()
            val k = string() ?: return null
            ws(); if (i >= body.length || body[i] != ':') return null
            i++; ws()
            val v = string() ?: return null   // seules des chaînes sont admises
            if (k == "url") url = v
            ws(); if (i >= body.length) return null
            when (body[i++]) { ',' -> continue; '}' -> break; else -> return null }
        }
        ws()
        return if (i == body.length) url else null
    }

    /** Interfaces par lesquelles le service répond : point d'accès Wi-Fi, Tailscale, boucle locale. JAMAIS la SIM. */
    fun ifaceAllowed(name: String?): Boolean = name != null && (name.startsWith("wlan") || name.startsWith("tun") || name == "lo")

    // ---------------------------------------------------------------- HTTP

    data class Request(val method: String, val target: String, val contentLength: Int, val code: String? = null)

    /** En-tête HTTP (jusqu'à la ligne vide, sans elle). null = requête mal formée. */
    fun parseHead(head: String): Request? {
        val lines = head.split("\r\n")
        val first = lines.firstOrNull()?.split(' ') ?: return null
        if (first.size != 3 || !first[2].startsWith("HTTP/1.") || !first[1].startsWith("/")) return null
        var len = 0
        var code: String? = null
        for (l in lines.drop(1)) {
            val k = l.substringBefore(':').trim().lowercase()
            if (k == "content-length") len = l.substringAfter(':').trim().toIntOrNull()?.takeIf { it >= 0 } ?: return null
            if (k == Pairing.HEADER) code = l.substringAfter(':').trim()
            if (k == "transfer-encoding") return null   // pas de corps découpé
        }
        return Request(first[0], first[1], len, code)
    }
}
