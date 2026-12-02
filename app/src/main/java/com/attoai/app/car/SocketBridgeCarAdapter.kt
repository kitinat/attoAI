package com.attoai.app.car

import android.util.Log
import com.attoai.app.core.CarErrorKind
import com.attoai.app.core.CarPort
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.Gear
import com.attoai.app.core.ToolResult
import com.attoai.app.core.TyrePressures
import com.attoai.app.core.VerifyVerdict
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Live JSON-line TCP client for carbridge-lite (127.0.0.1:47811).
 * Protocol (HANDOFF_OPENBOT.md):
 *   -> {"id":7,"op":"ac_temp","celsius":24}
 *   <- {"id":7,"ok":true,"result":{"done":true,"celsius":24,"verify_id":"v2"},"ms":3}
 *   -> {"id":8,"op":"verify","vid":"v2"}
 *   <- {"id":8,"ok":true,"result":{"verdict":"ok","op":"ac_temp","expect":24,"value":24}}
 * Fail-closed: if bridge is unreachable, snapshot becomes CarSnapshot.unknown() (never fabricates values).
 */
class SocketBridgeCarAdapter(
    private val host: String = "127.0.0.1",
    private val port: Int = 47811,
    private val connectTimeoutMs: Int = 2000,
    private val readTimeoutMs: Int = 4000,
    /** This run's bridge token (read from the file the bridge wrote). Null = not configured yet. */
    private val tokenProvider: () -> String? = { null }
) : CarPort {

    private val idGen = AtomicInteger(1)

    /** Diagnostics: log each distinct unmapped raw value once, so a car session is not spammed. */
    @Volatile private var lastLoggedGearRaw: String? = null
    @Volatile private var lastLoggedParseFail: String? = null

    /**
     * Set once the car refuses the BYD HVAC permission in this session. Sticky on purpose: every
     * later AC command answers instantly with [BridgeValueMapper.AC_PERMISSION_MESSAGE] instead of
     * hammering the bridge again.
     */
    @Volatile private var acPermissionDenied = false
    private val _snapshot = MutableStateFlow(CarSnapshot.unknown(isSimulated = false))
    override val snapshot: StateFlow<CarSnapshot> = _snapshot.asStateFlow()

    override suspend fun refresh(): CarSnapshot = withContext(Dispatchers.IO) {
        val statusRes = sendRpc("status")
        val infoRes = sendRpc("vehicle_info")
        if (statusRes == null && infoRes == null) {
            _snapshot.value = CarSnapshot.unknown(isSimulated = false)
            return@withContext _snapshot.value
        }
        val st = statusRes?.optJSONObject("result")
        val vi = infoRes?.optJSONObject("result")
        if ((statusRes != null && st == null) || (infoRes != null && vi == null)) {
            logParseFailure("status/vehicle_info", statusRes, infoRes)
        }
        // The bridge reports the BYD refusal inside result.error rather than failing the RPC.
        listOfNotNull(st, vi).forEach { block ->
            if (BridgeValueMapper.isPermissionError(block.optString("error", ""))) markAcPermissionDenied()
        }
        // One diagnostic line per distinct unmapped gear code, so a car session is not spammed.
        val gearRaw = vi?.opt("gear") ?: st?.opt("gear")
        if (BridgeValueMapper.gearIsUnmapped(gearRaw)) {
            val raw = gearRaw?.toString()
            if (raw != lastLoggedGearRaw) {
                lastLoggedGearRaw = raw
                runCatching { Log.w(TAG, "gear ที่ bridge ส่งมาไม่รู้จัก: raw=$raw — แสดงเป็น UNKNOWN") }
            }
        }

        val dataPermissionDenied = listOfNotNull(st, vi)
            .any { BridgeValueMapper.isPermissionError(it.optString("error", "")) }
        if (dataPermissionDenied) markVehicleDataPermissionDenied()

        // One pure mapper owns every field, so the JSON contract is unit-tested without a car.
        _snapshot.value = LiveCarMapper.fromBridge(
            status = st,
            info = vi,
            acPermissionDenied = acPermissionDenied,
            carDataPermissionDenied = dataPermissionDenied
        )
        _snapshot.value
    }

    /** Stops sending AC commands for the rest of this session and clears the AC readings. */
    private fun markAcPermissionDenied() {
        if (acPermissionDenied) return
        acPermissionDenied = true
        runCatching { Log.w(TAG, "BYD ปฏิเสธสิทธิ์ระบบแอร์ (BYDAUTO_AC_COMMON) — หยุดส่งคำสั่งแอร์ในเซสชันนี้") }
        _snapshot.value = _snapshot.value.copy(
            acPermissionDenied = true,
            acPermissionNote = BridgeValueMapper.AC_PERMISSION_MESSAGE,
            acOn = null,
            driverTempC = null,
            fanLevel = null,
            acAuto = null,
            acMaxCool = null,
            acRecirculation = null,
            acSync = null,
            acOutlet = null,
            defrostFront = null,
            defrostRear = null
        )
    }

    /** The car refused permission to read gear / tyres / tailgate: show "—", never a guessed P. */
    private fun markVehicleDataPermissionDenied() {
        if (_snapshot.value.carDataPermissionDenied) return
        runCatching {
            Log.w(TAG, "BYD ปฏิเสธสิทธิ์อ่านข้อมูลรถ — แสดงเฉพาะค่าที่อ่านได้")
        }
        _snapshot.value = _snapshot.value.copy(
            carDataPermissionDenied = true,
            carDataPermissionNote = BridgeValueMapper.CAR_DATA_PERMISSION_MESSAGE,
            gear = Gear.UNKNOWN,
            speedKmh = null,
            batteryPercent = null,
            rangeKm = null,
            odometerKm = null,
            chargeGunConnected = null,
            chargePowerKw = null,
            consumptionAvgL100 = null,
            consumptionRecentL100 = null,
            tailgateOpen = null,
            windowsOpenPercent = null,
            tyres = TyrePressures(null, null, null, null)
        )
    }

    /**
     * Opens BYD's own HVAC screen through the bridge (fixed allowlist, no user parameters).
     * An old bridge answers `unknown_op`, which must read as "update the bridge", not as a network
     * failure.
     */
    override suspend fun openAcScreen(): ToolResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val resp = try {
            sendRpcOrThrow("open_ac_screen", emptyMap())
        } catch (e: Exception) {
            return@withContext ToolResult(
                false,
                "เชื่อมต่อ carbridge ไม่ได้ (${e.message ?: "offline"})",
                error = "transport_error",
                verdict = VerifyVerdict.ERROR,
                errorKind = CarErrorKind.TRANSPORT,
                durationMs = System.currentTimeMillis() - t0
            )
        }
        if (!resp.optBoolean("ok", false)) {
            val err = resp.optString("error", "bridge_error")
            if (BridgeValueMapper.isUnauthorizedError(err)) {
                return@withContext ToolResult(
                    false,
                    BridgeValueMapper.TOKEN_MISMATCH_MESSAGE,
                    error = BridgeValueMapper.CODE_UNAUTHORIZED,
                    verdict = VerifyVerdict.ERROR,
                    errorKind = CarErrorKind.REFUSED,
                    durationMs = System.currentTimeMillis() - t0
                )
            }
            if (BridgeValueMapper.isUnknownOpError(err)) {
                return@withContext ToolResult(
                    false,
                    BridgeValueMapper.BRIDGE_OUTDATED_MESSAGE,
                    error = BridgeValueMapper.CODE_BRIDGE_OUTDATED,
                    verdict = VerifyVerdict.ERROR,
                    errorKind = CarErrorKind.NOT_SUPPORTED,
                    durationMs = System.currentTimeMillis() - t0
                )
            }
            return@withContext ToolResult(
                false,
                BridgeValueMapper.readableError(err),
                error = err,
                verdict = VerifyVerdict.ERROR,
                errorKind = classifyError(err),
                durationMs = System.currentTimeMillis() - t0
            )
        }
        val result = resp.optJSONObject("result")
        val component = result?.optString("component", "").orEmpty()
        val launched = result?.optBoolean("launched", false) ?: false
        if (!launched) {
            val stderr = result?.optString("stderr", "").orEmpty().take(120)
            ToolResult(
                false,
                if (stderr.isBlank()) "Bridge สั่งเปิดหน้าแอร์แล้วแต่หน้าจอไม่ขึ้น" else "เปิดหน้าแอร์ไม่สำเร็จ: $stderr",
                error = "screen_not_launched",
                verdict = VerifyVerdict.ERROR,
                errorKind = CarErrorKind.TRANSPORT,
                durationMs = System.currentTimeMillis() - t0
            )
        } else {
            ToolResult(
                true,
                "เปิดหน้าแอร์ BYD แล้ว — ปรับแอร์จากหน้าจอรถได้เลย",
                data = mapOf("component" to component),
                verdict = VerifyVerdict.OK,
                durationMs = System.currentTimeMillis() - t0
            )
        }
    }

    /** Test/debug only: forget the cached refusal (e.g. after the car grants permission). */
    fun resetPermissionState() {
        acPermissionDenied = false
        _snapshot.value = _snapshot.value.copy(
            acPermissionDenied = false,
            acPermissionNote = null,
            carDataPermissionDenied = false,
            carDataPermissionNote = null
        )
    }

    override suspend fun getVehicleInfo(): ToolResult = executeAndVerify("vehicle_info", emptyMap(), "อ่านข้อมูลรถแล้ว")
    override suspend fun setAcPower(on: Boolean): ToolResult = executeAndVerify("ac_power", mapOf("on" to on), if (on) "เปิดแอร์แล้ว" else "ปิดแอร์แล้ว")
    override suspend fun setAcTemp(celsius: Int): ToolResult = executeAndVerify("ac_temp", mapOf("celsius" to celsius), "ปรับแอร์เป็น $celsius°C แล้ว")
    override suspend fun setAcFan(level: Int): ToolResult = executeAndVerify("ac_fan", mapOf("level" to level), "ปรับพัดลมระดับ $level แล้ว")
    override suspend fun setAcAuto(on: Boolean): ToolResult = executeAndVerify("ac_auto", mapOf("on" to on), if (on) "เปิดแอร์ Auto แล้ว" else "ปิดแอร์ Auto แล้ว")
    override suspend fun setAcMaxCool(on: Boolean): ToolResult = executeAndVerify("ac_max_cool", mapOf("on" to on), if (on) "เปิด Max Cool แล้ว" else "ปิด Max Cool แล้ว")
    override suspend fun setAcRecirculation(on: Boolean): ToolResult = executeAndVerify("ac_recirculation", mapOf("on" to on), "ปรับอากาศหมุนเวียนแล้ว")
    override suspend fun setAcSync(on: Boolean): ToolResult = executeAndVerify("ac_sync", mapOf("on" to on), "ปรับซิงก์แอร์แล้ว")
    override suspend fun setAcOutlet(mode: String): ToolResult = executeAndVerify("ac_outlet", mapOf("mode" to mode), "ปรับทิศทางลมแล้ว")
    override suspend fun setDefrost(target: String, on: Boolean): ToolResult = executeAndVerify("defrost", mapOf("target" to target, "on" to on), "ปรับไล่ฝ้าแล้ว")
    override suspend fun setWindows(action: String): ToolResult =
        executeAndVerify("window", BridgeValueMapper.windowParams("all", action), "สั่งกระจกแล้ว")
    override suspend fun setSunroof(action: String): ToolResult = executeAndVerify("roof", mapOf("action" to action), "สั่งซันรูฟแล้ว")
    override suspend fun setSeatHeat(seat: String, level: Int): ToolResult = executeAndVerify("seat_heat", mapOf("seat" to seat, "level" to level), "ปรับเบาะอุ่นแล้ว")
    override suspend fun setSeatVent(seat: String, level: Int): ToolResult = executeAndVerify("seat_vent", mapOf("seat" to seat, "level" to level), "ปรับเป่าลมเบาะแล้ว")
    override suspend fun setSeatMemory(slot: Int): ToolResult = executeAndVerify("seat_memory", mapOf("slot" to slot), "เรียกตำแหน่งเบาะแล้ว")
    override suspend fun setTailgate(open: Boolean): ToolResult =
        executeAndVerify("tailgate", BridgeValueMapper.tailgateParams(open), if (open) "เปิดฝาท้ายแล้ว" else "ปิดฝาท้ายแล้ว")
    override suspend fun setAmbientLight(on: Boolean, color: String?): ToolResult = executeAndVerify("ambient_light", buildMap { put("on", on); color?.let { put("color", it) } }, "ปรับไฟบรรยากาศแล้ว")
    override suspend fun setCabinLight(on: Boolean): ToolResult = executeAndVerify("cabin_light", mapOf("on" to on), "ปรับไฟห้องโดยสารแล้ว")
    override suspend fun setWirelessCharger(on: Boolean): ToolResult = executeAndVerify("wireless_charger", mapOf("on" to on), "ปรับแท่นชาร์จไร้สายแล้ว")
    override suspend fun setScreenBrightness(percent: Int): ToolResult = executeAndVerify("screen_brightness", mapOf("percent" to percent), "ปรับความสว่างจอแล้ว")
    override suspend fun setHud(on: Boolean): ToolResult = executeAndVerify("hud", mapOf("on" to on), "ปรับ HUD แล้ว")
    override suspend fun setCarSetting(name: String, value: String): ToolResult = executeAndVerify("car_setting", mapOf("name" to name, "value" to value), "ตั้งค่า $name เป็น $value แล้ว")

    private suspend fun executeAndVerify(
        op: String,
        params: Map<String, Any?>,
        okSummary: String
    ): ToolResult = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        if (op in AC_OPS && acPermissionDenied) {
            // Known for this session: answer without touching the bridge again.
            return@withContext ToolResult(
                ok = false,
                summary = BridgeValueMapper.AC_PERMISSION_MESSAGE,
                error = BridgeValueMapper.CODE_PERMISSION_DENIED,
                verdict = VerifyVerdict.ERROR,
                errorKind = CarErrorKind.PERMISSION_DENIED,
                durationMs = 0
            )
        }
        try {
            val resp = sendRpcOrThrow(op, params)
            val ms = System.currentTimeMillis() - t0
            if (!resp.optBoolean("ok", false)) {
                val err = resp.optString("error", "bridge_error")
                if (BridgeValueMapper.isUnauthorizedError(err)) {
                    return@withContext ToolResult(
                        ok = false,
                        summary = BridgeValueMapper.TOKEN_MISMATCH_MESSAGE,
                        error = BridgeValueMapper.CODE_UNAUTHORIZED,
                        verdict = VerifyVerdict.ERROR,
                        errorKind = CarErrorKind.REFUSED,
                        durationMs = ms
                    )
                }
                if (BridgeValueMapper.isPermissionError(err)) {
                    markAcPermissionDenied()
                    return@withContext ToolResult(
                        ok = false,
                        summary = BridgeValueMapper.AC_PERMISSION_MESSAGE,
                        error = BridgeValueMapper.CODE_PERMISSION_DENIED,
                        verdict = VerifyVerdict.ERROR,
                        errorKind = CarErrorKind.PERMISSION_DENIED,
                        durationMs = ms
                    )
                }
                val kind = classifyError(err)
                return@withContext ToolResult(
                    ok = false,
                    summary = BridgeValueMapper.readableError(err),
                    error = err,
                    verdict = if (kind == CarErrorKind.NOT_SUPPORTED) VerifyVerdict.NOT_SUPPORTED else VerifyVerdict.ERROR,
                    errorKind = kind,
                    durationMs = ms
                )
            }

            val resultObj = resp.optJSONObject("result")
            val verifyId = resultObj?.optString("verify_id", "")?.takeIf { it.isNotBlank() }
            var verdict = VerifyVerdict.OK
            if (verifyId != null) {
                val vResp = sendRpc("verify", mapOf("vid" to verifyId))
                val vStr = vResp?.optJSONObject("result")?.optString("verdict", "unconfirmed")?.lowercase()
                verdict = when (vStr) {
                    "ok" -> VerifyVerdict.OK
                    "unconfirmed" -> VerifyVerdict.UNCONFIRMED
                    "unsupported" -> VerifyVerdict.NOT_SUPPORTED
                    else -> VerifyVerdict.ERROR
                }
            }
            ToolResult(
                ok = verdict == VerifyVerdict.OK || verdict == VerifyVerdict.UNCONFIRMED,
                summary = if (verdict == VerifyVerdict.UNCONFIRMED) "$okSummary (รอยืนยันค่ากลับ)" else okSummary,
                data = mapOf("verdict" to verdict.name, "verify_id" to verifyId),
                verdict = verdict,
                durationMs = System.currentTimeMillis() - t0
            )
        } catch (e: SecurityException) {
            markAcPermissionDenied()
            ToolResult(
                ok = false,
                summary = BridgeValueMapper.AC_PERMISSION_MESSAGE,
                error = BridgeValueMapper.CODE_PERMISSION_DENIED,
                verdict = VerifyVerdict.ERROR,
                errorKind = CarErrorKind.PERMISSION_DENIED,
                durationMs = System.currentTimeMillis() - t0
            )
        } catch (e: SocketTimeoutException) {
            ToolResult(false, "เชื่อมต่อ bridge หมดเวลา", error = "timeout", verdict = VerifyVerdict.ERROR, errorKind = CarErrorKind.TIMEOUT, durationMs = System.currentTimeMillis() - t0)
        } catch (e: Exception) {
            _snapshot.value = CarSnapshot.unknown(isSimulated = false)
            ToolResult(false, "เชื่อมต่อ carbridge ไม่ได้ (${e.message ?: "offline"})", error = "transport_error", verdict = VerifyVerdict.ERROR, errorKind = CarErrorKind.TRANSPORT, durationMs = System.currentTimeMillis() - t0)
        }
    }

    private fun sendRpc(op: String, params: Map<String, Any?> = emptyMap()): JSONObject? =
        runCatching { sendRpcOrThrow(op, params) }.getOrNull()

    private fun sendRpcOrThrow(op: String, params: Map<String, Any?>): JSONObject {
        val req = JSONObject().put("id", idGen.getAndIncrement()).put("op", op)
        params.forEach { (k, v) -> if (v != null) req.put(k, v) }
        // Every request carries the session token; the bridge refuses anything else.
        tokenProvider()?.trim()?.takeIf { it.isNotEmpty() }?.let { req.put("token", it) }
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), connectTimeoutMs)
            sock.soTimeout = readTimeoutMs
            val writer = OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8)
            writer.write(req.toString() + "\n")
            writer.flush()
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val line = reader.readLine() ?: throw IllegalStateException("empty_bridge_reply")
            return JSONObject(line)
        }
    }

    private fun classifyError(err: String): CarErrorKind {
        val e = err.lowercase()
        return when {
            BridgeValueMapper.isUnauthorizedError(err) -> CarErrorKind.REFUSED
            e.contains("unsupported") || e.contains("not_supported") || e.contains("not supported") || e.contains("classnotfound") || e.contains("featureid=0") -> CarErrorKind.NOT_SUPPORTED
            e.contains("denied") || e.contains("security") || e.contains("blocked") || e.contains("gear") || e.contains("refused") -> CarErrorKind.REFUSED
            e.contains("timeout") -> CarErrorKind.TIMEOUT
            else -> CarErrorKind.TRANSPORT
        }
    }

    private fun logParseFailure(what: String, statusRes: JSONObject?, infoRes: JSONObject?) {
        val raw = "status=$statusRes vehicle_info=$infoRes"
        if (raw == lastLoggedParseFail) return
        lastLoggedParseFail = raw
        runCatching { Log.w(TAG, "$what อ่านได้แต่ parse ไม่ได้: $raw") }
    }

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) runCatching { getInt(key) }.getOrNull() else null

    private fun JSONObject.optDoubleOrNull(key: String): Double? =
        if (has(key) && !isNull(key)) runCatching { getDouble(key) }.getOrNull() else null

    private fun JSONObject.optBoolOrNull(key: String): Boolean? =
        if (has(key) && !isNull(key)) runCatching { getBoolean(key) }.getOrNull() else null

    private companion object {
        const val TAG = "AttoBridge"
        val AC_OPS = setOf(
            "ac_power", "ac_temp", "ac_fan", "ac_auto", "ac_max_cool",
            "ac_recirculation", "ac_sync", "ac_outlet", "defrost"
        )
    }
}
