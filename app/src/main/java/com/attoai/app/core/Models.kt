package com.attoai.app.core

enum class Gear { P, R, N, D, UNKNOWN }

enum class DrivingMode { DRIVER, PASSENGER }

enum class VerifyVerdict { OK, UNCONFIRMED, ERROR, NOT_SUPPORTED }

enum class CarErrorKind { NOT_SUPPORTED, REFUSED, PERMISSION_DENIED, TIMEOUT, TRANSPORT }

/**
 * 11 visual states for S1 Voice Orb & Floating Voice Orb.
 */
enum class OrbState {
    IDLE,
    WAKE_HEARD,
    CONNECTING,
    LISTENING,
    THINKING,
    TOOL_RUNNING,
    SPEAKING,
    ALERT,
    MUTED,
    OFFLINE,
    ERROR,

    /** Waiting out a Gemini rate limit; amber hourglass orb, never a frozen sphere. */
    WAITING
}

/**
 * Locked 4 selectable Gemini Live voices (Voice Contract).
 */
enum class VoiceOption(
    val voiceName: String,
    val thaiLabel: String,
    val toneEn: String,
    val rawResName: String
) {
    LEDA("Leda", "วัยรุ่น", "Youthful", "voice_preview_leda"),
    LAOMEDEIA("Laomedeia", "ร่าเริง", "Upbeat", "voice_preview_laomedeia"),
    ZEPHYR("Zephyr", "สดใส", "Bright", "voice_preview_zephyr"),
    AOEDE("Aoede", "นุ่มนวล", "Breezy", "voice_preview_aoede");

    companion object {
        fun fromVoiceName(name: String?): VoiceOption =
            entries.firstOrNull { it.voiceName.equals(name, ignoreCase = true) } ?: LEDA
    }
}

data class AppSettings(
    val voice: VoiceOption = VoiceOption.LEDA,
    val userCallname: String = "คุณพี่",
    val wakeWord: String = "Hey AI",
    val wakeWordEnabled: Boolean = false,
    val autoSleepSec: Int = 30,
    val nightAutoDim: Boolean = true,
    val duckMusic: Boolean = true,
    val webSearchEnabled: Boolean = false,
    val onboardingCompleted: Boolean = false,
    /** Real car by default: values come from the bridge, never from demo numbers. */
    val useLiveBridge: Boolean = true,
    /** Auto-start the local bridge (Read-Only) via loopback ADB once on app launch. */
    val autoStartBridge: Boolean = true,
    /** File the bridge wrote this run's socket token to (app must read it to talk to the bridge). */
    val bridgeTokenPath: String = "/data/local/tmp/snowlite.token",
    val drivingMode: DrivingMode = DrivingMode.DRIVER,
    val compactMapsMode: Boolean = false,
    val overlayEnabled: Boolean = false
)

data class TyrePressures(
    val fl: Double? = 2.45,
    val fr: Double? = 2.45,
    val rl: Double? = 2.45,
    val rr: Double? = 2.45
) {
    fun hasLowTyre(thresholdBar: Double = 2.35): Boolean =
        listOfNotNull(fl, fr, rl, rr).any { it < thresholdBar }

    fun lowestEntry(): Pair<String, Double>? {
        val entries = listOf(
            "หน้าซ้าย" to fl,
            "หน้าขวา" to fr,
            "หลังซ้าย" to rl,
            "หลังขวา" to rr
        ).mapNotNull { (k, v) -> v?.let { k to it } }
        return entries.minByOrNull { it.second }
    }
}

