package com.attoai.app.core

data class GateDecision(
    val allowed: Boolean,
    val reason: String? = null,
    val errorKind: CarErrorKind? = null
)

class CommandRateLimiter(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val acMinIntervalMs: Long = 1000L,
    private val bodyworkMinIntervalMs: Long = 800L
) {
    private val lastByBucket = mutableMapOf<String, Long>()

    fun bucketFor(op: String): String? = when (op) {
        "ac_power", "ac_temp", "ac_fan", "ac_auto", "ac_max_cool", "ac_recirculation", "ac_sync", "ac_outlet", "defrost" -> "ac"
        "window_control", "sunroof_control", "open_tailgate", "seat_heat", "seat_vent", "seat_memory" -> "bodywork"
        else -> null
    }

    fun checkAndRecord(op: String): GateDecision {
        val bucket = bucketFor(op) ?: return GateDecision(true)
        val minGap = if (bucket == "ac") acMinIntervalMs else bodyworkMinIntervalMs
        val now = nowMs()
        val prev = lastByBucket[bucket]
        if (prev != null && (now - prev) < minGap) {
            return GateDecision(
                allowed = false,
                reason = "ส่งคำสั่งถี่เกินไป รอสักครู่ (${minGap}ms)",
                errorKind = CarErrorKind.REFUSED
            )
        }
        lastByBucket[bucket] = now
        return GateDecision(true)
    }

    fun reset() {
        lastByBucket.clear()
    }
}

object SafetyGate {

    private val passengerAllowedOps = setOf(
        "ac_power",
        "ac_temp",
        "ac_fan",
        "ac_auto",
        "ac_max_cool",
        "ac_recirculation",
        "ac_sync",
        "ac_outlet",
        "defrost",
        "get_car_status",
        "get_vehicle_info",
        "media_control",
        "get_time",
        "recall_memory",
        "end_conversation"
    )

    private val parkOnlyOps = setOf(
        "open_tailgate",
        "window_control",
        "sunroof_control",
        "seat_heat",
        "seat_vent",
        "seat_memory"
    )

    fun checkCarOp(
        op: String,
        snapshot: CarSnapshot,
        mode: DrivingMode,
        callname: String = "คุณพี่",
        settingName: String? = null
    ): GateDecision {
        if (mode == DrivingMode.PASSENGER && op !in passengerAllowedOps) {
            return GateDecision(
                allowed = false,
                reason = "โหมดผู้โดยสารสั่งได้เฉพาะแอร์กับเพลงนะคะ$callname",
                errorKind = CarErrorKind.REFUSED
            )
        }

        val needsPark = op in parkOnlyOps ||
            (op == "car_setting" && settingName != null && settingName.lowercase() in CarSettingsCatalog.parkRequiredNames)

        if (needsPark) {
            val spd = snapshot.speedKmh
            val isSafelyParked = snapshot.gear == Gear.P && spd != null && spd == 0
            if (!isSafelyParked) {
                return GateDecision(
                    allowed = false,
                    reason = "คำสั่งนี้ต้องจอดเข้าเกียร์ P ก่อนนะคะ$callname",
                    errorKind = CarErrorKind.REFUSED
                )
            }
        }
        return GateDecision(allowed = true)
    }

    fun checkSettingsAccess(snapshot: CarSnapshot, callname: String = "คุณพี่"): GateDecision {
        val spd = snapshot.speedKmh
        if (spd == null || snapshot.gear == Gear.UNKNOWN) {
            return GateDecision(
                allowed = false,
                reason = "จอดเกียร์ P ก่อนตั้งค่า (อ่านสถานะรถไม่ได้)",
                errorKind = CarErrorKind.REFUSED
            )
        }
        if (spd > 20 || (spd > 0 && snapshot.gear != Gear.P)) {
            return GateDecision(
                allowed = false,
                reason = "จอดเกียร์ P ก่อนตั้งค่านะคะ$callname",
                errorKind = CarErrorKind.REFUSED
            )
        }
        return GateDecision(allowed = true)
    }
}
