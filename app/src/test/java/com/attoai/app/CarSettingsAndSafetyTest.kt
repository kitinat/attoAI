package com.attoai.app

import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSettingsCatalog
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.CommandRateLimiter
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.Gear
import com.attoai.app.core.SafetyGate
import com.attoai.app.core.ToolRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarSettingsAndSafetyTest {

    @Test
    fun catalogHasExact38SettingsAndExact5ParkLocks() {
        assertEquals(38, CarSettingsCatalog.all.size)
        val expectedParkLocks = setOf(
            "daytime_running_light",
            "auto_lock_when_driving",
            "unlock_driver_door_only",
            "key_hold_opens_windows",
            "handle_hold_opens_windows"
        )
        assertEquals(expectedParkLocks, CarSettingsCatalog.parkRequiredNames)
        assertEquals(5, CarSettingsCatalog.all.count { it.requiresPark })
    }

    @Test
    fun parkLockedSettingsAreBlockedWhileDrivingAndAllowedInPark() = runTest {
        val fakeCar = FakeCarAdapter()
        val registry = ToolRegistry(carPort = fakeCar)
        val cfg = AppSettings()

        // Driving at 60 km/h -> 5 P-gear settings must be refused
        fakeCar.simulateDriving(60)
        for (name in CarSettingsCatalog.parkRequiredNames) {
            val res = registry.execute("car_setting", mapOf("name" to name, "value" to "on"), cfg)
            assertFalse("Expected $name to be blocked while driving", res.ok)
        }

        // Non-P setting must still be allowed while driving
        val allowed = registry.execute("car_setting", mapOf("name" to "loudness", "value" to "on"), cfg)
        assertTrue(allowed.ok)

        // Parked in P, 0 km/h -> P-gear setting allowed
        fakeCar.simulateParked()
        val parkedRes = registry.execute("car_setting", mapOf("name" to "daytime_running_light", "value" to "off"), cfg)
        assertTrue(parkedRes.ok)
        assertEquals("off", fakeCar.snapshot.value.carSettings["daytime_running_light"])
    }

    @Test
    fun unknownSnapshotFailsClosedWithoutFabricatedNumbers() = runTest {
        val unknown = CarSnapshot.unknown()
        assertEquals(Gear.UNKNOWN, unknown.gear)
        assertNull(unknown.batteryPercent)
        assertNull(unknown.rangeKm)
        assertNull(unknown.tyres.fl)
        assertNull(unknown.tyres.fr)
        assertNull(unknown.tyres.rl)
        assertNull(unknown.tyres.rr)

        assertFalse(SafetyGate.checkSettingsAccess(unknown).allowed)
        assertFalse(SafetyGate.checkCarOp("open_tailgate", unknown, DrivingMode.DRIVER).allowed)
        assertFalse(SafetyGate.checkCarOp("car_setting", unknown, DrivingMode.DRIVER, settingName = "auto_lock_when_driving").allowed)
    }

    @Test
    fun rateLimiterEnforcesAc1000msAndBodywork800ms() {
        var clock = 10_000L
        val limiter = CommandRateLimiter(nowMs = { clock })

        assertTrue(limiter.checkAndRecord("ac_temp").allowed)
        clock += 500L
        assertFalse(limiter.checkAndRecord("ac_temp").allowed)
        clock += 550L
        assertTrue(limiter.checkAndRecord("ac_temp").allowed)

        assertTrue(limiter.checkAndRecord("window_control").allowed)
        clock += 400L
        assertFalse(limiter.checkAndRecord("sunroof_control").allowed)
        clock += 450L
        assertTrue(limiter.checkAndRecord("sunroof_control").allowed)
    }

    @Test
    fun fullCarOpsExecuteThroughFakeCarAdapter() = runTest {
        val fakeCar = FakeCarAdapter()
        var now = 1000L
        val registry = ToolRegistry(carPort = fakeCar, rateLimiter = CommandRateLimiter(nowMs = { now }))
        val cfg = AppSettings()

        assertTrue(registry.execute("ac_auto", mapOf("on" to true), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("ac_max_cool", mapOf("on" to true), cfg).ok)
        assertEquals(17, fakeCar.snapshot.value.driverTempC)
        now += 1500L
        assertTrue(registry.execute("ac_recirculation", mapOf("on" to false), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("ac_sync", mapOf("on" to false), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("ac_outlet", mapOf("mode" to "feet"), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("defrost", mapOf("target" to "front", "on" to true), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("sunroof_control", mapOf("action" to "tilt"), cfg).ok)
        now += 1500L
        // Seat heat / vent / memory are gated on the first-batch Atto 3 (see CarFeatureGate).
        assertEquals("feature_unverified", registry.execute("seat_heat", mapOf("level" to 2), cfg).error)
        now += 1500L
        assertEquals("feature_unverified", registry.execute("seat_vent", mapOf("level" to 1), cfg).error)
        now += 1500L
        assertEquals("feature_unverified", registry.execute("seat_memory", mapOf("slot" to 2), cfg).error)
        now += 1500L
        assertTrue(registry.execute("ambient_light", mapOf("on" to true, "color" to "purple"), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("cabin_light", mapOf("on" to true), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("wireless_charger", mapOf("on" to false), cfg).ok)
        now += 1500L
        assertTrue(registry.execute("screen_brightness", mapOf("percent" to 85), cfg).ok)
        now += 1500L
        assertEquals("feature_unverified", registry.execute("hud_control", mapOf("on" to true), cfg).error)
        assertTrue(registry.execute("get_vehicle_info", emptyMap(), cfg).ok)
    }
}
