package com.unremarkable.core.render

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs

class OklchColorTest {

    private fun locateVectorsFile(): File {
        val candidates = listOf(
            File("docs/oklch-vectors.json"),
            File("../docs/oklch-vectors.json"),
            File("../../docs/oklch-vectors.json")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate docs/oklch-vectors.json from ${File("").absolutePath}")
    }

    @Test
    fun `matches independent Python golden OKLCH dark-mode vectors within plus-minus 1 per channel`() {
        val root = Json.parseToJsonElement(locateVectorsFile().readText()).jsonObject
        val vectors = root.getValue("vectors").jsonArray
        assertTrue(vectors.size >= 30, "Expected comprehensive OKLCH vector set")

        for (el in vectors) {
            val obj = el.jsonObject
            val name = obj.getValue("name").jsonPrimitive.content
            val input = obj.getValue("input_rgb").jsonArray.map { it.jsonPrimitive.int }
            val expected = obj.getValue("dark_rgb").jsonArray.map { it.jsonPrimitive.int }

            val (r, g, b) = OklchColor.invertRgba(Rgba(input[0], input[1], input[2]))
            assertTrue(
                abs(r - expected[0]) <= 1 && abs(g - expected[1]) <= 1 && abs(b - expected[2]) <= 1,
                "Vector '$name' (${input}) mismatch: expected=$expected actual=[$r, $g, $b]"
            )

            // Verify packed ARGB fast path matches explicit ink and preserves alpha
            val argb = (0x80 shl 24) or (input[0] shl 16) or (input[1] shl 8) or input[2]
            val invArgb = OklchColor.invertArgb(argb)
            assertEquals(0x80, (invArgb ushr 24) and 0xFF, "Alpha corrupted for $name")
            assertEquals(r, (invArgb ushr 16) and 0xFF, "Red ARGB mismatch for $name")
            assertEquals(g, (invArgb ushr 8) and 0xFF, "Green ARGB mismatch for $name")
            assertEquals(b, invArgb and 0xFF, "Blue ARGB mismatch for $name")
        }
    }

    @Test
    fun `named pen palettes match container palette pairs exactly`() {
        val root = Json.parseToJsonElement(locateVectorsFile().readText()).jsonObject
        val pairs = root.getValue("palette_pairs").jsonArray
        assertTrue(pairs.size >= 13)

        for (el in pairs) {
            val obj = el.jsonObject
            val penId = obj.getValue("pen_color_id").jsonPrimitive.int
            val light = obj.getValue("light_rgb").jsonArray.map { it.jsonPrimitive.int }
            val dark = obj.getValue("dark_rgb").jsonArray.map { it.jsonPrimitive.int }

            val actualLight = RmPalette.getColor(penId, darkMode = false)
            val actualDark = RmPalette.getColor(penId, darkMode = true)
            assertEquals(Rgba(light[0], light[1], light[2]), actualLight, "Light palette mismatch for pen $penId")
            assertEquals(Rgba(dark[0], dark[1], dark[2]), actualDark, "Dark palette mismatch for pen $penId")
        }
    }

    @Test
    fun `explicit ink inversion uses OKLCH and preserves alpha`() {
        val black = RmPalette.getColor(0, darkMode = true, explicitRgba = Rgba(0, 0, 0, 0.75f))
        assertTrue(black.r >= 240 && black.g >= 240 && black.b >= 240)
        assertEquals(0.75f, black.a, 0.001f)

        val white = RmPalette.getColor(0, darkMode = true, explicitRgba = Rgba(255, 255, 255, 0.5f))
        assertTrue(white.r in 0..1 && white.g in 0..1 && white.b in 0..1)
        assertEquals(0.5f, white.a, 0.001f)

        val navy = RmPalette.getColor(0, darkMode = true, explicitRgba = Rgba(15, 23, 82, 1.0f))
        assertTrue(navy.b > navy.r && navy.b > navy.g, "Blue hue should be preserved: $navy")
        assertTrue(navy.b > 180, "Dark navy should brighten on dark canvas: $navy")
    }
}
