package io.github.lebruntho.cockpit.ui

import org.junit.Assert.*
import org.junit.Test

/** Bande d'état redessinée : extraction du vidage VHAL (assistant), décodage (appli), heure. */
class StatusBandLogicTest {
    /** Extrait réaliste du vidage (forme relevée le 08/12/2026) : bruit, doublons d'un second bus, flottants. */
    private val dump = """
        |Vehicle HAL State:
        |  Property 557843644: value 5
        |Latest messages:
        |  bus 0 (CAN ETH):
        |      UI_cellConnected: true
        |      UI_cellSignalBars: 5
        |      UI_cellNetworkTechnology: 7
        |      UI_wifiConnected: true
        |      UI_wifiActive: true
        |      UI_userName: Alice et un texte libre
        |      VCSEC_vehicleLockStatus: 5
        |      VCFRONT_tempAmbientFiltered: 2.000000
        |      UI_sentryModeState: 0
        |  bus 1:
        |      UI_cellSignalBars: 1
        |      VCSEC_vehicleLockStatus: 1
        |      VCFRONT_tempAmbientFiltered: 30.500000
        |""".trimMargin()

    @Test fun `extraction - liste blanche seule, premiere occurrence, ordre fixe`() {
        assertEquals("lock=5 temp=2.000000 wifi=true cell=true bars=5 sentry=0", StatusBandLogic.extract(dump))
    }

    @Test fun `extraction - nom absent = cle absente, valeur douteuse ecartee, vidage vide`() {
        val d = "      UI_wifiConnected: false\n      VCSEC_vehicleLockStatus: verrou ouvert ; rm -rf\n      UI_sentryModeState: 2\n"
        assertEquals("wifi=false sentry=2", StatusBandLogic.extract(d))
        assertEquals("", StatusBandLogic.extract(""))
        assertEquals("", StatusBandLogic.extract("UI_cellSignalBars 5\n: 3\n"))
    }

    @Test fun `decodage du releve reel`() {
        val s = StatusBandLogic.parse(StatusBandLogic.extract(dump))
        assertEquals(LockState.LOCKED, s.lock)
        assertEquals("2°C", StatusBandLogic.tempLabel(s.tempC))
        assertEquals(NetState(NetKind.WIFI, StatusBandLogic.WIFI_LEVELS), s.net)
        assertFalse(s.sentry)
    }

    @Test fun `reseau - Wi-Fi d'abord, sinon barres LTE bornees, sinon rien`() {
        assertEquals(NetState(NetKind.CELL, 3), StatusBandLogic.parse("wifi=false cell=true bars=3").net)
        assertEquals(NetState(NetKind.CELL, 5), StatusBandLogic.parse("cell=true bars=9").net)
        assertEquals(NetState(NetKind.CELL, 0), StatusBandLogic.parse("cell=true bars=-1").net)
        assertEquals(NetState(NetKind.CELL, 4), StatusBandLogic.parse("cell=true bars=4.000000").net)
        assertEquals(NetState(NetKind.CELL, 5), StatusBandLogic.parse("cell=true").net)   // barres inconnues : pleines
        assertNull(StatusBandLogic.parse("wifi=false cell=false bars=5").net)
        assertNull(StatusBandLogic.parse("bars=5").net)
        assertNull(StatusBandLogic.parse("wifi=peut-etre").net)
    }

    @Test fun `Sentinelle - non nulle = active (suppose), absente ou illisible = rien`() {
        assertTrue(StatusBandLogic.parse("sentry=1").sentry)
        assertTrue(StatusBandLogic.parse("sentry=3").sentry)
        assertFalse(StatusBandLogic.parse("sentry=0").sentry)
        assertFalse(StatusBandLogic.parse("sentry=x").sentry)
        assertFalse(StatusBandLogic.parse("lock=5").sentry)
    }

    @Test fun `cadenas - valeurs verrouillee et deverrouillee, le reste = rien`() {
        for (v in listOf(2, 5, 8, 10, 12, 15)) assertEquals("$v", LockState.LOCKED, StatusBandLogic.lock(v))
        for (v in listOf(1, 3, 4, 6, 7, 9, 11, 13, 14)) assertEquals("$v", LockState.UNLOCKED, StatusBandLogic.lock(v))
        for (v in listOf(null, 0, 16, 255, -1)) assertNull("$v", StatusBandLogic.lock(v))
        assertTrue(StatusBandLogic.LOCKED_VALUES.intersect(StatusBandLogic.UNLOCKED_VALUES).isEmpty())
        assertEquals((1..15).toSet(), StatusBandLogic.LOCKED_VALUES + StatusBandLogic.UNLOCKED_VALUES)
        assertEquals(LockState.UNLOCKED, StatusBandLogic.parse("lock=1.000000").lock)
        assertNull(StatusBandLogic.parse("lock=1.5").lock)
    }

    @Test fun `temperature - arrondie a l'unite, jamais -0, illisible ou absurde = rien`() {
        assertEquals("5°C", StatusBandLogic.tempLabel(5f))
        assertEquals("5°C", StatusBandLogic.tempLabel(4.5f))
        assertEquals("4°C", StatusBandLogic.tempLabel(4.49f))
        assertEquals("-3°C", StatusBandLogic.tempLabel(-2.6f))
        assertEquals("0°C", StatusBandLogic.tempLabel(-0.4f))
        for (v in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, -80f, 128f)) assertNull("$v", StatusBandLogic.tempLabel(v))
        assertNull(StatusBandLogic.parse("temp=999").tempC)
        assertNull(StatusBandLogic.parse("temp=nan").tempC)
    }

    @Test fun `reponse vide ou d'un assistant ancien = rien`() {
        for (r in listOf(null, "", "   ", "commande inconnue : STATUS_BAR")) assertEquals("$r", CarStatus.NONE, StatusBandLogic.parse(r))
    }

    @Test fun `releve perime - plus rien au bout de 15 s`() {
        val s = CarStatus(LockState.LOCKED, 3f)
        assertEquals(s, StatusBandLogic.shown(s, 1_000L, 1_000L + StatusBandLogic.STALE_MS))
        assertEquals(CarStatus.NONE, StatusBandLogic.shown(s, 1_000L, 1_001L + StatusBandLogic.STALE_MS))
        assertEquals(CarStatus.NONE, StatusBandLogic.shown(s, 0L, 5_000L))
    }

    @Test fun `heure - 24 h sur deux chiffres`() {
        assertEquals("14:31", StatusBandLogic.clock(14, 31))
        assertEquals("09:05", StatusBandLogic.clock(9, 5))
        assertEquals("00:00", StatusBandLogic.clock(0, 0))
    }
}
