package io.github.lebruntho.cockpit.root

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Authentification mutuelle du canal appli ↔ assistant : défi-réponse HMAC-SHA256.
 * Le jeton (secret partagé, fichier privé de l'appli) ne circule JAMAIS sur le fil :
 *
 *   appli     → « HELLO <nonceA> »
 *   assistant → « CHAL <nonceS> <HMAC(jeton, "cockpit-helper-2|S|nonceA|nonceS")> »   (l'assistant se prouve)
 *   appli     → « AUTH <HMAC(jeton, "cockpit-helper-2|C|nonceA|nonceS")> »            (l'appli se prouve)
 *   assistant → « OK cockpit-helper 2 »
 *
 * Les deux preuves portent une étiquette différente (S / C) : renvoyer à l'un sa propre preuve ne
 * sert à rien. Les nonces font 128 bits, tirés à chaque connexion : rejouer un échange est inutile.
 */
object Auth {
    const val VERSION = 2
    private const val LABEL = "cockpit-helper-$VERSION"
    private val nonceRe = Regex("[0-9a-f]{32}")
    private val rnd = SecureRandom()

    fun nonce(): String = ByteArray(16).also { rnd.nextBytes(it) }.toHex()
    fun isNonce(s: String) = nonceRe.matches(s)

    fun serverProof(token: String, nonceA: String, nonceS: String) = hmac(token, "$LABEL|S|$nonceA|$nonceS")
    fun clientProof(token: String, nonceA: String, nonceS: String) = hmac(token, "$LABEL|C|$nonceA|$nonceS")

    /** Comparaison en temps constant. */
    fun same(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

    private fun hmac(token: String, msg: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(token.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(msg.toByteArray(Charsets.UTF_8)).toHex()
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}
