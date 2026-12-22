package io.github.lebruntho.cockpit.notif

import org.junit.Assert.*
import org.junit.Test

class NotifFilterTest {
    private val msg = NotifFacts(pkg = "com.facebook.orca", importance = 4)

    @Test fun ordinaryMessageAccepted() {
        assertTrue(NotifFilter.accept(msg))
        assertTrue(NotifFilter.accept(msg.copy(importance = NotifFilter.IMPORTANCE_UNKNOWN)))   // classement absent : on affiche
    }

    @Test fun systemAndScreenmatePackagesRejected() {
        for (p in listOf("io.github.lebruntho.cockpit", "android", "com.android.systemui", "co.screenmate", "co.screenmate.carplay",
            "co.screenmate.fpd", "co.teslogic.screenmate", "", "  ")) {
            assertFalse(p, NotifFilter.accept(msg.copy(pkg = p)))
        }
        assertTrue(NotifFilter.accept(msg.copy(pkg = "co.screenmatex.app")))   // préfixe exact seulement
        assertTrue(NotifFilter.accept(msg.copy(pkg = "com.google.android.gm")))
    }

    @Test fun ongoingSilentSummaryRejected() {
        assertFalse(NotifFilter.accept(msg.copy(ongoing = true)))
        assertFalse(NotifFilter.accept(msg.copy(foregroundService = true)))
        assertFalse(NotifFilter.accept(msg.copy(groupSummary = true)))
        assertFalse(NotifFilter.accept(msg.copy(importance = 2)))   // LOW = silencieuse
        assertFalse(NotifFilter.accept(msg.copy(importance = 1)))
        assertTrue(NotifFilter.accept(msg.copy(importance = 3)))    // DEFAULT sonne : affichée
        assertFalse(NotifFilter.accept(msg.copy(passesDnd = false)))
        assertFalse(NotifFilter.accept(msg.copy(suspended = true)))
        assertFalse(NotifFilter.accept(msg.copy(hasContent = false)))
    }

    @Test fun updatesFollowAndroidAlertRules() {
        assertTrue(NotifFilter.accept(msg.copy(update = true)))                        // nouveau message, même conversation
        assertFalse(NotifFilter.accept(msg.copy(update = true, onlyAlertOnce = true))) // mise à jour silencieuse
        assertTrue(NotifFilter.accept(msg.copy(onlyAlertOnce = true)))                 // première apparition : alerte
    }

    @Test fun incomingCallPassesEvenOngoingButOnlyOnce() {
        val call = msg.copy(call = true, ongoing = true, foregroundService = true)
        assertTrue(NotifFilter.accept(call))
        assertFalse(NotifFilter.accept(call.copy(update = true)))
        assertFalse(NotifFilter.accept(call.copy(importance = 2)))
        assertFalse(NotifFilter.accept(call.copy(pkg = "co.screenmate.carplay")))
    }
}

class NotifBodyTest {
    @Test fun `a l'arret - texte complet`() {
        assertEquals("On mange où ce midi ?", NotifFilter.bodyFor(moving = false, text = "On mange où ce midi ?"))
    }

    @Test fun `en roulant - le contenu du message n'est jamais montre`() {
        assertEquals("Nouveau message", NotifFilter.bodyFor(moving = true, text = "On mange où ce midi ?"))
        assertEquals(NotifFilter.MOVING_BODY, NotifFilter.bodyFor(true, "x"))
    }

    @Test fun `en roulant - un bandeau sans texte reste sans texte`() {
        assertEquals("", NotifFilter.bodyFor(true, ""))
        assertEquals("  ", NotifFilter.bodyFor(true, "  "))
    }

    @Test fun `appel manque - le nom de l'appelant est garde en roulant`() {
        assertEquals("Alice · WhatsApp", NotifFilter.bodyFor(true, "Alice · WhatsApp", keep = true))
    }

