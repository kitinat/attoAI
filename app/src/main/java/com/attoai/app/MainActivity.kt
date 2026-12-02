package com.attoai.app

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.FloatingOrbSnapMath
import com.attoai.app.core.OrbMotionSpec
import kotlin.math.roundToInt
import com.attoai.app.overlay.FloatingOrbService
import com.attoai.app.ui.AttoTheme
import com.attoai.app.ui.AttoTokens
import com.attoai.app.ui.GlanceDashboardScreen
import com.attoai.app.ui.OnboardingWizard
import com.attoai.app.ui.QuickPanelCard
import com.attoai.app.ui.SapphireAssistantScreen
import com.attoai.app.ui.SettingsScreen
import com.attoai.app.ui.VoiceOrb

class MainActivity : ComponentActivity() {

    private val micPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        val runtime = AttoRuntime.get(this)
        // A real launch means the user wants the assistant again: undo a previous drag-to-close.
        runtime.settingsStore.clearOrbDismissed()

        // DEBUG-only hook so the rate-limit UI can be exercised from adb without tapping:
        //   adb shell am start -n com.attoai.app/.MainActivity --ez simulate_rate_limit true
        if (BuildConfig.DEBUG && intent?.getBooleanExtra(EXTRA_SIMULATE_RATE_LIMIT, false) == true) {
            runtime.simulateRateLimit()
        }

