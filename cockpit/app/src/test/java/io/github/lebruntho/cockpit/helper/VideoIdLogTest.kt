package io.github.lebruntho.cockpit.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoIdLogTest {
    private val now = 1_766_150_000_000L

    @Test fun `ligne New video ID avec heure epoch`() {
        val s = VideoIdLog.parse("1766149990.123  4321  4400 D revanced: VideoInformation: New video ID: aqz-KE-bpKQ", now)
        assertEquals(VideoIdLog.Seen("aqz-KE-bpKQ", 1_766_149_990_123L), s)
    }

    @Test fun `heure illisible = heure de reception`() {
        assertEquals(VideoIdLog.Seen("aqz-KE-bpKQ", now), VideoIdLog.parse("D/revanced( 4321): VideoInformation: New video ID: aqz-KE-bpKQ", now))
        // Fraction absente ou courte.
        assertEquals(1_766_149_990_000L, VideoIdLog.parse("1766149990 1 2 D revanced: VideoInformation: New video ID: aqz-KE-bpKQ", now)!!.atMs)
        assertEquals(1_766_149_990_500L, VideoIdLog.parse("1766149990.5 1 2 D revanced: VideoInformation: New video ID: aqz-KE-bpKQ", now)!!.atMs)
    }

    @Test fun `prechargements et autres lignes ignores`() {
        assertNull(VideoIdLog.parse("1766149990.123 1 2 D revanced: VideoInformation: New player response video ID: aqz-KE-bpKQ", now))
        assertNull(VideoIdLog.parse("1766149990.123 1 2 D revanced: PlayerType: WATCH_WHILE_MAXIMIZED", now))
        assertNull(VideoIdLog.parse("--------- beginning of main", now))
        assertNull(VideoIdLog.parse("", now))
    }

    @Test fun `identifiant invalide refuse`() {
        assertNull(VideoIdLog.parse("1 1 2 D revanced: VideoInformation: New video ID: aqz-KE-bpK", now))      // 10 caractères
        assertNull(VideoIdLog.parse("1 1 2 D revanced: VideoInformation: New video ID: aqz-KE-bpKQQ", now))    // 12
        assertNull(VideoIdLog.parse("1 1 2 D revanced: VideoInformation: New video ID: aqz-KE bpKQ", now))
        assertNull(VideoIdLog.parse("1 1 2 D revanced: VideoInformation: New video ID: aqz/KE;bpKQ", now))
    }

    @Test fun `reponse de YT_ID`() {
        assertEquals("id=null", VideoIdLog.reply(null, now))
        assertEquals("id=aqz-KE-bpKQ age_ms=2500", VideoIdLog.reply(VideoIdLog.Seen("aqz-KE-bpKQ", now - 2500), now))
        // Horloge revenue en arrière : âge jamais négatif.
        assertEquals("id=aqz-KE-bpKQ age_ms=0", VideoIdLog.reply(VideoIdLog.Seen("aqz-KE-bpKQ", now + 900), now))
    }

    @Test fun `attente avant relance bornee`() {
        assertEquals(5_000L, VideoIdLog.nextWait(0L, 100))
        assertEquals(10_000L, VideoIdLog.nextWait(5_000L, 100))
        assertEquals(60_000L, VideoIdLog.nextWait(40_000L, 100))
        assertEquals(60_000L, VideoIdLog.nextWait(60_000L, 100))
        assertEquals(5_000L, VideoIdLog.nextWait(60_000L, 3_600_000))
    }

    @Test fun `commande logcat suivie`() {
        assertEquals(listOf("logcat", "-v", "epoch", "-T", "1", "-e", "New video ID: "), VideoIdLog.ARGV)
    }
}
