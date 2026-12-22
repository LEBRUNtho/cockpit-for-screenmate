package io.github.lebruntho.cockpit.call

import io.github.lebruntho.cockpit.helper.CarPlayPrefs
import io.github.lebruntho.cockpit.helper.PrefsXml
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class CarPlayResTest {
    @Test fun resolutionFixeArrondieCommeLAppli() {
        assertEquals(1168 to 960, CarPlayRes.zone(1180, 968))             // zone d'applis par défaut (en-tête de 80 px)
        assertEquals(1168 to 960, CarPlayRes.forZone(1180, 968))          // vidéo demandée = zone, sans redimensionnement
        assertEquals(1920 to 1072, CarPlayRes.forZone(1920, 1116))        // plafond de l'appli (1080), en multiple de 16
        // YouTube en présentation téléphone : zone carrée (téléphone debout) ; tablette (240) et autres applis : entière.
        assertEquals(960 to 960, CarPlayRes.zoneFor("app.revanced.android.youtube", 320, 1180, 968))
        assertEquals(960 to 960, CarPlayRes.zoneFor("app.revanced.android.youtube", 360, 1180, 968))
        assertEquals(1168 to 960, CarPlayRes.zoneFor("app.revanced.android.youtube", 240, 1180, 968))
        assertEquals(1168 to 960, CarPlayRes.zoneFor("com.apple.android.music", 320, 1180, 968))
        assertEquals(1168 to 960, CarPlayRes.zoneFor("co.screenmate.carplay", 320, 1180, 968))
        assertEquals(1168 to 960, CarPlayRes.zoneFor(null, 320, 1180, 968))
        // Plein écran demandé par YouTube : zone large ; demande relâchée ou portrait : carrée ; relevé manqué : inchangé.
        assertEquals(1168 to 960, CarPlayRes.zoneFor("app.revanced.android.youtube", 320, 1180, 968, wide = true))
        assertEquals(true, CarPlayRes.wideAfter(false, "paysage"))
        assertEquals(false, CarPlayRes.wideAfter(true, "portrait"))
        assertEquals(false, CarPlayRes.wideAfter(true, "libre"))
        assertEquals(false, CarPlayRes.wideAfter(false, "libre"))
        assertEquals(true, CarPlayRes.wideAfter(true, "-"))
        assertEquals(true, CarPlayRes.wideAfter(true, null))
        assertEquals(320 to 240, CarPlayRes.zone(100, 100))               // plancher de l'assistant
    }
}

class CarPlayPrefsTest {
    private val xml = """<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="cached_bt_address">00:11:22:33:44:55</string>
    <int name="acknowledged_whats_new_revision" value="1" />
    <string name="known_carplay_devices">[]</string>
    <boolean name="start_fullscreen" value="false" />
    <boolean name="autostart_on_boot" value="false" />
    <float name="display_density" value="1.0" />
</map>
"""

    @Test fun lectureEtRemplacement() {
        assertEquals("false", PrefsXml.get(xml, "autostart_on_boot"))
        assertNull(PrefsXml.get(xml, "video_width"))
        assertNull(PrefsXml.get(xml, "cached_bt_address"))            // chaîne : hors de portée
        val x = PrefsXml.set(xml, "boolean", "autostart_on_boot", "true")
        assertEquals("true", PrefsXml.get(x, "autostart_on_boot"))
        assertEquals(xml.replace("""autostart_on_boot" value="false"""", """autostart_on_boot" value="true""""), x)
        assertTrue(PrefsXml.wellFormed(x))
    }

    @Test fun ajoutEtRetrait() {
        val x = PrefsXml.set(xml, "int", "video_width", "1184")
        assertEquals("1184", PrefsXml.get(x, "video_width"))
        assertTrue(x.endsWith("    <int name=\"video_width\" value=\"1184\" />\n</map>\n"))
        assertEquals(xml, PrefsXml.remove(x, "video_width"))
    }

    @Test fun valeursInvalidesRefusees() {
        assertThrows(IllegalArgumentException::class.java) { PrefsXml.set(xml, "boolean", "autostart_on_boot", "oui") }
        assertThrows(IllegalArgumentException::class.java) { PrefsXml.set(xml, "int", "video_width", "12\" />") }
        assertThrows(IllegalArgumentException::class.java) { PrefsXml.set(xml, "string", "ed25519_sk", "x") }
        assertFalse(PrefsXml.wellFormed("<map />"))
        assertFalse(PrefsXml.wellFormed(""))
    }

    private fun env(content: String? = xml): Triple<CarPlayPrefs, File, File> {
        val dir = java.nio.file.Files.createTempDirectory("carplayprefs").toFile()
        val f = File(dir, "carplay_prefs.xml"); if (content != null) f.writeText(content)
        val save = File(dir, "orig")
        return Triple(CarPlayPrefs({}, save) { f }, f, save)
    }

    @Test fun arrierePlanResolutionFixePuisRetourALOrigine() {
        val (p, f, save) = env()
        p.apply(10, CarPlayPrefs.changes(true, 1184, 1024))
        val x = f.readText()
        assertEquals("true", PrefsXml.get(x, "autostart_on_boot"))
        assertEquals("1184", PrefsXml.get(x, "video_width")); assertEquals("1024", PrefsXml.get(x, "video_height"))
        assertEquals("true", PrefsXml.get(x, "keep_aspect_fullscreen")); assertEquals("true", PrefsXml.get(x, "start_fullscreen"))
        assertTrue(x.contains("""<string name="cached_bt_address">00:11:22:33:44:55</string>"""))   // le reste est intact
        assertTrue(save.readText().contains("start_fullscreen=false")); assertTrue(save.readText().contains("video_width=absent"))
        // Deuxième passage identique : rien à écrire, origines conservées.
        assertTrue(p.apply(10, CarPlayPrefs.changes(true, 1184, 1024)).contains("déjà en place"))
        assertTrue(save.readText().contains("start_fullscreen=false"))
        // Retour à la résolution adaptative et démarrage automatique coupé : fichier d'origine, mémoire effacée.
        p.apply(10, CarPlayPrefs.changes(false, 0, 0))
        assertEquals(xml, f.readText())
        assertFalse(save.exists())
    }

    @Test fun gardeFous() {
        val (p, f, _) = env()
        assertThrows(IllegalArgumentException::class.java) { p.apply(10, listOf(CarPlayPrefs.Change("ed25519_sk", "x"))) }
        File(f.path + ".bak").writeText("x")
        assertTrue(p.apply(10, CarPlayPrefs.changes(true, 0, 0)).contains("rien d'écrit"))
        assertEquals(xml, f.readText())
        val (p2, _, _) = env(content = null)
        assertTrue(p2.apply(10, CarPlayPrefs.changes(true, 0, 0)).contains("rien d'écrit"))
        val (p3, f3, _) = env(content = "<map />")
        assertThrows(IllegalStateException::class.java) { p3.apply(10, CarPlayPrefs.changes(true, 0, 0)) }
        assertEquals("<map />", f3.readText())
    }
}
