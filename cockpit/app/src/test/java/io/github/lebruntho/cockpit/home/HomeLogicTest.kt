package io.github.lebruntho.cockpit.home

import org.junit.Assert.*
import org.junit.Test

class RecentAppsTest {
    @Test fun `la plus recente en tete, sans doublon`() {
        val r = RecentApps()
        r.touch("yt"); r.touch("msg"); r.touch("yt")
        assertEquals(listOf("yt", "msg"), r.items)
    }

    @Test fun `cinq au plus, la plus ancienne sort`() {
        val r = RecentApps()
        listOf("a", "b", "c", "d", "e", "f").forEach { r.touch(it) }
        assertEquals(listOf("f", "e", "d", "c", "b"), r.items)
    }

    @Test fun `deja en tete - rien ne change`() {
        val r = RecentApps()
        assertTrue(r.touch("a"))
        assertFalse(r.touch("a"))
    }

    @Test fun `exclues et vides ignorees`() {
        val r = RecentApps()
        assertFalse(r.touch("com.android.settings"))
        assertFalse(r.touch(null)); assertFalse(r.touch(" "))
        assertTrue(r.items.isEmpty())
    }

    @Test fun `appli fermee retiree`() {
        val r = RecentApps()
        r.touch("a"); r.touch("b")
        assertTrue(r.remove("a")); assertFalse(r.remove("a"))
        assertEquals(listOf("b"), r.items)
    }

    @Test fun `enregistrement et relecture gardent l'ordre`() {
        val r = RecentApps()
        r.touch("a"); r.touch("b"); r.touch("c")
        assertEquals(listOf("c", "b", "a"), RecentApps.decode(r.encode()).items)
        assertTrue(RecentApps.decode(null).items.isEmpty())
        assertEquals(listOf("x"), RecentApps.decode(" x ,, ").items)
    }

    @Test fun `retain enleve les applis desinstallees`() {
        val r = RecentApps.decode("a,b,c")
        assertTrue(r.retain { it != "b" })
        assertEquals(listOf("a", "c"), r.items)
    }
}

class UnreadCounterTest {
    @Test fun `compte par appli et total`() {
        val u = UnreadCounter()
        u.posted("k1", "msg"); u.posted("k2", "msg"); u.posted("k3", "gmail")
        assertEquals(2, u.count("msg")); assertEquals(1, u.count("gmail")); assertEquals(3, u.total)
    }

    @Test fun `mise a jour de la meme notification - pas de double compte`() {
        val u = UnreadCounter()
        assertTrue(u.posted("k1", "msg"))
        assertFalse(u.posted("k1", "msg"))
        assertEquals(1, u.total)
    }

    @Test fun `notification retiree - compteur baisse`() {
        val u = UnreadCounter()
        u.posted("k1", "msg"); u.posted("k2", "msg")
        assertTrue(u.removed("k1")); assertFalse(u.removed("inconnue"))
        assertEquals(1, u.count("msg"))
    }

    @Test fun `tuile a plusieurs paquets`() {
        val u = UnreadCounter()
        u.posted("k1", "yt-officiel"); u.posted("k2", "revanced")
        assertEquals(2, u.countAny(listOf("revanced", "yt-officiel")))
    }

    @Test fun `texte de la pastille`() {
        assertNull(UnreadCounter.badgeText(0))
        assertEquals("3", UnreadCounter.badgeText(3))
        assertEquals("9", UnreadCounter.badgeText(9))
        assertEquals("9+", UnreadCounter.badgeText(10))
    }
}

class ResumePickTest {
    private val all: (String) -> Boolean = { true }

    @Test fun `session en lecture prioritaire`() {
        val c = ResumePick.pick(listOf(
            MediaCandidate("music", "Chanson", "Artiste", playing = false, paused = true, updatedAt = 99),
            MediaCandidate("yt", "Podcast", "Chaîne", playing = true, paused = false, updatedAt = 1),
        ), null, all)!!
        assertEquals("yt", c.pkg); assertTrue(c.playing); assertTrue(c.live)
    }

    @Test fun `sinon la pause la plus recente`() {
        val c = ResumePick.pick(listOf(
            MediaCandidate("a", "Ancien", null, playing = false, paused = true, updatedAt = 5),
            MediaCandidate("b", "Récent", null, playing = false, paused = true, updatedAt = 50),
        ), null, all)!!
        assertEquals("b", c.pkg); assertFalse(c.playing)
    }

