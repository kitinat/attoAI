package com.attoai.app.agent

import android.util.Base64
import com.attoai.app.core.AgentEvent
import com.attoai.app.core.AgentPort
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.DiagnosticsTracker
import com.attoai.app.core.GeminiClosePolicy
import com.attoai.app.core.GeminiErrorFormatter
import com.attoai.app.core.OrbState
import com.attoai.app.core.PromptBuilder
import com.attoai.app.core.RateLimitPolicy
import com.attoai.app.core.ToolRegistry
import com.attoai.app.core.TurnMetric
import com.attoai.app.core.VoiceOption
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ApiKeyTestResult(
    val ok: Boolean,
    val message: String,
    val modelUsed: String? = null,
    val latencyMs: Long = 0L,
    val errorCode: Int = 0
)

class GeminiLiveAgent(
    private val toolRegistry: ToolRegistry,
    private val loadResumptionHandle: () -> String?,
    private val saveResumptionHandle: (String?) -> Unit,
    private val currentSettings: () -> AppSettings,
    private val currentSnapshot: () -> CarSnapshot,
    private val memorySummaryProvider: () -> String = { "" },
    private val diagnostics: DiagnosticsTracker? = null,
    private val endpoint: String = ENDPOINT
) : AgentPort {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val policy = VoiceSessionPolicy()

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 256)
    override val events: Flow<AgentEvent> = _events.asSharedFlow()

    private val _activeModel = MutableStateFlow(policy.currentModel())
    override val activeModel: StateFlow<String> = _activeModel.asStateFlow()

    private val _isConnected = MutableStateFlow(false)
    override val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var connectDeferred: CompletableDeferred<Boolean>? = null
    @Volatile private var awaitingPostToolAudio = false
    @Volatile private var lastApiKey: String? = null
    @Volatile private var connectStartMs = 0L
    @Volatile private var lastSetupMs = 0L
    @Volatile private var turnStartMs = 0L
    @Volatile private var turnFirstAudioMs = 0L
    @Volatile private var lastToolName: String? = null
    @Volatile private var lastToolMs = 0L
    @Volatile private var rateLimitAttempt = 0
    @Volatile private var rateLimitWaitedTotalMs = 0L
    /** Wall clock until which a scheduled rate-limit retry is expected to reconnect. */
    @Volatile private var retryScheduledAtMs = 0L
    @Volatile private var searchDisabledForSession = false
    /** Bumped for every socket; stale sockets must never drive retries or errors. */
    @Volatile private var socketGeneration = 0
    /** Last `error.message` pushed by the server before it closed (fallback close reason). */
    @Volatile private var lastServerError: String? = null
    private var idleSleepJob: Job? = null

    init {
        policy.updateResumptionHandle(loadResumptionHandle())
    }

    fun resetFallbackLadder() {
        policy.resetLadder()
        rateLimitAttempt = 0
        rateLimitWaitedTotalMs = 0L
        retryScheduledAtMs = 0L
        searchDisabledForSession = false
        _activeModel.value = policy.currentModel()
    }

    override suspend fun connect(apiKey: String, settings: AppSettings, snapshot: CarSnapshot) {
        if (apiKey.isBlank()) {
            _activeModel.value = "offline-rule"
            _events.tryEmit(AgentEvent.Error("auth", "ยังไม่ได้ใส่ Gemini API Key ค่ะ${settings.userCallname}"))
            _events.tryEmit(AgentEvent.StateChanged(OrbState.OFFLINE))
            return
        }
        lastApiKey = apiKey
        policy.requestVoiceSwitch(settings.voice)
        if (_isConnected.value && ws != null) {
            resetIdleTimer()
            return
        }
        val deferred = CompletableDeferred<Boolean>()
        connectDeferred = deferred
        openSocket(apiKey, settings, snapshot, deferred)
        val connected = awaitConnect(deferred)
        if (!connected && !deferred.isCompleted) {
            deferred.complete(false)
            socketGeneration++
            ws?.close(1000, "connect_timeout")
            ws = null
            _isConnected.value = false
            _events.tryEmit(AgentEvent.Error("timeout", "เชื่อมต่อ Gemini นานเกินไป — ตรวจสัญญาณอินเทอร์เน็ต"))
            _events.tryEmit(AgentEvent.StateChanged(OrbState.OFFLINE))
        }
    }

    /**
     * Waits for the first socket to finish setting up, extending the budget while a
     * rate-limit retry is pending (a 2/4/8 s wait must not be cut short as a "timeout"),
     * but never beyond [CONNECT_HARD_CAP_MS].
     */
    private suspend fun awaitConnect(deferred: CompletableDeferred<Boolean>): Boolean {
        val startedAt = System.currentTimeMillis()
        while (true) {
            val result = withTimeoutOrNull(CONNECT_SLICE_MS) { deferred.await() }
            if (result != null) return result
            if (deferred.isCompleted) return deferred.await()
            val now = System.currentTimeMillis()
            val retryPending = retryScheduledAtMs > now
            if (!retryPending || now - startedAt >= CONNECT_HARD_CAP_MS) return false
        }
    }

    private fun openSocket(
        apiKey: String,
        settings: AppSettings,
        snapshot: CarSnapshot,
        deferred: CompletableDeferred<Boolean>
    ) {
        _events.tryEmit(AgentEvent.StateChanged(OrbState.CONNECTING))
        connectStartMs = System.currentTimeMillis()
        _activeModel.value = policy.currentModel()
        lastServerError = null
        val generation = ++socketGeneration

        val req = Request.Builder()
            .url(endpoint)
            .addHeader("x-goog-api-key", apiKey)
            .build()

        val listener = GeminiLiveSocketListener(
            onSetupFrame = { socket ->
                val frame = buildSetupFrame(policy.currentModel(), settings, snapshot)
                socket.send(frame.toString())
            },
            onServerText = { text ->
                if (generation == socketGeneration) handleServerJson(text)
            },
            onTerminated = { termination ->
                if (generation == socketGeneration) {
                    handleSocketTerminated(apiKey, termination, deferred)
                }
            }
        )
        ws = client.newWebSocket(req, listener)
    }

    /**
     * Single entry point for every way a socket can end: server close frame (a 1011 quota
     * close arrives through onClosing, never onClosed), clean close, or transport failure.
     */
    private fun handleSocketTerminated(
        apiKey: String,
        termination: GeminiLiveSocketListener.Termination,
        deferred: CompletableDeferred<Boolean>
    ) {
        _isConnected.value = false
        val code = termination.code
        val reason = termination.reason?.takeIf { it.isNotBlank() } ?: lastServerError
        val serverHintMs = termination.retryAfterMs
            ?: RateLimitPolicy.parseRetryDelayFromErrorBody(lastServerError)
        val isQuota = GeminiErrorFormatter.isQuotaError(code, reason)

        // HTTP 429 = transient rate limit. Always tell the user the wait, then retry.
        if (termination.failure && code == 429) {
            when (val retry = scheduleRateLimitRetry(apiKey, RateLimitPolicy.KIND_RATE_LIMIT, serverHintMs, deferred)) {
                RateLimitRetry.Scheduled -> return
                is RateLimitRetry.Exhausted -> {
                    failSession(
                        failure = true,
                        code = code,
                        reason = reason,
                        deferred = deferred,
                        messageOverride = RateLimitPolicy.exhaustedMessage(retry.waitMs)
                    )
                    return
                }
            }
        }

        val action = GeminiClosePolicy.decide(
            code = code,
            reason = reason,
            webSearchEnabled = currentSettings().webSearchEnabled,
            searchDisabledForSession = searchDisabledForSession,
            hasApiKey = apiKey.isNotBlank(),
            hasNextModel = policy.hasNextModel(),
            wasFailure = termination.failure,
            exhaustedWaitMs = if (isQuota) RateLimitPolicy.nextWaitMs(rateLimitAttempt, serverHintMs) else null
        )
        when (action) {
            GeminiClosePolicy.Action.Finished -> {
                if (!deferred.isCompleted) deferred.complete(false)
                _events.tryEmit(AgentEvent.StateChanged(OrbState.IDLE))
            }

            GeminiClosePolicy.Action.StripSearchAndRetry -> {
                searchDisabledForSession = true
                rateLimitAttempt = 0
                _events.tryEmit(
                    AgentEvent.Info("คีย์นี้จำกัด Google Search บน Live — ปิดค้นเว็บอัตโนมัติและเชื่อมต่อใหม่...")
                )
                scope.launch { openSocket(apiKey, currentSettings(), currentSnapshot(), deferred) }
            }

            GeminiClosePolicy.Action.TryNextModel -> {
                val next = policy.advanceFallbackModel()
                if (next != null) {
                    _activeModel.value = next
                    _events.tryEmit(AgentEvent.Info("สลับโมเดลสำรองเป็น $next อัตโนมัติ..."))
                    scope.launch { openSocket(apiKey, currentSettings(), currentSnapshot(), deferred) }
                } else {
                    failSession(termination.failure, code, reason, deferred)
                }
            }

            is GeminiClosePolicy.Action.GiveUp -> {
                // Quota close (1011 / quota text): waiting once more beats failing silently.
                if (isQuota) {
                    when (val retry = scheduleRateLimitRetry(apiKey, RateLimitPolicy.KIND_QUOTA, serverHintMs, deferred)) {
                        RateLimitRetry.Scheduled -> return
                        is RateLimitRetry.Exhausted -> {
                            failSession(
                                failure = termination.failure,
                                code = code,
                                reason = reason,
                                deferred = deferred,
                                giveUp = action,
                                messageOverride = RateLimitPolicy.exhaustedMessage(retry.waitMs)
                            )
                            return
                        }
                    }
                }
                failSession(termination.failure, code, reason, deferred, action)
            }
        }
    }

    /** Outcome of trying to schedule one rate-limit wait. */
    private sealed interface RateLimitRetry {
        data object Scheduled : RateLimitRetry
        data class Exhausted(val waitMs: Long) : RateLimitRetry
    }

    /**
     * Waits [RateLimitPolicy.nextWaitMs] then reconnects. Emits [AgentEvent.RateLimited] every
     * time we really wait, so the UI can show a countdown instead of going quiet.
     */
    private fun scheduleRateLimitRetry(
        apiKey: String,
        kind: String,
        serverHintMs: Long?,
        deferred: CompletableDeferred<Boolean>
    ): RateLimitRetry {
        val attempt = rateLimitAttempt + 1
        val waitMs = RateLimitPolicy.nextWaitMs(attempt - 1, serverHintMs)
        val outOfAttempts = attempt > RateLimitPolicy.DEFAULT_MAX_ATTEMPTS
        // Don't hold a still-connecting call for a long wait: answer with the wait instead.
        val tooLongForConnect = !deferred.isCompleted && waitMs > CONNECT_MAX_INLINE_WAIT_MS
        if (outOfAttempts || tooLongForConnect) return RateLimitRetry.Exhausted(waitMs)

        rateLimitAttempt = attempt
        rateLimitWaitedTotalMs += waitMs
        retryScheduledAtMs = System.currentTimeMillis() + waitMs + RETRY_RECONNECT_SLACK_MS
        _events.tryEmit(
            AgentEvent.RateLimited(
                waitMs = waitMs,
                attempt = attempt,
                maxAttempts = RateLimitPolicy.DEFAULT_MAX_ATTEMPTS,
                kind = kind
            )
        )
        scope.launch {
            delay(waitMs)
            if (!deferred.isCompleted) openSocket(apiKey, currentSettings(), currentSnapshot(), deferred)
        }
        return RateLimitRetry.Scheduled
    }

    private fun failSession(
        failure: Boolean,
        code: Int,
        reason: String?,
        deferred: CompletableDeferred<Boolean>,
        giveUp: GeminiClosePolicy.Action.GiveUp? = null,
        messageOverride: String? = null
    ) {
        if (!deferred.isCompleted) deferred.complete(false)
        val tag = giveUp?.tag ?: if (failure) "net_$code" else "ws_$code"
        val message = messageOverride
            ?: giveUp?.message
            ?: GeminiErrorFormatter.formatUserMessage(code, reason)
        rateLimitAttempt = 0
        rateLimitWaitedTotalMs = 0L
        retryScheduledAtMs = 0L
        _activeModel.value = "offline-rule"
        _events.tryEmit(AgentEvent.Error(tag, message))
        _events.tryEmit(AgentEvent.StateChanged(if (failure) OrbState.OFFLINE else OrbState.ERROR))
    }

    /** Test seam for the Free Tier "no Google Search" mode used after a 1011 quota close. */
    internal fun disableSearchForSession(): Boolean {
        if (searchDisabledForSession) return false
        searchDisabledForSession = true
        return true
    }

    /**
     * One-shot live diagnostic probe for Settings "ทดสอบคีย์" button.
     * Tests REST auth first, then attempts Live WebSocket setupComplete across the fallback ladder.
     */
    suspend fun testApiKey(apiKey: String): ApiKeyTestResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            return@withContext ApiKeyTestResult(false, "ยังไม่ได้ใส่ API Key")
        }
        val t0 = System.currentTimeMillis()
        // Step 1: REST /v1beta/models auth check
        val restClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        val restReq = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=50")
            .addHeader("x-goog-api-key", cleanKey)
            .build()
        try {
            restClient.newCall(restReq).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    val msg = GeminiErrorFormatter.formatUserMessage(resp.code, body)
                    return@withContext ApiKeyTestResult(false, msg, latencyMs = System.currentTimeMillis() - t0)
                }
            }
        } catch (e: Exception) {
            return@withContext ApiKeyTestResult(
                false,
                GeminiErrorFormatter.formatUserMessage(0, e.message),
                latencyMs = System.currentTimeMillis() - t0
            )
        }

        // Step 2: Live WebSocket setup probe across ladder (check with & without Google Search)
        val models = VoiceSessionPolicy.DEFAULT_LADDER
        var lastError = "เชื่อมต่อ WebSocket ไม่สำเร็จ"
        for (model in models) {
            val probeNoSearch = probeLiveModel(restClient, cleanKey, model, includeGoogleSearch = false)
            if (probeNoSearch.ok) {
                val searchProbe = probeLiveModel(restClient, cleanKey, model, includeGoogleSearch = true)
                val note = when {
                    searchProbe.ok ->
                        "เชื่อมต่อ Gemini Live สำเร็จ ($model · รองรับ Google Search)"
                    searchProbe.errorCode == 1011 ||
                        GeminiErrorFormatter.isQuotaError(searchProbe.errorCode, searchProbe.message) ->
                        "เชื่อมต่อ Gemini Live สำเร็จ ($model · โหมด Free Tier — แอปจะปิด Google Search อัตโนมัติ)"
                    else ->
                        "เชื่อมต่อ Gemini Live สำเร็จ ($model · แต่ทดสอบ Google Search ไม่ผ่าน: ${searchProbe.message})"
                }
                return@withContext ApiKeyTestResult(true, note, model, System.currentTimeMillis() - t0)
            }
            lastError = probeNoSearch.message
            if (probeNoSearch.message.contains("Prepay") || probeNoSearch.message.contains("API Key ไม่ถูกต้อง")) {
                return@withContext probeNoSearch.copy(latencyMs = System.currentTimeMillis() - t0)
            }
        }
        ApiKeyTestResult(false, lastError, latencyMs = System.currentTimeMillis() - t0)
    }

    private suspend fun probeLiveModel(
        httpClient: OkHttpClient,
        apiKey: String,
        model: String,
        includeGoogleSearch: Boolean = false
    ): ApiKeyTestResult {
        val done = CompletableDeferred<ApiKeyTestResult>()
        val req = Request.Builder()
            .url(ENDPOINT)
            .addHeader("x-goog-api-key", apiKey)
            .build()
        val probeWs = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val setupObj = JSONObject()
                    .put("model", "models/$model")
                    .put(
                        "generationConfig",
                        JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                    )
                if (includeGoogleSearch) {
                    setupObj.put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject())))
                }
                val minimalSetup = JSONObject().put("setup", setupObj)
                webSocket.send(minimalSetup.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                checkProbeReply(webSocket, text, model, done)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                checkProbeReply(webSocket, bytes.utf8(), model, done)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                // Same OkHttp rule as the live session: a server-initiated close (e.g. 1011
                // "quota" when Google Search is used on a Free Tier key) only reaches onClosing.
                runCatching { webSocket.close(1000, "probe_close") }
                if (!done.isCompleted) {
                    done.complete(
                        ApiKeyTestResult(
                            false,
                            GeminiErrorFormatter.formatUserMessage(code, reason),
                            model,
                            errorCode = code
                        )
                    )
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!done.isCompleted) {
                    done.complete(
                        ApiKeyTestResult(
                            false,
                            GeminiErrorFormatter.formatUserMessage(code, reason),
                            model,
                            errorCode = code
                        )
                    )
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!done.isCompleted) {
                    val code = response?.code ?: 0
                    done.complete(
                        ApiKeyTestResult(
                            false,
                            GeminiErrorFormatter.formatUserMessage(code, t.message ?: response?.message),
                            model,
                            errorCode = code
                        )
                    )
                }
            }
        })
        val res = withTimeoutOrNull(9_000L) { done.await() }
            ?: ApiKeyTestResult(false, "หมดเวลารอตอบกลับจาก $model (9 วิ)", model)
        probeWs.close(1000, "probe_done")
        return res
    }

    private fun checkProbeReply(
        webSocket: WebSocket,
        raw: String,
        model: String,
        done: CompletableDeferred<ApiKeyTestResult>
    ) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (obj.has("setupComplete")) {
            if (!done.isCompleted) {
                done.complete(ApiKeyTestResult(true, "เชื่อมต่อ Gemini Live สำเร็จ ($model)", model))
            }
            webSocket.close(1000, "probe_ok")
        }
    }

    internal fun buildSetupFrame(model: String, settings: AppSettings, snapshot: CarSnapshot): JSONObject {
        val timeHm = SimpleDateFormat("HH:mm", Locale.US).format(Date())
        val toolsArr = JSONArray().apply {
            if (settings.webSearchEnabled && !searchDisabledForSession) {
                put(JSONObject().put("googleSearch", JSONObject()))
            }
            put(JSONObject().put("functionDeclarations", toolRegistry.geminiFunctionDeclarations()))
        }

        val setup = JSONObject()
            .put("model", "models/$model")
            .put(
                "generationConfig",
                JSONObject()
                    .put("responseModalities", JSONArray().put("AUDIO"))
                    .put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", policy.activeVoice.voiceName)
                            )
                        )
                    )
            )
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put(
                "contextWindowCompression",
                JSONObject()
                    .put("triggerTokens", CONTEXT_TRIGGER_TOKENS)
                    .put(
                        "slidingWindow",
                        JSONObject().put("targetTokens", CONTEXT_TARGET_TOKENS)
                    )
            )
            .put("tools", toolsArr)
            .put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            PromptBuilder.buildSystemInstruction(settings, snapshot, timeHm, memorySummaryProvider())
                        )
                    )
                )
            )

        policy.resumptionHandle?.let { handle ->
            setup.put("sessionResumption", JSONObject().put("handle", handle))
        } ?: setup.put("sessionResumption", JSONObject())

        return JSONObject().put("setup", setup)
    }

    internal fun handleServerJson(raw: String) {
        val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return

        // Gemini Live can push a fatal error frame just before closing the socket. Keep its
        // message so a later close/failure without a reason still yields the right user message.
        msg.optJSONObject("error")?.let { err ->
            val text = err.optString("message").ifBlank { err.optString("status") }
            if (text.isNotBlank()) lastServerError = text
        }

        if (msg.has("setupComplete")) {
            val waitedMs = rateLimitWaitedTotalMs
            rateLimitAttempt = 0
            rateLimitWaitedTotalMs = 0L
            retryScheduledAtMs = 0L
            lastSetupMs = if (connectStartMs > 0) System.currentTimeMillis() - connectStartMs else 0L
            _isConnected.value = true
            _activeModel.value = policy.currentModel()
            connectDeferred?.complete(true)
            if (waitedMs > 0L) _events.tryEmit(AgentEvent.RateLimitCleared(waitedMs))
            _events.tryEmit(AgentEvent.StateChanged(OrbState.IDLE))
            resetIdleTimer()
            return
        }

        msg.optJSONObject("sessionResumptionUpdate")?.let { upd ->
            val newHandle = upd.optString("newHandle", "")
            if (newHandle.isNotBlank()) {
                policy.updateResumptionHandle(newHandle)
                saveResumptionHandle(newHandle)
            }
        }

        msg.optJSONObject("toolCall")?.let { tc ->
            val calls = tc.optJSONArray("functionCalls") ?: return
            awaitingPostToolAudio = true
            _events.tryEmit(AgentEvent.StateChanged(OrbState.TOOL_RUNNING))
            scope.launch {
                val responses = JSONArray()
                for (i in 0 until calls.length()) {
                    val fc = calls.getJSONObject(i)
                    val id = fc.optString("id")
                    val name = fc.optString("name")
                    val argsObj = fc.optJSONObject("args") ?: JSONObject()
                    val argsMap = mutableMapOf<String, Any?>()
                    argsObj.keys().forEach { k -> argsMap[k] = argsObj.opt(k) }

                    val t0 = System.currentTimeMillis()
                    val result = toolRegistry.execute(name, argsMap, currentSettings())
                    lastToolName = name
                    lastToolMs = System.currentTimeMillis() - t0
                    _events.tryEmit(AgentEvent.ToolExecuted(name, result))

                    val respJson = JSONObject()
                        .put("ok", result.ok)
                        .put("summary", result.summary)
                        .put("verify", result.verdict.name.lowercase())
                    result.error?.let { respJson.put("error", it) }
                    result.data.forEach { (k, v) -> respJson.put(k, v) }

                    responses.put(
                        JSONObject()
                            .put("id", id)
                            .put("name", name)
                            .put("response", respJson)
                    )
                }
                ws?.send(
                    JSONObject().put(
                        "toolResponse",
                        JSONObject().put("functionResponses", responses)
                    ).toString()
                )
            }
            return
        }

        val sc = msg.optJSONObject("serverContent") ?: return

        val interrupted = sc.optBoolean("interrupted", false)
        if (interrupted) {
            policy.setSpeaking(false)
            awaitingPostToolAudio = false
            _events.tryEmit(AgentEvent.Interrupted)
        }

        sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { txt ->
            if (turnStartMs == 0L) turnStartMs = System.currentTimeMillis()
            _events.tryEmit(AgentEvent.UserTranscript(txt))
        }

        sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { txt ->
            _events.tryEmit(AgentEvent.Transcript(txt))
        }

        val parts = sc.optJSONObject("modelTurn")?.optJSONArray("parts")
        if (!interrupted && parts != null) {
            for (i in 0 until parts.length()) {
                val inline = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                val mime = inline.optString("mimeType", "")
                if (mime.contains("audio/pcm")) {
                    awaitingPostToolAudio = false
                    if (turnFirstAudioMs == 0L && turnStartMs > 0L) {
                        turnFirstAudioMs = (System.currentTimeMillis() - turnStartMs).coerceAtLeast(1L)
                    }
                    policy.setSpeaking(true)
                    _events.tryEmit(AgentEvent.StateChanged(OrbState.SPEAKING))
                    val pcm = Base64.decode(inline.optString("data"), Base64.DEFAULT)
                    _events.tryEmit(AgentEvent.AudioChunk(pcm))
                }
            }
        }

        if (sc.optBoolean("turnComplete", false)) {
            if (awaitingPostToolAudio) return
            diagnostics?.record(
                TurnMetric(
                    timestampMs = System.currentTimeMillis(),
                    model = policy.currentModel(),
                    voice = policy.activeVoice.voiceName,
                    setupMs = lastSetupMs,
                    ttfaMs = turnFirstAudioMs,
                    toolName = lastToolName,
                    toolMs = lastToolMs,
                    ok = true,
                    note = "live_turn"
                )
            )
            turnStartMs = 0L
            turnFirstAudioMs = 0L
            lastToolName = null
            lastToolMs = 0L

            val needsReconnectForVoice = policy.setSpeaking(false)
            _events.tryEmit(AgentEvent.TurnComplete)
            if (needsReconnectForVoice) {
                saveResumptionHandle(null)
                disconnect(clearResumption = true)
            } else {
                resetIdleTimer()
            }
        }
    }

    override fun sendAudioPcm16k(pcmBytes: ByteArray) {
        val socket = ws ?: return
        if (!_isConnected.value) return
        resetIdleTimer()
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val frame = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", b64)
            )
        )
        socket.send(frame.toString())
    }

    override fun endAudioTurn() {
        val socket = ws ?: return
        if (!_isConnected.value) return
        val frame = JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true))
        if (socket.send(frame.toString()) && !policy.isSpeaking && !awaitingPostToolAudio) {
            turnStartMs = System.currentTimeMillis()
            turnFirstAudioMs = 0L
            _events.tryEmit(AgentEvent.StateChanged(OrbState.THINKING))
        }
    }

    override suspend fun sendTextTurn(text: String) {
        val key = lastApiKey
        if (!_isConnected.value && !key.isNullOrBlank()) {
            connect(key, currentSettings(), currentSnapshot())
        }
        val socket = ws ?: return
        resetIdleTimer()
        turnStartMs = System.currentTimeMillis()
        turnFirstAudioMs = 0L
        _events.tryEmit(AgentEvent.StateChanged(OrbState.THINKING))
        val frame = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text)))
                    )
                )
                .put("turnComplete", true)
        )
        socket.send(frame.toString())
    }

    override fun onVoiceChanged(newVoice: VoiceOption) {
        val applyNow = policy.requestVoiceSwitch(newVoice)
        if (applyNow) {
            saveResumptionHandle(null)
            if (_isConnected.value) {
                disconnect(clearResumption = true)
            }
        }
    }

    override fun cancelCurrentOutput() {
        policy.setSpeaking(false)
        awaitingPostToolAudio = false
        _events.tryEmit(AgentEvent.StateChanged(OrbState.IDLE))
    }

    override fun disconnect(clearResumption: Boolean) {
        idleSleepJob?.cancel()
        // Ignore every callback from the socket we are about to close.
        socketGeneration++
        // A pending connect() must not keep waiting for a retry that is now cancelled.
        connectDeferred?.complete(false)
        if (clearResumption) {
            policy.updateResumptionHandle(null)
            saveResumptionHandle(null)
        }
        ws?.close(1000, "client_disconnect")
        ws = null
        _isConnected.value = false
    }

    private fun resetIdleTimer() {
        idleSleepJob?.cancel()
        val timeoutSec = currentSettings().autoSleepSec.coerceIn(AUTO_SLEEP_MIN_SEC, AUTO_SLEEP_MAX_SEC)
        idleSleepJob = scope.launch {
            delay(timeoutSec * 1000L)
            if (!policy.isSpeaking && _isConnected.value) {
                _events.tryEmit(AgentEvent.Info("Auto-Sleep หลังเงียบ ${timeoutSec}s (ประหยัดค่า API)"))
                disconnect(clearResumption = false)
            }
        }
    }

    companion object {
        const val AUTO_SLEEP_MIN_SEC = 20
        const val AUTO_SLEEP_MAX_SEC = 90
        const val CONTEXT_TRIGGER_TOKENS = 5000
        const val CONTEXT_TARGET_TOKENS = 2500
        /** One slice of "no setupComplete yet" before the connect timeout is reconsidered. */
        private const val CONNECT_SLICE_MS = 18_000L
        /** Absolute ceiling for connect() even across rate-limit retries. */
        private const val CONNECT_HARD_CAP_MS = 180_000L
        /** While still connecting, a longer wait is reported to the user instead of held. */
        private const val CONNECT_MAX_INLINE_WAIT_MS = 15_000L
        /** Slack on top of the wait before the reconnect is expected to have happened. */
        private const val RETRY_RECONNECT_SLACK_MS = 15_000L
        private const val ENDPOINT =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
    }
}
