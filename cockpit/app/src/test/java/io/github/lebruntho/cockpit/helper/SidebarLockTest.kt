package io.github.lebruntho.cockpit.helper

import org.junit.Assert.*
import org.junit.Test

class SidebarLockTest {
    /** Faux réglage : valeur partagée entre la lecture directe et la commande settings. */
    private class Fake(var value: String = "0") {
        val calls = ArrayList<String>()
        val settings: (Array<String>) -> Shell.Result = { a ->
            calls += a.joinToString(" ")
            if (a[0] == "put") value = a[3]
            Shell.Result(0, if (a[0] == "get") "$value\n" else "")
        }
    }

    @Test fun `commande settings seule - comme avant`() {
        val log = ArrayList<String>(); val f = Fake()
        val s = SidebarLock({ log += it }, read = null, settings = f.settings)
        s.enforce()
        assertEquals(listOf("get global screenmate_sidebar_visible"), f.calls); assertTrue(log.isEmpty())
        f.value = "1"
        s.enforce()
        assertEquals("put global screenmate_sidebar_visible 0", f.calls.last()); assertEquals("0", f.value); assertEquals(1, log.size)
        f.value = "null"                                     // clé absente : ramenée à 0 aussi
        s.enforce()
        assertEquals("0", f.value)
        assertFalse(SidebarLock.needsReset(" 0\n"))
    }

    @Test fun `lecture directe - aucun processus tant que la barre reste masquee`() {
        val log = ArrayList<String>(); val f = Fake()
        val s = SidebarLock({ log += it }, read = { f.value }, settings = f.settings)
        repeat(10) { s.enforce() }
        assertTrue(f.calls.isEmpty()); assertTrue(log.isEmpty()); assertTrue(s.direct)
        // Barre réaffichée : confirmée par la commande, puis remise à 0.
        f.value = "1"
        s.enforce()
        assertEquals(listOf("get global screenmate_sidebar_visible", "put global screenmate_sidebar_visible 0"), f.calls)
        assertEquals("0", f.value); assertEquals(1, log.size); assertTrue(s.direct)
        // Clé absente (lecture directe null) : ramenée à 0 aussi.
        f.value = "null"; f.calls.clear()
        val t = SidebarLock({ log += it }, read = { if (f.value == "null") null else f.value }, settings = f.settings)
        t.enforce(); assertEquals("0", f.value)
    }

    @Test fun `lecture directe en echec ou contredite - abandonnee pour de bon`() {
        val log = ArrayList<String>(); val f = Fake("1")
        val s = SidebarLock({ log += it }, read = { throw SecurityException("refusé") }, settings = f.settings)
        s.enforce()
        assertFalse(s.direct); assertEquals("0", f.value)
        // Lecture directe qui ment (« 1 » alors que la vraie valeur est 0) : abandonnée, rien n'est écrit.
        val g = Fake("0"); val log2 = ArrayList<String>()
        val t = SidebarLock({ log2 += it }, read = { "1" }, settings = g.settings)
        t.enforce()
        assertFalse(t.direct); assertEquals(listOf("get global screenmate_sidebar_visible"), g.calls); assertEquals("0", g.value)
        t.enforce(); assertEquals(2, g.calls.size)           // désormais par la commande seule
    }
}
