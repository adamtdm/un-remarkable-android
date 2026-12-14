package com.unremarkable.core.converter

import com.unremarkable.core.model.DeviceProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.roundToInt

class ConverterProfilesParityTest {

    private fun locateProfilesJson(): File {
        val candidates = listOf(
            File("docs/converter-profiles.json"),
            File("../docs/converter-profiles.json"),
            File("../../docs/converter-profiles.json")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("Could not locate docs/converter-profiles.json from ${File("").absolutePath}")
    }

    @Test
    fun `device profiles and quality stops match docs converter-profiles json exactly`() {
        val root = Json.parseToJsonElement(locateProfilesJson().readText()).jsonObject

        val devices = root.getValue("devices").jsonObject
        assertEquals(devices.size, DeviceProfile.entries.size, "Device profile count mismatch")
        for ((key, el) in devices) {
            val obj = el.jsonObject
            val profile = DeviceProfile.fromId(key)
            assertEquals(key, profile.converterKey, "Missing converterKey for $key")
            assertEquals(obj.getValue("max_w").jsonPrimitive.int, profile.width, "max_w mismatch for $key")
            assertEquals(obj.getValue("max_h").jsonPrimitive.int, profile.height, "max_h mismatch for $key")
            assertEquals(obj.getValue("grayscale").jsonPrimitive.boolean, profile.grayscale, "grayscale mismatch for $key")
        }

        val stops = root.getValue("stops").jsonArray
        assertEquals(stops.size, QualityProfiles.STOPS.size, "Quality stops count mismatch")
        for (el in stops) {
            val obj = el.jsonObject
            val stopNum = obj.getValue("stop").jsonPrimitive.int
            val actual = QualityProfiles.getProfile(stopNum)
            assertEquals(stopNum, actual.stop)
            assertEquals(obj.getValue("name").jsonPrimitive.content, actual.name, "Stop $stopNum name mismatch")
            assertEquals(obj.getValue("max_width").jsonPrimitive.int, actual.maxWidth, "Stop $stopNum max_width mismatch")
            assertEquals(obj.getValue("max_height").jsonPrimitive.int, actual.maxHeight, "Stop $stopNum max_height mismatch")
            assertEquals(
                obj.getValue("jpeg_quality").jsonPrimitive.int,
                (actual.jpegQuality * 100f).roundToInt(),
                "Stop $stopNum jpeg_quality mismatch"
            )
        }
    }
}
