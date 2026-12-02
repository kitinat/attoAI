package com.attoai.app.car

import com.attoai.app.core.Gear

/**
 * Translates raw carbridge-lite JSON values into what attoAI expects.
 *
 * The bridge is a separate program with its own encodings (numeric gear codes, integer tyre values,
 * `which`/`open` parameter names). Everything here is pure so the mapping is unit-tested without a
 * car, and so a bridge change shows up as a failing test rather than a wrong reading on the road.
 */
object BridgeValueMapper {

    const val PSI_PER_BAR = 14.5037738

    /** Below this a reading is treated as broken data, not a tyre pressure. */
    const val MIN_TYRE_BAR = 1.5

    /** Above this the bridge is already reporting psi, so it must not be converted twice. */
    const val PSI_LIKE_THRESHOLD = 60.0

    /**
     * carbridge-lite sends `car.gear()` as an int: **1 = P** and **4 = D** (bridge README + SelfTest).
     * -1 means "the getter threw" (s1_measure.py), and any other code is not confirmed on this car,
     * so it stays UNKNOWN — we never guess P, because SafetyGate unlocks P-only commands from it.
     */
    fun gearFromBridge(raw: Any?): Gear {
        val text = when (raw) {
            null -> return Gear.UNKNOWN
            is Number -> raw.toInt().toString()
            else -> raw.toString().trim()
        }
        if (text.isEmpty()) return Gear.UNKNOWN
        text.toIntOrNull()?.let { code ->
            return when (code) {
                1 -> Gear.P
                4 -> Gear.D
                else -> Gear.UNKNOWN
            }
        }
        return when (text.uppercase()) {
            "P" -> Gear.P
            "R" -> Gear.R
            "N" -> Gear.N
            "D" -> Gear.D
            "UNKNOWN" -> Gear.UNKNOWN
            else -> Gear.UNKNOWN
        }
    }

    /** True when the raw gear needs a one-line diagnostic log (non-numeric, non-name, non-empty). */
    fun gearIsUnmapped(raw: Any?): Boolean {
        val text = raw?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return false
        return gearFromBridge(raw) == Gear.UNKNOWN
    }

    /** The car's "no data" marker: seat heat `65534` (0xFFFE) and gear/tyre `-1`. */
    const val UNKNOWN_SENTINEL = 65534

    /** Highest plausible bar reading (4.5 bar is already a truck tyre). */
    const val MAX_TYRE_BAR = 6.0

    /**
     * Normalises a tyre reading to bar, the unit the rest of the app works in.
     * Returns null for broken data so the UI shows "—" instead of a fabricated number.
     *
     * The car reports **kPa** (267 / 275 / 265 on the S1 round), so 100–500 is kPa. Older bridge
     * builds reported bar (1.5–4.5) or psi (26–60); those keep working, and the scales cannot
     * overlap, so a value is never converted twice.
     */
    fun tyreBarFromBridge(raw: Double?): Double? {
        val v = raw ?: return null
        if (v.isNaN() || v.isInfinite()) return null
        return when {
            v < MIN_TYRE_BAR -> null
            v <= MAX_TYRE_BAR -> v
            v <= PSI_LIKE_THRESHOLD -> v / PSI_PER_BAR
            v in 100.0..500.0 -> v / 100.0
            else -> null
        }
    }

    /** 65534 / -1 / null all mean "the car has no value"; anything >= 0 is real. */
    fun valueOrNull(raw: Int?): Int? = raw?.takeIf { it >= 0 && it != UNKNOWN_SENTINEL }

    fun doubleOrNull(raw: Double?): Double? =
        raw?.takeIf { it.isFinite() && it >= 0.0 && it != UNKNOWN_SENTINEL.toDouble() }

    /** `consumption_avg_x10 = 13` means 1.3 L/100 km; `0`/`-1`/`65534` mean "no reading". */
    fun fromX10(raw: Int?): Double? = valueOrNull(raw)?.takeIf { it > 0 }?.div(10.0)

    /** `charge_gun`: 1 = plugged in, 0 = unplugged, anything else unconfirmed. */
    fun chargeGunConnected(raw: Int?): Boolean? = when (raw) {
        1 -> true
        0 -> false
        else -> null
    }

    /**
     * The bridge reads the tailgate flag from the `open` boolean (`Json.b(req, "open", false)`) and
     * ignores an `action` string, which the app used to send on its own — so it always closed.
     */
    fun tailgateParams(open: Boolean): Map<String, Any?> =
        mapOf("open" to open, "action" to if (open) "open" else "close")

