package com.attoai.app

import com.attoai.app.car.BridgeValueMapper
import com.attoai.app.car.LiveCarMapper
import com.attoai.app.car.SocketBridgeCarAdapter
import com.attoai.app.core.CarErrorKind
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.Gear
import com.attoai.app.core.SafetyGate
import com.attoai.app.core.TyreUnits
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * The exact payloads measured on the car on 30 Nov (BYD Atto 3, DiLink 3.0, bridge `--s1-read-only`,
 * 192.168.1.58). These tests pin the real contract, the kPa → psi conversion, the 65534/-1 "no data"
 * markers, and that a refused read never invents a park.
 */
class LiveCarDataMappingTest {

    /** Verbatim from the car run — do not "tidy" these numbers, they are the contract. */
    private val statusJson = """
        {"ac_on":false,"driver_c":24,"passenger_c":24,"outside_c":28,"fan":0,"outlet":"face",
         "auto":false,"compressor":false,"recirculation":true,"seat_heat_driver":65534,
         "seat_heat_passenger":65534,"windows_open_percent":[0,0,0,0],"tailgate_open":false,
         "speed_kmh":0}
    """.trimIndent()

    private val vehicleInfoJson = """
        {"battery_percent":63,"range_km":282,"odometer_km":93486,"consumption_avg_x10":13,
         "consumption_recent_x10":11,"charge_power_kw":0,"charge_gun":1,"tyre_fl":267,
         "tyre_fr":275,"tyre_rl":275,"tyre_rr":265,"gear":1,"speed_kmh":0}
    """.trimIndent()

    private fun liveSnapshot() = LiveCarMapper.fromBridge(
        status = JSONObject(statusJson),
        info = JSONObject(vehicleInfoJson)
    )

    // --- the real payload ----------------------------------------------------------------

    @Test
    fun theRealCarPayloadFillsEveryFieldWithTheMeasuredNumber() {
        val snap = liveSnapshot()

        assertEquals(Gear.P, snap.gear)
        assertEquals(0, snap.speedKmh)
        assertEquals(63, snap.batteryPercent)
        assertEquals(282, snap.rangeKm)
        assertEquals(93486, snap.odometerKm)
        assertEquals(true, snap.chargeGunConnected)
        assertEquals(0.0, snap.chargePowerKw!!, 1e-9)
        assertEquals(1.3, snap.consumptionAvgL100!!, 1e-9)
        assertEquals(1.1, snap.consumptionRecentL100!!, 1e-9)

        assertEquals(false, snap.acOn)
        assertEquals(24, snap.driverTempC)
        assertEquals(24, snap.passengerTempC)
        assertEquals(0, snap.fanLevel)
        assertEquals(false, snap.acAuto)
        assertEquals(false, snap.compressorOn)
        assertEquals(true, snap.acRecirculation)
        assertEquals("face", snap.acOutlet)
        assertEquals(28, snap.outsideTempC)
        assertEquals(0, snap.windowsOpenPercent)
        assertEquals(false, snap.tailgateOpen)

        assertEquals(2.67, snap.tyres.fl!!, 1e-9)
        assertEquals(2.75, snap.tyres.fr!!, 1e-9)
        assertEquals(2.75, snap.tyres.rl!!, 1e-9)
        assertEquals(2.65, snap.tyres.rr!!, 1e-9)
        assertFalse(snap.isSimulated)
    }

    @Test
    fun theRealTyreReadingsRenderAsPsiNotAsHugeBars() {
        val snap = liveSnapshot()
        assertEquals("38.7", TyreUnits.formatPsi(snap.tyres.fl))
        assertEquals("39.9", TyreUnits.formatPsi(snap.tyres.fr))
        assertEquals("38.4", TyreUnits.formatPsi(snap.tyres.rr))
        assertFalse(snap.tyres.hasLowTyre())
    }

    @Test
    fun tyreConversionGoesKpaToPsiDirectly() {
        assertEquals(6.894757, TyreUnits.KPA_PER_PSI, 1e-9)
        assertEquals(38.7, TyreUnits.kpaToPsi(267.0), 0.05)
        assertEquals("38.7", TyreUnits.formatKpaAsPsi(267.0))
        assertEquals("—", TyreUnits.formatKpaAsPsi(null))
        assertEquals(2.67, TyreUnits.kpaToBar(267.0), 1e-9)
    }

    // --- "no data" markers --------------------------------------------------------------

    @Test
    fun theCars65534AndMinusOneBothMeanNoReading() {
        // seat_heat 65534 (0xFFFE) is the car's "unknown" marker, not a 65534-level heater.
        val snap = liveSnapshot()
        assertNull(snap.driverSeatHeat)

        assertNull(BridgeValueMapper.valueOrNull(65534))
        assertNull(BridgeValueMapper.valueOrNull(-1))
        assertEquals(0, BridgeValueMapper.valueOrNull(0))
        assertNull(BridgeValueMapper.valueOrNull(null))
    }

