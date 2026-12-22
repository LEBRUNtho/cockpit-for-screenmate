package io.github.lebruntho.cockpit.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioLogTest {
    // Forme réelle du relevé, valeurs inventées, lignes raccourcies.
    private val dump = """
    mServiceState={mVoiceRegState=0(IN_SERVICE), mDataRegState=0(IN_SERVICE), mChannelNumber=1300, duplexMode()=1, mCellBandwidths=[], mOperatorAlphaLong=Mobile, mOperatorAlphaShort=Mobile, isManualNetworkSelection=false(automatic), getRilVoiceRadioTechnology=14(LTE), getRilDataRadioTechnology=14(LTE), mCssIndicator=unsupported, isUsingCarrierAggregation=false, mArfcnRsrpBoost=0}
    mUserMobileDataState= true
    mSignalStrength=SignalStrength:{mCdma=CellSignalStrengthCdma: cdmaDbm=2147483647 level=0,mLte=CellSignalStrengthLte: rssi=-73 rsrp=-108 rsrq=-16 rssnr=-4 cqiTableIndex=2147483647 cqi=2147483647 ta=2147483647 level=3 parametersUseForLevel=0,mNr=CellSignalStrengthNr:{ csiRsrp = 2147483647 ssRsrp = 2147483647 ssRsrq = 2147483647 ssSinr = 2147483647 level = 0 },primary=CellSignalStrengthLte}
    mPhysicalChannelConfigs=[{mConnectionStatus=PrimaryServing,mCellBandwidthDownlinkKhz=2147483647,mNetworkType=LTE,mDownlinkChannelNumber=0,mPhysicalCellId=100,mBand=0,mDownlinkFrequency=0}]
""".trimIndent()

    @Test fun `releve reel du boitier`() {
        val r = RadioLog.parse(dump)
        assertEquals("Mobile", r.operator); assertEquals("LTE", r.type)
        assertEquals(1300, r.earfcn); assertEquals(100, r.pci)
        assertEquals(-108, r.rsrp); assertEquals(-16, r.rsrq); assertEquals(-4, r.snr)
        assertEquals(false, r.ca); assertEquals(1, r.carriers); assertTrue(r.carrierBands.isEmpty())
        assertEquals(3, RadioLog.band(r.earfcn)); assertEquals("faible", RadioLog.quality(r))
        assertEquals("Mobile LTE b3 earfcn=1300 pci=100 rsrp=-108 rsrq=-16 snr=-4 ca=0 porteuses=1 v=0.0 rx=12 tx=3 faible debit=-",
            RadioLog.line(r, "0.0", 12, 3))
        assertEquals("Mobile LTE b3 earfcn=1300 pci=100 rsrp=-108 rsrq=-16 snr=-4 ca=0 porteuses=1 v=? rx=? tx=? faible debit=3.9 rep=0.21 occupe=0",
            RadioLog.line(r, null, null, null, RadioLog.Test(3.94, 0.212, false)))
    }

    @Test fun `agregation et bandes des porteuses`() {
        val d = dump.replace("isUsingCarrierAggregation=false", "isUsingCarrierAggregation=true").replace("mChannelNumber=1300", "mChannelNumber=9360")
            .replace("mBand=0,mDownlinkFrequency=0}]", "mBand=28,mDownlinkFrequency=0},{mConnectionStatus=SecondaryServing,mPhysicalCellId=12,mBand=3}]")
        val r = RadioLog.parse(d)
        assertEquals(true, r.ca); assertEquals(2, r.carriers); assertEquals(listOf(28, 3), r.carrierBands)
        assertEquals(28, RadioLog.band(r.earfcn))
        assertTrue("ca=1 porteuses=2[28+3]" in RadioLog.line(r, "50", 1, 1))
    }

    @Test fun `dump vide ou inattendu - rien ne casse`() {
        val r = RadioLog.parse("")
        assertNull(r.operator); assertNull(r.rsrp); assertEquals(0, r.carriers)
        assertEquals("inconnue", RadioLog.quality(r))
        assertTrue(RadioLog.line(r, null, null, null).startsWith("? ? b? earfcn=? pci=?"))
    }

    @Test fun `bandes et qualite`() {
        assertEquals(1, RadioLog.band(300)); assertEquals(7, RadioLog.band(3000)); assertEquals(20, RadioLog.band(6300))
        assertEquals(0, RadioLog.band(50000)); assertEquals(0, RadioLog.band(null))
        fun q(rsrp: Int, snr: Int) = RadioLog.quality(RadioLog.Radio(null, null, null, null, rsrp, null, snr, null, 0, emptyList()))
        assertEquals("bonne", q(-90, 15)); assertEquals("moyenne", q(-100, 6)); assertEquals("faible", q(-100, -3)); assertEquals("faible", q(-118, 8))
    }

    @Test fun `octets des interfaces mobiles seulement`() {
        val t = """
Inter-|   Receive                                                |  Transmit
 face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
    lo:    1000      10    0    0    0     0          0         0     1000      10    0    0    0     0       0          0
rmnet_data2: 5000000   4000    0    0    0     0          0         0   300000    2000    0    0    0     0       0          0
rmnet_ipa0:      10       1    0    0    0     0          0         0       20       1    0    0    0     0       0          0
 wlan1: 9999999   9000    0    0    0     0          0         0  8888888    9000    0    0    0     0       0          0
"""
        assertEquals(5000010L to 300020L, RadioLog.mobileBytes(t))
    }

    @Test fun `mesure de debit`() {
        val t = RadioLog.parseTest("1000000 2.212000 0.212000", busy = false)   // 1 Mo en 2 s de transfert = 4 Mbit/s
        assertEquals(4.0, t.mbit!!, 0.01); assertEquals(0.212, t.firstByteS!!, 0.001)
        assertNull(RadioLog.parseTest("0 10.001 0.000", false).mbit)             // délai dépassé, rien reçu
        assertNull(RadioLog.parseTest("", false).mbit)
        assertEquals("debit=echec rep=? occupe=1", RadioLog.testField(RadioLog.parseTest("0 10.0 0.0", true)))
        // Cadence : 5 min à l'arrêt, 2 min en roulant, tout de suite au premier relevé.
        assertTrue(RadioLog.testDue(null, false))
        assertFalse(RadioLog.testDue(120_000, false)); assertTrue(RadioLog.testDue(120_000, true)); assertTrue(RadioLog.testDue(300_000, false))
        assertFalse(RadioLog.testDue(60_000, true))
    }

    @Test fun `resume pour les reglages`() {
        val l = "2026-01-01 12:02:30 Mobile LTE b3 earfcn=1300 pci=100 rsrp=-108 rsrq=-16 snr=-4 ca=0 porteuses=1 v=0.0 rx=12 tx=3 faible debit=-"
        val t = "2026-01-01 12:00:00 Mobile LTE b3 earfcn=1300 pci=100 rsrp=-108 rsrq=-16 snr=-4 ca=0 porteuses=1 v=0.0 rx=12 tx=3 faible debit=3.9 rep=0.21 occupe=0"
        assertEquals("Mobile LTE, bande 3, réception faible, dernier débit mesuré : 3.9 Mbit/s à 12:00 (rsrp -108, rsrq -16, snr -4, sans agrégation, reçu 12 kbit/s, émis 3 kbit/s à 12:02)",
            RadioLog.summary(l, t))
        assertTrue("pas encore de mesure" in RadioLog.summary(l, null))
        assertEquals("pas encore de relevé", RadioLog.summary(null))
    }
}
