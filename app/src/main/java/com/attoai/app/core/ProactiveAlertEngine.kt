package com.attoai.app.core

/**
 * Proactive Quiet Alert Engine (attoAI Proactive Alert Spec):
 * - Rule 1: Low tyre pressure (< 2.35 bar ≈ 34.1 psi; shown in psi)
 * - Rule 2: Open tailgate or open door while NOT in Gear.P
 * - Rule 3: Low battery (< 20%)
 * - Rule 4: Countdown timer completed
 * Rate limit: <= 1 proactive snapshot alert per 10 minutes + 6-hour per-ruleKey cooldown via AlertManager.
 */
class ProactiveAlertEngine(
    private val alertManager: AlertManager,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val quietWindowMs: Long = 10L * 60L * 1000L
) {
    private var lastProactiveAlertAtMs: Long = Long.MIN_VALUE

    fun evaluateSnapshot(snapshot: CarSnapshot, callname: String = "คุณพี่"): CarAlert? {
        val now = nowMs()
        if (lastProactiveAlertAtMs != Long.MIN_VALUE && (now - lastProactiveAlertAtMs) < quietWindowMs) {
            return null
        }

        val candidate = buildPriorityCandidate(snapshot, callname) ?: return null
        return if (alertManager.offer(candidate, forceBypassCooldown = false)) {
            lastProactiveAlertAtMs = now
            candidate
        } else {
            null
        }
    }

    fun offerTimerAlert(alert: CarAlert): Boolean {
        // Explicit user timers bypass quiet window & cooldown
        return alertManager.offer(alert, forceBypassCooldown = true)
    }

    private fun buildPriorityCandidate(snapshot: CarSnapshot, callname: String): CarAlert? {
        // Priority 1 (Safety): Open tailgate or doors while not parked in P
        if (snapshot.gear != Gear.P && snapshot.gear != Gear.UNKNOWN) {
            if (snapshot.tailgateOpen == true) {
                return CarAlert(
                    ruleKey = "tailgate_open_driving",
                    shortTitle = "⚠ ฝาท้ายเปิดอยู่ขณะขับ",
                    detailSpeech = "เตือนความปลอดภัยค่ะ$callname ฝาท้ายยังเปิดอยู่ กรุณาจอดรถและปิดฝาท้ายให้สนิทค่ะ"
                )
            }
            if (snapshot.doorsOpen.isNotEmpty()) {
                val doorList = snapshot.doorsOpen.joinToString(", ")
                return CarAlert(
                    ruleKey = "door_open_driving",
                    shortTitle = "⚠ ประตูเปิดอยู่ ($doorList)",
                    detailSpeech = "เตือนความปลอดภัยค่ะ$callname ประตู $doorList ปิดไม่สนิทค่ะ"
                )
            }
        }

        // Priority 2: Low tyre pressure (< 2.35 bar)
        val lowest = snapshot.tyres.lowestEntry()
        if (lowest != null && lowest.second < TyreUnits.LOW_THRESHOLD_BAR) {
            return CarAlert(
                ruleKey = "low_tyre_${lowest.first}",
                shortTitle = "⚠ ลมยาง${lowest.first} ${TyreUnits.formatPsi(lowest.second)} psi",
                detailSpeech = "เตือนลมยาง${lowest.first}อ่อน เหลือ ${TyreUnits.formatPsi(lowest.second)} psi ควรเติมลมเมื่อสะดวกค่ะ$callname"
            )
        }

        // Priority 3: Low battery (< 20%)
        val batt = snapshot.batteryPercent
        if (batt != null && batt < 20) {
            val km = snapshot.rangeKm?.let { " วิ่งได้อีกประมาณ $it กิโลเมตร" } ?: ""
            return CarAlert(
                ruleKey = "low_battery",
                shortTitle = "⚠ แบตต่ำ $batt%",
                detailSpeech = "แบตเตอรี่เหลือ $batt เปอร์เซ็นต์$km ให้ช่วยหาสถานีชาร์จใกล้ๆ ไหมคะ$callname"
            )
        }

        return null
    }
}
