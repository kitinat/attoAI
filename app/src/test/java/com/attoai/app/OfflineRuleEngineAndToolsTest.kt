package com.attoai.app

import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CommandRateLimiter
import com.attoai.app.core.InMemoryStore
import com.attoai.app.core.NavigationPort
import com.attoai.app.core.OfflineRuleEngine
import com.attoai.app.core.ToolRegistry
import com.attoai.app.core.ToolResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineRuleEngineAndToolsTest {

    private class FakeNav : NavigationPort {
        var lastDest: String? = null
        override fun navigateTo(destination: String): ToolResult {
            lastDest = destination
            return ToolResult(true, "เปิดแผนที่ไป $destination")
        }
    }

    @Test
    fun offlineRuleHandlesExtendedThaiCommandsAndEndConversation() = runTest {
        val fakeCar = FakeCarAdapter()
        val nav = FakeNav()
        var ended = false
        var now = 1000L
        val registry = ToolRegistry(
            carPort = fakeCar,
            memoryPort = InMemoryStore(),
            navigationPort = nav,
            rateLimiter = CommandRateLimiter(nowMs = { now }),
            onEndConversation = { ended = true }
        )
        val engine = OfflineRuleEngine(registry)
        val cfg = AppSettings()

        // Thai "เปิด" vs "ปิด" collision test
        val openAc = engine.handleThaiCommand("เปิดแอร์หน่อย", cfg)
        assertTrue(openAc.ok)
        assertEquals(true, fakeCar.snapshot.value.acOn)

        now += 1500L
        val temp = engine.handleThaiCommand("ตั้งแอร์ 21 องศา", cfg)
        assertTrue(temp.ok)
        assertEquals(21, fakeCar.snapshot.value.driverTempC)

        now += 1500L
        val maxCool = engine.handleThaiCommand("เปิดแอร์เย็นสุด", cfg)
        assertTrue(maxCool.ok)
        assertEquals(17, fakeCar.snapshot.value.driverTempC)

        now += 1500L
        val sunroof = engine.handleThaiCommand("เปิดซันรูฟ", cfg)
        assertTrue(sunroof.ok)
        assertEquals(100, fakeCar.snapshot.value.sunroofPercent)

        val charger = engine.handleThaiCommand("ช่วยหาสถานีชาร์จใกล้ๆ", cfg)
        assertTrue(charger.ok)
        assertTrue(nav.lastDest!!.contains("ชาร์จ") || nav.lastDest!!.contains("EV"))

        val endRes = registry.execute("end_conversation", emptyMap(), cfg)
        assertTrue(endRes.ok)
        assertTrue(ended)

        // Driving blocks tailgate in offline mode too
        fakeCar.simulateDriving(70)
        now += 1500L
        val blocked = engine.handleThaiCommand("เปิดฝาท้าย", cfg)
        assertFalse(blocked.ok)
    }

    @Test
    fun geminiFunctionDeclarationsExposeFullV04ToolSet() {
        val registry = ToolRegistry(carPort = FakeCarAdapter())
        val decls = registry.geminiFunctionDeclarations()
        val names = (0 until decls.length()).map { decls.getJSONObject(it).getString("name") }.toSet()
        assertTrue(names.containsAll(listOf(
            "ac_power", "ac_temp", "ac_fan", "ac_auto", "ac_max_cool", "ac_recirculation",
            "ac_sync", "ac_outlet", "defrost", "window_control", "sunroof_control",
            "open_tailgate", "ambient_light",
            "cabin_light", "wireless_charger", "screen_brightness",
            "car_setting", "get_car_status", "get_vehicle_info", "find_charger",
            "end_conversation", "navigate_to", "media_control", "save_memory",
            "recall_memory", "set_timer", "get_time"
        )))
        // Gated on the first-batch Atto 3: never advertised to the model.
        listOf("seat_heat", "seat_vent", "seat_memory", "hud_control").forEach {
            assertTrue(it, it !in names)
        }
    }
}
