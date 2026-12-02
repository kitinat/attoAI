package com.attoai.app.core

data class GuardCheckResult(
    val consistent: Boolean,
    val correctedText: String? = null,
    val reason: String? = null
)

/**
 * Checks spoken telemetry numbers (battery %, AC °C) against CarSnapshot (attoAI Safety Spec §10).
 */
object HallucinationGuard {

    private val battRegex = Regex("""แบต[^0-9]{0,16}([0-9]{1,3})\s*(%|เปอร์เซ็นต์)""")
    private val tempRegex = Regex("""แอร์[^0-9]{0,16}([0-9]{2})\s*(°|องศา)""")

    fun verify(spokenText: String, snapshot: CarSnapshot, callname: String = "คุณพี่"): GuardCheckResult {
        battRegex.find(spokenText)?.let { m ->
            val claimed = m.groupValues[1].toIntOrNull()
            val actual = snapshot.batteryPercent
            if (claimed != null && actual != null && claimed != actual) {
                return GuardCheckResult(
                    consistent = false,
                    correctedText = "ขอแก้ตัวเลขนะคะ$callname แบตจริงตอนนี้เหลือ $actual เปอร์เซ็นต์ค่ะ",
                    reason = "battery_mismatch:claimed=$claimed,actual=$actual"
                )
            }
        }
        tempRegex.find(spokenText)?.let { m ->
            val claimed = m.groupValues[1].toIntOrNull()
            val actual = snapshot.driverTempC
            if (claimed != null && actual != null && claimed != actual) {
                return GuardCheckResult(
                    consistent = false,
                    correctedText = "ขอแก้ตัวเลขนะคะ$callname แอร์ตอนนี้ตั้งไว้ที่ $actual องศาค่ะ",
                    reason = "temp_mismatch:claimed=$claimed,actual=$actual"
                )
            }
        }
        return GuardCheckResult(consistent = true)
    }
}
