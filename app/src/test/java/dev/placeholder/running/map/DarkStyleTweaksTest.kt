package dev.placeholder.running.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkStyleTweaksTest {
    private val hex = Regex("^#[0-9a-fA-F]{6}$")

    @Test
    fun allColoursAreHex() {
        DarkStyleTweaks.tweaks
            .filter { it.property != DarkStyleTweaks.Property.LineOpacity }
            .forEach { assertTrue("${it.layerId}: ${it.value}", hex.matches(it.value)) }
    }

    @Test
    fun noLayerPropertyIsSetTwice() {
        val keys = DarkStyleTweaks.tweaks.map { it.layerId to it.property }
        assertEquals(keys.size, keys.toSet().size)
    }

    /**
     * Paths must stay visible on every ground: at least 3:1, the WCAG 2.1 minimum for graphical objects
     * (success criterion 1.4.11). Higher looked too dominant on the phone.
     */
    @Test
    fun pathsHaveStrongContrast() {
        fun colour(layer: String) = DarkStyleTweaks.tweaks.first {
            it.layerId == layer && it.property in setOf(DarkStyleTweaks.Property.Line, DarkStyleTweaks.Property.Fill, DarkStyleTweaks.Property.Background)
        }.value
        val path = colour("highway_path")
        for (ground in listOf("background", "landuse_park", "landuse_residential")) {
            val ratio = contrast(path, colour(ground))
            assertTrue("path on $ground: $ratio", ratio >= 3.0)
        }
    }

    private fun contrast(a: String, b: String): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminance(hex: String): Double {
        fun channel(i: Int): Double {
            val c = hex.substring(1 + 2 * i, 3 + 2 * i).toInt(16) / 255.0
            return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(0) + 0.7152 * channel(1) + 0.0722 * channel(2)
    }
}
