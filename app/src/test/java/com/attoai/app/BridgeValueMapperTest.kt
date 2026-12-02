package com.attoai.app

import com.attoai.app.car.BridgeValueMapper
import com.attoai.app.core.Gear
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mappings between what carbridge-lite sends and what attoAI expects, built from mock bridge JSON.
 * Gear codes come from the bridge itself (1 = P, 4 = D; -1 = getter threw) and tyre values may be
 * bar, psi or broken — the app must never fabricate or double-convert them.
 */
class BridgeValueMapperTest {

    // --- gear -------------------------------------------------------------------------------

    @Test
    fun numericBridgeGearMapsToTheRightGearAndNeverGuessesPark() {
        assertEquals(Gear.P, BridgeValueMapper.gearFromBridge(1))
        assertEquals(Gear.D, BridgeValueMapper.gearFromBridge(4))
        assertEquals(Gear.P, BridgeValueMapper.gearFromBridge("1"))
        // Codes the bridge can emit but this car batch has not confirmed → UNKNOWN, not P.
        assertEquals(Gear.UNKNOWN, BridgeValueMapper.gearFromBridge(2))
        assertEquals(Gear.UNKNOWN, BridgeValueMapper.gearFromBridge(3))
        // -1 is BydSdk's "getter threw" fallback.
        assertEquals(Gear.UNKNOWN, BridgeValueMapper.gearFromBridge(-1))
    }

    @Test
    fun lowercaseAndLetterGearNamesStillMap() {
        assertEquals(Gear.P, BridgeValueMapper.gearFromBridge("p"))
        assertEquals(Gear.D, BridgeValueMapper.gearFromBridge("d"))
        assertEquals(Gear.R, BridgeValueMapper.gearFromBridge("r"))
        assertEquals(Gear.N, BridgeValueMapper.gearFromBridge(" n "))
    }

    @Test
    fun junkGearIsUnknownAndFlaggedForOneDiagnosticLog() {
        assertEquals(Gear.UNKNOWN, BridgeValueMapper.gearFromBridge("X9"))
        assertEquals(Gear.UNKNOWN, BridgeValueMapper.gearFromBridge(""))
        assertEquals(Gear.UNKNOWN, BridgeValueMapper.gearFromBridge(null))
        assertTrue(BridgeValueMapper.gearIsUnmapped("X9"))
        assertTrue(BridgeValueMapper.gearIsUnmapped(2))
        assertFalse(BridgeValueMapper.gearIsUnmapped(1))
        assertFalse(BridgeValueMapper.gearIsUnmapped(""))
        assertFalse(BridgeValueMapper.gearIsUnmapped(null))
    }

    @Test
    fun gearIsReadFromRealBridgeJsonShape() {
        val vehicleInfo = JSONObject("""{"battery_percent":72,"tyre_fl":245,"gear":1,"speed_kmh":0.0}""")
        assertEquals(Gear.P, BridgeValueMapper.gearFromBridge(vehicleInfo.opt("gear")))
        val driving = JSONObject("""{"gear":4}""")
        assertEquals(Gear.D, BridgeValueMapper.gearFromBridge(driving.opt("gear")))
    }

    // --- tyre pressure ----------------------------------------------------------------------

    @Test
    fun barReadingsPassThroughUnchanged() {
        assertEquals(2.45, BridgeValueMapper.tyreBarFromBridge(2.45)!!, 1e-9)
        assertEquals(2.30, BridgeValueMapper.tyreBarFromBridge(2.30)!!, 1e-9)
    }

    @Test
    fun psiReadingsAreConvertedBackToBarSoTheUiShowsThemOnce() {
        val psi = 2.45 * BridgeValueMapper.PSI_PER_BAR      // 35.53 psi
        val bar = BridgeValueMapper.tyreBarFromBridge(psi)!!
        assertEquals(2.45, bar, 1e-6)
        // Round-tripping through the UI formatter returns the original psi, no double conversion.
        assertEquals("35.5", com.attoai.app.core.TyreUnits.formatPsi(bar))
    }

    @Test
    fun brokenReadingsBecomeNullSoTheUiShowsADash() {
        assertNull(BridgeValueMapper.tyreBarFromBridge(null))
        assertNull(BridgeValueMapper.tyreBarFromBridge(0.0))
        assertNull(BridgeValueMapper.tyreBarFromBridge(0.8))
        assertNull(BridgeValueMapper.tyreBarFromBridge(Double.NaN))
    }

    @Test
    fun tyreValuesFromMockBridgeJsonAreNormalised() {
        val info = JSONObject("""{"tyre_fl":2.45,"tyre_fr":35.5,"tyre_rl":0.0,"tyre_rr":2.4}""")
        assertEquals(2.45, BridgeValueMapper.tyreBarFromBridge(info.optDouble("tyre_fl"))!!, 1e-9)
        assertEquals(2.4478, BridgeValueMapper.tyreBarFromBridge(info.optDouble("tyre_fr"))!!, 0.001)
        assertNull(BridgeValueMapper.tyreBarFromBridge(info.optDouble("tyre_rl")))
        assertEquals(2.4, BridgeValueMapper.tyreBarFromBridge(info.optDouble("tyre_rr"))!!, 1e-9)
    }

    // --- request parameters ----------------------------------------------------------------

    @Test
    fun tailgateUsesTheOpenFlagTheBridgeReads() {
        val open = BridgeValueMapper.tailgateParams(true)
        assertEquals(true, open["open"])
        assertTrue((open["action"] as String) == "open")

        val close = BridgeValueMapper.tailgateParams(false)
        assertEquals(false, close["open"])
        assertTrue((close["action"] as String) == "close")
    }

    @Test
    fun windowUsesWhichNotTargetSoItDoesNotHitAllWindows() {
        val params = BridgeValueMapper.windowParams("all", "vent")
        assertEquals("all", params["which"])
        assertEquals("vent", params["action"])
        assertFalse(params.containsKey("target"))
    }

    // --- error wording ----------------------------------------------------------------------

    @Test
    fun bridgeErrorsAreExplainedInPlainThai() {
        assertTrue(BridgeValueMapper.readableError("tailgate only in P").contains("เกียร์ P"))
        assertTrue(BridgeValueMapper.readableError("windows fully open only below 80 km/h").contains("80"))
        assertTrue(BridgeValueMapper.readableError("ac_off").contains("แอร์ปิด"))
        assertTrue(BridgeValueMapper.readableError("ClassNotFoundException: FeatureId=0").contains("ไม่รองรับ"))
        assertEquals(
            BridgeValueMapper.AC_PERMISSION_MESSAGE,
            BridgeValueMapper.readableError("SecurityException: denied")
        )
        assertTrue(BridgeValueMapper.readableError("weird_failure").contains("weird_failure"))
        assertTrue(BridgeValueMapper.readableError(null).contains("ไม่ตอบรับ"))
    }
}
