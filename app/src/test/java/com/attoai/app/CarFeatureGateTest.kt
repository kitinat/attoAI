package com.attoai.app

import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarFeatureGate
import com.attoai.app.core.CarSettingsCatalog
import com.attoai.app.core.ToolRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * First-batch Atto 3 Extended Range (MY2022) gate: HUD, seat heat/vent/memory, vent focus-avoid-sweep,
 * quick air purify, remote AC and the door-handle timer must be invisible in the settings list and
 * refused by the tool layer instead of looking like working features.
 */
class CarFeatureGateTest {

    @Test
    fun unverifiedSettingsAreHiddenFromTheSettingsList() {
        val visible = CarFeatureGate.visibleSettings(CarSettingsCatalog.all)
        val hidden = CarSettingsCatalog.all.size - visible.size
        assertEquals(CarFeatureGate.unverifiedSettingNames.size, hidden)
        assertEquals(24, visible.size)

        val visibleNames = visible.map { it.name }.toSet()
        listOf("hud", "hud_mode", "hud_brightness", "vent_sweep_driver", "quick_clean_air", "remote_ac_minutes", "door_handle_retract_minutes")
            .forEach { assertFalse(it, it in visibleNames) }
        listOf("mirror_auto_fold", "ac_auto_style", "wireless_charger", "loudness", "easy_entry_seat")
            .forEach { assertTrue(it, it in visibleNames) }
    }

    @Test
    fun gateBlocksOnlyUnverifiedOperations() {
        assertTrue(CarFeatureGate.blocks("hud_control"))
        assertTrue(CarFeatureGate.blocks("seat_heat"))
        assertTrue(CarFeatureGate.blocks("seat_vent"))
        assertTrue(CarFeatureGate.blocks("seat_memory"))
        assertTrue(CarFeatureGate.blocks("car_setting", "hud_mode"))
        assertTrue(CarFeatureGate.blocks("car_setting", "HUD_Brightness"))

        assertFalse(CarFeatureGate.blocks("car_setting", "loudness"))
        assertFalse(CarFeatureGate.blocks("car_setting", null))
        assertFalse(CarFeatureGate.blocks("ac_temp"))
    }

    @Test
    fun toolLayerRefusesUnverifiedFeaturesWithAReason() = runBlocking {
        val car = FakeCarAdapter()
        val registry = ToolRegistry(carPort = car)
        val cfg = AppSettings()

        val hud = registry.execute("hud_control", mapOf("on" to true), cfg)
        assertFalse(hud.ok)
        assertEquals("feature_unverified", hud.error)
        assertEquals(CarFeatureGate.REASON, hud.summary)

        val seatVent = registry.execute("seat_vent", mapOf("level" to 2), cfg)
        assertFalse(seatVent.ok)
        assertEquals("feature_unverified", seatVent.error)

        val hudSetting = registry.execute("car_setting", mapOf("name" to "hud_mode", "value" to "snow"), cfg)
        assertFalse(hudSetting.ok)
        assertEquals("feature_unverified", hudSetting.error)

        // Supported features keep working.
        assertTrue(registry.execute("ac_temp", mapOf("celsius" to 24), cfg).ok)
        assertTrue(registry.execute("car_setting", mapOf("name" to "loudness", "value" to "off"), cfg).ok)
    }

    @Test
    fun unverifiedFunctionsAreNotAdvertisedToTheModel() {
        val declarations = ToolRegistry(carPort = FakeCarAdapter()).geminiFunctionDeclarations().toString()
        listOf("hud_control", "seat_heat", "seat_vent", "seat_memory").forEach {
            assertFalse(it, declarations.contains("\"$it\""))
        }
        listOf("ac_temp", "open_tailgate", "car_setting").forEach {
            assertTrue(it, declarations.contains("\"$it\""))
        }
    }
}
