package com.attoai.app

import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.Gear
import com.attoai.app.core.SafetyGate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyGateTest {

    @Test
    fun tailgateBlockedWhileDriving() {
        val driving = CarSnapshot(gear = Gear.D, speedKmh = 65)
        val res = SafetyGate.checkCarOp("open_tailgate", driving, DrivingMode.DRIVER)
        assertFalse(res.allowed)
        assertTrue(res.reason!!.contains("เกียร์ P"))
    }

    @Test
    fun tailgateBlockedWhenTelemetryUnknownFailClosed() {
        val unknown = CarSnapshot(gear = Gear.UNKNOWN, speedKmh = null)
        assertFalse(SafetyGate.checkCarOp("open_tailgate", unknown, DrivingMode.DRIVER).allowed)
    }

    @Test
    fun tailgateAllowedInParkZeroSpeed() {
        val parked = CarSnapshot(gear = Gear.P, speedKmh = 0)
        assertTrue(SafetyGate.checkCarOp("open_tailgate", parked, DrivingMode.DRIVER).allowed)
    }

    @Test
    fun acAllowedWhileDriving() {
        val driving = CarSnapshot(gear = Gear.D, speedKmh = 80)
        assertTrue(SafetyGate.checkCarOp("ac_temp", driving, DrivingMode.DRIVER).allowed)
    }

    @Test
    fun passengerModeAllowsAcAndBlocksWindowsAndTailgate() {
        val parked = CarSnapshot(gear = Gear.P, speedKmh = 0)
        assertTrue(SafetyGate.checkCarOp("ac_temp", parked, DrivingMode.PASSENGER).allowed)
        assertFalse(SafetyGate.checkCarOp("window_control", parked, DrivingMode.PASSENGER).allowed)
        assertFalse(SafetyGate.checkCarOp("open_tailgate", parked, DrivingMode.PASSENGER).allowed)
    }

    @Test
    fun settingsLockedWhenMovingOrUnknownSpeed() {
        assertTrue(SafetyGate.checkSettingsAccess(CarSnapshot(gear = Gear.P, speedKmh = 0)).allowed)
        assertFalse(SafetyGate.checkSettingsAccess(CarSnapshot(gear = Gear.D, speedKmh = 25)).allowed)
        assertFalse(SafetyGate.checkSettingsAccess(CarSnapshot(gear = Gear.D, speedKmh = 10)).allowed)
        assertFalse(SafetyGate.checkSettingsAccess(CarSnapshot(gear = Gear.UNKNOWN, speedKmh = null)).allowed)
    }
}