    @Test fun `CarPlay et sans titre ignores`() {
        assertNull(ResumePick.pick(listOf(
            MediaCandidate("co.screenmate.carplay", "Boutons", null, playing = true, paused = false),
            MediaCandidate("yt", "  ", null, playing = true, paused = false),
            MediaCandidate("x", "Arrêté", null, playing = false, paused = false),
        ), null, all))
    }

    @Test fun `sans session - dernier media memorise si l'appli est installee`() {
        val mem = ResumeCard("yt", "Podcast", "Chaîne", playing = true, live = true)
        val c = ResumePick.pick(emptyList(), mem, all)!!
        assertFalse(c.live); assertFalse(c.playing); assertEquals("Podcast", c.title)
        assertNull(ResumePick.pick(emptyList(), mem, { false }))
    }

    @Test fun `rien de lisible - pas de carte`() {
        assertNull(ResumePick.pick(emptyList(), null, all))
    }
}

class HomePinsTest {
    @Test fun `defaut - six applis, YouTube puis CarPlay, sans Waze`() {
        val p = HomePins.decode(null)
        assertEquals(6, p.size)
        assertEquals(HomePins.YOUTUBE, p.first()); assertEquals("co.screenmate.carplay", p[1]); assertEquals("com.google.android.gm", p.last())
        assertFalse(HomePins.contains(p, "com.waze"))
        assertTrue(HomePins.contains(p, "com.google.android.youtube"))
        assertTrue(HomePins.contains(p, "app.revanced.android.youtube"))
    }

    @Test fun `retirer puis ajouter`() {
        val p = HomePins.toggle(HomePins.DEFAULT, "org.jellyfin.mobile")!!
        assertFalse(HomePins.contains(p, "dev.jdtech.jellyfin"))
        val q = HomePins.toggle(p, "com.spotify.music")!!
        assertEquals("com.spotify.music", q.last())
    }

    @Test fun `menu d'appli - retirer, ajouter, ou remplacer quand l'accueil est plein`() {
        assertEquals(HomePins.Offer.REMOVE, HomePins.offer(HomePins.DEFAULT, "org.jellyfin.mobile"))
        assertEquals(HomePins.Offer.ADD, HomePins.offer(HomePins.DEFAULT, "com.spotify.music"))
        val plein = HomePins.toggle(HomePins.DEFAULT, "com.spotify.music")!!
        assertEquals(HomePins.Offer.REPLACE, HomePins.offer(plein, "com.waze"))
        assertEquals(HomePins.Offer.REMOVE, HomePins.offer(plein, "com.spotify.music"))   // déjà là : on peut la retirer
    }

    @Test fun `remplacer - meme position, le reste ne bouge pas`() {
        val plein = HomePins.toggle(HomePins.DEFAULT, "com.spotify.music")!!
        val r = HomePins.replace(plein, HomePins.JELLYFIN, "com.waze")
        assertEquals(HomePins.MAX, r.size)
        assertEquals(plein.indexOf(HomePins.JELLYFIN), r.indexOf("com.waze"))
        assertFalse(HomePins.contains(r, "org.jellyfin.mobile"))
        assertEquals(plein.filter { it != HomePins.JELLYFIN }, r.filter { it != "com.waze" })
        assertEquals(r, HomePins.decode(HomePins.encode(r)))
    }

    @Test fun `remplacer - rien ne change si la tuile n'existe pas ou si l'appli est deja la`() {
        val plein = HomePins.toggle(HomePins.DEFAULT, "com.spotify.music")!!
        assertEquals(plein, HomePins.replace(plein, "inconnue", "com.waze"))
        assertEquals(plein, HomePins.replace(plein, HomePins.JELLYFIN, "com.spotify.music"))
        assertEquals(plein, HomePins.replace(plein, HomePins.JELLYFIN, "dev.jdtech.jellyfin"))
        assertEquals(plein, HomePins.replace(plein, HomePins.JELLYFIN, " "))
    }

    @Test fun `accueil plein - refus`() {
        val plein = HomePins.toggle(HomePins.DEFAULT, "com.spotify.music")!!
        assertEquals(HomePins.MAX, plein.size)
        assertNull(HomePins.toggle(plein, "nouvelle"))
        assertNotNull(HomePins.toggle(plein, "com.spotify.music"))
    }

    @Test fun `enregistrement`() {
        assertEquals(emptyList<String>(), HomePins.decode(""))
        val p = listOf("a|b", "c")
        assertEquals(p, HomePins.decode(HomePins.encode(p)))
    }
}

