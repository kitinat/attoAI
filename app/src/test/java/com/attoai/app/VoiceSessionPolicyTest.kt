package com.attoai.app

import com.attoai.app.agent.VoiceSessionPolicy
import com.attoai.app.core.VoiceOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSessionPolicyTest {

    @Test
    fun fallbackLadderStartsWithGemini38Live() {
        val policy = VoiceSessionPolicy()
        assertEquals("gemini-3.8-live", policy.currentModel())
        assertEquals("gemini-2.5-flash-native-audio-preview-12-2025", policy.advanceFallbackModel())
        assertNull(policy.advanceFallbackModel())
    }

    @Test
    fun voiceSwitchWhileIdleClearsResumptionImmediately() {
        val policy = VoiceSessionPolicy()
        policy.updateResumptionHandle("handle-abc")
        val reconnectNow = policy.requestVoiceSwitch(VoiceOption.LAOMEDEIA)
        assertTrue(reconnectNow)
        assertEquals(VoiceOption.LAOMEDEIA, policy.activeVoice)
        assertNull(policy.resumptionHandle)
    }

    @Test
    fun voiceSwitchMidSpeechDefersUntilUtteranceEnds() {
        val policy = VoiceSessionPolicy()
        policy.updateResumptionHandle("handle-xyz")
        policy.setSpeaking(true)

        // Switching during speech must NOT cut current sentence
        val reconnectNow = policy.requestVoiceSwitch(VoiceOption.ZEPHYR)
        assertFalse(reconnectNow)
        assertEquals(VoiceOption.LEDA, policy.activeVoice)
        assertEquals(VoiceOption.ZEPHYR, policy.pendingVoice)

        // Finishing utterance applies new voice and clears resumption handle
        val shouldReconnect = policy.setSpeaking(false)
        assertTrue(shouldReconnect)
        assertEquals(VoiceOption.ZEPHYR, policy.activeVoice)
        assertNull(policy.pendingVoice)
        assertNull(policy.resumptionHandle)
    }
}
