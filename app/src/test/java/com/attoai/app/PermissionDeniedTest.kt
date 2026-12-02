package com.attoai.app

import com.attoai.app.car.BridgeValueMapper
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.car.SocketBridgeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarErrorKind
import com.attoai.app.core.CarPort
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.Gear
import com.attoai.app.core.ToolResult
import com.attoai.app.core.ToolRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * BYD refuses our process the HVAC permission (real S1 evidence: "Neither user 2000 nor current
 * process has android.permission.BYDAUTO_AC_COMMON"). The app must say that plainly, disable the AC
 * controls, and stop sending AC commands for the rest of the session.
 */
class PermissionDeniedTest {

    private val realSecurityError =
        "java.lang.SecurityException: Neither user 2000 nor current process has android.permission.BYDAUTO_AC_COMMON."

    @Test
    fun theRealSecurityExceptionIsRecognisedAsPermissionDeniedNotAsNetwork() {
        assertTrue(BridgeValueMapper.isPermissionError(realSecurityError))
        assertTrue(BridgeValueMapper.isPermissionError("SecurityException: denied"))
        assertTrue(BridgeValueMapper.isPermissionError("no android.permission.BYDAUTO_AC_COMMON"))
        assertEquals(
            BridgeValueMapper.AC_PERMISSION_MESSAGE,
            BridgeValueMapper.readableError(realSecurityError)
        )
        assertTrue(BridgeValueMapper.AC_PERMISSION_MESSAGE.contains("สิทธิ์ BYD"))
    }

    @Test
    fun transportProblemsAreNeverReportedAsCarPermission() {
        listOf(
            "connection refused",
            "java.net.ConnectException: Connection refused",
            "SocketTimeoutException: timeout",
            "EHOSTUNREACH",
            "broken pipe",
            "transport_error"
        ).forEach { raw ->
            assertFalse(raw, BridgeValueMapper.isPermissionError(raw))
            assertFalse(raw, BridgeValueMapper.readableError(raw).contains("สิทธิ์ BYD"))
        }
    }

    @Test
    fun toolLayerRefusesAcCommandsWithoutTouchingTheCarOncePermissionWasDenied() = runTest {
        val car = RecordingCar(denied = true)
        val registry = ToolRegistry(carPort = car)
        val cfg = AppSettings()

        val res = registry.execute("ac_temp", mapOf("celsius" to 24), cfg)
        assertFalse(res.ok)
        assertEquals(BridgeValueMapper.CODE_PERMISSION_DENIED, res.error)
        assertEquals(CarErrorKind.PERMISSION_DENIED, res.errorKind)
        assertTrue(res.summary.contains("สิทธิ์ BYD"))
        assertEquals("no AC command may reach the car", 0, car.acCalls.get())

        // Every other AC op is refused the same way, still without touching the car.
        listOf(
            registry.execute("ac_fan", mapOf("level" to 3), cfg),
            registry.execute("ac_power", mapOf("on" to true), cfg),
            registry.execute("defrost", mapOf("target" to "front", "on" to true), cfg)
        ).forEach {
            assertEquals(BridgeValueMapper.CODE_PERMISSION_DENIED, it.error)
        }
        assertEquals(0, car.acCalls.get())
    }

    @Test
    fun bridgeRefusalIsCachedAndTheSecondCommandNeverHitsTheSocket() = runTest {
        val server = ServerSocket(0)
        val connections = AtomicInteger(0)
        val worker = thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                connections.incrementAndGet()
                client.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                    val writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
                    val line = reader.readLine() ?: return@use
                    val id = JSONObject(line).optInt("id")
                    writer.write(
                        JSONObject()
                            .put("id", id)
                            .put("ok", false)
                            .put("error", realSecurityError)
                            .toString() + "\n"
                    )
                    writer.flush()
                }
            }
        }

        val adapter = SocketBridgeCarAdapter(port = server.localPort)
        val first = adapter.setAcFan(3)
        assertFalse(first.ok)
        assertEquals(BridgeValueMapper.CODE_PERMISSION_DENIED, first.error)
        assertEquals(CarErrorKind.PERMISSION_DENIED, first.errorKind)
        assertTrue(adapter.snapshot.value.acPermissionDenied)
        assertTrue(adapter.snapshot.value.acPermissionNote!!.contains("สิทธิ์ BYD"))

        val connectionsAfterFirst = connections.get()
        val second = adapter.setAcTemp(25)
        assertEquals(BridgeValueMapper.CODE_PERMISSION_DENIED, second.error)
        assertEquals("a cached refusal must not open another socket", connectionsAfterFirst, connections.get())

        // Non-AC commands are untouched by the AC refusal.
        runCatching { adapter.setWirelessCharger(false) }
        server.close()
        worker.join(500)
        adapter.resetPermissionState()
        assertFalse(adapter.snapshot.value.acPermissionDenied)
    }

    @Test
    fun fakeCarNeverReportsPermissionDenied() = runTest {
        val fake = FakeCarAdapter()
        assertFalse(fake.snapshot.value.acPermissionDenied)
        assertTrue(ToolRegistry(carPort = fake).execute("ac_temp", mapOf("celsius" to 22), AppSettings()).ok)
    }

    /** Minimal CarPort that counts AC calls so "do not touch the car" can be asserted. */
    private class RecordingCar(private val denied: Boolean) : CarPort {
        val acCalls = AtomicInteger(0)
        private val state = MutableStateFlow(
            CarSnapshot(gear = Gear.P, acPermissionDenied = denied, acPermissionNote = if (denied) BridgeValueMapper.AC_PERMISSION_MESSAGE else null)
        )
        override val snapshot: MutableStateFlow<CarSnapshot> = state

        private fun ac(): ToolResult {
            acCalls.incrementAndGet()
            return ToolResult(true, "should not be called")
        }

        override suspend fun refresh(): CarSnapshot = state.value
        override suspend fun getVehicleInfo(): ToolResult = ToolResult(true, "ok")
        override suspend fun setAcPower(on: Boolean) = ac()
        override suspend fun setAcTemp(celsius: Int) = ac()
        override suspend fun setAcFan(level: Int) = ac()
        override suspend fun setAcAuto(on: Boolean) = ac()
        override suspend fun setAcMaxCool(on: Boolean) = ac()
        override suspend fun setAcRecirculation(on: Boolean) = ac()
        override suspend fun setAcSync(on: Boolean) = ac()
        override suspend fun setAcOutlet(mode: String) = ac()
        override suspend fun setDefrost(target: String, on: Boolean) = ac()
        override suspend fun setWindows(action: String) = ToolResult(true, "ok")
        override suspend fun setSunroof(action: String) = ToolResult(true, "ok")
        override suspend fun setSeatHeat(seat: String, level: Int) = ToolResult(true, "ok")
        override suspend fun setSeatVent(seat: String, level: Int) = ToolResult(true, "ok")
        override suspend fun setSeatMemory(slot: Int) = ToolResult(true, "ok")
        override suspend fun setTailgate(open: Boolean) = ToolResult(true, "ok")
        override suspend fun setAmbientLight(on: Boolean, color: String?) = ToolResult(true, "ok")
        override suspend fun setCabinLight(on: Boolean) = ToolResult(true, "ok")
        override suspend fun setWirelessCharger(on: Boolean) = ToolResult(true, "ok")
        override suspend fun setScreenBrightness(percent: Int) = ToolResult(true, "ok")
        override suspend fun setHud(on: Boolean) = ToolResult(true, "ok")
        override suspend fun setCarSetting(name: String, value: String) = ToolResult(true, "ok")
    }
}