class HiddenAppsTest {
    @Test fun `par defaut - telephone, contacts, fichiers, reglages masques, Tailscale visible`() {
        val h = HiddenApps.current(null, emptySet())
        listOf("com.android.dialer", "com.android.contacts", "com.android.documentsui", "com.android.settings",
            "co.screenmate.settings").forEach { assertTrue(it, it in h) }
        assertFalse("com.waze" in h)
        assertFalse("com.tailscale.ipn" in h)   // accès de secours au boîtier : jamais caché par défaut
    }

    @Test fun `YouTube officiel masque seulement s'il y a ReVanced`() {
        assertFalse(HiddenApps.YT_OFFICIEL in HiddenApps.current(null, setOf(HiddenApps.YT_OFFICIEL)))
        assertTrue(HiddenApps.YT_OFFICIEL in HiddenApps.current(null, setOf(HiddenApps.YT_OFFICIEL, HiddenApps.YT_REVANCED)))
    }

    @Test fun `masquer, afficher, enregistrer`() {
        var h = HiddenApps.hide(emptySet(), "x")
        assertTrue("x" in h)
        h = HiddenApps.show(HiddenApps.hide(h, "y"), "x")
        assertEquals(setOf("y"), HiddenApps.current(HiddenApps.encode(h), emptySet()))
        assertEquals(emptySet<String>(), HiddenApps.current("", emptySet()))
    }
}

class CarPlayFirstTest {
    @Test fun `CarPlay installe - deuxieme grande tuile par defaut, apres YouTube`() {
        assertEquals(listOf(HomePins.YOUTUBE, HomePins.CARPLAY), HomePins.decode(null, carPlayInstalled = true).take(2))
    }

    @Test fun `CarPlay absent - pas de premiere tuile non installee`() {
        val p = HomePins.decode(null, carPlayInstalled = false)
        assertFalse(HomePins.contains(p, HomePins.CARPLAY))
        assertEquals(HomePins.YOUTUBE, p.first())
    }

    @Test fun `epingles personnalisees jamais reordonnees`() {
        val saved = "com.facebook.orca,co.screenmate.carplay,com.google.android.gm"
        assertEquals(listOf("com.facebook.orca", "co.screenmate.carplay", "com.google.android.gm"), HomePins.decode(saved, true))
        assertEquals(emptyList<String>(), HomePins.decode("", true))
    }
}

class MiniPlayerTest {
    private fun card(live: Boolean, playing: Boolean, prev: Boolean = true, next: Boolean = true) =
        ResumeCard("yt", "Titre", "Chaîne", playing = playing, live = live, canPrev = prev, canNext = next)

    @Test fun `en lecture - pause, precedent et suivant actifs`() {
        assertEquals(MiniPlayer.Buttons(showPause = true, prev = true, next = true), MiniPlayer.buttons(card(true, true)))
    }

    @Test fun `en pause - lecture`() {
        assertFalse(MiniPlayer.buttons(card(true, false)).showPause)
    }

    @Test fun `actions non annoncees - boutons grises`() {
        val b = MiniPlayer.buttons(card(true, true, prev = false, next = true))
        assertFalse(b.prev); assertTrue(b.next)
    }

    @Test fun `dernier media memorise - lecture seule, ni precedent ni suivant`() {
        assertEquals(MiniPlayer.Buttons(showPause = false, prev = false, next = false), MiniPlayer.buttons(card(false, false)))
    }

    @Test fun `memoire - seulement une session vivante qui a change`() {
        val c = card(true, true)
        assertTrue(MiniPlayer.shouldRemember(c, null))
        assertFalse(MiniPlayer.shouldRemember(c, c.copy(playing = false, live = false)))
        assertTrue(MiniPlayer.shouldRemember(c.copy(title = "Autre"), c))
        assertFalse(MiniPlayer.shouldRemember(c.copy(live = false), null))
        assertFalse(MiniPlayer.shouldRemember(null, c))
    }

    @Test fun `temoin de lecture - CarPlay toujours en lecture ignore`() {
        assertFalse(MiniPlayer.anyPlaying(setOf("co.screenmate.carplay")))
        assertFalse(MiniPlayer.anyPlaying(emptySet()))
        assertTrue(MiniPlayer.anyPlaying(setOf("co.screenmate.carplay", "com.google.android.youtube")))
    }

    @Test fun `pick transmet precedent et suivant de la session`() {
        val c = ResumePick.pick(listOf(MediaCandidate("yt", "T", null, playing = true, paused = false, canPrev = false, canNext = true)), null, { true })!!
        assertFalse(c.canPrev); assertTrue(c.canNext)
        val mem = ResumePick.pick(emptyList(), c, { true })!!
        assertFalse(mem.canNext); assertFalse(mem.live)
    }

    @Test fun `cle du media`() { assertEquals("yt|Titre", card(true, true).key) }
}
