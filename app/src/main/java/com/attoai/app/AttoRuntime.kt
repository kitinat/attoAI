package com.attoai.app

import android.util.Log
import android.content.Context
import com.attoai.app.agent.GeminiLiveAgent
import com.attoai.app.audio.AudioPipeline
import com.attoai.app.audio.OfflineVoicePreviewPlayer
import com.attoai.app.car.BridgeAutoStartPolicy
import com.attoai.app.car.BridgeAutoStarter
import com.attoai.app.car.BridgeDexInstaller
import com.attoai.app.car.BridgeProbe
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.car.SocketBridgeCarAdapter
import com.attoai.app.core.ActiveTimer
import com.attoai.app.core.AgentEvent
import com.attoai.app.core.AlertManager
import com.attoai.app.core.AppSettings
import com.attoai.app.core.AuditLogEntry
import com.attoai.app.core.CarAlert
import com.attoai.app.core.CarPollPolicy
import com.attoai.app.core.ConversationTimingPolicy
import com.attoai.app.core.CarPort
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.CommandRateLimiter
import com.attoai.app.core.DiagnosticsTracker
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.HallucinationGuard
import com.attoai.app.core.MemoryCategory
import com.attoai.app.core.MemoryItem
import com.attoai.app.core.OfflineRuleEngine
import com.attoai.app.core.OfflineWakeWordStub
import com.attoai.app.core.OrbState
import com.attoai.app.core.ProactiveAlertEngine
import com.attoai.app.core.RateLimitNotice
import com.attoai.app.core.RateLimitPolicy
import com.attoai.app.core.SafetyGate
import com.attoai.app.core.ToolRegistry
import com.attoai.app.core.TtsAnnouncer
import com.attoai.app.core.TurnMetric
import com.attoai.app.core.VoiceOption
import com.attoai.app.core.WakeWordPort
import com.attoai.app.data.SecureKeyStore
import com.attoai.app.data.SettingsStore
import com.attoai.app.data.SqliteAuditLogStore
import com.attoai.app.data.SqliteMemoryStore
import com.attoai.app.device.AndroidMediaController
import com.attoai.app.device.AndroidNavigationLauncher
import com.attoai.app.device.SystemClockPort
import com.attoai.app.device.VoiceTimerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.io.File

