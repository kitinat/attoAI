package com.attoai.app.car

import com.attoai.app.core.CarErrorKind
import com.attoai.app.core.CarPort
import com.attoai.app.core.CarSettingsCatalog
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.Gear
import com.attoai.app.core.ToolResult
import com.attoai.app.core.TyrePressures
import com.attoai.app.core.VerifyVerdict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class FakeCarAdapter(
    initial: CarSnapshot = CarSnapshot()
) : CarPort {

    private val _snapshot = MutableStateFlow(initial)
    override val snapshot: StateFlow<CarSnapshot> = _snapshot.asStateFlow()

    private var lastKnownSnapshot: CarSnapshot = initial

    override suspend fun refresh(): CarSnapshot = _snapshot.value

    override suspend fun getVehicleInfo(): ToolResult {
        val s = _snapshot.value
        return ToolResult(
            ok = true,
            summary = "แบต ${s.batteryPercent ?: "—"}% ระยะ ${s.rangeKm ?: "—"} กม. เกียร์ ${if (s.gear == Gear.UNKNOWN) "—" else s.gear.name}",
            data = mapOf(
                "model" to s.carModel,
                "battery_percent" to s.batteryPercent,
                "range_km" to s.rangeKm,
                "gear" to s.gear.name,
                "speed_kmh" to s.speedKmh,
                "tyre_fl" to s.tyres.fl,
                "tyre_fr" to s.tyres.fr,
                "tyre_rl" to s.tyres.rl,
                "tyre_rr" to s.tyres.rr
            )
        )
    }

    override suspend fun setAcPower(on: Boolean): ToolResult {
        _snapshot.update { it.copy(acOn = on) }
        return verifiedOk(if (on) "เปิดแอร์แล้ว" else "ปิดแอร์แล้ว", mapOf("ac_on" to on))
    }

    override suspend fun setAcTemp(celsius: Int): ToolResult {
        if (celsius !in 17..33) return refused("อุณหภูมิต้องอยู่ระหว่าง 17–33 องศา")
        _snapshot.update { it.copy(acOn = true, driverTempC = celsius) }
        return verifiedOk("ปรับแอร์เป็น $celsius°C แล้ว", mapOf("driver_c" to celsius, "ac_on" to true))
    }

    override suspend fun setAcFan(level: Int): ToolResult {
        if (level !in 1..7) return refused("ระดับพัดลมต้องอยู่ระหว่าง 1–7")
        _snapshot.update { it.copy(acOn = true, fanLevel = level, acAuto = false) }
        return verifiedOk("ปรับพัดลมระดับ $level แล้ว", mapOf("fan" to level))
    }

    override suspend fun setAcAuto(on: Boolean): ToolResult {
        _snapshot.update { it.copy(acOn = true, acAuto = on) }
        return verifiedOk(if (on) "เปิดแอร์ Auto แล้ว" else "ปิดแอร์ Auto แล้ว", mapOf("ac_auto" to on))
    }

    override suspend fun setAcMaxCool(on: Boolean): ToolResult {
        _snapshot.update {
            if (on) it.copy(acOn = true, acMaxCool = true, driverTempC = 17, fanLevel = 7)
            else it.copy(acMaxCool = false)
        }
        return verifiedOk(if (on) "เปิดแอร์เย็นสุด (Max Cool) แล้ว" else "ปิดโหมด Max Cool แล้ว", mapOf("ac_max_cool" to on))
    }

    override suspend fun setAcRecirculation(on: Boolean): ToolResult {
        _snapshot.update { it.copy(acRecirculation = on) }
        return verifiedOk(if (on) "เปิดอากาศหมุนเวียนในห้องโดยสารแล้ว" else "เปลี่ยนเป็นรับอากาศภายนอกแล้ว", mapOf("recirculation" to on))
    }

    override suspend fun setAcSync(on: Boolean): ToolResult {
        _snapshot.update { it.copy(acSync = on) }
        return verifiedOk(if (on) "ซิงก์อุณหภูมิซ้าย-ขวาแล้ว" else "แยกอุณหภูมิซ้าย-ขวาแล้ว", mapOf("ac_sync" to on))
    }

    override suspend fun setAcOutlet(mode: String): ToolResult {
        val clean = mode.trim().lowercase()
        if (clean !in setOf("face", "feet", "face_feet", "windshield")) {
            return refused("โหมดทิศทางลมรองรับ face/feet/face_feet/windshield")
        }
        _snapshot.update { it.copy(acOutlet = clean) }
        return verifiedOk("ปรับทิศทางลมเป็น $clean แล้ว", mapOf("outlet" to clean))
    }

    override suspend fun setDefrost(target: String, on: Boolean): ToolResult {
        val t = target.trim().lowercase()
        _snapshot.update {
            when (t) {
                "rear" -> it.copy(defrostRear = on)
                "all" -> it.copy(defrostFront = on, defrostRear = on)
                else -> it.copy(defrostFront = on)
            }
        }
        return verifiedOk(if (on) "เปิดไล่ฝ้า ($t) แล้ว" else "ปิดไล่ฝ้า ($t) แล้ว", mapOf("target" to t, "on" to on))
    }

    override suspend fun setWindows(action: String): ToolResult {
        val pct = when (action.lowercase()) {
            "open" -> 100
            "close" -> 0
            "vent" -> 15
            else -> return refused("คำสั่งกระจกไม่ถูกต้อง")
        }
        _snapshot.update { it.copy(windowsOpenPercent = pct) }
        return verifiedOk(
            when (pct) {
                0 -> "ปิดกระจกทุกบานแล้ว"
                15 -> "แง้มกระจกระบายอากาศแล้ว"
                else -> "เปิดกระจกแล้ว"
            },
            mapOf("windows_open_percent" to pct)
        )
    }

    override suspend fun setSunroof(action: String): ToolResult {
        val pct = when (action.lowercase()) {
            "open" -> 100
            "close" -> 0
            "tilt" -> 20
            else -> return refused("คำสั่งซันรูฟไม่ถูกต้อง")
        }
        _snapshot.update { it.copy(sunroofPercent = pct) }
        return verifiedOk(
            when (pct) {
                0 -> "ปิดซันรูฟแล้ว"
                20 -> "ยกซันรูฟระบายอากาศแล้ว"
                else -> "เปิดซันรูฟแล้ว"
            },
            mapOf("sunroof_percent" to pct)
        )
    }

    override suspend fun setSeatHeat(seat: String, level: Int): ToolResult {
        if (level !in 0..2) return refused("ระดับเบาะอุ่นต้องเป็น 0–2")
        _snapshot.update { it.copy(driverSeatHeat = level) }
        return verifiedOk(if (level == 0) "ปิดเบาะอุ่นแล้ว" else "เปิดเบาะอุ่นระดับ $level แล้ว", mapOf("level" to level))
    }

    override suspend fun setSeatVent(seat: String, level: Int): ToolResult {
        if (level !in 0..2) return refused("ระดับเป่าลมเบาะต้องเป็น 0–2")
        _snapshot.update { it.copy(driverSeatVent = level) }
        return verifiedOk(if (level == 0) "ปิดเป่าลมเบาะแล้ว" else "เปิดเป่าลมเบาะระดับ $level แล้ว", mapOf("level" to level))
    }

    override suspend fun setSeatMemory(slot: Int): ToolResult {
        if (slot !in 1..2) return refused("ตำแหน่งจำเบาะมีเฉพาะ 1 หรือ 2")
        _snapshot.update { it.copy(seatMemorySlot = slot) }
        return verifiedOk("เรียกตำแหน่งเบาะเมมโมรี $slot แล้ว", mapOf("slot" to slot))
    }

    override suspend fun setTailgate(open: Boolean): ToolResult {
        _snapshot.update { it.copy(tailgateOpen = open) }
        return verifiedOk(if (open) "เปิดฝาท้ายแล้ว" else "ปิดฝาท้ายแล้ว", mapOf("tailgate_open" to open))
    }

    override suspend fun setAmbientLight(on: Boolean, color: String?): ToolResult {
        _snapshot.update { it.copy(ambientLightOn = on, ambientColor = color ?: it.ambientColor) }
        return verifiedOk(if (on) "เปิดไฟบรรยากาศแล้ว" else "ปิดไฟบรรยากาศแล้ว", mapOf("on" to on, "color" to color))
    }

    override suspend fun setCabinLight(on: Boolean): ToolResult {
        _snapshot.update { it.copy(cabinLightOn = on) }
        return verifiedOk(if (on) "เปิดไฟในห้องโดยสารแล้ว" else "ปิดไฟในห้องโดยสารแล้ว", mapOf("on" to on))
    }

    override suspend fun setWirelessCharger(on: Boolean): ToolResult {
        _snapshot.update {
            it.copy(
                wirelessChargerOn = on,
                carSettings = it.carSettings + ("wireless_charger" to if (on) "on" else "off")
            )
        }
        return verifiedOk(if (on) "เปิดแท่นชาร์จไร้สายแล้ว" else "ปิดแท่นชาร์จไร้สายแล้ว", mapOf("on" to on))
    }

    override suspend fun setScreenBrightness(percent: Int): ToolResult {
        val clamped = percent.coerceIn(10, 100)
        _snapshot.update { it.copy(screenBrightness = clamped) }
        return verifiedOk("ปรับความสว่างหน้าจอเป็น $clamped% แล้ว", mapOf("percent" to clamped))
    }

    override suspend fun setHud(on: Boolean): ToolResult {
        _snapshot.update {
            it.copy(
                hudOn = on,
                carSettings = it.carSettings + ("hud" to if (on) "on" else "off")
            )
        }
        return verifiedOk(if (on) "เปิด HUD แล้ว" else "ปิด HUD แล้ว", mapOf("hud" to on))
    }

    override suspend fun openAcScreen(): ToolResult =
        ToolResult(
            true,
            "เปิดหน้าแอร์ BYD แล้ว (โหมดจำลอง) — บนรถจริงหน้าจอของ BYD จะเปิดขึ้น",
            data = mapOf("component" to "com.byd.airconditioning/.mainactivity.FullScreenMainActivity"),
            verdict = VerifyVerdict.OK
        )

    override suspend fun setCarSetting(name: String, value: String): ToolResult {
        val spec = CarSettingsCatalog.find(name)
            ?: return ToolResult(false, "ไม่พบการตั้งค่ารถ \"$name\"", error = "unsupported_setting", verdict = VerifyVerdict.NOT_SUPPORTED, errorKind = CarErrorKind.NOT_SUPPORTED)
        val normalized = CarSettingsCatalog.validateValue(spec, value)
            ?: return refused("ค่า \"$value\" ไม่รองรับสำหรับ ${spec.thaiLabel}")
        _snapshot.update { it.copy(carSettings = it.carSettings + (spec.name to normalized)) }
        val readBack = _snapshot.value.carSettings[spec.name]
        return ToolResult(
            ok = readBack == normalized,
            summary = "ตั้งค่า ${spec.thaiLabel} เป็น $normalized แล้ว",
            data = mapOf("name" to spec.name, "value" to readBack),
            verdict = if (readBack == normalized) VerifyVerdict.OK else VerifyVerdict.UNCONFIRMED
        )
    }

    private fun verifiedOk(summary: String, data: Map<String, Any?>): ToolResult =
        ToolResult(ok = true, summary = summary, data = data + ("verified" to true), verdict = VerifyVerdict.OK)

    private fun refused(reason: String): ToolResult =
        ToolResult(ok = false, summary = reason, error = reason, verdict = VerifyVerdict.ERROR, errorKind = CarErrorKind.REFUSED)

    // 3 Simulator states for UI testing (Parked P / Driving D / Unreadable)
    fun simulateParked() {
        val base = if (_snapshot.value.batteryPercent == null) lastKnownSnapshot else _snapshot.value
        val next = base.copy(gear = Gear.P, speedKmh = 0, bridgeConnected = true, isSimulated = true)
        lastKnownSnapshot = next
        _snapshot.value = next
    }

    fun simulateDriving(speedKmh: Int = 65) {
        val base = if (_snapshot.value.batteryPercent == null) lastKnownSnapshot else _snapshot.value
        val next = base.copy(gear = Gear.D, speedKmh = speedKmh, bridgeConnected = true, isSimulated = true)
        lastKnownSnapshot = next
        _snapshot.value = next
    }

    fun simulateUnknown() {
        if (_snapshot.value.batteryPercent != null) {
            lastKnownSnapshot = _snapshot.value
        }
        _snapshot.value = CarSnapshot.unknown(isSimulated = true)
    }

    fun simulateTyreAlert(low: Boolean) {
        _snapshot.update {
            it.copy(tyres = if (low) TyrePressures(2.4, 2.4, 2.2, 2.3) else TyrePressures(2.4, 2.4, 2.4, 2.4))
        }
    }

    fun simulateLowBattery(percent: Int = 16) {
        _snapshot.update { it.copy(batteryPercent = percent, rangeKm = percent * 4) }
    }
}
