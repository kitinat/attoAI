package com.attoai.app

import com.attoai.app.core.ConversationTimingPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Live chat turn-taking: the driver must be able to talk over the answer (barge-in) and a turn that
 * never answers must not leave the orb spinning forever.
 */
class ConversationTimingPolicyTest {

    /** 100 ms of constant-amplitude PCM16 at [amplitude] (RMS of a constant signal = |amplitude|). */
    private fun pcm(amplitude: Int, samples: Int = 1600): ByteArray {
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            out[i * 2] = (amplitude and 0xFF).toByte()
            out[i * 2 + 1] = ((amplitude shr 8) and 0xFF).toByte()
        }
        return out
    }

    // --- level detection ------------------------------------------------------------------

    @Test
    fun rmsMeasuresTheActualSignalAndIgnoresThePaddingByte() {
        assertEquals(0.0, ConversationTimingPolicy.rmsOfPcm16(ByteArray(0)), 1e-9)
        assertEquals(1000.0, ConversationTimingPolicy.rmsOfPcm16(pcm(1000)), 1e-6)
        // Only the first `length` bytes are measured (a short final read must not read past it).
        assertEquals(500.0, ConversationTimingPolicy.rmsOfPcm16(pcm(500, samples = 40), 40 * 2), 1e-6)
    }

    // --- barge-in with echo guard ------------------------------------------------------------

    @Test
    fun bargeInNeedsHalfASecondOfClearlyLouderSpeech() {
        // Four loud chunks are not enough (echo bursts are short).
        assertFalse(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 5_000.0, consecutiveSpeechChunks = 4,
                msSincePlaybackStart = 1_000L, playbackPeakRms = 1_200.0
            )
        )
        // Five consecutive chunks while the model speaks = a real interruption.
        assertTrue(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 5_000.0, consecutiveSpeechChunks = 5,
                msSincePlaybackStart = 1_000L, playbackPeakRms = 1_200.0
            )
        )
        assertEquals(5, ConversationTimingPolicy.BARGE_IN_CHUNKS)
    }

    @Test
    fun nothingCutsTheAnswerDuringTheFirst400msOfPlayback() {
        // Speaker onset is pure echo: never a barge-in, however loud.
        assertFalse(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 9_000.0, consecutiveSpeechChunks = 9,
                msSincePlaybackStart = 0L, playbackPeakRms = 500.0
            )
        )
        assertFalse(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 9_000.0, consecutiveSpeechChunks = 9,
                msSincePlaybackStart = 399L, playbackPeakRms = 500.0
            )
        )
        assertTrue(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 9_000.0, consecutiveSpeechChunks = 9,
                msSincePlaybackStart = 400L, playbackPeakRms = 500.0
            )
        )
        assertEquals(400L, ConversationTimingPolicy.BARGE_IN_GRACE_MS)
    }

    @Test
    fun theBarScalesWithHowLoudOurOwnVoiceIs() {
        // Quiet answer: the fixed 2,200 floor applies.
        assertEquals(2_200.0, ConversationTimingPolicy.bargeInThreshold(playbackPeakRms = 900.0, escalations = 0), 0.01)
        // Loud answer (peak 2,000): the driver must exceed 3,200 to be believed.
        assertEquals(3_200.0, ConversationTimingPolicy.bargeInThreshold(playbackPeakRms = 2_000.0, escalations = 0), 0.01)
        // 2,400 (just over the old fixed bar) is NOT enough against a 2,000-level answer.
        assertFalse(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 2_400.0, consecutiveSpeechChunks = 9,
                msSincePlaybackStart = 2_000L, playbackPeakRms = 2_000.0
            )
        )
        assertTrue(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 3_300.0, consecutiveSpeechChunks = 9,
                msSincePlaybackStart = 2_000L, playbackPeakRms = 2_000.0
            )
        )
    }

    @Test
    fun repeatedFalseCutsRaiseTheBarThenStopEscalating() {
        assertEquals(0, ConversationTimingPolicy.escalationsFor(0))
        assertEquals(0, ConversationTimingPolicy.escalationsFor(ConversationTimingPolicy.REPEAT_LIMIT))
        assertEquals(1, ConversationTimingPolicy.escalationsFor(3))
        assertEquals(2, ConversationTimingPolicy.escalationsFor(4))
        assertEquals(ConversationTimingPolicy.MAX_ESCALATION, ConversationTimingPolicy.escalationsFor(50))

        val base = ConversationTimingPolicy.bargeInThreshold(playbackPeakRms = 1_000.0, escalations = 0)
        val raised = ConversationTimingPolicy.bargeInThreshold(playbackPeakRms = 1_000.0, escalations = 2)
        assertTrue("escalation must raise the bar, not lower it", raised > base)

        // With 2 escalations, speech that would normally cut in is ignored.
        assertFalse(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true, rms = 2_400.0, consecutiveSpeechChunks = 9,
                msSincePlaybackStart = 2_000L, playbackPeakRms = 1_000.0, escalations = 2
            )
        )
    }

    @Test
    fun speakingWhileNothingPlaysIsJustTalkingAndQuietChunksResetTheStreak() {
        assertFalse(
            ConversationTimingPolicy.shouldBargeIn(
                playbackActive = false, rms = 9_000.0, consecutiveSpeechChunks = 50
            )
        )
        var streak = ConversationTimingPolicy.nextSpeechStreak(0, 3_000.0)
        assertEquals(1, streak)
        streak = ConversationTimingPolicy.nextSpeechStreak(streak, 200.0) // echo only
        assertEquals(0, streak)
    }

    // --- no-answer watchdog ----------------------------------------------------------------

    @Test
    fun aTurnWithNoReplyIsReportedAfterTheTimeout() {
        val started = 10_000L
        assertFalse(ConversationTimingPolicy.isResponseOverdue(started, started + 2_000L))
        assertFalse(ConversationTimingPolicy.isResponseOverdue(started, started + 7_999L))
        assertTrue(ConversationTimingPolicy.isResponseOverdue(started, started + 8_000L))
        // No turn in flight → never "overdue".
        assertFalse(ConversationTimingPolicy.isResponseOverdue(0L, 999_999L))
        assertEquals(8_000L, ConversationTimingPolicy.RESPONSE_TIMEOUT_MS)
        assertTrue(ConversationTimingPolicy.NO_ANSWER_BANNER.contains("พูดอีกครั้ง"))
    }

    // --- mic safety -----------------------------------------------------------------------

    @Test
    fun aStuckMuteFlagIsForcedOffSoTheMicNeverGoesSilentForever() {
        val mutedAt = 5_000L
        assertFalse(ConversationTimingPolicy.shouldForceUnmute(mutedAt, mutedAt + 100L))
        assertTrue(ConversationTimingPolicy.shouldForceUnmute(mutedAt, mutedAt + ConversationTimingPolicy.MAX_MUTE_MS))
        assertFalse(ConversationTimingPolicy.shouldForceUnmute(0L, 10_000_000L))

        // The tail mute after playback is short enough to feel instant, long enough to hide the echo.
        assertTrue(ConversationTimingPolicy.PLAYBACK_TAIL_MUTE_MS in 100L..400L)
        assertTrue(ConversationTimingPolicy.MAX_MUTE_MS > ConversationTimingPolicy.PLAYBACK_TAIL_MUTE_MS)
    }

    // --- token saving (silence gating) -----------------------------------------------------

    @Test
    fun silenceBetweenTurnsIsNotStreamedSoNoAudioTokensAreBilledForIt() {
        // Nothing said yet, only fan noise → do not send.
        assertFalse(
            ConversationTimingPolicy.shouldStreamChunk(
                playbackActive = false, rms = 120.0, speechStreak = 0, msSinceLastSpeech = Long.MAX_VALUE
            )
        )
        // Speaking right now → send.
        assertTrue(
            ConversationTimingPolicy.shouldStreamChunk(
                playbackActive = false, rms = 2_500.0, speechStreak = 3, msSinceLastSpeech = 0L
            )
        )
        // Just stopped talking: the 800 ms hangover keeps the word ending intact.
        assertTrue(
            ConversationTimingPolicy.shouldStreamChunk(
                playbackActive = false, rms = 200.0, speechStreak = 0, msSinceLastSpeech = 500L
            )
        )
        // Hangover over → back to not sending.
        assertFalse(
            ConversationTimingPolicy.shouldStreamChunk(
                playbackActive = false, rms = 200.0, speechStreak = 0, msSinceLastSpeech = 1_500L
            )
        )
    }

    @Test
    fun quietSpeechStillGetsThroughWhenPlaybackIsIdle() {
        // A soft-spoken driver above the silence floor is still streamed.
        assertTrue(
            ConversationTimingPolicy.shouldStreamChunk(
                playbackActive = false, rms = 800.0, speechStreak = 0, msSinceLastSpeech = Long.MAX_VALUE
            )
        )
        // The ordinary mic stream is closed during playback. Only confirmed barge-in can reopen it.
        assertFalse(
            ConversationTimingPolicy.shouldStreamChunk(
                playbackActive = true, rms = 800.0, speechStreak = 4, msSinceLastSpeech = 0L
            )
        )
        assertFalse(
            ConversationTimingPolicy.shouldStreamChunk(
                playbackActive = true, rms = 2_000.0, speechStreak = 4, msSinceLastSpeech = 0L
            )
        )
        assertTrue(ConversationTimingPolicy.SILENCE_RMS_THRESHOLD < ConversationTimingPolicy.SPEECH_RMS_THRESHOLD)
    }

    @Test
    fun theSavedPercentageIsWhatTheUserActuallySees() {
        val mostlySilence = com.attoai.app.audio.AudioPipeline.StreamStats(streamed = 300, droppedSilence = 700)
        assertEquals(1_000L, mostlySilence.total)
        assertEquals(70, mostlySilence.savedPercent)
        val nothing = com.attoai.app.audio.AudioPipeline.StreamStats(0, 0)
        assertEquals(0, nothing.savedPercent)
    }
}