class AttoRuntime private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settingsStore = SettingsStore(appContext)
    val keyStore = SecureKeyStore(appContext)
    val memoryStore = SqliteMemoryStore(appContext)
    val auditLogStore = SqliteAuditLogStore(appContext)
    val mediaController = AndroidMediaController(appContext)
    val navLauncher = AndroidNavigationLauncher(appContext, memoryStore)
    val clockPort = SystemClockPort()
    val diagnostics = DiagnosticsTracker()
    val alertManager = AlertManager()
    val proactiveAlerts = ProactiveAlertEngine(alertManager)
    val rateLimiter = CommandRateLimiter()
    val wakeWordPort: WakeWordPort = OfflineWakeWordStub()

    val timerManager = VoiceTimerManager { timerAlert ->
        scope.launch {
            if (proactiveAlerts.offerTimerAlert(timerAlert)) {
                showAlertAutoDismissVisual()
            }
        }
    }

    val fakeCar = FakeCarAdapter()
    val liveCar = SocketBridgeCarAdapter(
        // Prefers app-private session.token written by self-ADB, falling back to configured path.
        tokenProvider = { BridgeAutoStarter.resolveToken(appContext.filesDir, settings.value.bridgeTokenPath) }
    )

    fun activeCarPort(): CarPort = if (settings.value.useLiveBridge) liveCar else fakeCar

    val toolRegistry = ToolRegistry(
        carPortProvider = { activeCarPort() },
        memoryPort = memoryStore,
        mediaPort = mediaController,
        navigationPort = navLauncher,
        timerPort = timerManager,
        clockPort = clockPort,
        auditLogPort = auditLogStore,
        rateLimiter = rateLimiter,
        onEndConversation = {
            scope.launch { stopLiveVoiceSession(keepStatus = false) }
        }
    )
    val offlineEngine = OfflineRuleEngine(toolRegistry)
    val audioPipeline = AudioPipeline(appContext)
    val previewPlayer = OfflineVoicePreviewPlayer(appContext)

    val agent = GeminiLiveAgent(
        toolRegistry = toolRegistry,
        loadResumptionHandle = { settingsStore.loadResumptionHandle() },
        saveResumptionHandle = { settingsStore.saveResumptionHandle(it) },
        currentSettings = { settingsStore.settings.value },
        currentSnapshot = { carSnapshot.value },
        memorySummaryProvider = { memoryStore.buildPromptSummary() },
        diagnostics = diagnostics
    )

    val settings: StateFlow<AppSettings> = settingsStore.settings
    val activeModel: StateFlow<String> = agent.activeModel
    val activeAlert: StateFlow<CarAlert?> = alertManager.currentAlert
    val memories: StateFlow<List<MemoryItem>> = memoryStore.items
    val activeTimers: StateFlow<List<ActiveTimer>> = timerManager.activeTimers
    val turnMetrics: StateFlow<List<TurnMetric>> = diagnostics.metrics
    val auditLogs: StateFlow<List<AuditLogEntry>> = auditLogStore.entries

    private val _carSnapshot = MutableStateFlow(
        if (settingsStore.settings.value.useLiveBridge) liveCar.snapshot.value else fakeCar.snapshot.value
    )
    val carSnapshot: StateFlow<CarSnapshot> = _carSnapshot.asStateFlow()

    private val _orbState = MutableStateFlow(OrbState.IDLE)
    val orbState: StateFlow<OrbState> = _orbState.asStateFlow()

    private val _lastUserSpeech = MutableStateFlow("")
    val lastUserSpeech: StateFlow<String> = _lastUserSpeech.asStateFlow()

    private val _lastTranscript = MutableStateFlow("")
    val lastTranscript: StateFlow<String> = _lastTranscript.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    /** Notification text for the floating orb while a rate-limit wait is running (null = normal). */
    private val _rateLimitNotice = MutableStateFlow<String?>(null)
    val rateLimitNotice: StateFlow<String?> = _rateLimitNotice.asStateFlow()

    private val ttsAnnouncer = TtsAnnouncer(appContext)
    private var rateLimitJob: Job? = null
    /** Debug episodes are numbered so a stale "cleared" cannot cancel a newer countdown. */
    private var debugRateLimitEpisode = 0
    private val debugEvents = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 8)

    private val _previewingVoice = MutableStateFlow<VoiceOption?>(null)
    val previewingVoice: StateFlow<VoiceOption?> = _previewingVoice.asStateFlow()

    private val _quickPanelOpen = MutableStateFlow(false)
    val quickPanelOpen: StateFlow<Boolean> = _quickPanelOpen.asStateFlow()

    private val _apiKeyHint = MutableStateFlow(keyStore.maskedHint())
    val apiKeyHint: StateFlow<String> = _apiKeyHint.asStateFlow()

    private val _apiKeyTestStatus = MutableStateFlow<String?>(null)
    val apiKeyTestStatus: StateFlow<String?> = _apiKeyTestStatus.asStateFlow()

    private val _apiKeyTestOk = MutableStateFlow<Boolean?>(null)
    val apiKeyTestOk: StateFlow<Boolean?> = _apiKeyTestOk.asStateFlow()

    private val _apiKeyTesting = MutableStateFlow(false)
    val apiKeyTesting: StateFlow<Boolean> = _apiKeyTesting.asStateFlow()

    /**
     * Extracts assets/carbridge.dex to filesDir/bridge/carbridge.dex (SHA-256 verified) so the
     * bridge that ships inside the APK can be launched later without a PC-side adb push.
     * A hash mismatch installs nothing and is surfaced on the status banner.
     */
    private fun installBridgeDex() {
        val bytes = runCatching {
            appContext.assets.open(BridgeDexInstaller.ASSET_NAME).use { it.readBytes() }
        }.getOrNull()
        if (bytes == null) {
            _statusBanner.value = "ไม่พบไฟล์ bridge ใน APK (assets/${BridgeDexInstaller.ASSET_NAME})"
            return
        }
        when (val result = BridgeDexInstaller.install(bytes, appContext.filesDir)) {
            is BridgeDexInstaller.Result.Installed,
            is BridgeDexInstaller.Result.AlreadyPresent -> Unit
            is BridgeDexInstaller.Result.ChecksumMismatch ->
                _statusBanner.value = "ไฟล์ bridge ใน APK ไม่ถูกต้อง (SHA ไม่ตรง) — ไม่ได้ติดตั้ง"
            is BridgeDexInstaller.Result.Failed ->
                _statusBanner.value = "ติดตั้ง bridge ไม่สำเร็จ: ${result.message}"
        }
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    fun testApiKeyConnection(draftKey: String = "") {
        if (_apiKeyTesting.value) return
        val candidate = draftKey.trim().ifEmpty { keyStore.loadApiKey().orEmpty() }
        if (candidate.isEmpty()) {
            _apiKeyTestOk.value = false
            _apiKeyTestStatus.value = "ยังไม่ได้ใส่ Gemini API Key"
            return
        }
        _apiKeyTesting.value = true
        _apiKeyTestOk.value = null
        _apiKeyTestStatus.value = "กำลังทดสอบเชื่อมต่อ Gemini Live..."
        scope.launch {
            val res = agent.testApiKey(candidate)
            _apiKeyTesting.value = false
            _apiKeyTestOk.value = res.ok
            _apiKeyTestStatus.value = if (res.ok) {
                "✅ ${res.message} (${res.latencyMs} ms)"
            } else {
                "❌ ${res.message}"
            }
            _statusBanner.value = _apiKeyTestStatus.value
        }
    }

    @Volatile private var muted = false
    @Volatile private var liveVoiceActive = false
    @Volatile private var discardInterruptedAudio = false
    private var alertAutoDismissJob: Job? = null

    init {
        if (settingsStore.settings.value.wakeWordEnabled) {
            wakeWordPort.setEnabled(true) { scope.launch { onOrbTap() } }
        }

        // Ship-with-the-APK bridge: extract assets/carbridge.dex once, then auto-start once if enabled.
        scope.launch(Dispatchers.IO) {
            installBridgeDex()
            maybeAutoStartBridgeOnLaunch()
        }

        ttsAnnouncer.warmUp()

        scope.launch {
            merge(agent.events, debugEvents).collect { ev ->
                when (ev) {
                    is AgentEvent.StateChanged -> {
                        when (ev.state) {
                            OrbState.THINKING -> armResponseWatchdog()
                            OrbState.TOOL_RUNNING -> cancelResponseWatchdog()
                            OrbState.SPEAKING, OrbState.LISTENING -> cancelResponseWatchdog()
                            else -> Unit
                        }
                        if ((!muted || ev.state == OrbState.MUTED) &&
                            !(discardInterruptedAudio && ev.state == OrbState.SPEAKING)
                        ) {
                            if (ev.state == OrbState.IDLE && liveVoiceActive && agent.isConnected.value) {
                                _orbState.value = OrbState.LISTENING
                            } else {
                                _orbState.value = ev.state
                            }
                        }
                    }
                    is AgentEvent.AudioChunk -> {
                        if (!muted && !discardInterruptedAudio) {
                            cancelResponseWatchdog()
                            audioPipeline.playPcm24k(ev.pcm24k, settings.value.duckMusic) {
                                !muted && !discardInterruptedAudio
                            }
                        }
                    }
                    is AgentEvent.UserTranscript -> {
                        _lastUserSpeech.value = (_lastUserSpeech.value + ev.text).takeLast(160)
                        _lastTranscript.value = ""
                    }
                    is AgentEvent.Transcript -> {
                        _lastTranscript.value = (_lastTranscript.value + ev.text).takeLast(280)
                    }
                    is AgentEvent.TurnComplete -> {
                        cancelResponseWatchdog()
                        discardInterruptedAudio = false
                        val check = HallucinationGuard.verify(_lastTranscript.value, carSnapshot.value, settings.value.userCallname)
                        if (!check.consistent && check.correctedText != null) {
                            _statusBanner.value = check.correctedText
                        }
                        audioPipeline.finishPlayback {
                            scope.launch {
                                if (!audioPipeline.isPlaying && !muted &&
                                    (_orbState.value == OrbState.SPEAKING || _orbState.value == OrbState.THINKING ||
                                        _orbState.value == OrbState.TOOL_RUNNING)
                                ) {
                                    _orbState.value = if (liveVoiceActive && agent.isConnected.value) {
                                        OrbState.LISTENING
                                    } else idleOrbState()
                                }
                            }
                        }
                    }
                    is AgentEvent.Interrupted -> {
                        cancelResponseWatchdog()
                        discardInterruptedAudio = false
                        audioPipeline.stopPlayback()
                        if (liveVoiceActive && !muted) _orbState.value = OrbState.LISTENING
                    }
                    is AgentEvent.ToolExecuted -> {
                        _statusBanner.value = if (ev.result.ok) {
                            ev.result.summary
                        } else {
                            ev.result.error ?: ev.result.summary
                        }
                    }
                    is AgentEvent.Info -> {
                        _statusBanner.value = ev.message
                        if (ev.message.contains("Auto-Sleep") || ev.message.contains("สายคุยสดถูกตัด") || ev.message.contains("OfflineRuleEngine")) {
                            stopLiveVoiceSession(keepStatus = true)
                        }
                    }
                    is AgentEvent.Error -> {
                        _statusBanner.value = ev.message
                        stopLiveVoiceSession(keepStatus = true)
                        _orbState.value = OrbState.ERROR
                    }
                    is AgentEvent.RateLimited -> startRateLimitNotice(ev)
                    is AgentEvent.RateLimitCleared -> finishRateLimitNotice(ev)
                }
            }
        }

        scope.launch {
            fakeCar.snapshot.collect { snap ->
                if (!settings.value.useLiveBridge) {
                    onNewCarSnapshot(snap)
                }
            }
        }

        scope.launch {
            liveCar.snapshot.collect { snap ->
                if (settings.value.useLiveBridge) {
                    onNewCarSnapshot(snap)
                }
            }
        }
    }

    private var responseWatchdog: Job? = null

    /**
     * "ถามแล้วค้างไม่ตอบ": if a turn produces no audio and no turnComplete for
     * [ConversationTimingPolicy.RESPONSE_TIMEOUT_MS], stop pretending we are thinking — say it and
     * hand the mic back so the user can simply ask again.
     */
    private fun armResponseWatchdog() {
        responseWatchdog?.cancel()
        responseWatchdog = scope.launch {
            delay(ConversationTimingPolicy.RESPONSE_TIMEOUT_MS)
            val state = _orbState.value
            if (state == OrbState.THINKING) {
                _statusBanner.value = ConversationTimingPolicy.NO_ANSWER_BANNER
                _orbState.value = if (liveVoiceActive && agent.isConnected.value && !muted) OrbState.LISTENING else idleOrbState()
            }
        }
    }

    private fun cancelResponseWatchdog() {
        responseWatchdog?.cancel()
        responseWatchdog = null
    }

    private fun handleBargeIn() {
        // The mic worker does this before enqueuing its buffered speech. Gemini then acknowledges
        // the interruption via serverContent.interrupted or finishes the old turn.
        discardInterruptedAudio = true
        scope.launch {
            if (discardInterruptedAudio && liveVoiceActive && !muted) {
                _statusBanner.value = ConversationTimingPolicy.BARGE_IN_BANNER
                _orbState.value = OrbState.LISTENING
            }
        }
    }

    private fun idleOrbState(): OrbState = if (muted) OrbState.MUTED else OrbState.IDLE

    /**
     * Shows "รอ N วิ (ครั้งที่ a/max)" on the banner and in the orb notification, ticking once per
     * second until the wait is over, then switches to "รอกำลังลองใหม่" until the session returns.
     * Speaks the Thai warning once per episode (TTS failures are non-fatal).
     */
    private fun startRateLimitNotice(ev: AgentEvent.RateLimited) {
        rateLimitJob?.cancel()
        _orbState.value = OrbState.WAITING
        val startedAt = System.currentTimeMillis()
        ttsAnnouncer.announce(RateLimitNotice.speak(ev.waitMs), startedAt)
        rateLimitJob = scope.launch {
            while (true) {
                val left = RateLimitNotice.secondsLeft(startedAt, ev.waitMs, System.currentTimeMillis())
                _statusBanner.value = RateLimitNotice.banner(left, ev.attempt, ev.maxAttempts)
                _rateLimitNotice.value = RateLimitNotice.notification(left)
                if (left <= 0) break
                delay(250L)
            }
            _statusBanner.value = RateLimitNotice.retryingBanner(ev.attempt, ev.maxAttempts)
            _rateLimitNotice.value = RateLimitNotice.notification(0)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun finishRateLimitNotice(ev: AgentEvent.RateLimitCleared) {
        // A "cleared" with no episode running belongs to an older wait: ignore it.
        if (rateLimitJob == null && _rateLimitNotice.value == null) return
        rateLimitJob?.cancel()
        rateLimitJob = null
        _rateLimitNotice.value = null
        _statusBanner.value = RateLimitNotice.clearedBanner()
        ttsAnnouncer.announce(RateLimitNotice.speakCleared(), System.currentTimeMillis(), respectThrottle = false)
        _orbState.value = idleOrbState()
        scope.launch {
            delay(RateLimitNotice.CLEARED_VISIBLE_MS)
            if (_statusBanner.value == RateLimitNotice.clearedBanner()) _statusBanner.value = null
        }
    }

    /**
     * DEBUG only: fake a rate-limit episode (8 s, attempt 1/4) so the orb, banner, notification and
     * Thai speech can be checked on a device without burning real quota.
     */
    fun simulateRateLimit(waitMs: Long = 8_000L) {
        val episode = ++debugRateLimitEpisode
        debugEvents.tryEmit(AgentEvent.RateLimited(waitMs, 1, 4, RateLimitPolicy.KIND_RATE_LIMIT))
        scope.launch {
            delay(waitMs)
            if (episode == debugRateLimitEpisode) {
                debugEvents.tryEmit(AgentEvent.RateLimitCleared(waitMs))
            }
        }
    }

    private fun onNewCarSnapshot(snap: CarSnapshot) {
        // Delta gate: identical readings do not recompose the dashboard (resilient on a weak head
        // unit); one forced emit every couple of seconds keeps the "updated Xs ago" line honest.
        val now = System.currentTimeMillis()
        if (!CarPollPolicy.shouldEmit(lastEmittedSnapshot, snap, now, lastEmitAtMs)) return
        lastEmittedSnapshot = snap
        lastEmitAtMs = now
        _carSnapshot.value = snap
        if (!SafetyGate.checkSettingsAccess(snap, settings.value.userCallname).allowed) {
            stopVoicePreview()
        }
        val triggered = proactiveAlerts.evaluateSnapshot(snap, settings.value.userCallname)
        if (triggered != null) {
            showAlertAutoDismissVisual()
        }
    }

    private fun showAlertAutoDismissVisual() {
        if (!liveVoiceActive && !muted) {
            _orbState.value = OrbState.ALERT
        }
        alertAutoDismissJob?.cancel()
        alertAutoDismissJob = scope.launch {
            delay(20_000L)
            alertManager.dismissCurrent(applyCooldown = false)
            if (_orbState.value == OrbState.ALERT) {
                _orbState.value = idleOrbState()
            }
        }
    }

    fun listenAlertDetail() {
        val alert = activeAlert.value ?: return
        alertAutoDismissJob?.cancel()
        alertManager.dismissCurrent(applyCooldown = false)
        sendQuickCommand("พูดแจ้งเตือนนี้แบบจริงจังสั้นๆ ให้${settings.value.userCallname}ฟัง: ${alert.detailSpeech}")
    }

    fun dismissAlertWithCooldown() {
        alertAutoDismissJob?.cancel()
        alertManager.dismissCurrent(applyCooldown = true)
        if (_orbState.value == OrbState.ALERT) {
            _orbState.value = idleOrbState()
        }
        _statusBanner.value = "ปิดการแจ้งเตือนแล้ว (พักเตือนซ้ำ 6 ชม.)"
    }

    fun triggerSteeringVoiceKey() {
        _statusBanner.value = "รับปุ่มพวงมาลัย — แตะคุยกับ attoAI"
        onOrbTap()
    }

    fun onOrbTap() {
        stopVoicePreview()
        when (_orbState.value) {
            OrbState.SPEAKING -> {
                discardInterruptedAudio = true
                audioPipeline.stopPlayback()
                if (liveVoiceActive && agent.isConnected.value) {
                    _orbState.value = OrbState.LISTENING
                    _statusBanner.value = "ฟังต่อเลยค่า${settings.value.userCallname}"
                } else {
                    agent.cancelCurrentOutput()
                }
            }
            OrbState.LISTENING, OrbState.CONNECTING, OrbState.THINKING -> {
                stopLiveVoiceSession(keepStatus = false)
            }
            else -> {
                muted = false
                startLiveVoiceSession()
            }
        }
    }

    fun onOrbDoubleTap() {
        muted = !muted
        if (muted) {
            stopLiveVoiceSession(keepStatus = true)
            stopVoicePreview()
            _orbState.value = OrbState.MUTED
            _statusBanner.value = "ปิดเสียงผู้ช่วยแล้ว"
        } else {
            _orbState.value = idleOrbState()
            _statusBanner.value = "เปิดเสียงผู้ช่วยแล้ว"
        }
    }

    fun toggleQuickPanel(open: Boolean? = null) {
        _quickPanelOpen.value = open ?: !_quickPanelOpen.value
    }

    private fun startLiveVoiceSession() {
        val key = keyStore.loadApiKey()
        if (key.isNullOrBlank()) {
            _orbState.value = OrbState.OFFLINE
            _statusBanner.value = "โหมดออฟไลน์ — ยังไม่ได้ใส่ Gemini API Key (พิมพ์คำสั่งหรือใส่คีย์ในตั้งค่าได้เลยค่ะ${settings.value.userCallname})"
            return
        }
        if (!audioPipeline.hasMicPermission()) {
            _orbState.value = OrbState.ERROR
            _statusBanner.value = "ยังไม่ได้อนุญาตไมโครโฟน — เปิดสิทธิ์ไมค์ให้ attoAI ก่อนนะคะ${settings.value.userCallname}"
            return
        }
        stopVoicePreview()
        _lastUserSpeech.value = ""
        _lastTranscript.value = ""
        discardInterruptedAudio = false
        liveVoiceActive = true
        if (activeModel.value == "offline-rule") {
            agent.resetFallbackLadder()
        }
        _statusBanner.value = "กำลังเชื่อมต่อ ${activeModel.value}..."

        scope.launch {
            agent.connect(key, settings.value, carSnapshot.value)
            if (agent.isConnected.value && liveVoiceActive) {
                _orbState.value = OrbState.LISTENING
                _statusBanner.value = "กำลังฟังสดอยู่ค่า${settings.value.userCallname} พูดได้เลย!"
                audioPipeline.startContinuousMic(
                    onPcmChunk = { chunk ->
                        if (liveVoiceActive && !muted) agent.sendAudioPcm16k(chunk)
                    },
                    onBargeIn = ::handleBargeIn,
                    onAudioStreamEnd = {
                        if (liveVoiceActive && agent.isConnected.value && !muted) agent.endAudioTurn()
                    },
                    onError = { err ->
                        scope.launch {
                            _statusBanner.value = err
                            stopLiveVoiceSession(keepStatus = true)
                            _orbState.value = OrbState.ERROR
                        }
                    }
                )
            } else {
                liveVoiceActive = false
            }
        }
    }

    private fun stopLiveVoiceSession(keepStatus: Boolean) {
        runCatching {
            val stats = audioPipeline.streamStats()
            if (stats.total > 0) {
                // Proof of the token saving: silence frames are never streamed.
                Log.i("AttoTokens", "mic frames streamed=${stats.streamed} skippedSilence=${stats.droppedSilence} (${stats.savedPercent}% of audio not sent)")
            }
        }
        discardInterruptedAudio = true
        liveVoiceActive = false
        audioPipeline.stopListening()
        // Session is over: this is the only place the AudioTrack is really torn down.
        audioPipeline.releasePlayback()
        agent.cancelCurrentOutput()
        _orbState.value = idleOrbState()
        if (!keepStatus) {
            _statusBanner.value = "หยุดฟังแล้ว (แตะ Orb เมื่ออยากคุยต่อ)"
        }
    }

    fun sendQuickCommand(thaiText: String) {
        val trimmed = thaiText.trim()
        if (trimmed.isEmpty()) return
        stopVoicePreview()
        val key = keyStore.loadApiKey()
        _lastUserSpeech.value = trimmed
        _lastTranscript.value = ""
        scope.launch {
            if (!key.isNullOrBlank()) {
                agent.connect(key, settings.value, carSnapshot.value)
                if (agent.isConnected.value) {
                    discardInterruptedAudio = false
                    agent.sendTextTurn(trimmed)
                    return@launch
                }
            }
            val t0 = System.currentTimeMillis()
            val res = offlineEngine.handleThaiCommand(trimmed, settings.value)
            diagnostics.record(
                TurnMetric(
                    timestampMs = System.currentTimeMillis(),
                    model = "offline-rule",
                    voice = settings.value.voice.voiceName,
                    setupMs = 0,
                    ttfaMs = System.currentTimeMillis() - t0,
                    toolName = "offline",
                    toolMs = System.currentTimeMillis() - t0,
                    ok = res.ok,
                    note = res.summary
                )
            )
            _statusBanner.value = res.summary
            _lastTranscript.value = res.summary
            _orbState.value = if (res.ok) idleOrbState() else OrbState.ERROR
        }
    }

    fun selectVoice(voice: VoiceOption) {
        val lock = SafetyGate.checkSettingsAccess(carSnapshot.value, settings.value.userCallname)
        if (!lock.allowed) {
            _statusBanner.value = lock.reason
            return
        }
        settingsStore.setVoice(voice)
        agent.onVoiceChanged(voice)
        _statusBanner.value = "เลือกเสียง ${voice.voiceName} (${voice.thaiLabel}) แล้ว"
    }

    fun previewVoiceOffline(voice: VoiceOption) {
        if (muted) {
            _statusBanner.value = "ปิดเสียงผู้ช่วยอยู่ (Double Tap ที่ Orb เพื่อเปิดเสียง)"
            return
        }
        val lock = SafetyGate.checkSettingsAccess(carSnapshot.value, settings.value.userCallname)
        if (!lock.allowed && settings.value.onboardingCompleted) {
            stopVoicePreview()
            _statusBanner.value = lock.reason
            return
        }
        if (_previewingVoice.value == voice) {
            stopVoicePreview()
            return
        }
        _previewingVoice.value = voice
        previewPlayer.play(voice) {
            _previewingVoice.value = null
        }
    }

    fun stopVoicePreview() {
        previewPlayer.stop()
        _previewingVoice.value = null
    }

    fun saveApiKey(rawKey: String) {
        keyStore.saveApiKey(rawKey)
        _apiKeyHint.value = keyStore.maskedHint()
        stopLiveVoiceSession(keepStatus = true)
        agent.resetFallbackLadder()
        agent.disconnect(clearResumption = true)
        _statusBanner.value = if (keyStore.hasApiKey()) "บันทึก Gemini API Key (AES-256-GCM) แล้ว พร้อมคุยสด!" else "ล้างคีย์แล้ว"
    }

    fun setDrivingMode(mode: DrivingMode) {
        settingsStore.setDrivingMode(mode)
        stopLiveVoiceSession(keepStatus = true)
        agent.disconnect(clearResumption = true)
        _orbState.value = idleOrbState()
        _statusBanner.value = if (mode == DrivingMode.PASSENGER) {
            "เปิดโหมดผู้โดยสารแล้ว (คำพูดสุภาพ · ยังคุมรถได้ปกติ)"
        } else {
            "กลับสู่โหมดคนขับแล้ว"
        }
    }

    fun setUseLiveBridge(enabled: Boolean) {
        settingsStore.setUseLiveBridge(enabled)
        if (enabled) {
            _carSnapshot.value = liveCar.snapshot.value
            lastEmittedSnapshot = liveCar.snapshot.value
            _statusBanner.value = "สลับเป็น Live Bridge (127.0.0.1:47811) กำลังอ่านสถานะรถ..."
            if (settings.value.autoStartBridge) {
                scope.launch(Dispatchers.IO) { maybeAutoStartBridgeOnLaunch(forceCheck = true) }
            } else {
                refreshLiveBridge()
            }
        } else {
            stopCarPolling()
            _carSnapshot.value = fakeCar.snapshot.value
            lastEmittedSnapshot = fakeCar.snapshot.value
            _statusBanner.value = "สลับกลับเป็นโหมดจำลองรถ (Mock Car)"
        }
    }

    fun setAutoStartBridge(enabled: Boolean) {
        settingsStore.setAutoStartBridge(enabled)
        _statusBanner.value = if (enabled) {
            "เปิดสตาร์ท Bridge อัตโนมัติ (Read-Only) ตอนเปิดแอปแล้ว"
        } else {
            "ปิดสตาร์ท Bridge อัตโนมัติแล้ว (กดสตาร์ทเองได้ในหน้าคุมรถ)"
        }
    }

    fun refreshLiveBridge() {
        scope.launch(Dispatchers.IO) {
            pollOnce()
        }
    }

    // ---------------------------------------------------------------------------------------
    // Realtime telemetry (Option A): 1 Hz poll with a delta gate, backoff, and a stale banner.
    // ---------------------------------------------------------------------------------------

    /** When the last successful refresh landed (epoch ms); null = never. */
    private val _carUpdatedAt = MutableStateFlow<Long?>(null)
    val carUpdatedAt: StateFlow<Long?> = _carUpdatedAt.asStateFlow()

    /** True after [CarPollPolicy.STALE_AFTER_FAILURES] failed refreshes in a row. */
    private val _carPollStale = MutableStateFlow(false)
    val carPollStale: StateFlow<Boolean> = _carPollStale.asStateFlow()

    @Volatile private var appForeground = false
    @Volatile private var writeInFlight = false
    @Volatile private var consecutivePollFailures = 0
    private var pollJob: Job? = null

    /** Last snapshot handed to the UI, for the delta gate. */
    private var lastEmittedSnapshot: CarSnapshot? = null
    private var lastEmitAtMs = 0L

    /**
     * Called from MainActivity.onResume/onPause: poll only while the dashboard is actually on
     * screen (a head unit that keeps polling in the background just burns CPU for nobody), and
     * refresh once immediately when coming back.
     */
    fun setDashboardVisible(visible: Boolean) {
        appForeground = visible
        if (visible) {
            startCarPolling()
            scope.launch(Dispatchers.IO) { pollOnce() }
        } else {
            stopCarPolling()
        }
    }

    /** Manual "ลองใหม่" button on the stale banner. */
    fun retryCarPoll() {
        consecutivePollFailures = 0
        _carPollStale.value = false
        scope.launch(Dispatchers.IO) { pollOnce() }
        startCarPolling()
    }

    private fun startCarPolling() {
        if (pollJob?.isActive == true) return
        if (!CarPollPolicy.shouldPoll(
                useLiveBridge = settings.value.useLiveBridge,
                bridgeConnected = liveCar.snapshot.value.bridgeConnected,
                appForeground = appForeground,
                writeInFlight = writeInFlight
            )
        ) {
            return
        }
        pollJob = scope.launch(Dispatchers.IO) { pollLoop() }
    }

    private fun stopCarPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private suspend fun pollLoop() {
        while (true) {
            if (!settings.value.useLiveBridge || !appForeground) break
            if (writeInFlight) {
                // A command is being written: do not race the read-back with a cached read.
                delay(CarPollPolicy.WRITE_PAUSE_MS)
                continue
            }
            pollOnce()
            delay(CarPollPolicy.nextDelayMs(consecutivePollFailures))
        }
        pollJob = null
    }

    /** One refresh; updates the freshness state and lets the adapter's flow carry the snapshot. */
    private suspend fun pollOnce() {
        val ok = runCatching { liveCar.refresh() }.isSuccess &&
            liveCar.snapshot.value.bridgeConnected
        if (ok) {
            consecutivePollFailures = 0
            _carPollStale.value = false
            _carUpdatedAt.value = System.currentTimeMillis()
        } else {
            consecutivePollFailures += 1
            _carPollStale.value = CarPollPolicy.isStale(consecutivePollFailures)
        }
    }

    @Volatile private var bridgeStarting = false
    @Volatile private var autoStartAttempted = false

    private suspend fun maybeAutoStartBridgeOnLaunch(forceCheck: Boolean = false) {
        val current = settings.value
        val alreadyAttempted = if (forceCheck) false else autoStartAttempted
        if (!BridgeAutoStartPolicy.shouldAutoStart(
                useLiveBridge = current.useLiveBridge,
                autoStartBridge = current.autoStartBridge,
                bridgeAlreadyRunning = false,
                alreadyAttemptedInSession = alreadyAttempted
            )
        ) {
            return
        }
        val probePath = BridgeAutoStarter.sessionTokenFile(appContext.filesDir)
            .takeIf { it.isFile }?.absolutePath ?: current.bridgeTokenPath
        val alreadyRunning = BridgeProbe.probe(probePath) == BridgeProbe.Result.Ready
        if (!BridgeAutoStartPolicy.shouldAutoStart(
                useLiveBridge = current.useLiveBridge,
                autoStartBridge = current.autoStartBridge,
                bridgeAlreadyRunning = alreadyRunning,
                alreadyAttemptedInSession = alreadyAttempted
            )
        ) {
            if (alreadyRunning) liveCar.refresh()
            return
        }
        autoStartAttempted = true
        startBridgeViaLocalAdb(
            mode = BridgeAutoStartPolicy.AUTO_START_MODE,
            silentWhenAdbOff = true
        )
    }

    /**
     * Starts the bundled, SHA-verified bridge via local loopback ADB (`127.0.0.1:5555`).
     * Defaults to READ_ONLY (`--s1-read-only`) to match S1 safety policy.
     */
    fun startBridgeViaLocalAdb(
        mode: BridgeAutoStarter.LaunchMode = BridgeAutoStarter.LaunchMode.READ_ONLY,
        silentWhenAdbOff: Boolean = false
    ) {
        if (bridgeStarting) return
        bridgeStarting = true
        if (!silentWhenAdbOff) {
            _statusBanner.value = "กำลังสตาร์ท Bridge ผ่าน ADB ในเครื่อง (${mode.thaiLabel}) — ถ้ามีป๊อปอัปให้กดอนุญาตบนจอรถ"
        }
        scope.launch(Dispatchers.IO) {
            try {
                installBridgeDex()
                when (val res = BridgeAutoStarter.startIfNeeded(
                    filesDir = appContext.filesDir,
                    configuredTokenPath = settings.value.bridgeTokenPath,
                    mode = mode
                )) {
                    BridgeAutoStarter.StartResult.AlreadyRunning -> {
                        if (!silentWhenAdbOff) {
                            _statusBanner.value = "✅ Bridge ทำงานอยู่แล้วและพร้อมใช้งาน"
                        }
                        pollOnce()
                    }
                    is BridgeAutoStarter.StartResult.Started -> {
                        settingsStore.setBridgeTokenPath(res.tokenFilePath)
                        _statusBanner.value = if (silentWhenAdbOff) {
                            "✅ สตาร์ท Bridge อัตโนมัติสำเร็จ (${res.mode.thaiLabel})"
                        } else {
                            "✅ สตาร์ท Bridge สำเร็จ (${res.mode.thaiLabel}) พร้อมอ่านค่าแล้ว"
                        }
                        pollOnce()
                    }
                    is BridgeAutoStarter.StartResult.DexNotReady -> {
                        _statusBanner.value = "⚠️ ไฟล์ Bridge ไม่พร้อม: ${res.reason}"
                    }
                    is BridgeAutoStarter.StartResult.AdbUnavailable -> {
                        if (!silentWhenAdbOff) {
                            _statusBanner.value = "⚠️ เชื่อม ADB 127.0.0.1:5555 ไม่ได้ — กรุณาเปิด ADB debugging บนจอรถก่อน"
                        }
                    }
                    is BridgeAutoStarter.StartResult.AwaitingAdbApproval -> {
                        _statusBanner.value = "⏳ รอกดอนุญาต USB/ADB debugging บนจอรถ (คีย์ ${res.keyFingerprint}) แล้วลองอีกครั้ง"
                    }
                    is BridgeAutoStarter.StartResult.Failed -> {
                        if (!silentWhenAdbOff) {
                            _statusBanner.value = "❌ สตาร์ท Bridge ไม่สำเร็จ: ${res.reason}"
                        }
                    }
                }
            } finally {
                bridgeStarting = false
                if (settings.value.useLiveBridge) startCarPolling()
            }
        }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        settingsStore.setWakeWordEnabled(enabled)
        wakeWordPort.setEnabled(enabled) { scope.launch { onOrbTap() } }
        _statusBanner.value = if (enabled) wakeWordPort.statusNote else "ปิด Wake Word แล้ว"
    }

    fun addSavedPlace(name: String, address: String) {
        if (name.isBlank() || address.isBlank()) return
        memoryStore.save(MemoryCategory.PLACE, name, address)
        agent.disconnect(clearResumption = false)
        _statusBanner.value = "บันทึกสถานที่ \"$name\" เรียบร้อยแล้ว"
    }

    fun deleteMemory(id: Long) {
        memoryStore.delete(id)
    }

    fun exportDiagnosticsCsv(): String {
        val csv = diagnostics.exportCsv()
        val file = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "attoai_diagnostics.csv")
        file.writeText(csv, Charsets.UTF_8)
        _statusBanner.value = "ส่งออก Diagnostics CSV แล้ว (${diagnostics.metrics.value.size} รายการ)"
        return file.absolutePath
    }

    fun exportAuditCsv(): String {
        val csv = auditLogStore.exportCsv()
        val file = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, "attoai_audit_log.csv")
        file.writeText(csv, Charsets.UTF_8)
        _statusBanner.value = "ส่งออก Audit Log CSV แล้ว (${auditLogStore.entries.value.size} รายการ)"
        return file.absolutePath
    }

    fun clearAuditLogs() {
        auditLogStore.clearAll()
        _statusBanner.value = "ล้าง Audit Log ทั้งหมดเรียบร้อยแล้ว"
    }

    fun adjustTempDelta(delta: Int) {
        val cur = carSnapshot.value.driverTempC ?: 24
        val next = (cur + delta).coerceIn(17, 33)
        runOp("ac_temp", mapOf("celsius" to next))
    }

    fun toggleAcPower() {
        val cur = carSnapshot.value.acOn ?: false
        runOp("ac_power", mapOf("on" to !cur))
    }

    fun setCarSetting(name: String, value: String) {
        runOp("car_setting", mapOf("name" to name, "value" to value))
    }

    fun runOp(op: String, args: Map<String, Any?> = emptyMap()) {
        scope.launch {
            writeInFlight = true
            try {
                val res = toolRegistry.execute(op, args, settings.value)
                _statusBanner.value = res.summary
                if (!res.ok) {
                    _orbState.value = OrbState.ERROR
                }
                // Read back straight away so the panel shows the new state, not the pre-write one.
                pollOnce()
            } finally {
                writeInFlight = false
            }
        }
    }

    companion object {

        @Volatile private var instance: AttoRuntime? = null
        fun get(context: Context): AttoRuntime =
            instance ?: synchronized(this) {
                instance ?: AttoRuntime(context).also { instance = it }
            }
    }
}
