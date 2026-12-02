package com.attoai.app.core

class OfflineRuleEngine(private val toolRegistry: ToolRegistry) {

    private val numberRegex = Regex("([0-9]{1,3})")

    suspend fun handleThaiCommand(text: String, settings: AppSettings): ToolResult {
        val q = text.trim().lowercase()
        val call = settings.userCallname

        // Thai "เปิด" contains substring "ปิด" — check "เปิด" first!
        val isOpen = q.contains("เปิด")
        val isClose = q.contains("ปิด") && !isOpen

        return when {
            q.contains("กี่โมง") || (q.contains("เวลา") && !q.contains("ตั้งเวลา")) ->
                toolRegistry.execute("get_time", emptyMap(), settings)
            q.contains("สถานีชาร์จ") || q.contains("ที่ชาร์จ") ->
                toolRegistry.execute("find_charger", mapOf("query" to "สถานีชาร์จ EV ใกล้ฉัน"), settings)
            q.contains("เพลงถัดไป") || q.contains("ข้ามเพลง") ->
                toolRegistry.execute("media_control", mapOf("action" to "next"), settings)
            q.contains("เพลงก่อนหน้า") || q.contains("ย้อนเพลง") ->
                toolRegistry.execute("media_control", mapOf("action" to "previous"), settings)
            q.contains("หยุดเพลง") || (q.contains("เพลง") && isClose) ->
                toolRegistry.execute("media_control", mapOf("action" to "pause"), settings)
            q.contains("เพลง") && (isOpen || q.contains("เล่น")) ->
                toolRegistry.execute("media_control", mapOf("action" to "play"), settings)
            q.contains("เพิ่มเสียง") || q.contains("ดังขึ้น") ->
                toolRegistry.execute("media_control", mapOf("action" to "volume_up"), settings)
            q.contains("ลดเสียง") || q.contains("เบาเสียง") ->
                toolRegistry.execute("media_control", mapOf("action" to "volume_down"), settings)
            q.contains("นำทางไป") || q.contains("พาไป") -> {
                val dest = text.substringAfter("นำทางไป", "").ifBlank { text.substringAfter("พาไป", "") }.trim()
                toolRegistry.execute("navigate_to", mapOf("destination" to dest), settings)
            }
            q.contains("ตั้งเวลา") -> {
                val mins = numberRegex.find(q)?.groupValues?.get(1)?.toIntOrNull() ?: 5
                toolRegistry.execute("set_timer", mapOf("minutes" to mins, "label" to "เตือน $mins นาที"), settings)
            }
            q.startsWith("จดไว้ว่า") || q.startsWith("จำไว้ว่า") -> {
                val note = text.removePrefix("จดไว้ว่า").removePrefix("จำไว้ว่า").trim()
                toolRegistry.execute("save_memory", mapOf("category" to "note", "key" to "โน้ตเสียง", "value" to note), settings)
            }
            q.contains("max cool") || q.contains("เย็นสุด") ->
                toolRegistry.execute("ac_max_cool", mapOf("on" to !isClose), settings)
            q.contains("แอร์ออโต้") || q.contains("แอร์ auto") ->
                toolRegistry.execute("ac_auto", mapOf("on" to !isClose), settings)
            q.contains("แอร์") && isClose ->
                toolRegistry.execute("ac_power", mapOf("on" to false), settings)
            (q.contains("แอร์") || q.contains("องศา")) && numberRegex.containsMatchIn(q) -> {
                val target = numberRegex.find(q)?.groupValues?.get(1)?.toIntOrNull()
                if (target != null && target in 17..33) {
                    toolRegistry.execute("ac_temp", mapOf("celsius" to target), settings)
                } else {
                    ToolResult(false, "โหมดออฟไลน์บอกอุณหภูมิ 17–33 องศาได้เลยค่ะ$call", error = "temp_out_of_range")
                }
            }
            q.contains("แอร์") && isOpen ->
                toolRegistry.execute("ac_power", mapOf("on" to true), settings)
            q.contains("พัดลม") -> {
                val level = when {
                    q.contains("แรงสุด") || q.contains("สุด") -> 7
                    q.contains("เบาสุด") -> 1
                    else -> numberRegex.find(q)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 7) ?: 3
                }
                toolRegistry.execute("ac_fan", mapOf("level" to level), settings)
            }
            q.contains("ซันรูฟ") ->
                toolRegistry.execute("sunroof_control", mapOf("action" to if (isClose) "close" else "open"), settings)
            q.contains("กระจก") && isClose ->
                toolRegistry.execute("window_control", mapOf("action" to "close"), settings)
            q.contains("กระจก") && isOpen ->
                toolRegistry.execute("window_control", mapOf("action" to "open"), settings)
            q.contains("เบาะอุ่น") ->
                toolRegistry.execute("seat_heat", mapOf("level" to if (isClose) 0 else 1), settings)
            q.contains("เป่าลมเบาะ") ->
                toolRegistry.execute("seat_vent", mapOf("level" to if (isClose) 0 else 1), settings)
            q.contains("ฝาท้าย") ->
                toolRegistry.execute("open_tailgate", mapOf("open" to !isClose), settings)
            q.contains("ชาร์จไร้สาย") ->
                toolRegistry.execute("wireless_charger", mapOf("on" to !isClose), settings)
            q.contains("ลมยาง") || q.contains("แบต") || q.contains("สถานะ") || q.contains("กี่โล") ->
                toolRegistry.execute("get_vehicle_info", emptyMap(), settings)
            else -> ToolResult(
                ok = false,
                summary = "ตอนนี้สมองออนไลน์ไม่พร้อมค่ะ$call โหมดออฟไลน์สั่งแอร์ ซันรูฟ กระจก เพลง นำทาง หาที่ชาร์จ ตั้งเวลา หรือจดโน้ตได้นะคะ",
                error = "offline_unmatched"
            )
        }
    }
}
