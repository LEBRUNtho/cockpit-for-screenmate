package io.github.lebruntho.cockpit.root

import org.junit.Assert.*
import org.junit.Test

class RetryPaceTest {
    /** Instants (s depuis le début de la panne) des essais, relevé chaque seconde comme le fait l'appli. */
    private fun tries(p: RetryPace, from: Long, seconds: Int): List<Int> =
        (0..seconds).filter { p.due(from + it * 1000L) }

    @Test fun `essais a 1, 3 et 7 s (attentes de 1, 2, 4 s) puis toutes les 4 s la premiere minute`() {
        val t = tries(RetryPace(), 50_000, 59)
        assertEquals(listOf(1, 3, 7, 11, 15), t.take(5))
        assertTrue(t.zipWithNext().drop(2).all { (a, b) -> b - a == 4 })
    }

    @Test fun `apres la premiere minute - rythme d'origine, 10 s`() {
        val t = tries(RetryPace(), 50_000, 120).filter { it >= 60 }
        assertTrue(t.size >= 5)
        assertTrue("$t", t.zipWithNext().drop(1).all { (a, b) -> b - a == 10 })
    }

    @Test fun `reconnexion puis nouvelle panne - les essais rapproches reprennent`() {
        val p = RetryPace()
        tries(p, 10_000, 90)
        p.connected()
        assertEquals(listOf(1, 3, 7), tries(p, 500_000, 8))
    }

    @Test fun `jamais d'essai au premier releve ni deux dans la meme seconde`() {
        val p = RetryPace()
        assertFalse(p.due(1000)); assertFalse(p.due(1500))
        assertTrue(p.due(2000)); assertFalse(p.due(2000)); assertFalse(p.due(3999))
        assertTrue(p.due(4000))
    }
}