    @Test fun `pas de tiret long dans le texte affiche`() {
        assertFalse(NotifFilter.MOVING_BODY.contains('\u2014')); assertFalse(NotifFilter.MOVING_BODY.contains('\u2013'))
        assertFalse(NotifFilter.MOVING_OTHER.contains('\u2014')); assertFalse(NotifFilter.MOVING_OTHER.contains('\u2013'))
    }
}

/** S\u00e9curit\u00e9 (relecture du 03/12) : en roulant, le titre n'est gard\u00e9 que pour un message d'une personne. */
class NotifLinesTest {
    private val article = "Le gouvernement annonce une r\u00e9forme des retraites d\u00e8s janvier"

    @Test fun `message reconnu par la categorie ou par le style conversation`() {
        assertTrue(NotifFilter.isMessage("msg", null))
        assertTrue(NotifFilter.isMessage(null, "android.app.Notification\$MessagingStyle"))
        assertTrue(NotifFilter.isMessage("social", "android.app.Notification\$MessagingStyle"))
    }

    @Test fun `tout le reste n'est pas un message, le doute compris`() {
        assertFalse(NotifFilter.isMessage(null, null))
        assertFalse(NotifFilter.isMessage("", ""))
        for (c in listOf("email", "event", "recommendation", "social", "promo", "call", "reminder", "MSG"))
            assertFalse(c, NotifFilter.isMessage(c, null))
        assertFalse(NotifFilter.isMessage(null, "android.app.Notification\$BigTextStyle"))
        assertFalse(NotifFilter.isMessage(null, "android.app.Notification\$MediaStyle"))
    }

    @Test fun `en roulant - message - expediteur garde, contenu remplace`() {
        val l = NotifFilter.linesFor(true, "Messenger", "Alex", "On mange o\u00f9 ce midi ?", message = true)
        assertEquals(NotifFilter.Lines("Messenger \u00b7 Alex", "Nouveau message"), l)
    }

    @Test fun `en roulant - autre notification - ni titre ni texte`() {
        val l = NotifFilter.linesFor(true, "Le Monde", article, "Lire l'article", message = false)
        assertEquals(NotifFilter.Lines("Le Monde", "Nouvelle notification"), l)
        // Titre seul (agenda, YouTube) : il ne passe pas non plus, et le bandeau garde une seconde ligne.
        assertEquals(NotifFilter.Lines("Agenda", "Nouvelle notification"),
            NotifFilter.linesFor(true, "Agenda", "Dentiste 14 h 30, 12 rue de Paris", "", message = false))
    }

    @Test fun `a l'arret - tout est lisible, message ou non`() {
        assertEquals(NotifFilter.Lines("Le Monde \u00b7 $article", "Lire l'article"),
            NotifFilter.linesFor(false, "Le Monde", article, "Lire l'article", message = false))
        assertEquals(NotifFilter.Lines("Messenger \u00b7 Alex", "Salut"),
            NotifFilter.linesFor(false, "Messenger", "Alex", "Salut", message = true))
    }

    @Test fun `titre vide ou egal au nom de l'appli - pas de doublon`() {
        assertEquals("Gmail", NotifFilter.linesFor(false, "Gmail", "", "x", message = false).head)
        assertEquals("Gmail", NotifFilter.linesFor(true, "Gmail", "Gmail", "x", message = true).head)
    }

    @Test fun `appel manque de l'iPhone - le nom de l'appelant reste en roulant`() {
        val l = NotifFilter.linesFor(true, "iPhone", "Appel manqu\u00e9", "Alex \u00b7 WhatsApp", message = false, keep = true)
        assertEquals(NotifFilter.Lines("iPhone \u00b7 Appel manqu\u00e9", "Alex \u00b7 WhatsApp"), l)
    }

    @Test fun `en roulant - message sans texte - reste sans texte`() {
        assertEquals(NotifFilter.Lines("Signal \u00b7 Alex", ""), NotifFilter.linesFor(true, "Signal", "Alex", "", message = true))
    }
}

/** Place du bandeau dans le panneau réduit : réservée à l'arrêt, nulle en roulant, sans saut sous un bandeau affiché. */
class NotifSlotTest {
    private val a = Any()
    private val b = Any()

