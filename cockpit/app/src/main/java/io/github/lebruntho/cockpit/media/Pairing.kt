package io.github.lebruntho.cockpit.media

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Association de l'iPhone au service média (port 8889). Logique pure, testée sur JVM.
 *
 * Cockpit affiche un code de 10 caractères (50 bits) dans ses réglages ; l'appli iPhone l'envoie dans l'en-tête
 * [HEADER] de chaque requête. Une adresse qui a présenté le bon code est reconnue pendant [TRUST_MS] : les widgets et
 * l'extension de partage de l'iPhone n'ont pas accès au code (pas de groupe d'applis sans compte payant), mais ils
 * partagent son adresse. Après [MAX_FAILS] codes faux, l'adresse est refusée pendant [LOCK_MS].
 *
 * Limite connue : le code circule en HTTP simple. Il est protégé par le chiffrement du Wi-Fi du boîtier ou de Tailscale.
 */
class Pairing(private val code: () -> String) {
    enum class Verdict { OK, REFUSED, LOCKED }

    private class Peer { var trustedUntil = Long.MIN_VALUE; var fails = 0; var lockedUntil = Long.MIN_VALUE; var with = "" }
    private val peers = object : LinkedHashMap<String, Peer>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Peer>) = size > MAX_PEERS
    }

    @Synchronized fun check(ip: String, given: String?, now: Long): Verdict {
        val p = peers.getOrPut(ip) { Peer() }
        val want = code()
        if (now < p.lockedUntil) return Verdict.LOCKED
        if (given == null) return if (p.with == want && now < p.trustedUntil) Verdict.OK else Verdict.REFUSED
        if (MessageDigest.isEqual(normalize(given).toByteArray(), normalize(want).toByteArray())) {
            p.fails = 0; p.trustedUntil = now + TRUST_MS; p.with = want
            return Verdict.OK
        }
        p.trustedUntil = Long.MIN_VALUE
        if (++p.fails >= MAX_FAILS) { p.fails = 0; p.lockedUntil = now + LOCK_MS; return Verdict.LOCKED }
        return Verdict.REFUSED
    }

    companion object {
        const val HEADER = "x-cockpit-code"
        const val TRUST_MS = 12 * 3600_000L
        const val LOCK_MS = 60_000L
        const val MAX_FAILS = 10
        const val MAX_PEERS = 64
        /** 32 signes sans ambiguïté à la lecture (ni 0/O, ni 1/I). */
        const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        const val LENGTH = 10

        fun newCode(r: SecureRandom = SecureRandom()): String =
            String(CharArray(LENGTH) { ALPHABET[r.nextInt(ALPHABET.length)] })

        /** « ABCDE-FGH23 » : la présentation (tiret, espaces, minuscules) ne compte pas. */
        fun normalize(s: String): String = s.filter { it.isLetterOrDigit() }.uppercase()
        fun pretty(code: String): String = code.chunked(LENGTH / 2).joinToString("-")
    }
}
