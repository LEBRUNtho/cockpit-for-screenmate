package io.github.lebruntho.cockpit.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StallTest {
    private val yt = MediaApi.YOUTUBE_PKG

    @Test fun `relance apres 20 s de chargement, pas avant`() {
        val s = Stall()
        assertFalse(s.update(yt, "a", buffering = true, playing = false, reseau = true, now = 0))
        assertFalse(s.update(yt, "a", true, false, true, 19_999))
        assertTrue(s.update(yt, "a", true, false, true, 20_000))
        assertEquals(1, s.relances)
    }

    @Test fun `deux relances au plus, espacees`() {
        val s = Stall()
        s.update(yt, "a", true, false, true, 0)
        assertTrue(s.update(yt, "a", true, false, true, 20_000))
        assertFalse(s.update(yt, "a", true, false, true, 30_000))
        assertTrue(s.update(yt, "a", true, false, true, 40_000))
        assertFalse(s.update(yt, "a", true, false, true, 80_000))
        assertFalse(s.update(yt, "a", true, false, true, 200_000))
    }

    @Test fun `compteur remis a zero par une lecture qui tient ou une autre video`() {
        val s = Stall()
        s.update(yt, "a", true, false, true, 0); s.update(yt, "a", true, false, true, 20_000)
        s.update(yt, "a", true, false, true, 40_000)
        assertEquals(2, s.relances)
        s.update(yt, "a", false, true, true, 50_000)
        s.update(yt, "a", false, true, true, 110_000)
        assertEquals(0, s.relances)
        s.update(yt, "a", true, false, true, 120_000); s.update(yt, "a", true, false, true, 140_000)
        assertEquals(1, s.relances)
        s.update(yt, "b", true, false, true, 141_000)
        assertEquals(0, s.relances)
    }

    @Test fun `rien sans reseau, rien pour une autre appli, rien en pause`() {
        val s = Stall()
        s.update(yt, "a", true, false, false, 0)
        assertFalse(s.update(yt, "a", true, false, false, 60_000))
        val o = Stall()
        o.update("com.apple.music", "a", true, false, true, 0)
        assertFalse(o.update("com.apple.music", "a", true, false, true, 60_000))
        val p = Stall()
        p.update(yt, "a", true, false, true, 0)
        p.update(yt, "a", false, false, true, 10_000)   // pause : le chargement s'arrête
        assertFalse(p.update(yt, "a", true, false, true, 25_000))
    }
}
