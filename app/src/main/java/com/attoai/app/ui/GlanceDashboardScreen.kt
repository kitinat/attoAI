package com.attoai.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.core.ActiveTimer
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarAlert
import com.attoai.app.core.CarFeatureGate
import com.attoai.app.core.CarSettingsCatalog
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.Gear
import com.attoai.app.core.MemoryCategory
import com.attoai.app.core.MemoryItem
import com.attoai.app.core.OrbState
import com.attoai.app.AttoRuntime
import com.attoai.app.core.BridgeAvailabilityPolicy
import com.attoai.app.core.TyreUnits

private enum class GlanceQuickSheet { NONE, ALERT_DETAIL, AC, MUSIC, NAV, SIMULATOR }

private enum class AlertSeverity { DANGER, WARN, MUTED, READY }

private data class TopAlertBannerState(
    val severity: AlertSeverity,
    val title: String,
    val subtitle: String
)

@Composable
fun GlanceDashboardScreen(
    snapshot: CarSnapshot,
    settings: AppSettings,
    orbState: OrbState,
    activeAlert: CarAlert?,
    activeTimers: List<ActiveTimer>,
    memories: List<MemoryItem>,
    onOrbTap: () -> Unit,
    onOrbDoubleTap: () -> Unit,
    onOrbLongPress: () -> Unit,
    onListenAlert: () -> Unit,
    onDismissAlertCooldown: () -> Unit,
    onTempDelta: (Int) -> Unit,
    onAcToggle: () -> Unit,
    onRunOp: (String, Map<String, Any?>) -> Unit,
    onSetCarSetting: (String, String) -> Unit,
    onSimulateParked: () -> Unit,
    onSimulateDriving: () -> Unit,
    onSimulateUnknown: () -> Unit,
    onSimulateTyreAlert: () -> Unit,
    onRefreshLiveBridge: () -> Unit,
    onStartBridgeViaAdb: () -> Unit = {},
    onCornerOrbVisibilityChanged: (Boolean) -> Unit
) {
    var showFullCarControls by remember { mutableStateOf(false) }
    var activeSheet by remember { mutableStateOf(GlanceQuickSheet.NONE) }
    val scrollState = rememberScrollState()

    LaunchedEffect(showFullCarControls, scrollState.value) {
        // Show floating corner Sapphire Orb if user opened full car controls or scrolled past the tiles
        onCornerOrbVisibilityChanged(showFullCarControls || scrollState.value > 180)
    }

    if (showFullCarControls) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = AttoTokens.SurfaceCard,
                    border = BorderStroke(1.dp, AttoTokens.BorderStrong),
                    modifier = Modifier
                        .height(48.dp)
                        .clickable { showFullCarControls = false }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "กลับ", tint = AttoTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                        Text("กลับแผงควบคุม", color = AttoTokens.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text("คุมรถเต็มระบบ & ${CarSettingsCatalog.all.size - CarFeatureGate.unverifiedSettingNames.size} ตั้งค่า (ที่รถล็อตรองรับ)", color = AttoTokens.TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Box(modifier = Modifier.weight(1f)) {
                CarScreen(
                    snapshot = snapshot,
                    settings = settings,
                    onRunOp = onRunOp,
                    onSetCarSetting = onSetCarSetting,
                    onSimulateParked = onSimulateParked,
                    onSimulateDriving = onSimulateDriving,
                    onSimulateUnknown = onSimulateUnknown,
                    onSimulateTyreAlert = onSimulateTyreAlert,
                    onRefreshLiveBridge = onRefreshLiveBridge,
                    onStartBridgeViaAdb = onStartBridgeViaAdb
                )
            }
        }
        return
    }

    val topBanner = remember(snapshot, activeAlert, activeTimers) {
        resolveTopAlertBanner(snapshot, activeAlert, activeTimers, settings.useLiveBridge)
    }
    val savedPlaces = remember(memories) {
        memories.filter { it.category == MemoryCategory.PLACE }.take(3)
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        val isLandscape = maxWidth >= 701.dp
        val shortLandscape = isLandscape && maxHeight < 450.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                // Car head unit (landscape): everything fits one screen, so no scrolling at all.
                // Phone portrait keeps the scroll as a safety net for small displays.
                .then(if (isLandscape) Modifier else Modifier.verticalScroll(scrollState)),
            verticalArrangement = Arrangement.spacedBy(if (shortLandscape) 6.dp else if (isLandscape) 10.dp else 14.dp)
        ) {
            // 1. Fixed Top Alert Bar (always in the exact same top slot)
            FixedTopAlertBar(
                state = topBanner,
                compact = shortLandscape,
                hasDismissableAlert = activeAlert != null,
                onClick = {
                    activeSheet = if (activeSheet == GlanceQuickSheet.ALERT_DETAIL) GlanceQuickSheet.NONE else GlanceQuickSheet.ALERT_DETAIL
                },
                onListen = onListenAlert,
                onDismiss = onDismissAlertCooldown
            )

            // 2. Hero Telemetry Row (Speed+Gear dominant, Battery with real bar, Range "วิ่งได้อีก")
            if (isLandscape) {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(if (shortLandscape) 1.55f else 1.2f),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SpeedGearHeroCard(
                        snapshot = snapshot,
                        useLiveBridge = settings.useLiveBridge,
                        onGearTap = {
                            activeSheet = if (activeSheet == GlanceQuickSheet.SIMULATOR) GlanceQuickSheet.NONE else GlanceQuickSheet.SIMULATOR
                        },
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight()
                    )
                    BatteryHeroCard(
                        snapshot = snapshot,
                        compact = shortLandscape,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                    RangeHeroCard(
                        snapshot = snapshot,
                        compact = shortLandscape,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
            } else {
                SpeedGearHeroCard(
                    snapshot = snapshot,
                    useLiveBridge = settings.useLiveBridge,
                    onGearTap = {
                        activeSheet = if (activeSheet == GlanceQuickSheet.SIMULATOR) GlanceQuickSheet.NONE else GlanceQuickSheet.SIMULATOR
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(136.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    BatteryHeroCard(
                        snapshot = snapshot,
                        modifier = Modifier
                            .weight(1f)
                            .height(132.dp)
                    )
                    RangeHeroCard(
                        snapshot = snapshot,
                        modifier = Modifier
                            .weight(1f)
                            .height(132.dp)
                    )
                }
            }

            // 2b. Real car telemetry strip: ODO · cabin/outside temp · fan · charging
            TelemetryStripCard(snapshot = snapshot, compact = shortLandscape)
            val runtime = AttoRuntime.get(LocalContext.current)
            val carUpdatedAt by runtime.carUpdatedAt.collectAsState()
            val carStale by runtime.carPollStale.collectAsState()
            CarUpdatedLine(
                updatedAtMs = carUpdatedAt,
                stale = carStale,
                onRetry = { runtime.retryCarPoll() },
                modifier = Modifier.padding(start = 4.dp)
            )

            // 3. 4 Road-Sign Tiles: คุยกับ AI (Sapphire Orb!) · แอร์ · เพลง · นำทาง
            val tileMinHeight = if (shortLandscape) 48.dp else if (isLandscape) 98.dp else 88.dp
            val iconSize = if (shortLandscape) 32.dp else if (isLandscape) 48.dp else 44.dp
            val acSub = when {
                snapshot.acOn == null -> "—"
                snapshot.acOn == false -> "ปิดอยู่"
                else -> snapshot.driverTempC?.let { "$it°C" } ?: "เปิดอยู่"
            }

            if (isLandscape) {
                Row(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SapphireAiRoadSignTile(
                        orbState = orbState,
                        minHeight = tileMinHeight,
                        onTap = onOrbTap,
                        onDoubleTap = onOrbDoubleTap,
                        onLongPress = onOrbLongPress,
                        modifier = Modifier.weight(1f)
                    )
                    RoadSignActionTile(
                        title = "แอร์",
                        subtitle = acSub,
                        icon = Icons.Rounded.AcUnit,
                        iconSize = iconSize,
                        accent = if (snapshot.acOn == true) AttoTokens.StatusOk else AttoTokens.AccentPrimary,
                        selected = activeSheet == GlanceQuickSheet.AC,
                        minHeight = tileMinHeight,
                        onClick = { activeSheet = if (activeSheet == GlanceQuickSheet.AC) GlanceQuickSheet.NONE else GlanceQuickSheet.AC },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    RoadSignActionTile(
                        title = "เพลง",
                        subtitle = "เล่น / ข้าม",
                        icon = Icons.Rounded.MusicNote,
                        iconSize = iconSize,
                        accent = AttoTokens.AccentPrimary,
                        selected = activeSheet == GlanceQuickSheet.MUSIC,
                        minHeight = tileMinHeight,
                        onClick = { activeSheet = if (activeSheet == GlanceQuickSheet.MUSIC) GlanceQuickSheet.NONE else GlanceQuickSheet.MUSIC },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    RoadSignActionTile(
                        title = "นำทาง",
                        subtitle = "แผนที่ / EV",
                        icon = Icons.Rounded.Navigation,
                        iconSize = iconSize,
                        accent = AttoTokens.StatusOk,
                        selected = activeSheet == GlanceQuickSheet.NAV,
                        minHeight = tileMinHeight,
                        onClick = { activeSheet = if (activeSheet == GlanceQuickSheet.NAV) GlanceQuickSheet.NONE else GlanceQuickSheet.NAV },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SapphireAiRoadSignTile(
                        orbState = orbState,
                        minHeight = tileMinHeight,
                        onTap = onOrbTap,
                        onDoubleTap = onOrbDoubleTap,
                        onLongPress = onOrbLongPress,
                        modifier = Modifier.weight(1f)
                    )
                    RoadSignActionTile(
                        title = "แอร์",
                        subtitle = acSub,
                        icon = Icons.Rounded.AcUnit,
                        iconSize = iconSize,
                        accent = if (snapshot.acOn == true) AttoTokens.StatusOk else AttoTokens.AccentPrimary,
                        selected = activeSheet == GlanceQuickSheet.AC,
                        minHeight = tileMinHeight,
                        onClick = { activeSheet = if (activeSheet == GlanceQuickSheet.AC) GlanceQuickSheet.NONE else GlanceQuickSheet.AC },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RoadSignActionTile(
                        title = "เพลง",
                        subtitle = "เล่น / ข้าม",
                        icon = Icons.Rounded.MusicNote,
                        iconSize = iconSize,
                        accent = AttoTokens.AccentPrimary,
                        selected = activeSheet == GlanceQuickSheet.MUSIC,
                        minHeight = tileMinHeight,
                        onClick = { activeSheet = if (activeSheet == GlanceQuickSheet.MUSIC) GlanceQuickSheet.NONE else GlanceQuickSheet.MUSIC },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    RoadSignActionTile(
                        title = "นำทาง",
                        subtitle = "แผนที่ / EV",
                        icon = Icons.Rounded.Navigation,
                        iconSize = iconSize,
                        accent = AttoTokens.StatusOk,
                        selected = activeSheet == GlanceQuickSheet.NAV,
                        minHeight = tileMinHeight,
                        onClick = { activeSheet = if (activeSheet == GlanceQuickSheet.NAV) GlanceQuickSheet.NONE else GlanceQuickSheet.NAV },
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }
            }

            // 4. Contextual Inline Control Panel (opens on tap without leaving Dashboard)
            when (activeSheet) {
                GlanceQuickSheet.ALERT_DETAIL -> AlertAndTyreDetailCard(
                    snapshot = snapshot,
                    activeAlert = activeAlert,
                    onClose = { activeSheet = GlanceQuickSheet.NONE },
                    onListen = onListenAlert,
                    onDismissCooldown = onDismissAlertCooldown
                )
                GlanceQuickSheet.AC -> QuickAcInlineCard(
                    snapshot = snapshot,
                    onTempDelta = onTempDelta,
                    onAcToggle = onAcToggle,
                    onRunOp = onRunOp,
                    onClose = { activeSheet = GlanceQuickSheet.NONE }
                )
                GlanceQuickSheet.MUSIC -> QuickMusicInlineCard(
                    onMediaControl = { act -> onRunOp("media_control", mapOf("action" to act)) },
                    onClose = { activeSheet = GlanceQuickSheet.NONE }
                )
                GlanceQuickSheet.NAV -> QuickNavInlineCard(
                    savedPlaces = savedPlaces,
                    onNavigateTo = { dest -> onRunOp("navigate_to", mapOf("destination" to dest)) },
                    onFindCharger = { onRunOp("find_charger", mapOf("query" to "สถานีชาร์จ EV ใกล้ฉัน")) },
                    onClose = { activeSheet = GlanceQuickSheet.NONE }
                )
                GlanceQuickSheet.SIMULATOR -> QuickSimInlineCard(
                    snapshot = snapshot,
                    useLiveBridge = settings.useLiveBridge,
                    onParked = onSimulateParked,
                    onDriving = onSimulateDriving,
                    onTyreAlert = onSimulateTyreAlert,
                    onUnknown = onSimulateUnknown,
                    onRefreshLive = onRefreshLiveBridge,
                    onClose = { activeSheet = GlanceQuickSheet.NONE }
                )
                GlanceQuickSheet.NONE -> Unit
            }

            // 5. Clean Bottom Utility Strip: Full Car Controls + 38 Settings & Simulator Trigger
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(if (shortLandscape) 44.dp else 56.dp)
                        .clickable { showFullCarControls = true },
                    shape = RoundedCornerShape(20.dp),
                    color = AttoTokens.SurfaceCard,
                    border = BorderStroke(1.dp, AttoTokens.BorderHair)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = AttoTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("คุมรถเต็ม & ${CarSettingsCatalog.all.size - CarFeatureGate.unverifiedSettingNames.size} ตั้งค่า", color = AttoTokens.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Surface(
                    modifier = Modifier
                        .height(if (shortLandscape) 44.dp else 56.dp)
                        .clickable {
                            activeSheet = if (activeSheet == GlanceQuickSheet.SIMULATOR) GlanceQuickSheet.NONE else GlanceQuickSheet.SIMULATOR
                        },
                    shape = RoundedCornerShape(20.dp),
                    color = AttoTokens.SurfaceCard,
                    border = BorderStroke(1.dp, if (activeSheet == GlanceQuickSheet.SIMULATOR) AttoTokens.AccentPrimary else AttoTokens.BorderHair)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = AttoTokens.TextSecondary, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (settings.useLiveBridge) "Live" else "จำลองรถ",
                            color = AttoTokens.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            if (!shortLandscape) Spacer(Modifier.height(6.dp))
        }
    }
}

private fun resolveTopAlertBanner(
    snapshot: CarSnapshot,
    activeAlert: CarAlert?,
    activeTimers: List<ActiveTimer>,
    useLiveBridge: Boolean
): TopAlertBannerState {
    // Live Bridge is the default, but it needs one manual ADB start per boot: say that plainly
    // instead of leaving a screen full of dashes with no explanation.
    if (BridgeAvailabilityPolicy.liveBridgeOffline(useLiveBridge, snapshot.bridgeConnected)) {
        return TopAlertBannerState(AlertSeverity.MUTED, BridgeAvailabilityPolicy.OFFLINE_TITLE, BridgeAvailabilityPolicy.OFFLINE_HINT)
    }
    if (activeAlert != null) {
        val isDanger = activeAlert.ruleKey.contains("tailgate") || activeAlert.ruleKey.contains("door")
        return TopAlertBannerState(
            severity = if (isDanger) AlertSeverity.DANGER else AlertSeverity.WARN,
            title = activeAlert.shortTitle,
            subtitle = "แตะเพื่อดูรายละเอียดและลมยาง 4 ล้อ"
        )
    }
    if (snapshot.gear != Gear.P && snapshot.gear != Gear.UNKNOWN && (snapshot.tailgateOpen == true || snapshot.doorsOpen.isNotEmpty())) {
        val msg = if (snapshot.tailgateOpen == true) "ฝาท้ายเปิดอยู่ขณะขับ" else "ประตูเปิดอยู่ (${snapshot.doorsOpen.joinToString(", ")})"
        return TopAlertBannerState(AlertSeverity.DANGER, msg, "กรุณาจอดรถและปิดให้สนิท · แตะดูรายละเอียด")
    }
    val lowest = snapshot.tyres.lowestEntry()
    if (lowest != null && lowest.second < TyreUnits.LOW_THRESHOLD_BAR) {
        return TopAlertBannerState(AlertSeverity.WARN, "ลมยาง${lowest.first}ต่ำ ${TyreUnits.formatPsi(lowest.second)} psi", "แตะดูลมยาง 4 ล้อ")
    }
    if (snapshot.batteryPercent != null && snapshot.batteryPercent < 20) {
        return TopAlertBannerState(AlertSeverity.WARN, "แบตเตอรี่ต่ำ ${snapshot.batteryPercent}%", "แนะนำหาสถานีชาร์จ EV ใกล้ตัว")
    }
    if (snapshot.carDataPermissionDenied) {
        return TopAlertBannerState(
            AlertSeverity.WARN,
            "BYD ไม่ให้สิทธิ์อ่านข้อมูลรถ",
            "แสดงเฉพาะค่าที่อ่านได้ · คำสั่งที่ต้องเกียร์ P ถูกปิดไว้"
        )
    }
    if (snapshot.gear == Gear.UNKNOWN || snapshot.speedKmh == null) {
        return TopAlertBannerState(AlertSeverity.MUTED, "อ่านข้อมูลรถไม่ได้ในขณะนี้", "ค่าที่ไม่พร้อมแสดงเป็น — · ล็อกคำสั่งเสี่ยงอัตโนมัติ")
    }
    if (activeTimers.isNotEmpty()) {
        val t = activeTimers.first()
        val mm = t.remainingSec / 60
        val ss = t.remainingSec % 60
        return TopAlertBannerState(AlertSeverity.WARN, "กำลังจับเวลา ${t.label} · %02d:%02d".format(mm, ss), "แตะเพื่อดูสถานะลมยาง 4 ล้อ")
    }
    val tyreSummary = lowest?.let { "ลมยางปกติ (${TyreUnits.formatPsi(it.second)} psi)" } ?: "ลมยาง —"
    return TopAlertBannerState(AlertSeverity.READY, "รถพร้อมใช้งาน · $tyreSummary", "แตะเพื่อดูลมยาง 4 ล้อ")
}

@Composable
private fun FixedTopAlertBar(
    state: TopAlertBannerState,
    compact: Boolean,
    hasDismissableAlert: Boolean,
    onClick: () -> Unit,
    onListen: () -> Unit,
    onDismiss: () -> Unit
) {
    val (bg, border, fg, icon) = when (state.severity) {
        AlertSeverity.DANGER -> Quad(AttoTokens.StatusDanger.copy(alpha = 0.18f), AttoTokens.StatusDanger, AttoTokens.StatusDanger, Icons.Rounded.Warning)
        AlertSeverity.WARN -> Quad(AttoTokens.StatusWarn.copy(alpha = 0.16f), AttoTokens.StatusWarn, AttoTokens.StatusWarn, Icons.Rounded.Warning)
        AlertSeverity.MUTED -> Quad(AttoTokens.SurfaceCard, AttoTokens.BorderHair, AttoTokens.TextSecondary, Icons.Rounded.Info)
        AlertSeverity.READY -> Quad(AttoTokens.StatusOk.copy(alpha = 0.12f), AttoTokens.StatusOk.copy(alpha = 0.55f), AttoTokens.StatusOk, Icons.Rounded.CheckCircle)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 40.dp else 58.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(20.dp),
        color = bg,
        border = BorderStroke(1.dp, border)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (compact) 4.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp))
                if (compact) {
                    Text(state.title, color = fg, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(state.subtitle, modifier = Modifier.weight(1f), color = AttoTokens.TextSecondary,
                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else {
                    Column {
                        Text(state.title, color = fg, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(state.subtitle, color = AttoTokens.TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (hasDismissableAlert) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "ฟัง",
                        color = AttoTokens.AccentPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier
                            .clickable(onClick = onListen)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                    Text(
                        text = "ปิด",
                        color = AttoTokens.TextMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

/**
 * One compact row of readings the car actually sends (S1 contract). Every cell shows "—" when the
 * car has no value — never a fabricated 0.
 */
@Composable
private fun TelemetryStripCard(snapshot: CarSnapshot, compact: Boolean) {
    val odo = snapshot.odometerKm?.let { "${"%,d".format(it)} กม." } ?: "—"
    val cabin = snapshot.driverTempC?.let { "$it°C" } ?: "—"
    val outside = snapshot.outsideTempC?.let { "$it°C" } ?: "—"
    val fan = snapshot.fanLevel?.let { "ระดับ $it" } ?: "—"
    val charge = when {
        snapshot.chargeGunConnected == null -> "—"
        snapshot.chargeGunConnected == false -> "ไม่ได้ต่อ"
        (snapshot.chargePowerKw ?: 0.0) > 0.0 -> "ชาร์จ ${"%.1f".format(snapshot.chargePowerKw)} kW"
        else -> "ต่อสาย · ไม่ชาร์จ"
    }
    val chargeColor = if ((snapshot.chargePowerKw ?: 0.0) > 0.0) AttoTokens.StatusOk else AttoTokens.TextSecondary

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderHair)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TelemetryCell("เลขไมล์", odo, AttoTokens.TextPrimary, Modifier.weight(1.2f), compact)
            TelemetryCell("ในรถ", cabin, AttoTokens.TextPrimary, Modifier.weight(1f), compact)
            TelemetryCell("นอกรถ", outside, AttoTokens.TextPrimary, Modifier.weight(1f), compact)
            TelemetryCell("พัดลม", fan, AttoTokens.TextPrimary, Modifier.weight(1f), compact)
            TelemetryCell("ชาร์จ", charge, chargeColor, Modifier.weight(1.4f), compact)
        }
    }
}

@Composable
private fun TelemetryCell(label: String, value: String, valueColor: Color, modifier: Modifier, compact: Boolean) {
    if (compact) {
        Text("$label $value", modifier = modifier.padding(end = 6.dp), color = valueColor,
            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        return
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = AttoTokens.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = value,
            color = valueColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

@Composable
private fun SpeedGearHeroCard(
    snapshot: CarSnapshot,
    useLiveBridge: Boolean,
    onGearTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Show "0" ONLY when speedKmh is truly 0; show "—" when null
    val speedStr = snapshot.speedKmh?.toString() ?: "—"
    val gearStr = if (snapshot.gear == Gear.UNKNOWN) "—" else snapshot.gear.name
    val gearColor = when {
        snapshot.gear == Gear.P -> AttoTokens.StatusOk
        snapshot.gear == Gear.UNKNOWN -> AttoTokens.TextMuted
        else -> AttoTokens.AccentPrimary
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderStrong)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compact = maxHeight < 132.dp
            val gearHeight = minOf(maxHeight - 12.dp, if (compact) 54.dp else 68.dp).coerceAtLeast(0.dp)
            val horizontalGear = gearHeight < 48.dp
            val horizontalSpeed = compact && maxWidth >= 250.dp

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = if (compact) 12.dp else 18.dp, vertical = if (compact) 6.dp else 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (horizontalSpeed) {
                    Row(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SpeedDigits(speedStr, 52, Modifier.weight(1f).fillMaxHeight())
                        SpeedLabel(useLiveBridge, compact = true, modifier = Modifier.weight(1.2f))
                    }
                } else {
                    Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        SpeedLabel(useLiveBridge, compact)
                        SpeedDigits(speedStr, if (compact) 52 else 58, Modifier.weight(1f).fillMaxWidth())
                    }
                }

                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = AttoTokens.SurfaceElevated,
                    border = BorderStroke(1.2.dp, gearColor.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .size(width = if (horizontalGear) 65.dp else gearHeight, height = gearHeight)
                        .clickable(onClick = onGearTap)
                ) {
                    if (horizontalGear) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("เกียร์", color = AttoTokens.TextMuted, fontSize = 10.sp, maxLines = 1)
                            Text(gearStr, color = gearColor, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("เกียร์", color = AttoTokens.TextMuted, fontSize = if (compact) 9.sp else 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = gearStr,
                                color = gearColor,
                                fontSize = if (compact) 24.sp else 28.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpeedLabel(useLiveBridge: Boolean, compact: Boolean, modifier: Modifier = Modifier) {
    Text(
        text = if (useLiveBridge) "ความเร็ว (กม./ชม.) · Live" else "ความเร็ว (กม./ชม.)",
        modifier = modifier,
        color = AttoTokens.TextSecondary,
        fontSize = if (compact) 11.sp else 13.sp,
        lineHeight = if (compact) 15.sp else 18.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun SpeedDigits(speed: String, maxSize: Int, modifier: Modifier) {
    val measurer = rememberTextMeasurer()
    val style = TextStyle(fontWeight = FontWeight.ExtraBold, fontFeatureSettings = "tnum")
    BoxWithConstraints(modifier = modifier, contentAlignment = Alignment.CenterStart) {
        val bounds = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
        val size = (maxSize downTo 12 step 2).firstOrNull { candidate ->
            !measurer.measure(
                text = speed,
                style = style.copy(fontSize = candidate.sp, lineHeight = candidate.sp),
                maxLines = 1,
                softWrap = false,
                constraints = bounds
            ).hasVisualOverflow
        } ?: 12
        Text(
            text = speed,
            color = AttoTokens.TextPrimary,
            style = style,
            fontSize = size.sp,
            lineHeight = size.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun BatteryHeroCard(
    snapshot: CarSnapshot,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val pct = snapshot.batteryPercent
    val isLow = pct != null && pct < 20
    val accent = when {
        pct == null -> AttoTokens.TextMuted
        isLow -> AttoTokens.StatusWarn
        else -> AttoTokens.StatusOk
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, if (isLow) AttoTokens.StatusWarn else AttoTokens.BorderHair)
    ) {
        if (compact) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("แบตเตอรี่", color = AttoTokens.TextSecondary, fontSize = 12.sp, maxLines = 1)
                Text(pct?.let { "$it%" } ?: "—", color = accent,
                    fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("แบตเตอรี่", color = AttoTokens.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = pct?.let { "$it%" } ?: "—",
                    color = accent,
                    fontSize = 40.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                // Real-value progress bar: HIDDEN when batteryPercent is null
                if (pct != null) {
                    val frac = (pct.coerceIn(0, 100)) / 100f
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(AttoTokens.SurfaceElevated)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(frac)
                                .clip(RoundedCornerShape(999.dp))
                                .background(accent)
                        )
                    }
                } else {
                    Text("ไม่มีข้อมูลแบต", color = AttoTokens.TextMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun RangeHeroCard(
    snapshot: CarSnapshot,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val km = snapshot.rangeKm
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderHair)
    ) {
        if (compact) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("วิ่งได้อีก", color = AttoTokens.TextSecondary, fontSize = 12.sp, maxLines = 1)
                Text(km?.let { "$it กม." } ?: "—", color = AttoTokens.TextPrimary,
                    fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("วิ่งได้อีก", color = AttoTokens.TextSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = km?.toString() ?: "—",
                        color = AttoTokens.TextPrimary,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.ExtraBold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    if (km != null) {
                        Text(
                            text = "กม.",
                            color = AttoTokens.TextSecondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 7.dp)
                        )
                    }
                }
                Text(
                    text = if (km != null) "ระยะทางประมาณการ" else "อ่านระยะไม่ได้",
                    color = AttoTokens.TextMuted,
                    fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun SapphireAiRoadSignTile(
    orbState: OrbState,
    minHeight: Dp,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(180), label = "ai_tile")

    Surface(
        modifier = modifier
            .heightIn(min = minHeight)
            .scale(scale)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onTap() },
                    onDoubleTap = { onDoubleTap() },
                    onLongPress = { onLongPress() }
                )
            },
        shape = RoundedCornerShape(24.dp),
        color = Color(0xFF121A36),
        border = BorderStroke(1.4.dp, AttoTokens.AccentPrimary)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = if (minHeight < 60.dp) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            VoiceOrb(
                state = orbState,
                visualSize = if (minHeight < 60.dp) 34.dp else 54.dp,
                hitSize = if (minHeight < 60.dp) 40.dp else 56.dp,
                onTap = onTap,
                onDoubleTap = onDoubleTap,
                onLongPress = onLongPress
            )
            Column(modifier = Modifier.weight(1f)) {
                Text("คุยกับ AI", color = AttoTokens.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(
                    text = if (orbState == OrbState.LISTENING) "กำลังฟัง..." else if (orbState == OrbState.SPEAKING) "กำลังตอบ" else "แตะเพื่อพูด",
                    color = AttoTokens.AccentPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun RoadSignActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    iconSize: Dp,
    accent: Color,
    selected: Boolean,
    minHeight: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, tween(180), label = "tile_scale")

    Surface(
        modifier = modifier
            .heightIn(min = minHeight)
            .scale(scale)
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onClick() }
                )
            },
        shape = RoundedCornerShape(24.dp),
        color = if (selected) AttoTokens.SurfaceElevated else AttoTokens.SurfaceCard,
        border = BorderStroke(if (selected) 1.4.dp else 1.dp, if (selected) accent else AttoTokens.BorderHair)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = if (minHeight < 60.dp) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(iconSize))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = AttoTokens.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                Text(
                    text = subtitle,
                    color = AttoTokens.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun AlertAndTyreDetailCard(
    snapshot: CarSnapshot,
    activeAlert: CarAlert?,
    onClose: () -> Unit,
    onListen: () -> Unit,
    onDismissCooldown: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderStrong)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetHeader("รายละเอียดแจ้งเตือน & ลมยาง 4 ล้อ (psi)", onClose)
            if (activeAlert != null) {
                Text(activeAlert.detailSpeech, color = AttoTokens.StatusWarn, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    InlinePillButton("ให้ AI อ่านเตือน", true, onListen, Modifier.weight(1f))
                    InlinePillButton("ปิดเตือน 6 ชม.", false, onDismissCooldown, Modifier.weight(1f))
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlanceTyrePill("หน้าซ้าย", snapshot.tyres.fl, Modifier.weight(1f))
                GlanceTyrePill("หน้าขวา", snapshot.tyres.fr, Modifier.weight(1f))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlanceTyrePill("หลังซ้าย", snapshot.tyres.rl, Modifier.weight(1f))
                GlanceTyrePill("หลังขวา", snapshot.tyres.rr, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun GlanceTyrePill(label: String, bar: Double?, modifier: Modifier) {
    val low = bar != null && bar < TyreUnits.LOW_THRESHOLD_BAR
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = AttoTokens.SurfaceElevated,
        border = BorderStroke(1.dp, if (low) AttoTokens.StatusWarn else AttoTokens.BorderHair)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = AttoTokens.TextSecondary, fontSize = 13.sp)
            Text(
                text = TyreUnits.formatPsi(bar),
                color = if (low) AttoTokens.StatusWarn else AttoTokens.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    }
}

@Composable
private fun QuickAcInlineCard(
    snapshot: CarSnapshot,
    onTempDelta: (Int) -> Unit,
    onAcToggle: () -> Unit,
    onRunOp: (String, Map<String, Any?>) -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderStrong)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SheetHeader("ควบคุมแอร์ด่วน (17–33°C)", onClose)
            if (snapshot.acPermissionDenied) {
                // The car refused the BYD HVAC permission: offer BYD's own screen instead of dead controls.
                AcPermissionNotice(snapshot.acPermissionNote)
                InlinePillButton(
                    "เปิดหน้าแอร์ BYD",
                    true,
                    { onRunOp("open_ac_screen", emptyMap()) },
                    Modifier.fillMaxWidth()
                )
                return@Column
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    modifier = Modifier
                        .size(60.dp)
                        .clickable { onTempDelta(-1) },
                    shape = CircleShape,
                    color = AttoTokens.SurfaceElevated,
                    border = BorderStroke(1.dp, AttoTokens.BorderStrong)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("−", color = AttoTokens.AccentPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(
                    text = snapshot.driverTempC?.let { "$it°C" } ?: "—°C",
                    color = AttoTokens.TextPrimary,
                    fontSize = 44.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Surface(
                    modifier = Modifier
                        .size(60.dp)
                        .clickable { onTempDelta(+1) },
                    shape = CircleShape,
                    color = AttoTokens.SurfaceElevated,
                    border = BorderStroke(1.dp, AttoTokens.BorderStrong)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("+", color = AttoTokens.AccentPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InlinePillButton(if (snapshot.acOn == true) "ปิดแอร์" else "เปิดแอร์", snapshot.acOn == true, onAcToggle, Modifier.weight(1f))
                InlinePillButton("Auto", snapshot.acAuto == true, { onRunOp("ac_auto", mapOf("on" to !(snapshot.acAuto ?: false))) }, Modifier.weight(1f))
                InlinePillButton("Max Cool", snapshot.acMaxCool == true, { onRunOp("ac_max_cool", mapOf("on" to !(snapshot.acMaxCool ?: false))) }, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun QuickMusicInlineCard(
    onMediaControl: (String) -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderStrong)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SheetHeader("ควบคุมเพลง & สื่อ", onClose)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .clickable { onMediaControl("previous") },
                    shape = RoundedCornerShape(16.dp),
                    color = AttoTokens.SurfaceElevated
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "ก่อนหน้า", tint = AttoTokens.TextPrimary)
                    }
                }
                Surface(
                    modifier = Modifier
                        .weight(1.6f)
                        .height(56.dp)
                        .clickable { onMediaControl("toggle") },
                    shape = RoundedCornerShape(16.dp),
                    color = AttoTokens.AccentPrimary
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "เล่น/หยุด", tint = AttoTokens.OnAccentDark)
                        Spacer(Modifier.width(4.dp))
                        Text("เล่น / หยุด", color = AttoTokens.OnAccentDark, fontWeight = FontWeight.ExtraBold)
                    }
                }
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp)
                        .clickable { onMediaControl("next") },
                    shape = RoundedCornerShape(16.dp),
                    color = AttoTokens.SurfaceElevated
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "ถัดไป", tint = AttoTokens.TextPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickNavInlineCard(
    savedPlaces: List<MemoryItem>,
    onNavigateTo: (String) -> Unit,
    onFindCharger: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderStrong)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetHeader("นำทางด่วน & หาสถานีชาร์จ EV", onClose)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val p1 = savedPlaces.getOrNull(0)?.key ?: "บ้าน"
                val p2 = savedPlaces.getOrNull(1)?.key ?: "ที่ทำงาน"
                InlinePillButton("ไป $p1", false, { onNavigateTo(p1) }, Modifier.weight(1f))
                InlinePillButton("ไป $p2", false, { onNavigateTo(p2) }, Modifier.weight(1f))
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clickable(onClick = onFindCharger),
                shape = RoundedCornerShape(16.dp),
                color = AttoTokens.StatusOk.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, AttoTokens.StatusOk)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.EvStation, contentDescription = null, tint = AttoTokens.StatusOk, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("ค้นหาสถานีชาร์จ EV ใกล้ฉัน", color = AttoTokens.StatusOk, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
    }
}

@Composable
private fun QuickSimInlineCard(
    snapshot: CarSnapshot,
    useLiveBridge: Boolean,
    onParked: () -> Unit,
    onDriving: () -> Unit,
    onTyreAlert: () -> Unit,
    onUnknown: () -> Unit,
    onRefreshLive: () -> Unit,
    onClose: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = AttoTokens.SurfaceCard,
        border = BorderStroke(1.dp, AttoTokens.BorderStrong)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetHeader(if (useLiveBridge) "Live Bridge (127.0.0.1:47811)" else "สลับสถานะจำลองรถ", onClose)
            if (useLiveBridge) {
                InlinePillButton("รีเฟรชค่าจากรถจริง", true, onRefreshLive, Modifier.fillMaxWidth())
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InlinePillButton("จอด P", snapshot.gear == Gear.P && snapshot.speedKmh == 0, onParked, Modifier.weight(1f))
                    InlinePillButton("ขับ D", snapshot.gear == Gear.D, onDriving, Modifier.weight(1f))
                    InlinePillButton("ลมยางอ่อน", (snapshot.tyres.lowestEntry()?.second ?: 3.0) < TyreUnits.LOW_THRESHOLD_BAR, onTyreAlert, Modifier.weight(1f))
                    InlinePillButton("อ่านไม่ได้", snapshot.gear == Gear.UNKNOWN, onUnknown, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(title: String, onClose: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = AttoTokens.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
        Surface(
            modifier = Modifier
                .size(40.dp)
                .clickable(onClick = onClose),
            shape = CircleShape,
            color = AttoTokens.SurfaceElevated
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, contentDescription = "ปิด", tint = AttoTokens.TextSecondary, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun InlinePillButton(label: String, active: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        modifier = modifier
            .height(56.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (active) AttoTokens.AccentPrimary.copy(alpha = 0.22f) else AttoTokens.SurfaceElevated,
        border = BorderStroke(1.dp, if (active) AttoTokens.AccentPrimary else AttoTokens.BorderHair)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(
                text = label,
                color = if (active) AttoTokens.AccentPrimary else AttoTokens.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}
