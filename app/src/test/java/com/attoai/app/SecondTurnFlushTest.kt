package com.attoai.app

import com.attoai.app.core.ConversationTimingPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondTurnFlushTest {

    @Test
    fun `emits audioStreamEnd when silence gate closes after streaming user speech`() {
        assertTrue(
            ConversationTimingPolicy.shouldEmitAudioStreamEnd(
                wasStreamingSpeech = true,
                willStreamCurrentChunk = false,
                playbackActive = false
            )
        )
    }

    @Test
    fun `does not emit audioStreamEnd while still streaming, already silent, or during AI playback`() {
        assertFalse(
            ConversationTimingPolicy.shouldEmitAudioStreamEnd(
                wasStreamingSpeech = true,
                willStreamCurrentChunk = true,
                playbackActive = false
            )
        )
        assertFalse(
            ConversationTimingPolicy.shouldEmitAudioStreamEnd(
                wasStreamingSpeech = false,
                willStreamCurrentChunk = false,
                playbackActive = false
            )
        )
        assertFalse(
            ConversationTimingPolicy.shouldEmitAudioStreamEnd(
                wasStreamingSpeech = true,
                willStreamCurrentChunk = false,
                playbackActive = true
            )
        )
    }

    @Test
    fun `soft voice between silence threshold and barge-in threshold still counts as voiced for hangover`() {
        assertTrue(ConversationTimingPolicy.isVoicedForStreaming(rms = 800.0))
        assertTrue(ConversationTimingPolicy.isVoicedForStreaming(rms = ConversationTimingPolicy.SILENCE_RMS_THRESHOLD.toDouble()))
        assertFalse(ConversationTimingPolicy.isVoicedForStreaming(rms = 599.0))
    }
}
