package com.attoai.app.ui

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.core.AppSettings
import com.attoai.app.AttoRuntime
import com.attoai.app.car.BridgeAutoStarter
import com.attoai.app.car.BridgeProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.attoai.app.core.CarFeatureGate
import com.attoai.app.core.CarSettingSpec
import com.attoai.app.core.CarSettingsCatalog
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.Gear
import com.attoai.app.core.TyreUnits

@Composable
fun CarScreen(
    snapshot: CarSnapshot,
    settings: AppSettings,
    onRunOp: (String, Map<String, Any?>) -> Unit,
    onSetCarSetting: (String, String) -> Unit,
    onSimulateParked: () -> Unit,
    onSimulateDriving: () -> Unit,
    onSimulateUnknown: () -> Unit,
    onSimulateTyreAlert: () -> Unit,
    onRefreshLiveBridge: () -> Unit,
    onStartBridgeViaAdb: () -> Unit = {}
) {
    var selectedCategory by remember { mutableStateOf("ทั้งหมด") }
    // Features this car batch was never confirmed to support are hidden, not just greyed out.
    // One page per tab: no vertical scrolling on the head unit — switch sections instead.
    var carTab by remember { mutableStateOf(0) }
    val carTabs = listOf("ข้อมูลรถ", "ควบคุม", "ตั้งค่า")
    // Landscape (car display) fits 4 compact setting cells per row; portrait phones fit 3.
    val settingColumns = if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 4 else 3
    val supportedSettings = remember { CarFeatureGate.visibleSettings(CarSettingsCatalog.all) }
    val categories = remember { listOf("ทั้งหมด") + supportedSettings.map { it.device }.distinct() }
    val filteredSettings = remember(selectedCategory) {
        if (selectedCategory == "ทั้งหมด") supportedSettings
        else supportedSettings.filter { it.device == selectedCategory }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Section switcher: everything fits on one screen, nothing scrolls.
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            carTabs.forEachIndexed { index, label ->
                FilterChipPill(label, carTab == index, { carTab = index }, Modifier.weight(1f))
            }
        }

        if (carTab == 0) Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
        // Simulator / Live Bridge Control Strip
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = AttoTokens.SurfaceCard,
            border = BorderStroke(1.dp, AttoTokens.BorderHair)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (settings.useLiveBridge) "Live Bridge · 127.0.0.1:47811" else "โหมดจำลองสถานะรถ (3 สถานะ)",
                        color = AttoTokens.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val gearBadge = when {
                        snapshot.gear == Gear.UNKNOWN -> "อ่านค่าไม่ได้"
                        snapshot.gear == Gear.P -> "จอด P · ${snapshot.speedKmh ?: 0} กม./ชม."
                        else -> "เกียร์ ${snapshot.gear.name} · ${snapshot.speedKmh ?: "—"} กม./ชม."
                    }
                    Text(
                        text = gearBadge,
                        color = when {
                            snapshot.gear == Gear.P && (snapshot.speedKmh ?: 1) == 0 -> AttoTokens.StatusOk
                            snapshot.gear == Gear.UNKNOWN -> AttoTokens.StatusDanger
                            else -> AttoTokens.StatusWarn
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }

                if (settings.useLiveBridge) {
                    var bridgeStatus by remember { mutableStateOf("กำลังตรวจ Bridge…") }
                    var probeTick by remember { mutableStateOf(0) }
                    val filesDir = LocalContext.current.filesDir
                    // Read-only check: socket reachable + token accepted. Never starts the bridge.
                    // Uses the same token resolution as the adapter (session.token from self-ADB first),
                    // so the status line can never say "token rejected" while commands actually work.
                    LaunchedEffect(settings.bridgeTokenPath, probeTick) {
                        bridgeStatus = withContext(Dispatchers.IO) {
                            val tokenPath = BridgeAutoStarter.sessionTokenFile(filesDir)
                                .takeIf { it.isFile }?.absolutePath
                                ?: settings.bridgeTokenPath
                            when (val probe = BridgeProbe.probe(tokenPath)) {
                                BridgeProbe.Result.Ready -> "Bridge: พร้อมใช้งาน (token ตรง)"
                                BridgeProbe.Result.TokenRejected ->
                                    "Bridge: token ไม่ตรง — ตรวจว่าแอปกับ Bridge ใช้ token เดียวกัน"
                                BridgeProbe.Result.MissingToken ->
                                    "Bridge: ยังไม่มี token — กดปุ่มสตาร์ท Bridge ด้านล่างก่อน"
                                BridgeProbe.Result.NotRunning ->
                                    "Bridge: ยังไม่ทำงาน — ต้องเปิด ADB debugging บนจอรถ"
                                is BridgeProbe.Result.Unexpected ->
                                    "Bridge: ตอบกลับผิดรูปแบบ (${probe.detail})"
                            }
                        }
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = bridgeStatus,
                            fontSize = 12.sp,
                            color = AttoTokens.TextSecondary
                        )
                        TouchTileButton(
                            label = "รีเฟรชค่าสถานะจาก Live Bridge",
                            active = true,
                            onClick = onRefreshLiveBridge,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TouchTileButton(
                            label = "สตาร์ท Bridge ผ่าน ADB ในเครื่อง (Read-Only)",
                            active = false,
                            onClick = {
                                onStartBridgeViaAdb()
                                probeTick += 1
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        TouchTileButton(
                            label = "ตรวจ Bridge ซ้ำ",
                            active = false,
                            onClick = { probeTick += 1 },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TouchTileButton(
                            label = "จอด P",
                            active = snapshot.gear == Gear.P && snapshot.speedKmh == 0,
                            onClick = onSimulateParked,
                            modifier = Modifier.weight(1f)
                        )
                        TouchTileButton(
                            label = "ขับ D",
                            active = snapshot.gear == Gear.D,
                            onClick = onSimulateDriving,
                            modifier = Modifier.weight(1f)
                        )
                        TouchTileButton(
                            label = "อ่านค่าไม่ได้",
                            active = snapshot.gear == Gear.UNKNOWN,
                            onClick = onSimulateUnknown,
                            modifier = Modifier.weight(1f)
                        )
                        TouchTileButton(
                            label = "ลมยางอ่อน",
                            active = (snapshot.tyres.lowestEntry()?.second ?: 3.0) < TyreUnits.LOW_THRESHOLD_BAR,
                            onClick = onSimulateTyreAlert,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // Battery & Range Pair (strictly — when null)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricCard(
                title = "แบตเตอรี่",
                value = snapshot.batteryPercent?.let { "$it%" } ?: "—%",
                accent = if ((snapshot.batteryPercent ?: 100) < 20) AttoTokens.StatusWarn else AttoTokens.StatusOk,
                modifier = Modifier.weight(1f)
            )
            MetricCard(
                title = "ระยะทางคงเหลือ",
                value = snapshot.rangeKm?.let { "$it กม." } ?: "— กม.",
                accent = AttoTokens.AccentPrimary,
                modifier = Modifier.weight(1f)
            )
        }

        // Real telemetry straight from the car (ODO / cabin & outside temp / fan / charging)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = AttoTokens.SurfaceCard,
            border = BorderStroke(1.dp, AttoTokens.BorderHair)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (settings.useLiveBridge) "ข้อมูลจริงจากรถ (Live)" else "ข้อมูลรถ (จำลอง)",
                        color = AttoTokens.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (settings.useLiveBridge) {
                        val runtime = AttoRuntime.get(LocalContext.current)
                        val carUpdatedAt by runtime.carUpdatedAt.collectAsState()
                        val carStale by runtime.carPollStale.collectAsState()
                        CarUpdatedLine(
                            updatedAtMs = carUpdatedAt,
                            stale = carStale,
                            onRetry = { runtime.retryCarPoll() }
                        )
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(
                        title = "เลขไมล์ (ODO)",
                        value = snapshot.odometerKm?.let { "${"%,d".format(it)} กม." } ?: "—",
                        accent = AttoTokens.AccentPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "อุณหภูมินอกรถ",
                        value = snapshot.outsideTempC?.let { "$it°C" } ?: "—",
                        accent = AttoTokens.AccentPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(
                        title = "อุณหภูมิในรถ",
                        value = snapshot.driverTempC?.let { "$it°C" } ?: "—",
                        accent = AttoTokens.AccentPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "พัดลม",
                        value = snapshot.fanLevel?.let { "ระดับ $it" } ?: "—",
                        accent = if ((snapshot.fanLevel ?: 0) > 0) AttoTokens.StatusOk else AttoTokens.TextMuted,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricCard(
                        title = "สถานะชาร์จ",
                        value = when {
                            snapshot.chargeGunConnected == null -> "—"
                            snapshot.chargeGunConnected == false -> "ไม่ได้ต่อ"
                            (snapshot.chargePowerKw ?: 0.0) > 0.0 ->
                                "กำลังชาร์จ ${"%.1f".format(snapshot.chargePowerKw)} kW"
                            else -> "ต่อสายอยู่ · ยังไม่ชาร์จ"
                        },
                        accent = if ((snapshot.chargePowerKw ?: 0.0) > 0.0) AttoTokens.StatusOk else AttoTokens.TextSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    MetricCard(
                        title = "อัตราสิ้นเปลือง",
                        value = snapshot.consumptionAvgL100?.let { "${"%.1f".format(it)} /100กม." } ?: "—",
                        accent = AttoTokens.AccentPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 4-Wheel Tyre Pressures (NEVER fabricate values; show — when null)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = AttoTokens.SurfaceCard,
            border = BorderStroke(1.dp, AttoTokens.BorderHair)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (snapshot.carDataPermissionDenied) {
                    AcPermissionNotice(snapshot.carDataPermissionNote)
                }
                Text("ลมยาง 4 ล้อ (psi)", color = AttoTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TyreCell("หน้าซ้าย (FL)", snapshot.tyres.fl, Modifier.weight(1f))
                    TyreCell("หน้าขวา (FR)", snapshot.tyres.fr, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TyreCell("หลังซ้าย (RL)", snapshot.tyres.rl, Modifier.weight(1f))
                    TyreCell("หลังขวา (RR)", snapshot.tyres.rr, Modifier.weight(1f))
                }
            }
        }

        }

        if (carTab == 1) Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
        // Full Climate Controls
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = AttoTokens.SurfaceCard,
            border = BorderStroke(1.dp, AttoTokens.BorderHair)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (snapshot.acPermissionDenied) {
                    AcPermissionNotice(snapshot.acPermissionNote)
                    TouchTileButton(
                        label = "เปิดหน้าแอร์ BYD",
                        active = true,
                        onClick = { onRunOp("open_ac_screen", emptyMap()) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    text = "แอร์ & ไล่ฝ้า · ${snapshot.driverTempC?.let { "$it°C" } ?: "—°C"} · พัดลม ${snapshot.fanLevel ?: "—"}",
                    color = AttoTokens.TextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TouchTileButton(
                        label = if (snapshot.acOn == true) "ปิดแอร์" else "เปิดแอร์",
                        active = snapshot.acOn == true,
                        onClick = { onRunOp("ac_power", mapOf("on" to !(snapshot.acOn ?: false))) },
                        enabled = !snapshot.acPermissionDenied,
                        modifier = Modifier.weight(1f)
                    )
                    TouchTileButton(
                        label = "Auto",
                        active = snapshot.acAuto == true,
                        onClick = { onRunOp("ac_auto", mapOf("on" to !(snapshot.acAuto ?: false))) },
                        enabled = !snapshot.acPermissionDenied,
                        modifier = Modifier.weight(1f)
                    )
                    TouchTileButton(
                        label = "Max Cool",
                        active = snapshot.acMaxCool == true,
                        onClick = { onRunOp("ac_max_cool", mapOf("on" to !(snapshot.acMaxCool ?: false))) },
                        enabled = !snapshot.acPermissionDenied,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TouchTileButton(
                        label = "ลมในรถ",
                        active = snapshot.acRecirculation == true,
                        onClick = { onRunOp("ac_recirculation", mapOf("on" to !(snapshot.acRecirculation ?: false))) },
                        enabled = !snapshot.acPermissionDenied,
                        modifier = Modifier.weight(1f)
                    )
                    TouchTileButton(
                        label = "Sync",
                        active = snapshot.acSync == true,
                        onClick = { onRunOp("ac_sync", mapOf("on" to !(snapshot.acSync ?: false))) },
                        enabled = !snapshot.acPermissionDenied,
                        modifier = Modifier.weight(1f)
                    )
                    TouchTileButton(
                        label = "ไล่ฝ้าหน้า",
                        active = snapshot.defrostFront == true,
                        onClick = { onRunOp("defrost", mapOf("target" to "front", "on" to !(snapshot.defrostFront ?: false))) },
                        enabled = !snapshot.acPermissionDenied,
                        modifier = Modifier.weight(1f)
                    )
                    TouchTileButton(
                        label = "ไล่ฝ้าหลัง",
                        active = snapshot.defrostRear == true,
                        onClick = { onRunOp("defrost", mapOf("target" to "rear", "on" to !(snapshot.defrostRear ?: false))) },
                        enabled = !snapshot.acPermissionDenied,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Bodywork & Comfort (P-gear gated via SafetyGate)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = AttoTokens.SurfaceCard,
            border = BorderStroke(1.dp, AttoTokens.BorderHair)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ตัวรถ เบาะ & ห้องโดยสาร (🔒 งานเสี่ยงต้องจอด P)", color = AttoTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TouchTileButton("ปิดกระจก 🔒", false, { onRunOp("window_control", mapOf("action" to "close")) }, Modifier.weight(1f))
                    TouchTileButton("แง้มกระจก 🔒", false, { onRunOp("window_control", mapOf("action" to "vent")) }, Modifier.weight(1f))
                    TouchTileButton(
                        label = if ((snapshot.sunroofPercent ?: 0) == 0) "เปิดซันรูฟ 🔒" else "ปิดซันรูฟ 🔒",
                        active = (snapshot.sunroofPercent ?: 0) > 0,
                        onClick = {
                            val act = if ((snapshot.sunroofPercent ?: 0) > 0) "close" else "open"
                            onRunOp("sunroof_control", mapOf("action" to act))
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TouchTileButton(
                        label = if (snapshot.tailgateOpen == true) "ปิดฝาท้าย 🔒" else "เปิดฝาท้าย 🔒",
                        active = snapshot.tailgateOpen == true,
                        onClick = { onRunOp("open_tailgate", mapOf("open" to !(snapshot.tailgateOpen ?: false))) },
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val nextHeat = ((snapshot.driverSeatHeat ?: 0) + 1) % 3
                    val nextVent = ((snapshot.driverSeatVent ?: 0) + 1) % 3
                    TouchTileButton("เบาะอุ่น ${snapshot.driverSeatHeat ?: "—"} 🔒", (snapshot.driverSeatHeat ?: 0) > 0, { onRunOp("seat_heat", mapOf("level" to nextHeat)) }, Modifier.weight(1f))
                    TouchTileButton("เป่าเบาะ ${snapshot.driverSeatVent ?: "—"} 🔒", (snapshot.driverSeatVent ?: 0) > 0, { onRunOp("seat_vent", mapOf("level" to nextVent)) }, Modifier.weight(1f))
                    TouchTileButton("เมมเบาะ 1 🔒", snapshot.seatMemorySlot == 1, { onRunOp("seat_memory", mapOf("slot" to 1)) }, Modifier.weight(1f))
                    TouchTileButton("เมมเบาะ 2 🔒", snapshot.seatMemorySlot == 2, { onRunOp("seat_memory", mapOf("slot" to 2)) }, Modifier.weight(1f))
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TouchTileButton("ไฟบรรยากาศ", snapshot.ambientLightOn == true, { onRunOp("ambient_light", mapOf("on" to !(snapshot.ambientLightOn ?: false))) }, Modifier.weight(1f))
                    TouchTileButton("ไฟเพดาน", snapshot.cabinLightOn == true, { onRunOp("cabin_light", mapOf("on" to !(snapshot.cabinLightOn ?: false))) }, Modifier.weight(1f))
                    TouchTileButton("ชาร์จไร้สาย", snapshot.wirelessChargerOn == true, { onRunOp("wireless_charger", mapOf("on" to !(snapshot.wirelessChargerOn ?: false))) }, Modifier.weight(1f))
                    TouchTileButton("HUD", snapshot.hudOn == true, { onRunOp("hud_control", mapOf("on" to !(snapshot.hudOn ?: false))) }, Modifier.weight(1f))
                }
            }
        }

        }

        if (carTab == 2) Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
        // All 38 Car Settings Catalog (with exact 5 P-gear locks)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            color = AttoTokens.SurfaceCard,
            border = BorderStroke(1.dp, AttoTokens.BorderHair)
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ตั้งค่ารถ ${supportedSettings.size} รายการ (ผ่าน SafetyGate) · ซ่อน ${CarSettingsCatalog.all.size - supportedSettings.size} รายการที่ยังไม่ยืนยัน", color = AttoTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                // Category filter strip (2 rows max for clean readability)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.take(4).forEach { cat ->
                        FilterChipPill(cat, selectedCategory == cat, { selectedCategory = cat }, Modifier.weight(1f))
                    }
                }
                if (categories.size > 4) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        categories.drop(4).forEach { cat ->
                            FilterChipPill(cat, selectedCategory == cat, { selectedCategory = cat }, Modifier.weight(1f))
                        }
                    }
                }

                // Compact grid: the whole catalogue fits on one screen instead of a long list.
                filteredSettings.chunked(settingColumns).forEach { rowSpecs ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowSpecs.forEach { spec ->
                            CarSettingChip(
                                spec = spec,
                                currentValue = snapshot.carSettings[spec.name] ?: "—",
                                onTap = { next -> onSetCarSetting(spec.name, next) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        repeat(settingColumns - rowSpecs.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        }
    }
}

@Composable
private fun MetricCard(title: String, value: String, accent: Color, modifier: Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderHair)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = AttoTokens.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = value,
                color = accent,
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    }
}

@Composable
private fun TyreCell(label: String, bar: Double?, modifier: Modifier) {
    val low = bar != null && bar < TyreUnits.LOW_THRESHOLD_BAR
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = AttoTokens.SurfaceElevated,
        border = BorderStroke(1.dp, if (low) AttoTokens.StatusWarn else AttoTokens.BorderHair)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = AttoTokens.TextSecondary, fontSize = 13.sp)
            Text(
                text = TyreUnits.formatPsi(bar),
                color = if (low) AttoTokens.StatusWarn else AttoTokens.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    }
}

@Composable
private fun TouchTileButton(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Surface(
        modifier = modifier
            .height(56.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = when {
            !enabled -> AttoTokens.SurfaceElevated.copy(alpha = 0.45f)
            active -> AttoTokens.AccentPrimary.copy(alpha = 0.22f)
            else -> AttoTokens.SurfaceElevated
        },
        border = BorderStroke(1.dp, if (active && enabled) AttoTokens.AccentPrimary else AttoTokens.BorderHair)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = label,
                color = when {
                    !enabled -> AttoTokens.TextMuted
                    active -> AttoTokens.AccentPrimary
                    else -> AttoTokens.TextPrimary
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun FilterChipPill(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        modifier = modifier
            .height(40.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = if (selected) AttoTokens.AccentPrimary else AttoTokens.SurfaceElevated
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
            Text(
                text = label,
                color = if (selected) AttoTokens.OnAccentDark else AttoTokens.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

/** Next value in the setting's own cycle (bool → toggle, enum/int → next option). */
private fun nextSettingValue(spec: CarSettingSpec, currentValue: String): String {
    val opts: List<String> = when (spec.valueType) {
        com.attoai.app.core.SettingValueType.BOOL -> listOf("on", "off")
        com.attoai.app.core.SettingValueType.ENUM -> spec.allowedEnum.ifEmpty { listOf(spec.defaultValue) }
        com.attoai.app.core.SettingValueType.INT_RANGE -> {
            val r = spec.allowedRange ?: (0..100)
            val step = ((r.last - r.first) / 4).coerceAtLeast(1)
            (r.first..r.last step step).map { it.toString() }
        }
    }
    val idx = opts.indexOf(currentValue)
    return if (idx >= 0) opts[(idx + 1) % opts.size] else opts.first()
}

/** One compact setting cell: tap cycles the value. Fits three per row on the head unit. */
@Composable
private fun CarSettingChip(
    spec: CarSettingSpec,
    currentValue: String,
    onTap: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val on = currentValue == "on"
    Surface(
        modifier = modifier.height(42.dp).clickable { onTap(nextSettingValue(spec, currentValue)) },
        shape = RoundedCornerShape(14.dp),
        color = if (on) AttoTokens.StatusOk.copy(alpha = 0.18f) else AttoTokens.SurfaceElevated,
        border = BorderStroke(1.dp, if (on) AttoTokens.StatusOk else AttoTokens.BorderHair)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "${spec.thaiLabel}${if (spec.requiresPark) " 🔒P" else ""}",
                color = AttoTokens.TextSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = currentValue,
                color = if (on) AttoTokens.StatusOk else AttoTokens.AccentPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    }
}

@Composable
internal fun AcPermissionNotice(note: String?) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = AttoTokens.StatusDanger.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, AttoTokens.StatusDanger.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "🚫 รถไม่อนุญาตให้เข้าถึงระบบแอร์ (สิทธิ์ BYD)",
                color = AttoTokens.StatusDanger,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                note ?: "ใช้แอร์จากหน้าจอรถก่อนครับ — คำสั่งแอร์จาก attoAI จะไม่ถูกส่งไปที่รถ",
                color = AttoTokens.TextSecondary,
                fontSize = 12.sp
            )
        }
    }
}