        setContent {
            AttoTheme {
                AttoAppShell(
                    runtime = runtime,
                    onRequestMic = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                    onOverlayToggle = { enable -> toggleOverlayService(runtime, enable) },
                    onSimulateRateLimit = { runtime.simulateRateLimit() }
                )
            }
        }
    }

    override fun onPause() {
        // Leaving the app (Maps, launcher, YT Music): the floating orb takes over from here and the
        // car poll stops, so a backgrounded app does not keep waking the bridge.
        FloatingOrbService.setAppForeground(this, false)
        AttoRuntime.get(this).setDashboardVisible(false)
        super.onPause()
        AttoRuntime.get(this).stopVoicePreview()
    }

    /** DEBUG hook repeatable while the app is already open (singleTask reuses this instance). */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (BuildConfig.DEBUG && intent.getBooleanExtra(EXTRA_SIMULATE_RATE_LIMIT, false) == true) {
            AttoRuntime.get(this).simulateRateLimit()
        }
    }

    /**
     * Every time the app comes back to the foreground (including right after the system
     * "display over other apps" screen) re-align the overlay service with the saved setting,
     * so the orb is present when the user later switches to Maps or the launcher.
     */
    override fun onResume() {
        super.onResume()
        val runtime = AttoRuntime.get(this)
        syncOverlayService(runtime)
        // attoAI's own dashboard already shows the Sapphire orb: keep the floating one hidden.
        FloatingOrbService.setAppForeground(this, true)
        // Telemetry only ticks while the panel is on screen (1 Hz, delta-gated in AttoRuntime).
        runtime.setDashboardVisible(true)
    }

    private fun syncOverlayService(runtime: AttoRuntime) {
        val wanted = runtime.settings.value.overlayEnabled
        val canDraw = Settings.canDrawOverlays(this)
        if (wanted && canDraw) {
            startOrbService()
            return
        }
        stopOrbService()
        if (wanted) {
            // Enabled but never granted "display over other apps": ask once, automatically.
            if (!runtime.settingsStore.overlayPermissionAsked) {
                runtime.settingsStore.markOverlayPermissionAsked()
                openOverlayPermissionScreen()
            }
        }
    }

    private fun startOrbService() {
        if (FloatingOrbService.isRunning) return
        val intent = Intent(this, FloatingOrbService::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        }
    }

    private fun stopOrbService() {
        stopService(Intent(this, FloatingOrbService::class.java))
    }

    private fun openOverlayPermissionScreen() {
        runCatching {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOICE_ASSIST || keyCode == STEERING_WHEEL_VOICE_KEYCODE) {
            AttoRuntime.get(this).triggerSteeringVoiceKey()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun toggleOverlayService(runtime: AttoRuntime, enable: Boolean) {
        // Persist first: onResume() finishes the job once the user returns from the
        // system permission screen, so the switch can never say "on" while nothing runs.
        runtime.settingsStore.setOverlayEnabled(enable)
        if (!enable) {
            stopOrbService()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            runtime.settingsStore.markOverlayPermissionAsked()
            openOverlayPermissionScreen()
            return
        }
        startOrbService()
    }

    companion object {
        /** DEBUG only: intent extra that fakes a rate-limit episode on launch. */
        const val EXTRA_SIMULATE_RATE_LIMIT = "simulate_rate_limit"

        // BYD Atto 3 steering-wheel voice button raw keycode (from attoAI plan)
        private const val STEERING_WHEEL_VOICE_KEYCODE = 515
    }
}

@Composable
private fun AttoAppShell(
    runtime: AttoRuntime,
    onRequestMic: () -> Unit,
    onOverlayToggle: (Boolean) -> Unit,
    onSimulateRateLimit: () -> Unit
) {
    val snapshot by runtime.carSnapshot.collectAsState()
    val settings by runtime.settings.collectAsState()
    val orbState by runtime.orbState.collectAsState()
    val userSpeech by runtime.lastUserSpeech.collectAsState()
    val transcript by runtime.lastTranscript.collectAsState()
    val banner by runtime.statusBanner.collectAsState()
    val alert by runtime.activeAlert.collectAsState()
    val previewingVoice by runtime.previewingVoice.collectAsState()
    val quickPanelOpen by runtime.quickPanelOpen.collectAsState()
    val activeModel by runtime.activeModel.collectAsState()
    val apiKeyHint by runtime.apiKeyHint.collectAsState()
    val apiKeyTestStatus by runtime.apiKeyTestStatus.collectAsState()
    val apiKeyTestOk by runtime.apiKeyTestOk.collectAsState()
    val apiKeyTesting by runtime.apiKeyTesting.collectAsState()
    val memories by runtime.memories.collectAsState()
    val activeTimers by runtime.activeTimers.collectAsState()
    val metrics by runtime.turnMetrics.collectAsState()
    val auditLogs by runtime.auditLogs.collectAsState()

    // 0 = แผงควบคุม (Glance Dashboard - Default Home), 1 = ผู้ช่วย (Sapphire Assistant), 2 = ตั้งค่า (Settings)
    var tab by remember { mutableStateOf(0) }
    var dashboardNeedsCornerOrb by remember { mutableStateOf(false) }
    var assistantHeroOrbVisible by remember { mutableStateOf(true) }

    if (!settings.onboardingCompleted) {
        OnboardingWizard(
            settings = settings,
            apiKeyHint = apiKeyHint,
            previewingVoice = previewingVoice,
            onRequestMic = onRequestMic,
            onRequestOverlay = { onOverlayToggle(true) },
            onSaveApiKey = { runtime.saveApiKey(it) },
            onSelectVoice = { runtime.selectVoice(it) },
            onPreviewVoice = { runtime.previewVoiceOffline(it) },
            onStopPreview = { runtime.stopVoicePreview() },
            onSaveCallname = { runtime.settingsStore.setUserCallname(it) },
            onFinish = {
                runtime.stopVoicePreview()
                runtime.settingsStore.setOnboardingCompleted(true)
            }
        )
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(AttoTokens.BgCanvas)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        val isLandscape = maxWidth >= 701.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // Compact top brand & mode bar (clean so Glance Dashboard's Fixed Alert Bar owns top telemetry)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("attoAI", color = AttoTokens.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                    Text("v${BuildConfig.VERSION_NAME}", color = AttoTokens.AccentPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = AttoTokens.SurfaceCard,
                    border = BorderStroke(1.dp, AttoTokens.BorderHair),
                    modifier = Modifier.clickable { runtime.toggleQuickPanel() }
                ) {
                    Text(
                        text = if (settings.drivingMode == DrivingMode.PASSENGER) "โหมดผู้โดยสาร · ทางลัด" else "ทางลัด · ${settings.voice.voiceName}",
                        color = if (settings.drivingMode == DrivingMode.PASSENGER) AttoTokens.StatusOk else AttoTokens.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            if (banner != null) {
                val isErr = banner!!.contains("ไม่สำเร็จ") || banner!!.contains("หมด") || banner!!.contains("ไม่ถูกต้อง") || banner!!.startsWith("❌")
                val accent = if (isErr) AttoTokens.StatusDanger else AttoTokens.AccentPrimary
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = accent.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clickable { runtime.dismissBanner() }
                ) {
                    Text(
                        text = banner!!,
                        color = accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Main tab viewport
            Box(modifier = Modifier.weight(1f)) {
                when (tab) {
                    0 -> GlanceDashboardScreen(
                        snapshot = snapshot,
                        settings = settings,
                        orbState = orbState,
                        activeAlert = alert,
                        activeTimers = activeTimers,
                        memories = memories,
                        onOrbTap = { runtime.onOrbTap() },
                        onOrbDoubleTap = { runtime.onOrbDoubleTap() },
                        onOrbLongPress = { runtime.toggleQuickPanel() },
                        onListenAlert = { runtime.listenAlertDetail() },
                        onDismissAlertCooldown = { runtime.dismissAlertWithCooldown() },
                        onTempDelta = { runtime.adjustTempDelta(it) },
                        onAcToggle = { runtime.toggleAcPower() },
                        onRunOp = { op, args -> runtime.runOp(op, args) },
                        onSetCarSetting = { name, value -> runtime.setCarSetting(name, value) },
                        onSimulateParked = { runtime.fakeCar.simulateParked() },
                        onSimulateDriving = { runtime.fakeCar.simulateDriving(65) },
                        onSimulateUnknown = { runtime.fakeCar.simulateUnknown() },
                        onSimulateTyreAlert = {
                            val currentlyLow = (snapshot.tyres.lowestEntry()?.second ?: 3.0) < com.attoai.app.core.TyreUnits.LOW_THRESHOLD_BAR
                            runtime.fakeCar.simulateTyreAlert(!currentlyLow)
                        },
                        onRefreshLiveBridge = { runtime.refreshLiveBridge() },
                        onStartBridgeViaAdb = { runtime.startBridgeViaLocalAdb() },
                        onCornerOrbVisibilityChanged = { need -> dashboardNeedsCornerOrb = need }
                    )
                    1 -> SapphireAssistantScreen(
                        snapshot = snapshot,
                        settings = settings,
                        orbState = orbState,
                        lastUserSpeech = userSpeech,
                        lastTranscript = transcript,
                        activeTimers = activeTimers,
                        onOrbTap = { runtime.onOrbTap() },
                        onOrbDoubleTap = { runtime.onOrbDoubleTap() },
                        onOrbLongPress = { runtime.toggleQuickPanel() },
                        onToggleQuickPanel = { runtime.toggleQuickPanel() },
                        onQuickVoiceText = { runtime.sendQuickCommand(it) },
                        onHeroOrbVisibilityChanged = { visible -> assistantHeroOrbVisible = visible }
                    )
                    else -> {
                        val stats = remember(metrics) { runtime.diagnostics.stats() }
                        SettingsScreen(
                            snapshot = snapshot,
                            settings = settings,
                            activeModel = activeModel,
                            apiKeyHint = apiKeyHint,
                            apiKeyTestStatus = apiKeyTestStatus,
                            apiKeyTestOk = apiKeyTestOk,
                            apiKeyTesting = apiKeyTesting,
                            previewingVoice = previewingVoice,
                            memories = memories,
                            auditLogs = auditLogs,
                            latencyStats = stats,
                            wakeWordStatusNote = runtime.wakeWordPort.statusNote,
                            onSelectVoice = { runtime.selectVoice(it) },
                            onPreviewVoice = { runtime.previewVoiceOffline(it) },
                            onStopPreview = { runtime.stopVoicePreview() },
                            onSaveApiKey = { runtime.saveApiKey(it) },
                            onTestApiKey = { runtime.testApiKeyConnection(it) },
                            onSaveCallname = { runtime.settingsStore.setUserCallname(it) },
                            onTogglePassengerMode = { pass ->
                                runtime.setDrivingMode(if (pass) DrivingMode.PASSENGER else DrivingMode.DRIVER)
                            },
                            onToggleLiveBridge = { runtime.setUseLiveBridge(it) },
                            onToggleAutoStartBridge = { runtime.setAutoStartBridge(it) },
                            onSaveBridgeTokenPath = { runtime.settingsStore.setBridgeTokenPath(it) },
                            onAutoSleepChange = { runtime.settingsStore.setAutoSleepSec(it) },
                            onToggleOverlay = onOverlayToggle,
                            onSimulateRateLimit = onSimulateRateLimit,
                            onToggleWebSearch = { runtime.settingsStore.setWebSearchEnabled(it) },
                            onToggleWakeWord = { runtime.setWakeWordEnabled(it) },
                            onToggleCompactMaps = { runtime.settingsStore.setCompactMapsMode(it) },
                            onToggleNightDim = { runtime.settingsStore.setNightAutoDim(it) },
                            onToggleDuckMusic = { runtime.settingsStore.setDuckMusic(it) },
                            onAddPlace = { n, a -> runtime.addSavedPlace(n, a) },
                            onDeleteMemory = { runtime.deleteMemory(it) },
                            onExportDiagCsv = { runtime.exportDiagnosticsCsv() },
                            onExportAuditCsv = { runtime.exportAuditCsv() },
                            onClearAuditLogs = { runtime.clearAuditLogs() },
                            onReplayOnboarding = {
                                runtime.stopVoicePreview()
                                runtime.settingsStore.setOnboardingCompleted(false)
                            }
                        )
                    }
                }
            }

            // Bottom 3-Tab Bar: แผงควบคุม / ผู้ช่วย / ตั้งค่า (respecting BYD AC safe area, >= 56dp targets)
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(24.dp),
                color = AttoTokens.SurfaceNav,
                border = BorderStroke(1.dp, AttoTokens.BorderHair)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BottomTabButton("แผงควบคุม", Icons.Rounded.Speed, tab == 0, Modifier.weight(1f)) {
                        runtime.stopVoicePreview()
                        tab = 0
                    }
                    BottomTabButton("ผู้ช่วย", Icons.Rounded.AutoAwesome, tab == 1, Modifier.weight(1f)) {
                        runtime.stopVoicePreview()
                        tab = 1
                    }
                    BottomTabButton("ตั้งค่า", Icons.Rounded.Tune, tab == 2, Modifier.weight(1f)) {
                        tab = 2
                    }
                }
            }
        }

        // S4 Floating Alert Card on Assistant/Settings tabs (Dashboard tab already has Fixed Top Alert Bar)
        if (tab != 0) {
            alert?.let { a ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 52.dp, end = 16.dp)
                        .width(320.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = AttoTokens.SurfaceCard,
                    border = BorderStroke(1.dp, AttoTokens.StatusWarn)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = a.shortTitle,
                            color = AttoTokens.StatusWarn,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                text = "ฟัง",
                                color = AttoTokens.AccentPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.clickable { runtime.listenAlertDetail() }
                            )
                            Text(
                                text = "ปิด",
                                color = AttoTokens.TextMuted,
                                fontSize = 14.sp,
                                modifier = Modifier.clickable { runtime.dismissAlertWithCooldown() }
                            )
                        }
                    }
                }
            }
        }

        // Persistent Draggable Sapphire Corner Voice Orb (snaps to left/right 16dp edge above bottom bar)
        val showCornerOrb = (tab == 2) || (tab == 0 && dashboardNeedsCornerOrb) || (tab == 1 && !assistantHeroOrbVisible)
        if (showCornerOrb) {
            val density = LocalDensity.current
            val screenWPx = with(density) { maxWidth.toPx().roundToInt() }
            val screenHPx = with(density) { maxHeight.toPx().roundToInt() }
            val orbHitPx = with(density) { 78.dp.toPx().roundToInt() }
            val edgePx = with(density) { 14.dp.toPx().roundToInt() }
            val topSafePx = with(density) { 54.dp.toPx().roundToInt() }
            val bottomSafePx = with(density) { 86.dp.toPx().roundToInt() }

            var orbX by remember(screenWPx) { mutableStateOf((screenWPx - orbHitPx - edgePx).coerceAtLeast(edgePx)) }
            var orbY by remember(screenHPx) { mutableStateOf((screenHPx - orbHitPx - bottomSafePx).coerceAtLeast(topSafePx)) }
            var orbDragging by remember { mutableStateOf(false) }
            var orbTilt by remember { mutableStateOf(0f) }
            var orbCollapse by remember { mutableStateOf(0f) }
            var orbDragStartX by remember { mutableStateOf(0) }

            // Snap-back springs over SNAP_BACK_MS; while the finger is down the orb follows 1:1
            val orbAnimSpec = if (orbDragging) {
                snap<Int>()
            } else {
                tween<Int>(durationMillis = OrbMotionSpec.SNAP_BACK_MS)
            }
            val animatedOrbX by animateIntAsState(targetValue = orbX, animationSpec = orbAnimSpec, label = "orb_x")
            val animatedOrbY by animateIntAsState(targetValue = orbY, animationSpec = orbAnimSpec, label = "orb_y")

            LaunchedEffect(screenWPx, screenHPx) {
                val clamped = FloatingOrbSnapMath.clampPosition(orbX, orbY, screenWPx, screenHPx, orbHitPx, edgePx, topSafePx, bottomSafePx)
                orbX = clamped.x
                orbY = clamped.y
            }

            Surface(
                shape = CircleShape,
                color = Color(0xCC080911),
                border = BorderStroke(1.dp, AttoTokens.BorderStrong),
                modifier = Modifier
                    .offset { IntOffset(animatedOrbX, animatedOrbY) }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { runtime.onOrbTap() },
                            onDoubleTap = { runtime.onOrbDoubleTap() },
                            onLongPress = { runtime.toggleQuickPanel() }
                        )
                    }
                    .pointerInput(screenWPx, screenHPx) {
                        detectDragGestures(
                            onDragStart = {
                                orbDragging = true
                                orbDragStartX = orbX
                                orbCollapse = 1f
                            },
                            onDragEnd = {
                                val snapped = FloatingOrbSnapMath.snapToHorizontalEdge(
                                    orbX, orbY, screenWPx, screenHPx, orbHitPx, edgePx, topSafePx, bottomSafePx
                                )
                                orbTilt = 0f
                                orbCollapse = 0f
                                orbX = snapped.x
                                orbY = snapped.y
                                orbDragging = false
                            },
                            onDragCancel = {
                                orbTilt = 0f
                                orbCollapse = 0f
                                orbDragging = false
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val clamped = FloatingOrbSnapMath.clampPosition(
                                    (orbX + dragAmount.x).roundToInt(),
                                    (orbY + dragAmount.y).roundToInt(),
                                    screenWPx, screenHPx, orbHitPx, edgePx, topSafePx, bottomSafePx
                                )
                                orbX = clamped.x
                                orbY = clamped.y
                                orbTilt = OrbMotionSpec.dragTiltDegrees((clamped.x - orbDragStartX).toFloat(), orbHitPx)
                            }
                        )
                    }
            ) {
                VoiceOrb(
                    state = orbState,
                    visualSize = if (settings.compactMapsMode) 48.dp else 68.dp,
                    hitSize = 76.dp,
                    interactive = false,
                    dragTiltDeg = orbTilt,
                    dragCollapse = orbCollapse
                )
            }
        }

        // S2 Quick Panel (Bottom-docked on Portrait, Centered Modal on Landscape)
        if (quickPanelOpen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xAA04060D))
                    .clickable { runtime.toggleQuickPanel(false) }
                    .padding(18.dp),
                contentAlignment = if (isLandscape) Alignment.Center else Alignment.BottomCenter
            ) {
                QuickPanelCard(
                    snapshot = snapshot,
                    settings = settings,
                    onClose = { runtime.toggleQuickPanel(false) },
                    onToggleMode = {
                        val next = if (settings.drivingMode == DrivingMode.DRIVER) DrivingMode.PASSENGER else DrivingMode.DRIVER
                        runtime.setDrivingMode(next)
                    },
                    onAcToggle = { runtime.toggleAcPower() },
                    onWindowsClose = { runtime.runOp("window_control", mapOf("action" to "close")) },
                    onStatusCheck = {
                        runtime.toggleQuickPanel(false)
                        runtime.sendQuickCommand("เช็กสถานะรถหน่อย")
                    },
                    onOpenMaps = {
                        runtime.toggleQuickPanel(false)
                        runtime.runOp("find_charger", mapOf("query" to "สถานีชาร์จ EV ใกล้ฉัน"))
                    },
                    onMediaToggle = { runtime.runOp("media_control", mapOf("action" to "toggle")) },
                    onOpenSettings = {
                        runtime.toggleQuickPanel(false)
                        tab = 2
                    },
                    onTalkNow = {
                        runtime.toggleQuickPanel(false)
                        runtime.onOrbTap()
                    }
                )
            }
        }
    }
}

@Composable
private fun BottomTabButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier
            .height(56.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        color = if (selected) AttoTokens.AccentPrimary.copy(alpha = 0.20f) else Color.Transparent,
        border = if (selected) BorderStroke(1.dp, AttoTokens.AccentPrimary) else null
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize()
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) AttoTokens.AccentPrimary else AttoTokens.TextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = label,
                color = if (selected) AttoTokens.AccentPrimary else AttoTokens.TextSecondary,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}
