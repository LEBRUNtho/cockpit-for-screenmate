package io.github.lebruntho.cockpit.audio

import org.junit.Assert.*
import org.junit.Test

class WebAudioTest {
    private val arp = """
        IP address       HW type     Flags       HW address            Mask     Device
        192.168.1.10     0x1         0x2         aa:bb:cc:dd:ee:ff     *        wlan0
        100.64.1.2       0x1         0x2         4c:fc:aa:01:02:03     *        swlan0
    """.trimIndent()

    @Test fun `client associe - entree ARP complete`() {
        assertTrue(WebAudio.arpHas(arp))
        assertFalse(WebAudio.arpHas(arp.replace("0x2         4c", "0x0         4c")))
        assertFalse(WebAudio.arpHas(arp.replace("4c:fc:aa:01:02:03", "00:00:00:00:00:00")))
        assertFalse(WebAudio.arpHas(arp, "100.64.1.3"))
    }

    @Test fun `adresses IPv4 de proc net tcp et tcp6`() {
        assertEquals("127.0.0.1", WebAudio.ipv4("0100007F"))
        assertEquals("100.64.1.2", WebAudio.ipv4("02014064"))
        assertEquals("100.64.1.2", WebAudio.ipv4("0000000000000000FFFF000002014064"))
        assertEquals("0.0.0.0", WebAudio.ipv4("00000000000000000000000000000000"))
        assertNull(WebAudio.ipv4("20010DB8000000000000000000000001"))
    }

    // 8888 = 0x22B8 ; 0A = écoute, 01 = établie.
    private val tcpEcoute = """
          sl  local_address rem_address   st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
           0: 00000000:22B8 00000000:0000 0A 00000000:00000000 00:00000000 00000000  1000        0 1234 1 0000000000000000 100 0 0 10 0
           1: 0100007F:13A5 0100007F:9C3E 01 00000000:00000000 00:00000000 00000000     0        0 5678 1 0000000000000000 20 4 30 10 -1
    """.trimIndent()
    private val tcp6Page = """
          sl  local_address                         remote_address                        st tx_queue rx_queue tr tm->when retrnsmt   uid  timeout inode
           0: 0000000000000000FFFF000001014064:22B8 0000000000000000FFFF000002014064:C350 01 00000000:00000000 00:00000000 00000000  1000        0 999 1 0000000000000000 20 4 30 10 -1
    """.trimIndent()

    @Test fun `serveur a l'ecoute, page pas encore ouverte`() {
        val s = WebAudio.parseTcp(tcpEcoute)
        assertTrue(WebAudio.listening(s)); assertFalse(WebAudio.pageConnected(s))
    }

    @Test fun `page ouverte - connexion etablie depuis la Tesla`() {
        val s = WebAudio.parseTcp(tcpEcoute + "\n" + tcp6Page)
        assertTrue(WebAudio.pageConnected(s))
    }

    @Test fun `connexion locale sur 8888 - pas la Tesla`() {
        val local = "   2: 0100007F:22B8 0100007F:9C3E 01 00000000:00000000 00:00000000 00000000 0 0 1 1 0 20 4 30 10 -1"
        assertFalse(WebAudio.pageConnected(WebAudio.parseTcp(tcpEcoute + "\n" + local)))
    }

    @Test fun `etat assemble, encode et relu`() {
        val st = WebAudio.state(apUp = true, arp = arp, tcp = tcpEcoute)
        assertEquals(WebAudio.State(ap = true, client = true, server = true, page = false), st)
        assertEquals(st, WebAudio.decode(WebAudio.encode(st)))
        assertEquals("ap=1 client=1 serveur=1 page=0", WebAudio.encode(st))
        // Point d'accès éteint : un reste ARP ne fait pas un client.
        assertFalse(WebAudio.state(apUp = false, arp = arp, tcp = "").client)
    }

    @Test fun `reponse illisible - inconnu`() {
        assertNull(WebAudio.decode(null)); assertNull(WebAudio.decode("ERR commande inconnue"))
        assertNull(WebAudio.decode("ap=1 client=1 serveur=1"))
    }

    @Test fun `etats simules du banc`() {
        assertFalse(WebAudio.emu("").inUse); assertFalse(WebAudio.emu("off").inUse)
        assertTrue(WebAudio.emu("ap").inUse); assertFalse(WebAudio.emu("client").page); assertTrue(WebAudio.emu("ok").page)
    }
}

class SoundHintTest {
    private val pasOuverte = WebAudio.emu("client")
    private val ouverte = WebAudio.emu("ok")

    @Test fun `media qui joue sans page - pastille apres deux releves`() {
        val h = SoundHint()
        assertFalse(h.update(pasOuverte, playing = true, btToTesla = false)); assertFalse(h.showing)
        assertTrue(h.update(pasOuverte, playing = true, btToTesla = false)); assertTrue(h.showing)
    }

    @Test fun `page reconnectee ou lecture arretee - disparait aussitot`() {
        val h = SoundHint(); repeat(2) { h.update(pasOuverte, true, false) }
        assertTrue(h.update(ouverte, true, false)); assertFalse(h.showing)
        repeat(2) { h.update(pasOuverte, true, false) }
        assertTrue(h.update(pasOuverte, false, false)); assertFalse(h.showing)
    }

    @Test fun `WEB Audio pas utilise, etat inconnu ou son en Bluetooth - rien`() {
        for (i in 0..3) {
            val h = SoundHint()
            repeat(3) { when (i) {
                0 -> h.update(WebAudio.OFF, true, false)
                1 -> h.update(null, true, false)
                2 -> h.update(pasOuverte, true, btToTesla = true)
                else -> h.update(pasOuverte, playing = false, btToTesla = false)
            } }
            assertFalse("cas $i", h.showing)
        }
    }

    @Test fun `un releve bon entre deux mauvais remet le compte a zero`() {
        val h = SoundHint()
        h.update(pasOuverte, true, false); h.update(ouverte, true, false); h.update(pasOuverte, true, false)
        assertFalse(h.showing)
    }

    @Test fun `sondage seulement si utile`() {
        assertTrue(SoundHint.shouldPoll(cockpitInFront = true, playing = false))
        assertTrue(SoundHint.shouldPoll(cockpitInFront = false, playing = true))
        assertFalse(SoundHint.shouldPoll(cockpitInFront = false, playing = false))
    }

    @Test fun `remise a zero`() {
        val h = SoundHint(); repeat(2) { h.update(pasOuverte, true, false) }
        assertTrue(h.reset()); assertFalse(h.reset())
    }
}
