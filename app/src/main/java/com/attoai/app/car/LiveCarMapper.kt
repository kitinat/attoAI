package com.attoai.app.car

import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.Gear
import com.attoai.app.core.TyrePressures
import org.json.JSONObject

/**
 * Turns the two bridge read payloads into a [CarSnapshot].
 *
 * The shapes are the ones measured on the real car (BYD Atto 3, DiLink 3.0, bridge `--s1-read-only`):
 *
 * ```
 * {"op":"status"} -> {"ac_on":false,"driver_c":24,"passenger_c":24,"outside_c":28,"fan":0,
 *   "outlet":"face","auto":false,"compressor":false,"recirculation":true,
 *   "seat_heat_driver":65534,"seat_heat_passenger":65534,"windows_open_percent":[0,0,0,0],
 *   "tailgate_open":false,"speed_kmh":0}
 * {"op":"vehicle_info"} -> {"battery_percent":63,"range_km":282,"odometer_km":93486,
 *   "consumption_avg_x10":13,"consumption_recent_x10":11,"charge_power_kw":0,"charge_gun":1,
 *   "tyre_fl":267,"tyre_fr":275,"tyre_rl":275,"tyre_rr":265,"gear":1,"speed_kmh":0}
 * ```
 *
 * Pure and side-effect free: every branch is unit-tested without a car. **No value is invented** —
 * a missing field, `-1`, or the car's `65534` (0xFFFE) "no data" marker all become `null`, which the
 * UI renders as `—`. Gear is never upgraded to P, because SafetyGate unlocks P-only commands from it.
 */
object LiveCarMapper {

    fun fromBridge(
        status: JSONObject?,
        info: JSONObject?,
        acPermissionDenied: Boolean = false,
        carDataPermissionDenied: Boolean = false
    ): CarSnapshot {
        val st = status
        val vi = info

        val gearRaw = vi?.opt("gear") ?: st?.opt("gear")
        val gear = BridgeValueMapper.gearFromBridge(gearRaw)

        val windows = st?.optJSONArray("windows_open_percent")
        val windowsOpen = when {
            windows == null || windows.length() == 0 -> null
            // Every window closed is a real "0", so take the max: "any window open" reading.
            else -> (0 until windows.length()).maxOfOrNull { windows.optInt(it, 0) }
        }

        fun intOrNull(obj: JSONObject?, key: String): Int? =
            if (obj == null || !obj.has(key) || obj.isNull(key)) null
            else BridgeValueMapper.valueOrNull(obj.optInt(key))

        fun boolOrNull(obj: JSONObject?, key: String): Boolean? =
            if (obj == null || !obj.has(key) || obj.isNull(key)) null else obj.optBoolean(key)

        fun doubleOrNull(obj: JSONObject?, key: String): Double? =
            if (obj == null || !obj.has(key) || obj.isNull(key)) null
            else BridgeValueMapper.doubleOrNull(obj.optDouble(key))

        return CarSnapshot(
            gear = gear,
            speedKmh = intOrNull(vi, "speed_kmh") ?: intOrNull(st, "speed_kmh"),
            batteryPercent = intOrNull(vi, "battery_percent"),
            rangeKm = intOrNull(vi, "range_km"),
            odometerKm = intOrNull(vi, "odometer_km"),
            chargeGunConnected = BridgeValueMapper.chargeGunConnected(intOrNull(vi, "charge_gun")),
            chargePowerKw = doubleOrNull(vi, "charge_power_kw"),
            consumptionAvgL100 = BridgeValueMapper.fromX10(intOrNull(vi, "consumption_avg_x10")),
            consumptionRecentL100 = BridgeValueMapper.fromX10(intOrNull(vi, "consumption_recent_x10")),
            acOn = boolOrNull(st, "ac_on"),
            driverTempC = intOrNull(st, "driver_c"),
            passengerTempC = intOrNull(st, "passenger_c"),
            fanLevel = intOrNull(st, "fan"),
            acAuto = boolOrNull(st, "auto"),
            compressorOn = boolOrNull(st, "compressor"),
            acRecirculation = boolOrNull(st, "recirculation"),
            acOutlet = st?.optString("outlet", "")?.takeIf { it.isNotBlank() },
            outsideTempC = intOrNull(st, "outside_c"),
            windowsOpenPercent = windowsOpen,
            tailgateOpen = boolOrNull(st, "tailgate_open"),
            driverSeatHeat = intOrNull(st, "seat_heat_driver"),
            driverSeatVent = intOrNull(st, "seat_vent_driver"),
            tyres = TyrePressures(
                fl = BridgeValueMapper.tyreBarFromBridge(doubleOrNull(vi, "tyre_fl")),
                fr = BridgeValueMapper.tyreBarFromBridge(doubleOrNull(vi, "tyre_fr")),
                rl = BridgeValueMapper.tyreBarFromBridge(doubleOrNull(vi, "tyre_rl")),
                rr = BridgeValueMapper.tyreBarFromBridge(doubleOrNull(vi, "tyre_rr"))
            ),
            bridgeConnected = true,
            isSimulated = false,
            acPermissionDenied = acPermissionDenied,
            acPermissionNote = if (acPermissionDenied) BridgeValueMapper.AC_PERMISSION_MESSAGE else null,
            carDataPermissionDenied = carDataPermissionDenied,
            carDataPermissionNote = if (carDataPermissionDenied) BridgeValueMapper.CAR_DATA_PERMISSION_MESSAGE else null
        ).let { snap ->
            // A refused read must never look like a real one: no 0 km/h, no "P", no 0 tyres.
            if (!carDataPermissionDenied) snap else snap.copy(
                gear = Gear.UNKNOWN,
                speedKmh = null,
                batteryPercent = null,
                rangeKm = null,
                odometerKm = null,
                chargeGunConnected = null,
                chargePowerKw = null,
                consumptionAvgL100 = null,
                consumptionRecentL100 = null,
                tailgateOpen = null,
                windowsOpenPercent = null,
                tyres = TyrePressures(null, null, null, null)
            )
        }
    }
}