    /** The bridge expects `which` + `action` for windows; `target` was silently ignored. */
    fun windowParams(which: String, action: String): Map<String, Any?> =
        mapOf("which" to which, "action" to action)

    /** Stable error code the UI/tool layer keys on for "the car refused our permission". */
    const val CODE_PERMISSION_DENIED = "permission_denied"

    /** The bridge requires this run's socket token; a wrong/missing token is not a network fault. */
    const val CODE_UNAUTHORIZED = "unauthorized"

    const val TOKEN_MISMATCH_MESSAGE =
        "Bridge ปฏิเสธคำขอ (token ไม่ตรง) — ตรวจว่าแอปกับ Bridge ใช้ token เดียวกัน"

    fun isUnauthorizedError(raw: String?): Boolean {
        val e = raw?.trim()?.lowercase().orEmpty()
        return e == CODE_UNAUTHORIZED || e.contains("unauthorized")
    }

    /** Exactly what the car said on the S1 round, phrased for a driver. */
    const val AC_PERMISSION_MESSAGE =
        "รถไม่อนุญาตให้เข้าถึงระบบแอร์ (สิทธิ์ BYD) — ใช้แอร์จากหน้าจอรถก่อนครับ"

    private val PERMISSION_MARKERS = listOf(
        "securityexception",
        "bydauto_",
        "has android.permission",
        "permission denied",
        "permissiondenied",
        "security exception"
    )

    /**
     * True only for a BYD/SDK permission refusal. Deliberately does NOT match transport problems
     * ("connection refused", "EHOSTUNREACH", "timeout", "broken pipe") so a network fault is never
     * reported as "the car denied permission".
     */
    fun isPermissionError(raw: String?): Boolean {
        val e = raw?.lowercase().orEmpty()
        if (e.isBlank()) return false
        if (e.contains("refused") && !e.contains("permission")) return false
        return PERMISSION_MARKERS.any { e.contains(it) }
    }

    /** Bridge builds before the AC shortcut existed answer with this. */
    const val CODE_BRIDGE_OUTDATED = "bridge_outdated"

    const val BRIDGE_OUTDATED_MESSAGE = "Bridge ยังไม่อัปเดต — อัปเดตก่อนครับ"

    /** Whole-car wording: the permission gap covers gear / tyres / tailgate, not just the AC. */
    const val CAR_DATA_PERMISSION_MESSAGE =
        "BYD ไม่ให้สิทธิ์อ่านข้อมูลรถ — แสดงเฉพาะค่าที่อ่านได้ (เกียร์/ลมยาง/ฝาท้าย)"

    /** "unknown_op" / "unknown op" = the bridge predates this command, not a network fault. */
    fun isUnknownOpError(raw: String?): Boolean {
        val e = raw?.lowercase().orEmpty()
        return e.contains("unknown_op") || e.contains("unknown op") ||
            e.contains("unsupported op") || e.contains("no such op") || e.contains("unknownop")
    }

    /** Turns raw bridge error codes into a sentence a driver can act on. */
    fun readableError(raw: String?): String {
        val err = raw?.trim().orEmpty()
        if (err.isEmpty()) return "รถไม่ตอบรับคำสั่ง (ไม่ทราบสาเหตุ)"
        val e = err.lowercase()
        return when {
            isUnauthorizedError(err) -> TOKEN_MISMATCH_MESSAGE
            e.contains("only in p") || e.contains("gear") ->
                "ต้องเข้าเกียร์ P ก่อนจึงจะสั่งได้"
            e.contains("below 80") || e.contains("80 km") ->
                "เปิดกระจกสุดได้เฉพาะตอนรถช้ากว่า 80 กม./ชม."
            e.contains("ac_off") -> "แอร์ปิดอยู่ — เปิดแอร์ก่อนแล้วลองใหม่"
            e.contains("classnotfound") || e.contains("unsupported") || e.contains("not_supported") ||
                e.contains("not supported") || e.contains("featureid=0") ->
                "รถรุ่นนี้ไม่รองรับคำสั่งนี้"
            isPermissionError(e) -> AC_PERMISSION_MESSAGE
            e.contains("denied") || e.contains("security") || e.contains("blocked") ->
                "รถปฏิเสธสิทธิ์การสั่งงาน (BYD ไม่ได้เปิดช่องให้แอปนอก)"
            e.contains("timeout") -> "Bridge ไม่ตอบภายในเวลา — ตรวจการเชื่อมต่อ"
            e.contains("action must be") -> "คำสั่งนี้ไม่ถูกรองรับ (ต้องเป็น open/close/stop/half/vent)"
            else -> "รถปฏิเสธคำสั่ง: $err"
        }
    }
}
