package com.attoai.app

import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.CommandRateLimiter
import com.attoai.app.core.Gear
import com.attoai.app.core.ToolRegistry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class W1OfflineFanTest {
    @Test
    fun parkedSimulatedCarReadsBackFanChangeAndRestoresOriginalState() = runTest {
        val before = CarSnapshot(gear = Gear.P, fanLevel = 3, acOn = true, acAuto = false)
        val car = FakeCarAdapter(before)
        var now = 10_000L
        val registry = ToolRegistry(carPort = car, rateLimiter = CommandRateLimiter(nowMs = { now }))
        val settings = AppSettings(useLiveBridge = false)

        assertEquals(Gear.P, car.refresh().gear)
        assertEquals(0.0, car.refresh().speedKmh?.toDouble())
        assertTrue(registry.execute("ac_fan", mapOf("level" to 4), settings).ok)
        assertEquals(before.copy(fanLevel = 4), car.refresh())

        now += 2_000L
        assertTrue(registry.execute("ac_fan", mapOf("level" to 3), settings).ok)
        assertEquals(before, car.refresh())
    }

    @Test
    fun rejectedSimulatedFanRequestLeavesOriginalStateIntact() = runTest {
        val before = CarSnapshot(gear = Gear.P, fanLevel = 3, acOn = true)
        val car = FakeCarAdapter(before)
        val registry = ToolRegistry(carPort = car)

        assertFalse(registry.execute("ac_fan", mapOf("level" to 8), AppSettings(useLiveBridge = false)).ok)
        assertEquals(before, car.refresh())
    }
}
