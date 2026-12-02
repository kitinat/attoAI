package com.attoai.app.core

/**
 * Feature gate for the first batch of the BYD Atto 3 Extended Range (MY2022, Thai spec).
 *
 * The app ships commands that this car was never confirmed to expose: HUD, seat heating /
 * ventilation / memory, the vent focus-avoid-sweep modes, quick air purify, remote AC and the
 * door-handle retract timer. Until S1 read-only tests prove a feature on a real car, it stays
 * hidden in the UI and every tool call is refused with [REASON] instead of pretending to work.
 */
object CarFeatureGate {

    const val REASON =
        "ฟีเจอร์นี้ยังไม่ยืนยันว่ารถ Atto 3 ล็อตแรก (ปี 2565) รองรับ — ปิดไว้ก่อนจนกว่าจะตรวจคันจริง"

    /** Car-setting names hidden from the settings list and refused through the car_setting tool. */
    val unverifiedSettingNames: Set<String> = setOf(
        // Head-up display: not listed on the MY2022 Thai spec, no HUD hardware confirmed.
        "hud", "hud_brightness", "hud_height", "hud_navigation", "hud_mode",
        // Vent focus / avoid / sweep modes: names exist in the catalog, car support unconfirmed.
        "vent_focus_driver", "vent_avoid_driver", "vent_sweep_driver",
        "vent_focus_passenger", "vent_avoid_passenger", "vent_sweep_passenger",
        // Quick air purify and remote AC timer: not confirmed on this batch.
        "quick_clean_air", "remote_ac_minutes",
        // Door-handle auto retract timer: not confirmed on this batch.
        "door_handle_retract_minutes"
    )

    /** Tool operations that are refused outright on this batch. */
    val unverifiedOps: Set<String> = setOf(
        "hud_control", "seat_heat", "seat_vent", "seat_memory"
    )

    fun isSettingUnverified(name: String?): Boolean =
        name != null && name.trim().lowercase() in unverifiedSettingNames

    fun isOpUnverified(op: String): Boolean = op.trim().lowercase() in unverifiedOps

    /**
     * True when this tool call touches an unverified feature — either the op itself or the
     * `car_setting` it names.
     */
    fun blocks(op: String, settingName: String? = null): Boolean =
        isOpUnverified(op) || (op == "car_setting" && isSettingUnverified(settingName))

    /** Settings a user may see and change on this car. */
    fun visibleSettings(all: List<CarSettingSpec>): List<CarSettingSpec> =
        all.filter { !isSettingUnverified(it.name) }
}
