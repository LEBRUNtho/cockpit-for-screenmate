package io.github.lebruntho.cockpit.media

import io.github.lebruntho.cockpit.media.MediaApi.Route
import org.junit.Assert.*
import org.junit.Test

class MediaApiTest {
    @Test fun `routes de la liste`() {
        assertEquals(Route.LireEtat(null), MediaApi.route("GET", "/etat"))
        assertEquals(Route.LireEtat(12), MediaApi.route("GET", "/etat?depuis=12"))
        assertEquals(Route.Pochette, MediaApi.route("GET", "/pochette"))
        assertEquals(Route.Inconnue, MediaApi.route("POST", "/journal"))
        assertEquals(Route.Inconnue, MediaApi.route("GET", "/journal"))
        for (k in listOf("lecture", "pause", "basculer", "suivant", "precedent")) assertEquals(Route.Commande(k), MediaApi.route("POST", "/commande/$k"))
        assertEquals(Route.Commande("avancer", 10), MediaApi.route("POST", "/commande/avancer"))
        assertEquals(Route.Commande("reculer", 30), MediaApi.route("POST", "/commande/reculer?s=30"))
        assertEquals(Route.Commande("aller", 61000), MediaApi.route("POST", "/commande/aller?ms=61000"))
        assertEquals(Route.Ouvrir, MediaApi.route("POST", "/ouvrir"))
    }

    @Test fun `tout le reste est inconnu`() {
        for ((m, t) in listOf("GET" to "/", "GET" to "/etat/", "GET" to "/commande/pause", "POST" to "/etat", "POST" to "/commande/volume",
            "GET" to "/../etc/passwd", "GET" to "/pochette.jpg", "DELETE" to "/etat", "POST" to "/commande/", "GET" to "/ouvrir", "PUT" to "/ouvrir"))
            assertEquals("$m $t", Route.Inconnue, MediaApi.route(m, t))
    }

    @Test fun `parametres faux refuses`() {
        assertTrue(MediaApi.route("POST", "/commande/aller") is Route.Refus)
        assertTrue(MediaApi.route("POST", "/commande/aller?ms=-4") is Route.Refus)
        assertTrue(MediaApi.route("POST", "/commande/avancer?s=abc") is Route.Refus)
        assertTrue(MediaApi.route("POST", "/commande/avancer?s=999999") is Route.Refus)
        assertTrue(MediaApi.route("GET", "/etat?depuis=x") is Route.Refus)
    }

    @Test fun `json de l'etat`() {
        val e = MediaApi.Etat(lecture = true, titre = "Le \"titre\"\n2", artiste = null, appli = "YouTube", dureeMs = 100_000, positionMs = 10_000,
            positionAt = 1_000, vitesse = 1f, pochette = "a1b2c3d4", peutSuivant = true, peutDeplacer = true)
        assertEquals("{\"version\":7,\"lecture\":true,\"titre\":\"Le \\\"titre\\\"\\n2\",\"artiste\":null,\"appli\":\"YouTube\",\"duree_ms\":100000," +
            "\"position_ms\":12000,\"position_a_ms\":1700000000000,\"vitesse\":1.00,\"pochette\":\"a1b2c3d4\"," +
            "\"peut\":{\"suivant\":true,\"precedent\":false,\"deplacer\":true}}", MediaApi.json(7, e, now = 3_000, wall = 1_700_000_000_000))
        assertEquals("{\"version\":0,\"lecture\":false,\"titre\":null,\"artiste\":null,\"appli\":null,\"duree_ms\":null,\"position_ms\":null," +
            "\"position_a_ms\":5,\"vitesse\":1.00,\"pochette\":null,\"peut\":{\"suivant\":false,\"precedent\":false,\"deplacer\":false}}",
            MediaApi.json(0, MediaApi.Etat(), 0, 5))
    }

    @Test fun `position extrapolee et bornee`() {
        val e = MediaApi.Etat(lecture = true, dureeMs = 20_000, positionMs = 15_000, positionAt = 0, vitesse = 2f)
        assertEquals(17_000L, e.positionA(1_000))
        assertEquals(20_000L, e.positionA(60_000))
        assertEquals(15_000L, e.copy(lecture = false).positionA(60_000))
    }

