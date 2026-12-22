package io.github.lebruntho.cockpit.helper

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TouchLineTest {
    private fun parse(s: String) = TouchLine.parse(s.split(' '))
    private fun bad(s: String) { try { parse(s); fail("aurait dû être refusé : $s") } catch (_: IllegalArgumentException) {} }

    @Test fun `format U avec eventTime`() {
        val e = parse("U 2 0 1000 1016 2 0 10.5 20.0 3 300.0 400.5")
        assertEquals(2, e.action); assertEquals(0, e.index)
        assertEquals(1000L, e.downTime); assertEquals(1016L, e.eventTime)
        assertEquals(2, e.count)
        assertArrayEquals(intArrayOf(0, 3), e.ids)
        assertEquals(10.5f, e.xs[0], 0f); assertEquals(400.5f, e.ys[1], 0f)
    }

    @Test fun `ancien format T sans eventTime`() {
        val e = parse("T 0 0 1000 1 0 5.0 6.0")
        assertNull(e.eventTime); assertEquals(0, e.action); assertEquals(1, e.count)
    }

    @Test fun `actions permises 0 1 2 3 5 6 - jamais 4`() {
        for (a in listOf(0, 1, 2, 3)) parse("U $a 0 1 2 1 0 1.0 1.0")
        parse("U 5 1 1 2 2 0 1.0 1.0 1 2.0 2.0"); parse("U 6 1 1 2 2 0 1.0 1.0 1 2.0 2.0")
        bad("U 4 0 1 2 1 0 1.0 1.0"); bad("U 7 0 1 2 1 0 1.0 1.0"); bad("U -1 0 1 2 1 0 1.0 1.0")
    }

    @Test fun `index strictement inferieur au nombre de pointeurs`() {
        bad("U 5 2 1 2 2 0 1.0 1.0 1 2.0 2.0")
        bad("U 6 -1 1 2 2 0 1.0 1.0 1 2.0 2.0")
        bad("U 2 1 1 2 2 0 1.0 1.0 1 2.0 2.0")      // index sans objet hors POINTER_DOWN / POINTER_UP
    }

    @Test fun `lignes malformees refusees`() {
        bad("U 2 0 1 2 0")                           // n = 0
        bad("U 2 0 1 2 11" + " 0 1.0 1.0".repeat(11))
        bad("U 2 0 1 2 2 0 1.0 1.0")                 // pointeur manquant
        bad("U 2 0 1 2 1 0 1.0 1.0 9")               // reste en trop
        bad("U 2 0 1 2 2 0 1.0 1.0 0 2.0 2.0")       // identifiant en double
        bad("U 2 0 1 2 1 32 1.0 1.0")
        bad("U 2 0 1 2 1 0 NaN 1.0"); bad("U 2 0 1 2 1 0 1.0 Infinity"); bad("U 2 0 1 2 1 0 1e9 1.0")
        bad("U 2 0 5 4 1 0 1.0 1.0")                 // eventTime avant downTime
        bad("X 2 0 1 2 1 0 1.0 1.0"); bad("U 2 0 1")
    }
}

class PeerUidTest {
    private val tcp6 = """
  sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 0000000000000000FFFF00000100007F:B9FA 00000000000000000000000000000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 81234 1 0000000000000000 100 0 0 10 0
   1: 0000000000000000FFFF00000100007F:B9FA 0000000000000000FFFF00000100007F:D431 01 00000000:00000000 00:00000000 00000000     0        0 81240 1 0000000000000000 20 4 30 10 -1
   2: 0000000000000000FFFF00000100007F:D431 0000000000000000FFFF00000100007F:B9FA 01 00000000:00000000 00:00000000 00000000 1010123        0 81239 1 0000000000000000 20 4 30 10 -1
   3: 0000000000000000FFFF00008932A8C0:D431 0000000000000000FFFF00000100007F:B9FA 01 00000000:00000000 00:00000000 00000000 1010999        0 81250 1 0000000000000000 20 4 30 10 -1
""".trimIndent()
    private val tcp4 = """
  sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
   0: 00000000:15B3 00000000:0000 0A 00000000:00000000 00:00000000 00000000     0        0 5120 1 0000000000000000 100 0 0 10 0
   1: 0100007F:C001 0100007F:B9FA 01 00000000:00000000 00:00000000 00000000  2000        0 5177 1 0000000000000000 20 4 30 10 -1
""".trimIndent()

    @Test fun `socket double pile dans tcp6`() {
        // Port du serveur 47610 = 0xB9FA ; port du client 54321 = 0xD431.
        assertEquals(1010123, PeerUid.parse(tcp6, 54321, 47610))
    }

    @Test fun `socket IPv4 dans tcp`() { assertEquals(2000, PeerUid.parse(tcp4, 0xC001, 47610)) }

    @Test fun `introuvable ou illisible - null`() {
        assertNull(PeerUid.parse(tcp6, 54322, 47610))
        assertNull(PeerUid.parse(tcp6, 54321, 47611))
        assertNull(PeerUid.parse("", 54321, 47610))
        assertNull(PeerUid.parse("n'importe quoi\n: : :\n", 54321, 47610))
    }
}

class HelperLogTest {
    @Test fun `ecriture concurrente sans ligne melangee, fichier plafonne et rotation`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "cockpit-log-${System.nanoTime()}").apply { mkdirs() }
        val f = File(dir, "helper.log")
        try {
            HelperLog.maxBytes = 20_000
            HelperLog.open(f.path)
            val threads = List(8) { n -> Thread { repeat(500) { HelperLog.log("fil $n message $it " + "x".repeat(40)) } } }
            threads.forEach { it.start() }; threads.forEach { it.join() }
            HelperLog.close()
            val old = File(f.path + ".1")
            assertTrue("rotation faite", old.exists())
            assertTrue(f.length() <= 20_000); assertTrue(old.length() <= 20_000)
            val re = Regex("""\d\d/\d\d \d\d:\d\d:\d\d\.\d{3} \[.+] fil \d message \d+ x{40}""")
            for (l in f.readLines() + old.readLines()) assertTrue("ligne entière : $l", re.matches(l))
        } finally {
            HelperLog.close(); HelperLog.maxBytes = 1_000_000
            dir.deleteRecursively()
        }
    }
}

class HeadsUpTest {
    @Test fun normalizeSettingsOutput() {
        assertEquals("1", HeadsUp.normalize("1\n"))
        assertEquals("0", HeadsUp.normalize(" 0 "))
        assertEquals("null", HeadsUp.normalize("null\n"))
        assertEquals("null", HeadsUp.normalize(""))
        assertEquals("null", HeadsUp.normalize("1; rm -rf /"))     // jamais recopié tel quel dans une commande
    }

    @Test fun restoreCommand() {
        assertEquals(listOf("settings", "put", "global", "heads_up_notifications_enabled", "1"), HeadsUp.restoreArgv("1"))
        assertEquals(listOf("settings", "put", "global", "heads_up_notifications_enabled", "0"), HeadsUp.restoreArgv("0\n"))
        // Clé absente à l'origine : on la supprime (Android reprend sa valeur par défaut, bandeaux actifs).
        assertEquals(listOf("settings", "delete", "global", "heads_up_notifications_enabled"), HeadsUp.restoreArgv("null"))
        assertEquals(listOf("settings", "delete", "global", "heads_up_notifications_enabled"), HeadsUp.restoreArgv("bidon"))
    }
}