data class CarSnapshot(
    val carModel: String = "BYD Atto 3",
    /** True when the car (not the network) refused our process the BYDAUTO permission. */
    val acPermissionDenied: Boolean = false,
    /** Human explanation shown when [acPermissionDenied] is set. */
    val acPermissionNote: String? = null,
    /** True when the car refused permission to read vehicle data (gear / tyres / tailgate). */
    val carDataPermissionDenied: Boolean = false,
    /** Human explanation shown when [carDataPermissionDenied] is set. */
    val carDataPermissionNote: String? = null,
    val gear: Gear = Gear.P,
    val speedKmh: Int? = 0,
    val batteryPercent: Int? = 72,
    val rangeKm: Int? = 318,
    /** Odometer in km (`odometer_km`); null when the car has no reading. */
    val odometerKm: Int? = null,
    /** Charge gun plugged in (`charge_gun`: 1 = yes, 0 = no). */
    val chargeGunConnected: Boolean? = null,
    /** Charging power in kW (`charge_power_kw`); null when the car has no reading. */
    val chargePowerKw: Double? = null,
    /** Average consumption L/100 km (`consumption_avg_x10 / 10`). */
    val consumptionAvgL100: Double? = null,
    /** Recent-trip consumption L/100 km (`consumption_recent_x10 / 10`). */
    val consumptionRecentL100: Double? = null,
    val acOn: Boolean? = true,
    val driverTempC: Int? = 24,
    /** Passenger-side set temperature (`passenger_c`). */
    val passengerTempC: Int? = 24,
    /** AC compressor actually running (`compressor`). */
    val compressorOn: Boolean? = null,
    val fanLevel: Int? = 2,
    val acAuto: Boolean? = true,
    val acMaxCool: Boolean? = false,
    val acRecirculation: Boolean? = true,
    val acSync: Boolean? = true,
    val acOutlet: String? = "face",
    val defrostFront: Boolean? = false,
    val defrostRear: Boolean? = false,
    val outsideTempC: Int? = 33,
    val windowsOpenPercent: Int? = 0,
    val sunroofPercent: Int? = 0,
    val tailgateOpen: Boolean? = false,
    val doorsOpen: List<String> = emptyList(),
    val driverSeatHeat: Int? = 0,
    val driverSeatVent: Int? = 0,
    val seatMemorySlot: Int? = 1,
    val ambientLightOn: Boolean? = true,
    val ambientColor: String? = "ice_blue",
    val cabinLightOn: Boolean? = false,
    val wirelessChargerOn: Boolean? = true,
    val screenBrightness: Int? = 70,
    val hudOn: Boolean? = false,
    val tyres: TyrePressures = TyrePressures(),
    val carSettings: Map<String, String> = CarSettingsCatalog.defaultValues(),
    val bridgeConnected: Boolean = true,
    val isSimulated: Boolean = true
) {
    fun toCompactJson(mode: DrivingMode, timeHm: String): String {
        val gearJson = if (gear == Gear.UNKNOWN) "null" else "\"${gear.name}\""
        val spdStr = speedKmh?.toString() ?: "null"
        val battStr = batteryPercent?.toString() ?: "null"
        val kmStr = rangeKm?.toString() ?: "null"
        val odoStr = odometerKm?.toString() ?: "null"
        val gunStr = chargeGunConnected?.let { if (it) "1" else "0" } ?: "null"
        val kwStr = chargePowerKw?.toString() ?: "null"
        val acOnStr = acOn?.let { if (it) "1" else "0" } ?: "null"
        val setStr = driverTempC?.toString() ?: "null"
        val fanStr = fanLevel?.toString() ?: "null"
        val outStr = outsideTempC?.toString() ?: "null"
        val winStr = windowsOpenPercent?.toString() ?: "null"
        val roofStr = sunroofPercent?.toString() ?: "null"
        val tgStr = tailgateOpen?.let { if (it) "1" else "0" } ?: "null"
        val t = listOf(tyres.fl, tyres.fr, tyres.rl, tyres.rr).joinToString(",") { it?.toString() ?: "null" }
        val modeStr = if (mode == DrivingMode.DRIVER) "driver" else "passenger"
        return buildString {
            append("{\"t\":\"").append(timeHm).append("\"")
            append(",\"gear\":").append(gearJson)
            append(",\"spd\":").append(spdStr)
            append(",\"batt\":").append(battStr)
            append(",\"km\":").append(kmStr)
            append(",\"odo\":").append(odoStr)
            append(",\"chg\":{\"gun\":").append(gunStr).append(",\"kw\":").append(kwStr).append("}")
            append(",\"ac\":{\"on\":").append(acOnStr)
            append(",\"set\":").append(setStr)
            append(",\"fan\":").append(fanStr)
            append(",\"out\":").append(outStr).append("}")
            append(",\"win\":").append(winStr)
            append(",\"roof\":").append(roofStr)
            append(",\"tailgate\":").append(tgStr)
            append(",\"tyre\":[").append(t).append("]")
            append(",\"mode\":\"").append(modeStr).append("\"}")
        }
    }

    companion object {
        /**
         * Fail-closed unknown snapshot: used when bridge is unreachable or simulating unreadable telemetry.
         * UI MUST show "—" for all null values and never fabricate numbers.
         */
        fun unknown(isSimulated: Boolean = false): CarSnapshot = CarSnapshot(
            gear = Gear.UNKNOWN,
            speedKmh = null,
            batteryPercent = null,
            rangeKm = null,
            odometerKm = null,
            chargeGunConnected = null,
            chargePowerKw = null,
            consumptionAvgL100 = null,
            consumptionRecentL100 = null,
            acOn = null,
            driverTempC = null,
            passengerTempC = null,
            compressorOn = null,
            fanLevel = null,
            acAuto = null,
            acMaxCool = null,
            acRecirculation = null,
            acSync = null,
            acOutlet = null,
            defrostFront = null,
            defrostRear = null,
            outsideTempC = null,
            windowsOpenPercent = null,
            sunroofPercent = null,
            tailgateOpen = null,
            doorsOpen = emptyList(),
            driverSeatHeat = null,
            driverSeatVent = null,
            seatMemorySlot = null,
            ambientLightOn = null,
            ambientColor = null,
            cabinLightOn = null,
            wirelessChargerOn = null,
            screenBrightness = null,
            hudOn = null,
            tyres = TyrePressures(null, null, null, null),
            carSettings = emptyMap(),
            bridgeConnected = false,
            isSimulated = isSimulated
        )
    }
}

