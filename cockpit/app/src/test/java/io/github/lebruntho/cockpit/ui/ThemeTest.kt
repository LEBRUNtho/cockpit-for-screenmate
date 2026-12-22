package io.github.lebruntho.cockpit.ui

import org.junit.Assert.*
import org.junit.Test

class ThemeLogicTest {
    @Test fun followsTeslaOnceConfirmed() {
        val l = ThemeLogic(lastKnown = false)
        assertFalse(l.isDark(ThemePref.TESLA))
        assertFalse(l.onReading(true))                 // une lecture isolée ne suffit pas
        assertFalse(l.isDark(ThemePref.TESLA))
        assertTrue(l.onReading(true))                  // deuxième lecture identique : bascule
        assertTrue(l.isDark(ThemePref.TESLA))
        assertFalse(l.onReading(true))                 // plus rien à retenir
    }

    @Test fun isolatedFlipIsIgnored() {
        val l = ThemeLogic(lastKnown = true)
        l.onReading(false)
        l.onReading(true)                              // retour : le candidat est oublié
        assertFalse(l.onReading(false))
        assertTrue(l.isDark(ThemePref.TESLA))
    }

    @Test fun firstEverReadingAppliesAtOnce() {
        val l = ThemeLogic(lastKnown = null)
        assertTrue(l.onReading(false))
        assertFalse(l.isDark(ThemePref.TESLA))
    }

    @Test fun unavailableKeepsLastKnownElseDark() {
        val known = ThemeLogic(lastKnown = false)
        assertFalse(known.onReading(null))
        assertFalse(known.isDark(ThemePref.TESLA))      // dernier état connu : clair
        assertFalse(known.live)
        val never = ThemeLogic(lastKnown = null)
        never.onReading(null)
        assertTrue(never.isDark(ThemePref.TESLA))      // jamais lu : sombre (le plus sûr la nuit)
    }

    @Test fun unavailableInterruptsConfirmation() {
        val l = ThemeLogic(lastKnown = false)
        l.onReading(true)
        l.onReading(null)                              // indisponible entre deux : on recompte
        assertFalse(l.onReading(true))
        assertTrue(l.onReading(true))
    }

    @Test fun forcedPrefsIgnoreTesla() {
        val l = ThemeLogic(lastKnown = true)
        assertFalse(l.isDark(ThemePref.CLAIR))
        assertTrue(l.isDark(ThemePref.SOMBRE))
        val d = ThemeLogic(lastKnown = false)
        assertTrue(d.isDark(ThemePref.SOMBRE))
    }

    @Test fun parsesThemeReply() {
        val t = ThemeLogic.parse("dark=1 lum=67.0 night=custom_car mcu=74")
        assertEquals(true, t.dark)
        assertEquals(67f, t.teslaBrightness!!, 0.01f)
        assertEquals("custom_car", t.androidNight)
        assertEquals(74, t.mcuBrightness)
        assertEquals(true, t.androidFollowsCar)
        val n = ThemeLogic.parse("dark=null lum=null night=?")
        assertNull(n.dark); assertNull(n.teslaBrightness); assertNull(n.androidNight); assertNull(n.mcuBrightness)
        assertNull(n.androidFollowsCar)
        assertEquals(false, ThemeLogic.parse("dark=0 night=yes").dark)
        assertEquals(false, ThemeLogic.parse("dark=0 night=yes").androidFollowsCar)
    }

    @Test fun brightnessValuesAreBounded() {
        val t = ThemeLogic.parse("dark=1 lum=250 mcu=999")
        assertEquals(100f, t.teslaBrightness!!, 0f)    // pourcentage borné à 0…100
        assertNull(t.mcuBrightness)                    // hors 0…255 : ignoré
        assertEquals(0f, ThemeLogic.parse("lum=-3").teslaBrightness!!, 0f)
        assertNull(ThemeLogic.parse("lum=NaN").teslaBrightness)
        assertEquals(0, ThemeLogic.parse("mcu=0").mcuBrightness)
        assertEquals(255, ThemeLogic.parse("mcu=255").mcuBrightness)
    }

    @Test fun parsesUimodeOutput() {
        assertEquals("custom_car", ThemeLogic.parseNight("Night mode: custom_car\n"))
        assertEquals("yes", ThemeLogic.parseNight("Night mode: yes"))
        assertNull(ThemeLogic.parseNight("Error: something"))
        assertNull(ThemeLogic.parseNight("Night mode: ; rm -rf"))
    }
}

class PaletteTest {
    @Test fun lerpEndsAreExact() {
        assertEquals(Palette.DARK, Palette.lerp(Palette.DARK, Palette.LIGHT, 0f))
        assertEquals(Palette.LIGHT, Palette.lerp(Palette.DARK, Palette.LIGHT, 1f))
        assertEquals(Palette.LIGHT, Palette.lerp(Palette.DARK, Palette.LIGHT, 7f))   // borné
    }

    @Test fun mixIsPerChannel() {
        assertEquals(0xFF808080.toInt(), Palette.mix(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 128f / 255f))
        assertEquals(0x80FF0000.toInt(), Palette.alpha(0xFFFF0000.toInt(), 0x80))
    }

    /** Lisibilité en voiture : texte principal et secondaire assez contrastés sur le fond et les cartes (WCAG). */
    @Test fun textContrastIsReadable() {
        for (p in listOf(Palette.DARK, Palette.LIGHT)) {
            for (bg in listOf(p.bg, p.card)) {
                assertTrue("texte ${p.dark}", contrast(p.text, bg) >= 7.0)
                assertTrue("texte secondaire ${p.dark}", contrast(p.text2, bg) >= 4.5)
            }
            assertTrue("texte sur accent ${p.dark}", contrast(p.onAccent, p.accent) >= 4.0)
        }
    }

    /** La nuit, rien de grand et clair : fond et cartes restent sombres (luminance relative < 5 %). */
    @Test fun darkSurfacesStayDim() {
        val p = Palette.DARK
        for (c in listOf(p.bg, p.strip, p.card, p.segTrack)) assertTrue(lum(c) < 0.05)
    }

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }
    private fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test fun `changement vu - relecture rapide jusqu a confirmation`() {
        val l = ThemeLogic(lastKnown = true)
        assertFalse(l.pending)
        assertFalse(l.onReading(false)); assertTrue(l.pending)
        assertTrue(l.onReading(false)); assertFalse(l.pending)
        l.onReading(true); assertTrue(l.pending); l.onReading(null); assertFalse(l.pending)
    }
}
