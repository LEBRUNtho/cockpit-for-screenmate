package io.github.lebruntho.cockpit.media

import io.github.lebruntho.cockpit.helper.VideoIdLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeLinkTest {
    private val id = "aqz-KE-bpKQ"

    @Test fun `reprise 5 s avant la position`() {
        assertEquals("https://www.youtube.com/watch?v=$id&t=749s", ResumeLink.watchUrl(id, 754_000, 3_600_000))
        assertEquals("https://www.youtube.com/watch?v=$id&t=749s", ResumeLink.watchUrl(id, 754_900, null))   // durée inconnue : position seule
        assertTrue(MediaApi.youtubeLink(ResumeLink.watchUrl(id, 754_000, 3_600_000)))
    }

    @Test fun `debut de video, position inconnue ou nulle`() {
        assertEquals("https://www.youtube.com/watch?v=$id", ResumeLink.watchUrl(id, null, 3_600_000))
        assertEquals("https://www.youtube.com/watch?v=$id", ResumeLink.watchUrl(id, 0, 3_600_000))
        assertEquals("https://www.youtube.com/watch?v=$id", ResumeLink.watchUrl(id, 3_000, 3_600_000))   // jamais négatif
        assertEquals("https://www.youtube.com/watch?v=$id", ResumeLink.watchUrl(id, 5_999, 3_600_000))   // 0 s : pas de &t=
    }

    @Test fun `fin de video = reprise au debut`() {
        assertEquals("https://www.youtube.com/watch?v=$id", ResumeLink.watchUrl(id, 3_590_000, 3_600_000))
        assertEquals("https://www.youtube.com/watch?v=$id", ResumeLink.watchUrl(id, 3_585_000, 3_600_000))
        assertEquals("https://www.youtube.com/watch?v=$id&t=3579s", ResumeLink.watchUrl(id, 3_584_999, 3_600_000))
    }

    @Test fun `identifiant invalide`() {
        assertNull(ResumeLink.watchUrl(null, 60_000, null))
        assertNull(ResumeLink.watchUrl("court", 60_000, null))
        assertNull(ResumeLink.watchUrl("aqz-KE-bpKQ&x", 60_000, null))
        assertNull(ResumeLink.watchUrl("aqz KE bpKQ", 60_000, null))
    }

    @Test fun `recherche du titre, caracteres speciaux et accents`() {
        val u = ResumeLink.searchUrl("L'été & la « Révolution » #3 ? 100%", "AlterHis")!!
        assertEquals("https://www.youtube.com/results?search_query=L%27%C3%A9t%C3%A9+%26+la+%C2%AB+R%C3%A9volution+%C2%BB+%233+%3F+100%25+AlterHis", u)
        assertTrue(MediaApi.youtubeLink(u))
        assertEquals("https://www.youtube.com/results?search_query=Titre", ResumeLink.searchUrl(" Titre ", "  "))
        assertNull(ResumeLink.searchUrl("  ", "AlterHis"))
        assertNull(ResumeLink.searchUrl(null, "AlterHis"))
    }

    @Test fun `lien de reprise selon le point memorise`() {
        val key = "${MediaApi.YOUTUBE_PKG}|Titre"
        val p = ResumePoint(key, id, 754_000, 3_600_000, 0)
        assertEquals("https://www.youtube.com/watch?v=$id&t=749s", ResumeLink.resumeUrl(key, "Titre", "Chaîne", p))
        // Point d'un autre titre : jamais son identifiant, repli recherche.
        assertEquals("https://www.youtube.com/results?search_query=Autre+Cha%C3%AEne", ResumeLink.resumeUrl("${MediaApi.YOUTUBE_PKG}|Autre", "Autre", "Chaîne", p))
        // Carte d'avant la mise à jour (aucun point) ou point sans identifiant : recherche.
        assertEquals("https://www.youtube.com/results?search_query=Titre", ResumeLink.resumeUrl(key, "Titre", null, null))
        assertEquals("https://www.youtube.com/results?search_query=Titre", ResumeLink.resumeUrl(key, "Titre", null, p.copy(videoId = null)))
    }

    @Test fun `mention de reprise sur la carte`() {
        val key = "k"
        assertEquals("reprise à 12:29", ResumeLink.resumeLabel(ResumePoint(key, id, 754_000, 3_600_000, 0), key))
        assertEquals("reprise à 1:02:03", ResumeLink.resumeLabel(ResumePoint(key, null, 3_728_000, 7_200_000, 0), key))
        assertNull(ResumeLink.resumeLabel(ResumePoint(key, id, 754_000, null, 0), key))          // durée inconnue
        assertNull(ResumeLink.resumeLabel(ResumePoint(key, id, 3_595_000, 3_600_000, 0), key))   // finie
        assertNull(ResumeLink.resumeLabel(ResumePoint(key, id, 2_000, 3_600_000, 0), key))       // au début
        assertNull(ResumeLink.resumeLabel(ResumePoint("autre", id, 754_000, 3_600_000, 0), key))
        assertNull(ResumeLink.resumeLabel(null, key))
    }

    @Test fun `reponse YT_ID lue cote appli`() {
        val now = 1_000_000L
        assertEquals(id to 997_500L, ResumeLink.parseYtId(VideoIdLog.reply(VideoIdLog.Seen(id, 997_500L), now), now))
        assertNull(ResumeLink.parseYtId("id=null", now))
        assertNull(ResumeLink.parseYtId(null, now))
        assertNull(ResumeLink.parseYtId("id=court age_ms=3", now))
        assertNull(ResumeLink.parseYtId("id=$id", now))
        assertNull(ResumeLink.parseYtId("id=$id age_ms=-4", now))
    }

    @Test fun `association identifiant et titre`() {
        val t = 10_000_000L
        // Ligne vue 1 s avant le titre : retenue.
        assertTrue(ResumeLink.acceptId(id, t - 1_000, t, null, null))
        // Juste après : retenue ; trop tard ou trop vieille : non.
        assertTrue(ResumeLink.acceptId(id, t + 2_000, t, null, null))
        assertFalse(ResumeLink.acceptId(id, t + 7_000, t, null, null))
        assertFalse(ResumeLink.acceptId(id, t - 31_000, t, null, null))
        // Même identifiant que le média précédent : non.
        assertFalse(ResumeLink.acceptId(id, t - 1_000, t, id, null))
        // Vue AVANT l'apparition du titre précédent (c'était la sienne) : non.
        assertFalse(ResumeLink.acceptId(id, t - 5_000, t, "autre-video", t - 4_000))
        assertFalse(ResumeLink.acceptId("invalide", t, t, null, null))
        assertFalse(ResumeLink.acceptId(id, null, t, null, null))
    }

    @Test fun `suivi du media courant`() {
        val m = IdMatcher()
        val a = "aaaaaaaaaaa"; val b = "bbbbbbbbbbb"
        assertTrue(m.media("yt|A", 100_000))
        assertTrue(m.offer("yt|A", a, 99_000)); assertEquals(a, m.id)
        assertFalse(m.offer("yt|A", b, 99_500))            // déjà connu : inchangé
        assertFalse(m.media("yt|A", 120_000))              // même titre
        assertFalse(m.media(null, 130_000))                 // plus de session : rien ne change
        assertEquals("yt|A", m.key)
        // B : sa ligne est perdue ; YT_ID renvoie encore celle de A → refusée.
        assertTrue(m.media("yt|B", 200_000)); assertNull(m.id)
        assertFalse(m.offer("yt|B", a, 99_000))
        assertFalse(m.offer("yt|B", a, 199_000))
        // C : sa propre ligne.
        assertTrue(m.media("yt|C", 300_000))
        assertFalse(m.offer("yt|autre", b, 299_000))       // réponse pour un ancien titre : ignorée
        assertTrue(m.offer("yt|C", b, 299_000)); assertEquals(b, m.id)
        // Identifiant déjà mémorisé pour ce titre (Cockpit relancé) : repris.
        val n = IdMatcher()
        assertTrue(n.media("yt|C", 400_000, b)); assertEquals(b, n.id)
        val o = IdMatcher(); o.media("yt|C", 400_000, "pas valide"); assertNull(o.id)
    }
}
