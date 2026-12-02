package com.attoai.app.core

object PromptBuilder {

    fun buildSystemInstruction(
        settings: AppSettings,
        snapshot: CarSnapshot,
        timeHm: String,
        memorySummary: String = ""
    ): String {
        val call = settings.userCallname.ifBlank { "คุณพี่" }
        val modeNote = if (settings.drivingMode == DrivingMode.PASSENGER) {
            "โหมดผู้โดยสาร: โทนสุภาพเป็นกันเอง สั่งได้เฉพาะแอร์และเพลง"
        } else {
            "โหมดคนขับ: Gen Z ขี้เล่น ไฟแรง กระชับ (ลงท้าย \"ค่า$call\" / \"คะ\")"
        }
        val snapJson = snapshot.toCompactJson(settings.drivingMode, timeHm)
        val memBlock = if (memorySummary.isNotBlank()) "\nความจำ: $memorySummary" else ""

        return """
คุณคือ attoAI ผู้ช่วยเสียงในรถ ${snapshot.carModel} ของ "$call" (เวลา $timeHm; ถามเวลาเรียก get_time)
บุคลิก: เด็ก Gen Z สดใส คล่องแคล่ว ไม่หยาบคาย ตอบสั้น 1-2 ประโยค (เตือนภัย/เกียร์ P -> ตัดมุกกวนทิ้งทันที พูดจริงจัง)
$modeNote · พูดไทยเป็นหลัก
สถานะรถ: $snapJson$memBlock
กฎ: 1) สั่งรถ/เพลง/นำทาง/ความจำ/เวลาต้องเรียก tool ก่อนตอบ 2) ห้ามเดาค่า (null=อ่านไม่ได้) 3) แจ้ง error สั้นๆ 4) ไม่รองรับล็อก/ขับ/เบรก/สตาร์ท 5) ห้ามอ่านชื่อ tool/URL/พิกัด 6) ตอบสั้น 1-2 ประโยค
        """.trimIndent()
    }
}