    @Test fun `a l'arret - la place est reservee`() {
        val s = NotifSlot()
        assertFalse(s.reserve)
        assertTrue(s.update(a, moving = false))
    }

    @Test fun `en roulant - aucune place, le panneau ne grandit pas`() {
        val s = NotifSlot()
        assertFalse(s.update(a, moving = true))
        assertFalse(s.update(a, moving = true))
    }

    @Test fun `depart pendant un bandeau - le panneau ne saute pas, le suivant passe par-dessus`() {
        val s = NotifSlot()
        assertTrue(s.update(a, moving = false))
        assertTrue(s.update(a, moving = true))     // même bandeau : place tenue
        assertFalse(s.update(b, moving = true))    // bandeau suivant : posé sur la première rangée
    }

    @Test fun `arret pendant un bandeau - il reste pose par-dessus, le suivant reserve sa place`() {
        val s = NotifSlot()
        assertFalse(s.update(a, moving = true))
        assertFalse(s.update(a, moving = false))
        assertTrue(s.update(b, moving = false))
    }

    @Test fun `bandeau disparu - plus de place, et le meme qui revient est juge a neuf`() {
        val s = NotifSlot()
        assertTrue(s.update(a, moving = false))
        assertFalse(s.update(null, moving = false))
        assertFalse(s.update(null, moving = true))
        assertFalse(s.update(a, moving = true))    // revenu après une pause (mode Tesla) : régime du moment
    }

    @Test fun `bandeau mis a jour par la meme appli - meme objet, place tenue`() {
        val q = NotifQueue<String>()
        val s = NotifSlot()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        assertTrue(s.update(q.current, moving = false))
        q.post("k2", "a", "A", "t", "y", "p", 1000)
        assertTrue(s.update(q.current, moving = true))
    }
}

class NotifQueueTest {
    @Test fun `en roulant - un bandeau seul ne reste que la duree courte`() {
        val q = q()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        assertFalse(q.tick(3400, brief = true))
        assertTrue(q.tick(3500, brief = true)); assertNull(q.current)
    }

    @Test fun `a l'arret - un bandeau seul garde la duree longue`() {
        val q = q()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        assertFalse(q.tick(3500)); assertFalse(q.tick(5999))
        assertTrue(q.tick(6000))
    }

    @Test fun `en roulant - une mise a jour repart pour la duree courte`() {
        val q = q()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        q.post("k2", "a", "A", "t", "y", "p", 3000)
        assertFalse(q.tick(6400, brief = true))
        assertTrue(q.tick(6500, brief = true))
    }

    private fun q() = NotifQueue<String>(showMs = 6000, shortMs = 3500, maxShowMs = 15_000, maxWaiting = 3, staleMs = 300_000)

    @Test fun showsAtOnceThenDisappearsAfterSixSeconds() {
        val q = q()
        q.post("k1", "a", "A", "Jean", "salut", "p1", 0)
        assertEquals("k1", q.current?.keys?.single())
        assertFalse(q.tick(5999))
        assertTrue(q.tick(6000))
        assertNull(q.current)
        assertEquals(0, q.count)
    }

    @Test fun fifoAndShorterWhenOthersWait() {
        val q = q()
        q.post("k1", "a", "A", "t1", "x", "p1", 0)
        q.post("k2", "b", "B", "t2", "x", "p2", 100)
        assertEquals("a", q.current?.pkg)
        assertEquals(1, q.waitingSize)
        assertFalse(q.tick(3499))
        assertTrue(q.tick(3500))            // un autre attend : 3,5 s
        assertEquals("b", q.current?.pkg)
        assertFalse(q.tick(3500 + 5999))
        assertTrue(q.tick(3500 + 6000))     // seul : 6 s
        assertNull(q.current)
    }

