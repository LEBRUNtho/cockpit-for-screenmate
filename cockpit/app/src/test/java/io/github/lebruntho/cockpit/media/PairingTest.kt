package io.github.lebruntho.cockpit.media

import io.github.lebruntho.cockpit.media.Pairing.Verdict
import org.junit.Assert.*
import org.junit.Test

class PairingTest {
    private var code = "ABCDEFGH23"
    private val p = Pairing { code }

    @Test fun `sans code - refuse`() = assertEquals(Verdict.REFUSED, p.check("a", null, 0))

    @Test fun `bon code - accepte, puis l'adresse est reconnue`() {
        assertEquals(Verdict.OK, p.check("a", "abcde-fgh23", 0))
        assertEquals(Verdict.OK, p.check("a", null, Pairing.TRUST_MS - 1))
        assertEquals(Verdict.REFUSED, p.check("a", null, Pairing.TRUST_MS))
        assertEquals("une autre adresse n'en profite pas", Verdict.REFUSED, p.check("b", null, 1))
    }

    @Test fun `code change - l'ancienne association tombe`() {
        p.check("a", code, 0); code = "ZZZZZZZZZZ"
        assertEquals(Verdict.REFUSED, p.check("a", null, 1))
        assertEquals(Verdict.REFUSED, p.check("a", "ABCDEFGH23", 1))
    }

    @Test fun `codes faux - adresse bloquee, meme avec le bon code, puis liberee`() {
        repeat(Pairing.MAX_FAILS - 1) { assertEquals(Verdict.REFUSED, p.check("a", "FAUX$it", 0)) }
        assertEquals(Verdict.LOCKED, p.check("a", "FAUX", 0))
        assertEquals(Verdict.LOCKED, p.check("a", code, Pairing.LOCK_MS - 1))
        assertEquals(Verdict.OK, p.check("b", code, 1))
        assertEquals(Verdict.OK, p.check("a", code, Pairing.LOCK_MS))
    }

    @Test fun `code vide - jamais accepte`() = assertEquals(Verdict.REFUSED, p.check("a", "", 0))

    @Test fun `code neuf - longueur, alphabet, presentation`() {
        val c = Pairing.newCode()
        assertEquals(Pairing.LENGTH, c.length); assertTrue(c.all { it in Pairing.ALPHABET })
        assertEquals(c, Pairing.normalize(Pairing.pretty(c)))
        assertNotEquals(c, Pairing.newCode())
    }
}
