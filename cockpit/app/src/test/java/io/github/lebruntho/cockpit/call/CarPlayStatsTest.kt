package io.github.lebruntho.cockpit.call

import org.junit.Assert.*
import org.junit.Test

class CarPlayStatsTest {
    private val log = listOf(
        "12-05 16:50:01.000 D BT_CarPlay: [SoftAP] Frequency: 5180 → 2437 MHz (ch=6, generation=4)",
        "12-05 16:50:02.000 D BT_CarPlay: [Video] Surface changed: 1174x984",
        "12-05 16:50:10.000 D X: [RTSP-E] SESSION: uptime=10s fps=20 iphFps=22 loss=0% rtt=16ms drops=0 late=100 negAhead=0 tsBad=0 frames=200 audio=ok",
        "12-05 16:50:20.000 D X: [RTSP-E] SESSION: uptime=20s fps=24 iphFps=24 loss=0% rtt=25ms drops=1 late=265 negAhead=0 tsBad=0 frames=440 audio=ok",
    )

    @Test fun `resume d'une session`() {
        val s = CarPlayStats.summary(log, "1184x992")
        assertTrue(s, s.startsWith("22 i/s affichées (iPhone 24)"))
        assertTrue(s, s.contains("en retard 265, jetées 1, perte 0%, délai 25ms"))
        assertTrue(s, s.contains("image 1174x984 (demandée 1184x992 : redimensionnée)"))
        assertTrue(s, s.endsWith("Wi-Fi 2,4 GHz (2437 MHz)"))
    }

    @Test fun `surface exacte et 5 GHz`() {
        val s = CarPlayStats.summary(listOf("[Video] Surface changed: 1168x960", "[SoftAP] Frequency:  5180 MHz (ch=36, generation=3)"), "1168x960")
        assertEquals("aucune session CarPlay récente au journal · image 1168x960 (exacte) · Wi-Fi 5 GHz (5180 MHz)", s)
    }

    @Test fun `journal vide`() = assertEquals("aucune session CarPlay récente au journal", CarPlayStats.summary(emptyList()))
}
