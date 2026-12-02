package com.attoai.app.core

import com.attoai.app.car.BridgeValueMapper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class ToolRegistry(
    private val carPortProvider: () -> CarPort,
    private val memoryPort: MemoryPort? = null,
    private val mediaPort: MediaPort? = null,
    private val navigationPort: NavigationPort? = null,
    private val timerPort: TimerPort? = null,
    private val clockPort: ClockPort? = null,
    private val auditLogPort: AuditLogPort? = null,
    private val rateLimiter: CommandRateLimiter = CommandRateLimiter(),
    private val onEndConversation: () -> Unit = {}
) {
    constructor(
        carPort: CarPort,
        memoryPort: MemoryPort? = null,
        mediaPort: MediaPort? = null,
        navigationPort: NavigationPort? = null,
        timerPort: TimerPort? = null,
        clockPort: ClockPort? = null,
        auditLogPort: AuditLogPort? = null,
        rateLimiter: CommandRateLimiter = CommandRateLimiter(),
        onEndConversation: () -> Unit = {}
    ) : this(
        carPortProvider = { carPort },
        memoryPort = memoryPort,
        mediaPort = mediaPort,
        navigationPort = navigationPort,
        timerPort = timerPort,
        clockPort = clockPort,
        auditLogPort = auditLogPort,
        rateLimiter = rateLimiter,
        onEndConversation = onEndConversation
    )

    fun geminiFunctionDeclarations(): JSONArray = JSONArray().apply {
        // Full Car Control Parity
        put(decl("ac_power", "เปิดหรือปิดแอร์", mapOf("on" to ("BOOLEAN" to "true=เปิด, false=ปิด")), listOf("on")))
        put(decl("ac_temp", "ตั้งอุณหภูมิแอร์ (17-33°C)", mapOf("celsius" to ("INTEGER" to "17-33")), listOf("celsius")))
        put(decl("ac_fan", "ปรับแรงพัดลม (1-7)", mapOf("level" to ("INTEGER" to "1-7")), listOf("level")))
        put(decl("ac_auto", "เปิด/ปิดแอร์อัตโนมัติ (Auto)", mapOf("on" to ("BOOLEAN" to "true/false")), listOf("on")))
        put(decl("ac_max_cool", "เปิด/ปิดแอร์เย็นสุด (Max Cool)", mapOf("on" to ("BOOLEAN" to "true/false")), listOf("on")))
        put(decl("ac_recirculation", "เปิด/ปิดอากาศหมุนเวียนในห้องโดยสาร", mapOf("on" to ("BOOLEAN" to "true=ในรถ, false=นอกรถ")), listOf("on")))
        put(decl("ac_sync", "ซิงก์อุณหภูมิซ้าย-ขวา", mapOf("on" to ("BOOLEAN" to "true/false")), listOf("on")))
        put(decl("ac_outlet", "ปรับทิศทางลมแอร์", mapOf("mode" to ("STRING" to "face, feet, face_feet, windshield")), listOf("mode")))
        put(decl("defrost", "เปิด/ปิดไล่ฝ้าหน้าหรือหลัง", mapOf("target" to ("STRING" to "front, rear, all"), "on" to ("BOOLEAN" to "true/false")), listOf("target", "on")))
        put(decl("window_control", "เปิด/ปิด/แง้มกระจก (ต้องเกียร์ P)", mapOf("action" to ("STRING" to "open, close, vent")), listOf("action")))
        put(decl("sunroof_control", "เปิด/ปิด/ยกซันรูฟ (ต้องเกียร์ P)", mapOf("action" to ("STRING" to "open, close, tilt")), listOf("action")))
        // HUD และเบาะอุ่น/เป่าลม/เมมโมรี ไม่ประกาศให้โมเดลเห็น เพราะยังไม่ยืนยันบน Atto 3 ล็อตแรก
        // (ดู core/CarFeatureGate.kt)
        put(decl("open_tailgate", "เปิด/ปิดฝาท้าย (ต้องเกียร์ P)", mapOf("open" to ("BOOLEAN" to "true=เปิด, false=ปิด")), listOf("open")))
        put(decl("ambient_light", "เปิด/ปิด/เปลี่ยนสีไฟบรรยากาศ", mapOf("on" to ("BOOLEAN" to "true/false"), "color" to ("STRING" to "สี เช่น ice_blue, purple, mint")), listOf("on")))
        put(decl("cabin_light", "เปิด/ปิดไฟในห้องโดยสาร", mapOf("on" to ("BOOLEAN" to "true/false")), listOf("on")))
        put(decl("wireless_charger", "เปิด/ปิดแท่นชาร์จไร้สาย", mapOf("on" to ("BOOLEAN" to "true/false")), listOf("on")))
        put(decl("screen_brightness", "ปรับความสว่างหน้าจอ 10-100%", mapOf("percent" to ("INTEGER" to "10-100")), listOf("percent")))
        put(
            decl(
                "car_setting",
                "ปรับตั้งค่ารถ 38 รายการ (เช่น mirror_auto_fold, daytime_running_light, auto_lock_when_driving, loudness, wireless_charger)",
                mapOf("name" to ("STRING" to "ชื่อ setting ใน 38 รายการ"), "value" to ("STRING" to "on/off หรือตัวเลขตามสเปก")),
                listOf("name", "value")
            )
        )
        put(decl("open_ac_screen", "เปิดหน้าแอร์ของ BYD บนจอรถ (ใช้เมื่อแอปไม่มีสิทธิ์คุมแอร์)", emptyMap(), emptyList()))
        put(decl("get_car_status", "อ่านสถานะรถล่าสุด (แอร์ กระจก ฝาท้าย เกียร์)", emptyMap(), emptyList()))
        put(decl("get_vehicle_info", "อ่านข้อมูลรถ (แบต ระยะทาง ลมยาง 4 ล้อ หน่วย psi ที่ tyre_*_psi)", emptyMap(), emptyList()))

        // Non-car live phone tools
        put(decl("get_time", "อ่านวันและเวลาปัจจุบันในเครื่อง", emptyMap(), emptyList()))
        put(decl("media_control", "คุมเพลงและระดับเสียง", mapOf("action" to ("STRING" to "play, pause, toggle, next, previous, volume_up, volume_down")), listOf("action")))
        put(decl("navigate_to", "เปิดแผนที่นำทางไปยังปลายทางหรือสถานที่ประจำ", mapOf("destination" to ("STRING" to "ปลายทางหรือชื่อสถานที่ประจำ")), listOf("destination")))
        put(decl("find_charger", "ค้นหาสถานีชาร์จรถไฟฟ้า EV ใกล้ตัวบนแผนที่", mapOf("query" to ("STRING" to "คำค้นเสริม เช่น สถานีชาร์จ EV ใกล้ฉัน")), emptyList()))
        put(
            decl(
                "save_memory",
                "บันทึกความชอบ สถานที่ประจำ หรือโน้ตลง SQLite ในเครื่อง",
                mapOf("category" to ("STRING" to "pref, place, note"), "key" to ("STRING" to "หัวข้อ/ชื่อสถานที่"), "value" to ("STRING" to "รายละเอียด")),
                listOf("category", "key", "value")
            )
        )
        put(decl("recall_memory", "ค้นหาความจำ สถานที่ประจำ หรือโน้ต", mapOf("query" to ("STRING" to "คำค้นหา")), emptyList()))
        put(decl("set_timer", "ตั้งเวลานับถอยหลัง 1-180 นาที", mapOf("minutes" to ("INTEGER" to "1-180"), "label" to ("STRING" to "ป้ายเตือน")), listOf("minutes")))
        put(decl("end_conversation", "จบการคุยเสียงเมื่อผู้ใช้บอกลา/พอแล้ว", emptyMap(), emptyList()))
    }

    private fun decl(name: String, desc: String, props: Map<String, Pair<String, String>>, required: List<String>): JSONObject {
        val propsObj = JSONObject()
        props.forEach { (k, pair) ->
            propsObj.put(k, JSONObject().put("type", pair.first).put("description", pair.second))
        }
        val params = JSONObject().put("type", "OBJECT").put("properties", propsObj)
        if (required.isNotEmpty()) params.put("required", JSONArray(required))
        return JSONObject().put("name", name).put("description", desc).put("parameters", params)
    }

    suspend fun execute(
        name: String,
        args: Map<String, Any?>,
        settings: AppSettings
    ): ToolResult {
        val tid = UUID.randomUUID().toString().take(8)
        val t0 = System.currentTimeMillis()
        val carPort = carPortProvider()
        val snap = carPort.snapshot.value
        val settingName = args["name"] as? String

        if (name in AC_OPS && snap.acPermissionDenied) {
            // The car already refused the BYD HVAC permission this session: do not hit the bridge.
            val res = ToolResult(
                false,
                BridgeValueMapper.AC_PERMISSION_MESSAGE,
                error = BridgeValueMapper.CODE_PERMISSION_DENIED,
                verdict = VerifyVerdict.ERROR,
                errorKind = CarErrorKind.PERMISSION_DENIED
            )
            logAudit(tid, name, args, res, 0L)
            return res
        }

        if (CarFeatureGate.blocks(name, settingName)) {
            val res = ToolResult(
                false,
                CarFeatureGate.REASON,
                error = "feature_unverified",
                verdict = VerifyVerdict.ERROR,
                errorKind = CarErrorKind.REFUSED
            )
            logAudit(tid, name, args, res, System.currentTimeMillis() - t0)
            return res
        }

        val gate = SafetyGate.checkCarOp(name, snap, settings.drivingMode, settings.userCallname, settingName)
        if (!gate.allowed) {
            val res = ToolResult(false, gate.reason ?: "ถูกบล็อกโดย SafetyGate", error = gate.reason, verdict = VerifyVerdict.ERROR, errorKind = gate.errorKind)
            logAudit(tid, name, args, res, System.currentTimeMillis() - t0)
            return res
        }

        val rate = rateLimiter.checkAndRecord(name)
        if (!rate.allowed) {
            val res = ToolResult(false, rate.reason ?: "ส่งคำสั่งถี่เกินไป", error = rate.reason, verdict = VerifyVerdict.ERROR, errorKind = CarErrorKind.REFUSED)
            logAudit(tid, name, args, res, System.currentTimeMillis() - t0)
            return res
        }

        val result = when (name) {
            "ac_power" -> (args["on"] as? Boolean)?.let { carPort.setAcPower(it) } ?: missing("on")
            "ac_temp" -> (args["celsius"] as? Number)?.toInt()?.let { carPort.setAcTemp(it) } ?: missing("celsius")
            "ac_fan" -> (args["level"] as? Number)?.toInt()?.let { carPort.setAcFan(it) } ?: missing("level")
            "ac_auto" -> carPort.setAcAuto(args["on"] as? Boolean ?: true)
            "ac_max_cool" -> carPort.setAcMaxCool(args["on"] as? Boolean ?: true)
            "ac_recirculation" -> carPort.setAcRecirculation(args["on"] as? Boolean ?: true)
            "ac_sync" -> carPort.setAcSync(args["on"] as? Boolean ?: true)
            "ac_outlet" -> carPort.setAcOutlet((args["mode"] as? String) ?: "face")
            "defrost" -> carPort.setDefrost((args["target"] as? String) ?: "front", args["on"] as? Boolean ?: true)
            "window_control" -> (args["action"] as? String)?.let { carPort.setWindows(it) } ?: missing("action")
            "sunroof_control" -> (args["action"] as? String)?.let { carPort.setSunroof(it) } ?: missing("action")
            "seat_heat" -> carPort.setSeatHeat("driver", (args["level"] as? Number)?.toInt() ?: 1)
            "seat_vent" -> carPort.setSeatVent("driver", (args["level"] as? Number)?.toInt() ?: 1)
            "seat_memory" -> carPort.setSeatMemory((args["slot"] as? Number)?.toInt() ?: 1)
            "open_tailgate" -> carPort.setTailgate(args["open"] as? Boolean ?: true)
            "ambient_light" -> carPort.setAmbientLight(args["on"] as? Boolean ?: true, args["color"] as? String)
            "cabin_light" -> carPort.setCabinLight(args["on"] as? Boolean ?: true)
            "wireless_charger" -> carPort.setWirelessCharger(args["on"] as? Boolean ?: true)
            "screen_brightness" -> carPort.setScreenBrightness((args["percent"] as? Number)?.toInt() ?: 70)
            "hud_control" -> carPort.setHud(args["on"] as? Boolean ?: true)
            "car_setting" -> {
                val sn = settingName ?: return missing("name")
                val sv = args["value"]?.toString() ?: return missing("value")
                carPort.setCarSetting(sn, sv)
            }
            "get_car_status" -> {
                val fresh = carPort.refresh()
                ToolResult(
                    ok = fresh.bridgeConnected || fresh.isSimulated,
                    summary = "แบต ${fresh.batteryPercent ?: "—"}% ระยะ ${fresh.rangeKm ?: "—"} กม. แอร์ ${fresh.driverTempC ?: "—"}°C",
                    data = mapOf(
                        "battery_percent" to fresh.batteryPercent,
                        "range_km" to fresh.rangeKm,
                        "ac_on" to fresh.acOn,
                        "driver_c" to fresh.driverTempC,
                        "fan" to fresh.fanLevel,
                        "gear" to fresh.gear.name,
                        "speed_kmh" to fresh.speedKmh
                    )
                )
            }
            "get_vehicle_info" -> carPort.getVehicleInfo().let { r -> if (r.ok) r.copy(data = withTyrePsi(r.data)) else r }
            "open_ac_screen" -> carPort.openAcScreen()
            "get_time" -> {
                val full = clockPort?.nowFullThai() ?: "ไม่ทราบเวลา"
                val hm = clockPort?.nowTimeHm() ?: "--:--"
                ToolResult(true, "ตอนนี้ $full", mapOf("time_hm" to hm, "full_thai" to full))
            }
            "media_control" -> mediaPort?.control((args["action"] as? String) ?: "toggle") ?: ToolResult(false, "ไม่รองรับการคุมสื่อ", error = "no_media_port")
            "navigate_to" -> navigationPort?.navigateTo((args["destination"] as? String).orEmpty()) ?: ToolResult(false, "ไม่รองรับระบบนำทาง", error = "no_nav_port")
            "find_charger" -> {
                val q = (args["query"] as? String)?.takeIf { it.isNotBlank() } ?: "EV charging station near me"
                navigationPort?.navigateTo(q) ?: ToolResult(false, "ไม่รองรับค้นหาสถานีชาร์จ", error = "no_nav_port")
            }
            "save_memory" -> {
                val mp = memoryPort ?: return ToolResult(false, "ไม่มีระบบความจำ", error = "no_memory_port")
                val cat = runCatching { MemoryCategory.valueOf((args["category"] as? String ?: "note").uppercase()) }.getOrDefault(MemoryCategory.NOTE)
                val key = args["key"] as? String ?: "โน้ต"
                val value = args["value"] as? String ?: ""
                if (value.isBlank()) return ToolResult(false, "ไม่มีข้อความที่จะบันทึก", error = "empty_value")
                val saved = mp.save(cat, key, value)
                ToolResult(true, "จดจำ \"$key: $value\" ไว้ให้แล้ว", mapOf("id" to saved.id, "category" to saved.category.name))
            }
            "recall_memory" -> {
                val mp = memoryPort ?: return ToolResult(false, "ไม่มีระบบความจำ", error = "no_memory_port")
                val q = args["query"] as? String ?: ""
                val hits = mp.recall(q)
                if (hits.isEmpty()) ToolResult(true, "ยังไม่พบข้อมูลที่บันทึกไว้เรื่อง \"$q\"", mapOf("count" to 0))
                else ToolResult(true, hits.take(5).joinToString(" · ") { "${it.key}: ${it.value}" }, mapOf("count" to hits.size))
            }
            "set_timer" -> {
                val tp = timerPort ?: return ToolResult(false, "ไม่มีระบบจับเวลา", error = "no_timer_port")
                val mins = (args["minutes"] as? Number)?.toInt() ?: return missing("minutes")
                tp.startTimer(mins, args["label"] as? String ?: "เตือน $mins นาที")
            }
            "end_conversation" -> {
                onEndConversation()
                ToolResult(true, "จบการสนทนาแล้ว")
            }
            else -> ToolResult(false, "ไม่มีคำสั่งนี้ในระบบ", error = "unknown_tool:$name", verdict = VerifyVerdict.NOT_SUPPORTED, errorKind = CarErrorKind.NOT_SUPPORTED)
        }

        val elapsed = System.currentTimeMillis() - t0
        val finalRes = result.copy(durationMs = elapsed)
        logAudit(tid, name, args, finalRes, elapsed)
        return finalRes
    }

    /** Mirror every bar reading as psi so the model speaks the same unit the UI shows. */
    private fun withTyrePsi(data: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>(data)
        data.forEach { (key, value) ->
            if (key.startsWith("tyre_") && !key.endsWith("_psi")) {
                (value as? Number)?.toDouble()?.let { bar ->
                    out["${key}_psi"] = Math.round(TyreUnits.barToPsi(bar) * 10.0) / 10.0
                }
            }
        }
        return out
    }

    private val AC_OPS = setOf(
        "ac_power", "ac_temp", "ac_fan", "ac_auto", "ac_max_cool",
        "ac_recirculation", "ac_sync", "ac_outlet", "defrost"
    )

    private fun missing(arg: String) =
        ToolResult(false, "ข้อมูลไม่ครบ ($arg)", error = "missing_arg:$arg", verdict = VerifyVerdict.ERROR, errorKind = CarErrorKind.REFUSED)

    private fun logAudit(tid: String, op: String, args: Map<String, Any?>, res: ToolResult, ms: Long) {
        auditLogPort?.record(
            AuditLogEntry(
                tid = tid,
                timestampMs = clockPort?.nowEpochMs() ?: System.currentTimeMillis(),
                op = op,
                redactedArgs = AuditLogPort.redactArgs(args),
                ok = res.ok,
                verify = res.verdict,
                ms = ms
            )
        )
    }
}