    @Test fun `version - ce qui la fait monter`() {
        val a = MediaApi.Etat(lecture = true, titre = "A", positionMs = 10_000, positionAt = 0)
        assertFalse(MediaApi.changed(a, a.copy(positionMs = 15_000, positionAt = 5_000)))          // la lecture avance normalement
        assertFalse(MediaApi.changed(a, a.copy(positionMs = 15_900, positionAt = 5_000)))          // petite dérive
        assertTrue(MediaApi.changed(a, a.copy(positionMs = 25_000, positionAt = 5_000)))           // saut de 10 s
        assertTrue(MediaApi.changed(a, a.copy(positionMs = 0, positionAt = 5_000)))                // retour au début
        assertTrue(MediaApi.changed(a, a.copy(lecture = false)))
        assertTrue(MediaApi.changed(a, a.copy(titre = "B")))
        assertTrue(MediaApi.changed(a, a.copy(pochette = "x")))
    }

    @Test fun `cible des deplacements`() {
        assertEquals(40_000L, MediaApi.target("avancer", 10, 30_000, 100_000))
        assertEquals(100_000L, MediaApi.target("avancer", 10, 95_000, 100_000))
        assertEquals(0L, MediaApi.target("reculer", 10, 4_000, 100_000))
        assertEquals(61_000L, MediaApi.target("aller", 61_000, 4_000, null))
    }

    @Test fun `liens YouTube acceptes`() {
        for (u in listOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ?t=42", "https://m.youtube.com/watch?v=a",
            "https://music.youtube.com/watch?v=a&list=b", "https://youtube.com/shorts/abc", "https://WWW.YouTube.com/watch?v=a", "https://youtu.be:443/x"))
            assertTrue(u, MediaApi.youtubeLink(u))
    }

    @Test fun `liens refuses`() {
        for (u in listOf(null, "", "http://www.youtube.com/watch?v=a", "https://youtube.com.evil.fr/watch", "https://evil.fr/?u=https://www.youtube.com/",
            "https://www.youtube.com@evil.fr/x", "https://user:mdp@www.youtube.com/x", "https://www.youtube.com:8443/x", "https://notyoutube.com/x",
            "https://xyoutu.be/x", "https://gaming.youtube.com/x", "intent://www.youtube.com/#Intent;end", "javascript:alert(1)", "file:///sdcard/x",
            "https://www.youtube.com/watch?v=a b", "https://www.youtube.com/\nwatch", "https:www.youtube.com/x", "//www.youtube.com/x",
            "https://www.youtube.com./x", "https://www.youtube.com\\@evil.fr/x", "https://[::1]/x", "vnd.youtube:abc", "https://" + "a".repeat(3000)))
            assertFalse("$u", MediaApi.youtubeLink(u))
    }

    @Test fun `corps de ouvrir`() {
        assertEquals("https://youtu.be/x", MediaApi.jsonUrl("""{"url":"https://youtu.be/x"}"""))
        assertEquals("https://youtu.be/x", MediaApi.jsonUrl(""" { "autre" : "1" , "url" : "https:\/\/youtu.be\/x" } """))
        assertEquals("a\"b", MediaApi.jsonUrl("""{"url":"a\"b"}"""))
        for (b in listOf("", "[]", "{}x", """{"url":3}""", """{"url":"x"""", """{"url":"x"} {""", """{"url":{"a":"b"}}""", "\"url\""))
            assertNull(b, MediaApi.jsonUrl(b).takeIf { b != "{}x" } ?: MediaApi.jsonUrl(b))
        assertNull(MediaApi.jsonUrl("""{"lien":"x"}"""))
    }

    @Test fun `interfaces - jamais la SIM`() {
        for (n in listOf("wlan1", "wlan0", "tun0", "tun1", "lo")) assertTrue(n, MediaApi.ifaceAllowed(n))
        for (n in listOf("rmnet_data1", "rmnet0", "ccmni0", "eth0", "usb0", "dummy0", null)) assertFalse("$n", MediaApi.ifaceAllowed(n))
    }

    @Test fun `en-tete HTTP`() {
        assertEquals(MediaApi.Request("GET", "/etat?depuis=3", 0), MediaApi.parseHead("GET /etat?depuis=3 HTTP/1.1\r\nHost: x"))
        assertEquals(MediaApi.Request("POST", "/ouvrir", 42), MediaApi.parseHead("POST /ouvrir HTTP/1.1\r\nContent-Length: 42\r\nHost: x"))
        assertEquals("ABCDE-FGH23", MediaApi.parseHead("GET /etat HTTP/1.1\r\nX-Cockpit-Code: ABCDE-FGH23")?.code)
        assertNull(MediaApi.parseHead("GET http://x/etat HTTP/1.1"))
        assertNull(MediaApi.parseHead("GET /etat"))
        assertNull(MediaApi.parseHead("POST /ouvrir HTTP/1.1\r\nTransfer-Encoding: chunked"))
        assertNull(MediaApi.parseHead("POST /ouvrir HTTP/1.1\r\nContent-Length: -1"))
    }
}