data class CarAlert(
    val ruleKey: String,
    val shortTitle: String,
    val detailSpeech: String
)

data class ToolResult(
    val ok: Boolean,
    val summary: String,
    val data: Map<String, Any?> = emptyMap(),
    val error: String? = null,
    val verdict: VerifyVerdict = if (ok) VerifyVerdict.OK else VerifyVerdict.ERROR,
    val errorKind: CarErrorKind? = null,
    val durationMs: Long = 0L
)

/**
 * Events the agent emits to the runtime/UI.
 *
 * Sealed again now that AttoRuntime handles [RateLimited] and [RateLimitCleared] explicitly, so
 * the compiler keeps every consumer exhaustive when a new event is added.
 */
sealed class AgentEvent {
    data class StateChanged(val state: OrbState) : AgentEvent()
    data class AudioChunk(val pcm24k: ByteArray) : AgentEvent()
    data class UserTranscript(val text: String) : AgentEvent()
    data class Transcript(val text: String, val isFinal: Boolean = false) : AgentEvent()
    data object TurnComplete : AgentEvent()
    data object Interrupted : AgentEvent()
    data class ToolExecuted(val name: String, val result: ToolResult) : AgentEvent()
    data class Info(val message: String) : AgentEvent()
    data class Error(val code: String, val message: String) : AgentEvent()

    /**
     * Emitted every time the agent actually has to wait before retrying.
     * [kind] is [com.attoai.app.core.RateLimitPolicy.KIND_RATE_LIMIT] (HTTP 429) or
     * [com.attoai.app.core.RateLimitPolicy.KIND_QUOTA] (socket closed with 1011/quota).
     */
    data class RateLimited(
        val waitMs: Long,
        val attempt: Int,
        val maxAttempts: Int,
        val kind: String
    ) : AgentEvent()

    /** The session came back after waiting [waitMs] in total. */
    data class RateLimitCleared(val waitMs: Long) : AgentEvent()
}
