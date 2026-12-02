package com.attoai.app.core

enum class SettingValueType { BOOL, INT_RANGE, ENUM }

data class CarSettingSpec(
    val id: Int,
    val name: String,
    val thaiLabel: String,
    val device: String,
    val requiresPark: Boolean,
    val valueType: SettingValueType,
    val defaultValue: String,
    val allowedRange: IntRange? = null,
    val allowedEnum: List<String> = emptyList()
)

object CarSettingsCatalog {

    val all: List<CarSettingSpec> = listOf(
        CarSettingSpec(1, "mirror_auto_fold", "พับกระจกมองข้างอัตโนมัติ", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(2, "mirror_reverse_tilt", "ปรับกระจกมองข้างลงตอนถอย", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(3, "welcome_light", "ไฟต้อนรับอัตโนมัติ", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(4, "follow_me_home_seconds", "ไฟส่องทางกลับบ้าน (วินาที)", "setting", false, SettingValueType.INT_RANGE, "30", 0..60),
        CarSettingSpec(5, "leave_home_light_seconds", "ไฟส่องทางออกจากบ้าน (วินาที)", "setting", false, SettingValueType.INT_RANGE, "30", 0..60),
        CarSettingSpec(6, "dome_light_with_doors", "ไฟเพดานติดเมื่อเปิดประตู", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(7, "daytime_running_light", "ไฟส่องสว่างกลางวัน (DRL)", "light", true, SettingValueType.BOOL, "on"),
        CarSettingSpec(8, "easy_entry_seat", "เลื่อนเบาะช่วยเข้า-ออก", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(9, "auto_lock_when_driving", "ล็อกประตูอัตโนมัติเมื่อขับ", "setting", true, SettingValueType.BOOL, "on"),
        CarSettingSpec(10, "unlock_driver_door_only", "ปลดล็อกเฉพาะประตูคนขับ", "setting", true, SettingValueType.BOOL, "off"),
        CarSettingSpec(11, "close_windows_on_lock", "ปิดกระจกอัตโนมัติเมื่อล็อกรถ", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(12, "key_hold_closes_windows", "กดรีโมตค้างปิดกระจก", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(13, "key_hold_opens_windows", "กดรีโมตค้างเปิดกระจก", "setting", true, SettingValueType.BOOL, "off"),
        CarSettingSpec(14, "handle_hold_closes_windows", "แตะมือจับค้างปิดกระจก", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(15, "handle_hold_opens_windows", "แตะมือจับค้างเปิดกระจก", "setting", true, SettingValueType.BOOL, "off"),
        CarSettingSpec(16, "rain_closes_windows", "ฝนตกปิดกระจกอัตโนมัติ", "bodywork", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(17, "door_handle_retract_minutes", "เก็บมือจับประตู (นาที)", "setting", false, SettingValueType.ENUM, "2", allowedEnum = listOf("off", "2", "5", "10")),
        CarSettingSpec(18, "tailgate_open_height_percent", "ความสูงเปิดฝาท้าย (%)", "setting", false, SettingValueType.INT_RANGE, "85", 15..100),
        CarSettingSpec(19, "auto_clean_air", "ฟอกอากาศอัตโนมัติ", "ac", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(20, "quick_clean_air", "ฟอกอากาศเร่งด่วน", "ac", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(21, "recirculation_when_parked", "หมุนเวียนอากาศตอนจอด", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(22, "recirculation_in_tunnels", "หมุนเวียนอากาศอัตโนมัติในอุโมงค์", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(23, "fan_down_during_calls", "ลดพัดลมแอร์ระหว่างคุยโทรศัพท์", "setting", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(24, "ac_auto_style", "สไตล์แอร์อัตโนมัติ", "setting", false, SettingValueType.ENUM, "comfort", allowedEnum = listOf("economy", "comfort")),
        CarSettingSpec(25, "remote_ac_minutes", "เปิดแอร์ระยะไกล (นาที)", "ac", false, SettingValueType.ENUM, "15", allowedEnum = listOf("10", "15", "20", "25", "30")),
        CarSettingSpec(26, "vent_focus_driver", "ช่องลมเป่าตรงคนขับ", "ac", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(27, "vent_avoid_driver", "ช่องลมหลบตัวคนขับ", "ac", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(28, "vent_sweep_driver", "ช่องลมส่ายฝั่งคนขับ", "ac", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(29, "vent_focus_passenger", "ช่องลมเป่าตรงผู้โดยสาร", "ac", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(30, "vent_avoid_passenger", "ช่องลมหลบตัวผู้โดยสาร", "ac", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(31, "vent_sweep_passenger", "ช่องลมส่ายฝั่งผู้โดยสาร", "ac", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(32, "hud", "เปิดหน้าจอ HUD", "setting", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(33, "hud_brightness", "ความสว่าง HUD (1–11)", "setting", false, SettingValueType.INT_RANGE, "6", 1..11),
        CarSettingSpec(34, "hud_height", "ความสูง HUD (1–21)", "setting", false, SettingValueType.INT_RANGE, "10", 1..21),
        CarSettingSpec(35, "hud_navigation", "แสดงนำทางบน HUD", "setting", false, SettingValueType.BOOL, "off"),
        CarSettingSpec(36, "hud_mode", "โหมด HUD", "setting", false, SettingValueType.ENUM, "standard", allowedEnum = listOf("standard", "snow")),
        CarSettingSpec(37, "loudness", "เพิ่มความแน่นเสียง (Loudness)", "audio", false, SettingValueType.BOOL, "on"),
        CarSettingSpec(38, "wireless_charger", "แท่นชาร์จไร้สาย", "charging", false, SettingValueType.BOOL, "on")
    )

    private val byName: Map<String, CarSettingSpec> = all.associateBy { it.name }

    val parkRequiredNames: Set<String> = all.filter { it.requiresPark }.map { it.name }.toSet()

    fun find(name: String): CarSettingSpec? = byName[name.trim().lowercase()]

    fun defaultValues(): Map<String, String> = all.associate { it.name to it.defaultValue }

    fun validateValue(spec: CarSettingSpec, rawValue: String): String? {
        val v = rawValue.trim().lowercase()
        return when (spec.valueType) {
            SettingValueType.BOOL -> when (v) {
                "on", "true", "1", "เปิด" -> "on"
                "off", "false", "0", "ปิด" -> "off"
                else -> null
            }
            SettingValueType.INT_RANGE -> {
                val n = v.toIntOrNull() ?: return null
                if (spec.allowedRange != null && n in spec.allowedRange) n.toString() else null
            }
            SettingValueType.ENUM -> if (v in spec.allowedEnum) v else null
        }
    }
}
