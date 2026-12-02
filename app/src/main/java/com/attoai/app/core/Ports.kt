package com.attoai.app.core

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface CarPort {
    val snapshot: StateFlow<CarSnapshot>

    suspend fun refresh(): CarSnapshot
    suspend fun getVehicleInfo(): ToolResult
    suspend fun setAcPower(on: Boolean): ToolResult
    suspend fun setAcTemp(celsius: Int): ToolResult
    suspend fun setAcFan(level: Int): ToolResult
    suspend fun setAcAuto(on: Boolean): ToolResult
    suspend fun setAcMaxCool(on: Boolean): ToolResult
    suspend fun setAcRecirculation(on: Boolean): ToolResult
    suspend fun setAcSync(on: Boolean): ToolResult
    suspend fun setAcOutlet(mode: String): ToolResult
    suspend fun setDefrost(target: String, on: Boolean): ToolResult
    suspend fun setWindows(action: String): ToolResult
    suspend fun setSunroof(action: String): ToolResult
    suspend fun setSeatHeat(seat: String, level: Int): ToolResult
    suspend fun setSeatVent(seat: String, level: Int): ToolResult
    suspend fun setSeatMemory(slot: Int): ToolResult
    suspend fun setTailgate(open: Boolean): ToolResult
    suspend fun setAmbientLight(on: Boolean, color: String? = null): ToolResult
    suspend fun setCabinLight(on: Boolean): ToolResult
    suspend fun setWirelessCharger(on: Boolean): ToolResult
    suspend fun setScreenBrightness(percent: Int): ToolResult
    suspend fun setHud(on: Boolean): ToolResult
    suspend fun setCarSetting(name: String, value: String): ToolResult

    /**
     * Opens BYD's own HVAC screen (fixed allowlisted component on the bridge side) so the user can
     * control the AC when the car refuses our permission. Default: not supported.
     */
    suspend fun openAcScreen(): ToolResult =
        ToolResult(false, "ช่องทางนี้ยังไม่รองรับการเปิดหน้าแอร์ BYD", error = "not_supported", errorKind = CarErrorKind.NOT_SUPPORTED)
}

interface AgentPort {
    val events: Flow<AgentEvent>
    val activeModel: StateFlow<String>
    val isConnected: StateFlow<Boolean>

    suspend fun connect(apiKey: String, settings: AppSettings, snapshot: CarSnapshot)
    fun sendAudioPcm16k(pcmBytes: ByteArray)
    fun endAudioTurn()
    suspend fun sendTextTurn(text: String)
    fun onVoiceChanged(newVoice: VoiceOption)
    fun cancelCurrentOutput()
    fun disconnect(clearResumption: Boolean = false)
}

interface WakeWordPort {
    val isEngineAvailable: Boolean
    val statusNote: String
    fun setEnabled(enabled: Boolean, onWakeDetected: () -> Unit)
}

class OfflineWakeWordStub : WakeWordPort {
    override val isEngineAvailable: Boolean = false
    override val statusNote: String = "พร้อมเชื่อม Sherpa-ONNX KWS เมื่อนำไฟล์โมเดลออฟไลน์ \"Hey AI\" เข้าโปรเจกต์ (ตอนนี้ใช้แตะ Orb / ปุ่มไมค์พวงมาลัย 515)"
    override fun setEnabled(enabled: Boolean, onWakeDetected: () -> Unit) {
        // No-op until offline KWS binary model is bundled in E3.
    }
}
