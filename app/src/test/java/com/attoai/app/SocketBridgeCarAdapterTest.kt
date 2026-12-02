package com.attoai.app

import com.attoai.app.car.SocketBridgeCarAdapter
import com.attoai.app.core.CarErrorKind
import com.attoai.app.core.Gear
import com.attoai.app.core.VerifyVerdict
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import kotlin.concurrent.thread

class SocketBridgeCarAdapterTest {

    @Test
    fun connectsReadsStatusVerifiesAndClassifiesErrors() = runTest {
        val server = ServerSocket(0)
        val port = server.localPort

        val worker = thread(isDaemon = true) {
            repeat(5) {
                val client = server.accept()
                client.use { s ->
                    val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                    val writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), Charsets.UTF_8))
                    val line = reader.readLine() ?: return@use
                    val req = JSONObject(line)
                    val op = req.optString("op")
                    val id = req.optInt("id")
                    val resp = when (op) {
                        "status" -> JSONObject()
                            .put("id", id)
                            .put("ok", true)
                            .put(
                                "result",
                                JSONObject()
                                    .put("gear", "P")
                                    .put("speed_kmh", 0)
                                    .put("ac_on", true)
                                    .put("driver_c", 23)
                                    .put("fan", 3)
                            )
                        "vehicle_info" -> JSONObject()
                            .put("id", id)
                            .put("ok", true)
                            .put(
                                "result",
                                JSONObject()
                                    .put("gear", "P")
                                    .put("speed_kmh", 0)
                                    .put("battery_percent", 76)
                                    .put("range_km", 318)
                                    .put("tyre_fl", 2.45)
                                    .put("tyre_fr", 2.45)
                                    .put("tyre_rl", 2.40)
                                    .put("tyre_rr", 2.40)
                            )
                        "ac_temp" -> JSONObject()
                            .put("id", id)
                            .put("ok", true)
                            .put("result", JSONObject().put("done", true).put("celsius", 22).put("verify_id", "v2"))
                        "verify" -> JSONObject()
                            .put("id", id)
                            .put("ok", true)
                            .put("result", JSONObject().put("verdict", "ok").put("op", "ac_temp").put("expect", 22).put("value", 22))
                        "hud" -> JSONObject()
                            .put("id", id)
                            .put("ok", false)
                            .put("error", "NOT_SUPPORTED on this trim")
                        else -> JSONObject().put("id", id).put("ok", true).put("result", JSONObject())
                    }
                    writer.write(resp.toString())
                    writer.write("\n")
                    writer.flush()
                }
            }
        }

        try {
            val adapter = SocketBridgeCarAdapter(host = "127.0.0.1", port = port, connectTimeoutMs = 1500, readTimeoutMs = 1500)
            adapter.refresh()
            val snap = adapter.snapshot.value
            assertEquals(Gear.P, snap.gear)
            assertEquals(76, snap.batteryPercent)
            assertEquals(318, snap.rangeKm)
            assertEquals(2.45, snap.tyres.fl!!, 0.001)

            val tempRes = adapter.setAcTemp(22)
            assertTrue(tempRes.ok)
            assertEquals(VerifyVerdict.OK, tempRes.verdict)

            val hudRes = adapter.setHud(true)
            assertFalse(hudRes.ok)
            assertEquals(VerifyVerdict.NOT_SUPPORTED, hudRes.verdict)
            assertEquals(CarErrorKind.NOT_SUPPORTED, hudRes.errorKind)
        } finally {
            server.close()
            worker.join(1000)
        }
    }

    @Test
    fun closedPortFailsClosedWithUnknownSnapshotAndTransportError() = runTest {
        val unusedPort = ServerSocket(0).use { it.localPort }
        val adapter = SocketBridgeCarAdapter(host = "127.0.0.1", port = unusedPort, connectTimeoutMs = 400, readTimeoutMs = 400)
        adapter.refresh()
        assertEquals(Gear.UNKNOWN, adapter.snapshot.value.gear)
        assertNull(adapter.snapshot.value.batteryPercent)

        val res = adapter.setAcPower(true)
        assertFalse(res.ok)
        assertEquals(CarErrorKind.TRANSPORT, res.errorKind)
    }
}