    @Test fun sameAppMergesAndExtendsButCapped() {
        val q = q()
        q.post("k1", "a", "Messenger", "Jean", "m1", "p1", 0)
        q.post("k2", "a", "Messenger", "Paul", "m2", "p2", 4000)
        val c = q.current!!
        assertEquals(2, c.count)
        assertEquals("Paul", c.title); assertEquals("m2", c.text); assertEquals("p2", c.payload)
        assertFalse(q.tick(9999))           // prolongé : 6 s après la dernière
        assertTrue(q.tick(10_000))
        // Rafale continue : jamais plus de 15 s.
        q.post("k3", "a", "Messenger", "x", "1", "p", 20_000)
        for (t in 24_000L..34_000L step 4000) q.post("k$t", "a", "Messenger", "x", "$t", "p", t)
        assertTrue(q.current != null)
        assertTrue(q.tick(35_000))
    }

    @Test fun sameKeyUpdateMergesIntoWaiting() {
        val q = q()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        q.post("k2", "b", "B", "t", "v1", "p", 10)
        q.post("k2", "b", "B", "t", "v2", "p", 20)
        assertEquals(1, q.waitingSize)
        q.dismissCurrent(30)
        assertEquals("v2", q.current?.text)
        assertEquals(2, q.current?.count)
    }

    @Test fun burstCollapsesIntoSummary() {
        val q = q()
        q.post("k0", "p0", "App0", "t", "x", "a", 0)               // affichée
        for (i in 1..3) q.post("k$i", "p$i", "App$i", "t", "x", "a", i.toLong())
        assertEquals(3, q.waitingSize)
        q.post("k4", "p4", "App4", "t", "x", "a", 5)
        q.post("k5", "p5", "App5", "t", "x", "a", 6)
        assertEquals(3, q.waitingSize)                              // plafonné
        assertEquals(6, q.count)
        q.dismissCurrent(10); q.dismissCurrent(11); q.dismissCurrent(12)
        val s = q.current!!
        assertTrue(s.summary)
        assertNull(s.payload)                                        // un résumé ne s'ouvre pas
        assertEquals(3, s.count)
        assertEquals(listOf("App3", "App4", "App5"), s.labels.toList())
    }

    @Test fun pausedAccumulatesAndCurrentGoesBackFirst() {
        val q = q()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        q.setPaused(true, 1000)
        assertNull(q.current)
        q.post("k2", "b", "B", "t", "x", "p", 2000)
        assertFalse(q.tick(60_000))
        assertNull(q.current)
        assertEquals(2, q.count)                                     // pastille du mode Tesla
        q.setPaused(false, 70_000)
        assertEquals("a", q.current?.pkg)                            // le bandeau interrompu revient d'abord
        assertFalse(q.tick(70_000 + 3499))
        assertTrue(q.tick(70_000 + 3500))
        assertEquals("b", q.current?.pkg)
    }

    @Test fun staleEntriesDropped() {
        val q = q()
        q.setPaused(true, 0)
        q.post("k1", "a", "A", "t", "x", "p", 0)
        q.post("k2", "b", "B", "t", "x", "p", 200_000)
        q.setPaused(false, 400_000)
        assertEquals("b", q.current?.pkg)                            // « a » attend depuis plus de 5 min : oubliée
    }

    @Test fun removedNotificationsDisappear() {
        val q = q()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        q.post("k2", "b", "B", "t", "x", "p", 10)
        q.post("k3", "b", "B", "t", "y", "p", 20)
        q.remove("k1", 30)                                           // lue sur le téléphone
        assertEquals("b", q.current?.pkg)
        q.remove("k2", 40)
        assertEquals(1, q.current?.count)
        q.remove("k3", 50)
        assertNull(q.current)
        assertEquals(0, q.count)
        q.remove("inconnue", 60)                                     // sans effet
    }

    @Test fun clearEmptiesEverything() {
        val q = q()
        q.post("k1", "a", "A", "t", "x", "p", 0)
        q.post("k2", "b", "B", "t", "x", "p", 0)
        q.clear()
        assertNull(q.current); assertEquals(0, q.count)
    }
}
