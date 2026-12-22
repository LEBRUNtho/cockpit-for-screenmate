package io.github.lebruntho.cockpit.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IconShapeTest {
    private fun icon(n: Int, color: Int, inside: (Int, Int) -> Boolean) =
        IntArray(n * n) { i -> if (inside(i % n, i / n)) color else 0 }

    @Test fun `icone pleine, ronde ou carree, pas de tuile`() {
        val n = 32
        assertNull(IconShape.tileFor(icon(n, 0xFFFF0000.toInt()) { _, _ -> true }))
        assertNull(IconShape.tileFor(icon(n, 0xFF2060F0.toInt()) { x, y -> (x - 16) * (x - 16) + (y - 16) * (y - 16) <= 15 * 15 }))
    }

    @Test fun `glyphe clair nu, tuile sombre`() {
        // Triangle blanc « lecture » : environ un quart de la surface.
        val px = icon(32, 0xFFFFFFFF.toInt()) { x, y -> x in 8..24 && kotlin.math.abs(y - 16) * 2 <= 24 - x }
        assertEquals(IconShape.TILE_DARK, IconShape.tileFor(px))
    }

    @Test fun `glyphe sombre nu, tuile claire`() {
        val px = icon(32, 0xFF202020.toInt()) { x, y -> x in 12..19 && y in 6..25 }
        assertEquals(IconShape.TILE_LIGHT, IconShape.tileFor(px))
    }

    @Test fun `icone vide ou presque transparente, pas de tuile`() {
        assertNull(IconShape.tileFor(IntArray(1024)))
        assertNull(IconShape.tileFor(IntArray(0)))
        assertNull(IconShape.tileFor(IntArray(1024) { 0x20FFFFFF }))
    }
}
