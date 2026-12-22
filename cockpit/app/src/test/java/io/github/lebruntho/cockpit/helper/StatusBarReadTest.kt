package io.github.lebruntho.cockpit.helper

import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** STATUS_BAR côté assistant : vidage borné dans le temps et jamais plus d'un toutes les 2 s. */
class StatusBarReadTest {
    private val release = CountDownLatch(1)
    @After fun free() = release.countDown()
    private var now = 10_000L
    private var dumps = 0

    @Test fun `un vidage au plus toutes les 2 s, reponse resservie entre-temps`() {
        val r = StatusBarRead(500, 2000, { dumps++; "      UI_sentryModeState: $dumps\n" }, { now })
        assertEquals("sentry=1", r.read())
        now += 1000
        assertEquals("sentry=1", r.read())
        assertEquals(1, dumps)
        now += 1000
        assertEquals("sentry=2", r.read())
        assertEquals(2, dumps)
    }

    @Test fun `vidage cale - echec en moins d'une seconde, puis echec immediat`() {
        val warned = ArrayList<String>()
        val r = StatusBarRead(150, 2000, { release.await(10, TimeUnit.SECONDS); "" }, { now }) { w, _ -> warned += w }
        val t0 = System.nanoTime()
        try { r.read(); fail() } catch (e: TimeoutException) { }
        assertTrue((System.nanoTime() - t0) / 1_000_000 < 1000)
        now += 5000
        try { r.read(); fail() } catch (e: TimeoutException) { }
        assertEquals(2, warned.size)
    }

    @Test fun `vidage en erreur - exception, rien de memorise`() {
        var fail = true
        val r = StatusBarRead(500, 2000, { check(!fail) { "dumpsys en échec" }; "      UI_wifiConnected: true\n" }, { now })
        try { r.read(); fail() } catch (e: IllegalStateException) { }
        fail = false
        assertEquals("wifi=true", r.read())
    }
}
