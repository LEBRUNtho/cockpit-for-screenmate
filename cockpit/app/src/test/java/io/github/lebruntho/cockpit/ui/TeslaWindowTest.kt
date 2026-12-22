package io.github.lebruntho.cockpit.ui

import org.junit.Assert.*
import org.junit.Test

class TeslaWindowTest {
    @Test fun `ecran noir partout - pas un lanceur`() {
        val w = 80; val h = 40
        assertEquals(0, TeslaWindow.rowsPct(IntArray(w * h) { 0xFF101010.toInt() }, w, h))
        // noir à gauche, carte à droite : lanceur
        assertEquals(100, TeslaWindow.rowsPct(IntArray(w * h) { i -> if (i % w < 45) 0xFF101010.toInt() else 0xFF3A5A30.toInt() }, w, h))
        // noir à droite seulement : rien
        assertEquals(0, TeslaWindow.rowsPct(IntArray(w * h) { i -> if (i % w >= 40) 0xFF101010.toInt() else 0xFF3A5A30.toInt() }, w, h))
    }

    @Test fun `gris chaud du soir admis, couleurs franches refusees`() {
        for (c in intArrayOf(0xFF3B3B3D.toInt(), 0xFF242020.toInt() + 0x00000000, 0xFF24201E.toInt(), 0xFF2D2A25.toInt(), 0xFF3B3531.toInt(), 0xFF2E2E2F.toInt()))
            if (((c shr 16) and 0xFF) >= TeslaWindow.GREY_MIN) assertTrue(Integer.toHexString(c), TeslaWindow.isWindowGrey(c))
        for (c in intArrayOf(0xFF101010.toInt(), 0xFF181818.toInt(), 0xFF2A4A2A.toInt(), 0xFF303848.toInt(), 0xFF503020.toInt(), 0xFF808080.toInt(), 0xFF3B4B3B.toInt()))
            assertFalse(Integer.toHexString(c), TeslaWindow.isWindowGrey(c))
    }

    @Test fun `degrade trop etale - pas une rangee de fenetre`() {
        // Chaque rangée va de 30 à 70 : gris partout, mais pas un aplat (vue voiture, sol éclairé).
        val w = 120; val h = 20
        fun g(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        assertEquals(0, TeslaWindow.rowsPct(IntArray(w * h) { i -> g(30 + (i % w) * 40 / w) }, w, h))
    }

    @Test fun `fenetre a mi-hauteur - fenetre`() {
        val w = 100; val h = 100
        val px = IntArray(w * h) { i -> if (i / w >= 55) 0xFF3B3B3D.toInt() else 0xFF2A4A2A.toInt() }
        assertTrue(TeslaWindow.present(px, w, h))
    }

    @Test fun `noir, sol sombre, carte grise coloree - pas de fenetre`() {
        for (c in intArrayOf(0xFF000000.toInt(), 0xFF101010.toInt(), 0xFF181818.toInt(), 0xFF3B4B3B.toInt(), 0xFF808080.toInt()))
            assertFalse(TeslaWindow.present(IntArray(400) { c }, 20, 20))
    }

    // ---- niveaux bruts / étendus (05/12/2026)

    /** Image d'essai : [mapRows] rangées de [map], puis 10 rangées de barre à fond [black] avec quelques icônes claires. */
    private fun frame(map: Int, black: Int, mapRows: Int = 40, w: Int = 50): Triple<IntArray, Int, Int> {
        val h = mapRows + 10
        fun g(v: Int) = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        return Triple(IntArray(w * h) { i -> when { i / w < mapRows -> g(map); i % w % 9 == 0 -> g(0xC0); else -> g(black) } }, w, h)
    }

    @Test fun `noir de la barre - domaine reconnu`() {
        assertEquals(false, TeslaWindow.expandedFrom(frame(0x3B, 0x10).let { (p, w, h) -> TeslaWindow.blackOf(p, w, 40, h) }))
        assertEquals(true, TeslaWindow.expandedFrom(frame(0x32, 0x00).let { (p, w, h) -> TeslaWindow.blackOf(p, w, 40, h) }))
        assertNull(TeslaWindow.expandedFrom(0xE0))   // barre claire : inconnu
        assertNull(TeslaWindow.expandedFrom(-1))
    }

    @Test fun `fenetre vue dans les deux domaines`() {
        frame(0x3B, 0x10).let { (p, w, h) -> assertEquals(100, TeslaWindow.read(p, w, h, 40)) }   // brut : gris 59
        frame(0x32, 0x00).let { (p, w, h) -> assertEquals(100, TeslaWindow.read(p, w, h, 40)) }   // étendu : gris 50
    }

    @Test fun `ecran noir ou eteint - jamais une fenetre, dans aucun domaine`() {
        frame(0x10, 0x10).let { (p, w, h) -> assertEquals(0, TeslaWindow.read(p, w, h, 40)) }     // brut : noir 16
        frame(0x00, 0x00).let { (p, w, h) -> assertEquals(0, TeslaWindow.read(p, w, h, 40)) }     // étendu : noir 0
        frame(0x08, 0x00).let { (p, w, h) -> assertEquals(0, TeslaWindow.read(p, w, h, 40)) }     // étendu : 8 = 22 brut
    }

    @Test fun `fenetre sombre du soir vue dans les deux domaines`() {
        frame(0x22, 0x10).let { (p, w, h) -> assertEquals(100, TeslaWindow.read(p, w, h, 40)) }   // brut : gris 34
        frame(0x15, 0x00).let { (p, w, h) -> assertEquals(100, TeslaWindow.read(p, w, h, 40)) }   // étendu : 21 = 34 brut
    }
}
