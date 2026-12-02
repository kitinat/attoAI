package com.attoai.app

import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.ToolRegistry
import com.attoai.app.core.TyreUnits
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tyre pressure is reported in bar by the car bridge and shown in psi.
 * These tests pin the conversion, the unknown-value fallback, and that the
 * vehicle-info tool hands the AI psi values too (UI and speech never disagree).
 */
class TyreUnitsTest {

    @Test
    fun barConvertsToPsiAndKeepOneDecimal() {
        assertEquals(14.5037738, TyreUnits.barToPsi(1.0), 1e-9)
        assertEquals("35.5", TyreUnits.formatPsi(2.45))
        assertEquals("34.8", TyreUnits.formatPsi(2.40))
        assertEquals("31.9", TyreUnits.formatPsi(2.20))
        assertEquals("35.5 psi", TyreUnits.formatPsiWithUnit(2.45))
    }

    @Test
    fun lowThresholdIsUnchangedInBarAndExposedInPsi() {
        assertEquals(2.35, TyreUnits.LOW_THRESHOLD_BAR, 1e-9)
        assertEquals(34.1, TyreUnits.lowThresholdPsi, 0.05)
    }

    @Test
    fun unknownPressureRendersDashNeverZero() {
        assertEquals("—", TyreUnits.formatPsi(null))
        assertEquals("—", TyreUnits.formatPsiWithUnit(null))
    }

    @Test
    fun vehicleInfoToolMirrorsBarReadingsAsPsi() = runBlocking {
        val car = FakeCarAdapter()
        val res = ToolRegistry(carPort = car).execute("get_vehicle_info", emptyMap(), AppSettings())
        assertTrue(res.ok)
        assertEquals(2.45, (res.data["tyre_fl"] as Number).toDouble(), 0.001)
        assertEquals(35.5, (res.data["tyre_fl_psi"] as Number).toDouble(), 0.001)
        assertEquals(35.5, (res.data["tyre_rr_psi"] as Number).toDouble(), 0.001)
    }
}
