package com.attoai.app.agent

import com.attoai.app.core.VoiceOption

class VoiceSessionPolicy(
    val modelLadder: List<String> = DEFAULT_LADDER
) {
    private var ladderIndex: Int = 0
    var activeVoice: VoiceOption = VoiceOption.LEDA
        private set
    var pendingVoice: VoiceOption? = null
        private set
    var resumptionHandle: String? = null
        private set
    var isSpeaking: Boolean = false
        private set

    fun currentModel(): String = modelLadder[ladderIndex.coerceIn(0, modelLadder.lastIndex)]

    /** True when a lower-priority model is still available on the fallback ladder. */
    fun hasNextModel(): Boolean = ladderIndex + 1 < modelLadder.size

    fun advanceFallbackModel(): String? {
        if (ladderIndex + 1 < modelLadder.size) {
            ladderIndex += 1
            resumptionHandle = null
            return modelLadder[ladderIndex]
        }
        return null
    }

    fun resetLadder() {
        ladderIndex = 0
    }

    fun updateResumptionHandle(handle: String?) {
        resumptionHandle = handle
    }

    fun setSpeaking(speaking: Boolean): Boolean {
        isSpeaking = speaking
        if (!speaking && pendingVoice != null) {
            activeVoice = pendingVoice!!
            pendingVoice = null
            resumptionHandle = null
            return true
        }
        return false
    }

    fun requestVoiceSwitch(newVoice: VoiceOption): Boolean {
        if (newVoice == activeVoice && pendingVoice == null) return false
        if (isSpeaking) {
            pendingVoice = newVoice
            return false
        }
        activeVoice = newVoice
        pendingVoice = null
        resumptionHandle = null
        return true
    }

    companion object {
        val DEFAULT_LADDER = listOf(
            "gemini-3.8-live",
            "gemini-2.5-flash-native-audio-preview-12-2025"
        )
    }
}