    @Test
    fun consumptionAndChargeFlagsIgnoreSentinelValues() {
        assertEquals(1.3, BridgeValueMapper.fromX10(13)!!, 1e-9)
        assertNull(BridgeValueMapper.fromX10(0))
        assertNull(BridgeValueMapper.fromX10(-1))
        assertNull(BridgeValueMapper.fromX10(65534))

        assertEquals(true, BridgeValueMapper.chargeGunConnected(1))
        assertEquals(false, BridgeValueMapper.chargeGunConnected(0))
        assertNull(BridgeValueMapper.chargeGunConnected(2))
        assertNull(BridgeValueMapper.chargeGunConnected(null))
    }

    @Test
    fun aMissingFieldBecomesDashInsteadOfZero() {
        val snap = LiveCarMapper.fromBridge(
            status = JSONObject("""{"ac_on":false}"""),
            info = JSONObject("""{"battery_percent":63}""")
        )
        assertNull(snap.odometerKm)
        assertNull(snap.rangeKm)
        assertNull(snap.chargeGunConnected)
        assertNull(snap.chargePowerKw)
        assertNull(snap.consumptionAvgL100)
        assertNull(snap.driverTempC)
        assertNull(snap.passengerTempC)
        assertNull(snap.outsideTempC)
        assertNull(snap.fanLevel)
        assertNull(snap.tyres.fl)
        // gear missing entirely → UNKNOWN, never a guessed P
        assertEquals(Gear.UNKNOWN, snap.gear)
    }

    @Test
    fun gearOneIsParkButMinusOneIsNot() {
        val park = liveSnapshot()
        assertEquals(Gear.P, park.gear)

        val threw = LiveCarMapper.fromBridge(
            status = JSONObject("{}"),
            info = JSONObject("""{"gear":-1}""")
        )
        assertEquals(Gear.UNKNOWN, threw.gear)
    }

    // --- permission refusal keeps the old behaviour --------------------------------------

    @Test
    fun aRefusedReadShowsNothingAndNeverGuessesPark() {
        val snap = LiveCarMapper.fromBridge(
            status = JSONObject(statusJson).put("error", "java.lang.SecurityException: BYDAUTO_AC_COMMON"),
            info = JSONObject(vehicleInfoJson),
            carDataPermissionDenied = true
        )
        assertTrue(snap.carDataPermissionDenied)
        assertEquals(BridgeValueMapper.CAR_DATA_PERMISSION_MESSAGE, snap.carDataPermissionNote)
        assertEquals(Gear.UNKNOWN, snap.gear)
        assertNull(snap.speedKmh)
        assertNull(snap.odometerKm)
        assertNull(snap.batteryPercent)
        assertNull(snap.tyres.fl)
        assertNull(snap.tailgateOpen)
    }

    @Test
    fun safetyGateStillRefusesParkOnlyCommandsOnARealButUnreadGear() {
        val snap = liveSnapshot().copy(gear = Gear.UNKNOWN)
        listOf("open_tailgate", "window_control", "sunroof_control").forEach { op ->
            val decision = SafetyGate.checkCarOp(op, snap, DrivingMode.DRIVER, "คุณพี่")
            assertFalse(op, decision.allowed)
            assertEquals(CarErrorKind.REFUSED, decision.errorKind)
        }
        // With a real P the same command is allowed, so the refusal above is about the gear only.
        assertTrue(SafetyGate.checkCarOp("open_tailgate", liveSnapshot(), DrivingMode.DRIVER).allowed)
    }

    // --- end to end through the socket ---------------------------------------------------

    @Test
    fun theAdapterReadsTheRealPayloadsOffTheSocket() = runTest {
        val server = ServerSocket(0)
        val worker = thread(isDaemon = true) {
            repeat(2) {
                val client = server.accept()
                client.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                    val req = JSONObject(reader.readLine() ?: return@use)
                    val body = when (req.optString("op")) {
                        "status" -> statusJson
                        else -> vehicleInfoJson
                    }
                    writer.write(
                        JSONObject()
                            .put("id", req.optInt("id"))
                            .put("ok", true)
                            .put("result", JSONObject(body))
                            .toString()
                    )
                    writer.write("\n")
                    writer.flush()
                }
            }
        }
        try {
            val adapter = SocketBridgeCarAdapter(host = "127.0.0.1", port = server.localPort)
            val snap = adapter.refresh()

            assertEquals(Gear.P, snap.gear)
            assertEquals(63, snap.batteryPercent)
            assertEquals(282, snap.rangeKm)
            assertEquals(93486, snap.odometerKm)
            assertEquals(28, snap.outsideTempC)
            assertEquals(0, snap.fanLevel)
            assertEquals("38.7", TyreUnits.formatPsi(snap.tyres.fl))
            assertNull(snap.driverSeatHeat)
            assertNotNull(snap.chargeGunConnected)
            assertFalse(snap.carDataPermissionDenied)
        } finally {
            server.close()
            worker.join(1000)
        }
    }

    @Test
    fun anEmptySnapshotStillRendersDashesForTheNewFields() {
        val unknown: CarSnapshot = CarSnapshot.unknown(isSimulated = false)
        assertNull(unknown.odometerKm)
        assertNull(unknown.chargeGunConnected)
        assertNull(unknown.chargePowerKw)
        assertNull(unknown.consumptionAvgL100)
        assertNull(unknown.consumptionRecentL100)
        assertNull(unknown.passengerTempC)
        assertNull(unknown.compressorOn)
    }
}
