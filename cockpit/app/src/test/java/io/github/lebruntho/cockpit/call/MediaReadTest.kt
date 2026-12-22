package io.github.lebruntho.cockpit.call

import org.junit.Assert.*
import org.junit.Test

class MediaReadTest {
    @Test fun `une seule relecture a la fois, la derniere demande est servie`() {
        val l = LatestOnly()
        assertTrue(l.request())
        assertFalse(l.request()); assertFalse(l.request())   // pendant la relecture : rien d'empilé
        assertTrue("une relecture de plus, une seule", l.done())
        assertTrue(l.request())
        assertFalse(l.done())
        assertTrue(l.request()); assertFalse(l.done())
    }

    @Test fun `vignette relue seulement si le titre change`() {
        val c = MediaArtCache<String>()
        var reads = 0
        fun art(pkg: String, title: String?, img: String?) = c.get(pkg, title) { reads++; img }
        assertEquals("a1", art("yt", "Titre A", "a1"))
        assertEquals("a1", art("yt", "Titre A", "autre")); assertEquals(1, reads)
        assertEquals("b1", art("yt", "Titre B", "b1")); assertEquals(2, reads)
        // Une autre appli a sa propre vignette.
        assertEquals("m1", art("musique", "Titre A", "m1")); assertEquals("b1", art("yt", "Titre B", "x"))
    }

    @Test fun `vignette absente jamais retenue`() {
        val c = MediaArtCache<String>()
        assertNull(c.get("yt", "T") { null })
        assertEquals("arrivée", c.get("yt", "T") { "arrivée" })
        // Titre changé sans image : l'ancienne image n'est pas montrée sous le nouveau titre.
        assertNull(c.get("yt", "U") { null })
        assertEquals("u", c.get("yt", "U") { "u" })
    }

    @Test fun `nouvelles donnees annoncees ou session fermee - relue`() {
        val c = MediaArtCache<String>()
        c.get("yt", "T") { "basse" }
        c.forget("yt")
        assertEquals("haute", c.get("yt", "T") { "haute" })
        c.get("musique", "M") { "m" }
        c.keep(listOf("musique"))
        assertEquals("neuve", c.get("yt", "T") { "neuve" })
        assertEquals("m", c.get("musique", "M") { "x" })
    }
}
