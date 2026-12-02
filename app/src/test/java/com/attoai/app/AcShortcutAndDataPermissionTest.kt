package com.attoai.app

import com.attoai.app.car.BridgeValueMapper
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.car.SocketBridgeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarErrorKind
import com.attoai.app.core.CarPort
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.Gear
import com.attoai.app.core.SafetyGate
import com.attoai.app.core.ToolRegistry
import com.attoai.app.core.ToolResult
import com.attoai.app.core.VerifyVerdict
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
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * "Open BYD's AC screen" shortcut (alternative B after the BYD SDK turned out to be unusable) and
 * the general "BYD refuses to let us read vehicle data" state.
 */
class AcShortcutAndDataPermissionTest {

    private val permissionError =
        "java.lang.SecurityException: Neither user 2000 nor current process has android.permission.BYDAUTO_AC_GET."

    /** JSON-line server that records requests and answers with [responder]. */
    private fun bridgeServer(responder: (JSONObject) -> JSONObject): Pair<ServerSocket, MutableList<JSONObject>> {
        val server = ServerSocket(0)
        val seen = CopyOnWriteArrayList<JSONObject>()
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                client.use { sock ->
                    val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                    val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                    val line = reader.readLine() ?: return@use
                    val req = JSONObject(line)
                    seen.add(req)
                    writer.write(responder(req).put("id", req.optInt("id")).toString() + "\n")
                    writer.flush()
                }
            }
        }
        return server to seen
    }

    @Test
    fun openAcScreenSendsTheFixedOpWithNoParameters() = runTest {
        val (server, seen) = bridgeServer {
            JSONObject()
                .put("ok", true)
                .put(
                    "result",
                    JSONObject()
                        .put("component", "com.byd.airconditioning/.mainactivity.FullScreenMainActivity")
                        .put("launched", true)
                        .put("stderr", "")
                )
        }
        val adapter = SocketBridgeCarAdapter(port = server.localPort)
        val res = adapter.openAcScreen()
        server.close()

        assertTrue(res.ok)
        assertTrue(res.summary.contains("เปิดหน้าแอร์ BYD"))
        assertEquals("com.byd.airconditioning/.mainactivity.FullScreenMainActivity", res.data["component"])

        val req = seen.single()
        assertEquals("open_ac_screen", req.getString("op"))
        // Only id + op: the app never sends a component or any user text the bridge could execute.
        assertEquals(2, req.length())
    }

    @Test
    fun aBridgeThatCannotLaunchTheScreenReportsItHonestly() = runTest {
        val (server, _) = bridgeServer {
            JSONObject()
                .put("ok", true)
                .put(
                    "result",
                    JSONObject()
                        .put("component", "com.byd.airconditioning/.mainactivity.FullScreenMainActivity")
                        .put("launched", false)
                        .put("stderr", "Activity not found")
                )
        }
        val adapter = SocketBridgeCarAdapter(port = server.localPort)
        val res = adapter.openAcScreen()
        server.close()

        assertFalse(res.ok)
        assertEquals("screen_not_launched", res.error)
        assertTrue(res.summary.contains("Activity not found"))
    }

    @Test
    fun anOldBridgeAnswersUnknownOpAndThatIsNotANetworkError() = runTest {
        val (server, _) = bridgeServer { JSONObject().put("ok", false).put("error", "unknown_op") }
        val adapter = SocketBridgeCarAdapter(port = server.localPort)
        val res = adapter.openAcScreen()
        server.close()

        assertFalse(res.ok)
        assertEquals(BridgeValueMapper.CODE_BRIDGE_OUTDATED, res.error)
        assertEquals(BridgeValueMapper.BRIDGE_OUTDATED_MESSAGE, res.summary)
        assertEquals(CarErrorKind.NOT_SUPPORTED, res.errorKind)
    }

    @Test
    fun vehicleInfoPermissionErrorShowsNoValuesAndNeverAGuessedPark() = runTest {
        val (server, _) = bridgeServer { req ->
            if (req.optString("op") == "vehicle_info") {
                JSONObject().put("ok", true).put("result", JSONObject().put("error", permissionError))
            } else {
                JSONObject().put("ok", true).put("result", JSONObject().put("error", permissionError))
            }
        }
        val adapter = SocketBridgeCarAdapter(port = server.localPort)
        val snap = adapter.refresh()
        server.close()

        assertTrue(snap.carDataPermissionDenied)
        assertEquals(BridgeValueMapper.CAR_DATA_PERMISSION_MESSAGE, snap.carDataPermissionNote)
        assertEquals(Gear.UNKNOWN, snap.gear)
        assertNull(snap.speedKmh)
        assertNull(snap.batteryPercent)
        assertNull(snap.tailgateOpen)
        assertNull(snap.tyres.fl)
        assertNull(snap.tyres.rr)
    }

    @Test
    fun parkOnlyCommandsStayRefusedWhenTheGearCannotBeRead() {
        val snap = CarSnapshot(
            gear = Gear.UNKNOWN,
            speedKmh = null,
            tailgateOpen = null,
            carDataPermissionDenied = true,
            carDataPermissionNote = BridgeValueMapper.CAR_DATA_PERMISSION_MESSAGE
        )
        listOf("open_tailgate", "window_control", "sunroof_control").forEach { op ->
            val decision = SafetyGate.checkCarOp(op, snap, DrivingMode.DRIVER, "คุณพี่")
            assertFalse(op, decision.allowed)
            assertEquals(CarErrorKind.REFUSED, decision.errorKind)
            assertTrue(decision.reason!!.contains("เกียร์ P"))
        }
        // Even "0 km/h with an unknown gear" must not unlock a park-only command.
        val zeroButUnknown = snap.copy(speedKmh = 0)
        assertFalse(SafetyGate.checkCarOp("open_tailgate", zeroButUnknown, DrivingMode.DRIVER).allowed)
    }

    @Test
    fun theShortcutIsReachableThroughTheToolLayerWithoutAcPermission() = runTest {
        val res = ToolRegistry(carPort = FakeCarAdapter())
            .execute("open_ac_screen", emptyMap(), AppSettings())
        assertTrue(res.ok)
        assertTrue(res.summary.contains("เปิดหน้าแอร์ BYD"))
    }

    @Test
    fun unknownOpWordingDoesNotCatchRealTransportFailures() {
        assertTrue(BridgeValueMapper.isUnknownOpError("unknown_op"))
        assertTrue(BridgeValueMapper.isUnknownOpError("unknown op: open_ac_screen"))
        assertFalse(BridgeValueMapper.isUnknownOpError("connection refused"))
        assertFalse(BridgeValueMapper.isUnknownOpError("timeout"))
        assertFalse(BridgeValueMapper.isUnknownOpError(permissionError))
    }
}
