package com.attoai.app.core

/**
 * Turn-taking rules that make the live chat feel like a person instead of a walkie-talkie.
 *
 * Two problems this fixes on the client side (the server side is Gemini's own VAD):
 * * the mic used to be muted for the whole time the model spoke, so the user could never talk over
 *   it and the server never learned it had been interrupted;
 * * if a turn produced no answer, the UI sat in "thinking" forever.
 *
 * All arithmetic lives here so it is unit-tested without a device.
 */
object ConversationTimingPolicy {

    /** RMS (on 16-bit PCM) above which a chunk counts as the user actually speaking. */
    const val SPEECH_RMS_THRESHOLD = 1_400

    /** Consecutive loud chunks needed to cut the answer: 5 x 100 ms ≈ 500 ms of real speech. */
    const val BARGE_IN_CHUNKS = 5

    /**
     * Token saver: below this RMS a chunk is treated as silence (fan, road, breathing) and is not
     * streamed at all. Deliberately far below [SPEECH_RMS_THRESHOLD] so quiet speech still passes.
     */
    const val SILENCE_RMS_THRESHOLD = 600

    /** Keep streaming for this long after the last voiced chunk so word endings are never clipped. */
    const val VOICE_HANGOVER_MS = 800L

    /** After playback stops, keep swallowing mic input briefly so the speaker tail is not echoed. */
    const val PLAYBACK_TAIL_MUTE_MS = 250L

    /** Never keep the mic muted longer than this — a stuck flag is exactly the "asked, no answer" bug. */
    const val MAX_MUTE_MS = 600L

    /** How long we wait for the first sign of an answer before telling the user to try again. */
    const val RESPONSE_TIMEOUT_MS = 8_000L

    const val BARGE_IN_BANNER = "ตัดคำตอบแล้ว — พูดต่อได้เลย"
    const val NO_ANSWER_BANNER = "ไม่ได้ยินคำตอบ — พูดอีกครั้งได้เลย"

    /** Root-mean-square of little-endian PCM16 samples. */
    fun rmsOfPcm16(pcm: ByteArray, length: Int = pcm.size): Double {
        val usable = (minOf(length, pcm.size) / 2) * 2
        if (usable <= 0) return 0.0
        var sum = 0.0
        var i = 0
        while (i < usable) {
            val lo = pcm[i].toInt() and 0xFF
            val hi = pcm[i + 1].toInt()
            val sample = (hi shl 8) or lo
            sum += sample.toDouble() * sample.toDouble()
            i += 2
        }
        return kotlin.math.sqrt(sum / (usable / 2).toDouble())
    }

    /**
     * Echo guard, three layers. On the real car the speaker's own voice leaks into the mic (AEC is
     * only partly effective), which used to cut answers mid-word:
     *  1. a single loud chunk is never enough — [BARGE_IN_CHUNKS] consecutive chunks (~500 ms);
     *  2. nothing in the first [BARGE_IN_GRACE_MS] after playback starts (that is always echo);
     *  3. the bar sits at max([BARGE_IN_BASE_RMS], playing level x [PEAK_MULTIPLIER]), so the driver
     *     must be clearly louder than the assistant.
     */
    const val BARGE_IN_BASE_RMS = 2_200

    const val BARGE_IN_GRACE_MS = 400L

    /** The driver must be this much louder than the loudest audio we are currently playing. */
    const val PEAK_MULTIPLIER = 1.6

    /** Two false cuts inside [REPEAT_WINDOW_MS] means the mic is picking up echo: raise the bar. */
    const val REPEAT_WINDOW_MS = 10_000L
    const val REPEAT_LIMIT = 2
    const val ESCALATION_STEP = 0.25
    const val MAX_ESCALATION = 4

    /** Effective bar while the answer is playing. */
    fun bargeInThreshold(playbackPeakRms: Double, escalations: Int): Double {
        val base = maxOf(BARGE_IN_BASE_RMS.toDouble(), playbackPeakRms * PEAK_MULTIPLIER)
        val step = escalations.coerceIn(0, MAX_ESCALATION)
        return base * (1.0 + ESCALATION_STEP * step)
    }

    /**
     * True when the while-speaking mic input should cut the answer right now.
     * Every guard is applied here so the mic loop stays a thin shell.
     */
    fun shouldBargeIn(
        playbackActive: Boolean,
        rms: Double,
        consecutiveSpeechChunks: Int,
        msSincePlaybackStart: Long = Long.MAX_VALUE,
        playbackPeakRms: Double = 0.0,
        escalations: Int = 0,
        requiredChunks: Int = BARGE_IN_CHUNKS
    ): Boolean {
        if (!playbackActive) return false
        if (msSincePlaybackStart in 0 until BARGE_IN_GRACE_MS) return false
        if (consecutiveSpeechChunks < requiredChunks) return false
        return rms >= bargeInThreshold(playbackPeakRms, escalations)
    }

    /** How much to raise the bar after [RepeatLimit] false cuts inside the repeat window. */
    fun escalationsFor(recentCuts: Int): Int =
        if (recentCuts <= REPEAT_LIMIT) 0 else (recentCuts - REPEAT_LIMIT).coerceAtMost(MAX_ESCALATION)

    /** Streak bookkeeping: a loud chunk extends it, a quiet one resets it. */
    fun nextSpeechStreak(current: Int, rms: Double, threshold: Double = SPEECH_RMS_THRESHOLD.toDouble()): Int =
        if (rms >= threshold) current + 1 else 0

    /**
     * Token-saving gate: while our own answer is playing we only send speech (barge-in), and while
     * idle we send nothing until the driver actually says something. Sending silence to Gemini Live
     * is billed like any other audio input, so this is the single cheapest way to cut token usage.
     */
    fun shouldStreamChunk(
        playbackActive: Boolean,
        rms: Double,
        speechStreak: Int,
        msSinceLastSpeech: Long,
        silenceThreshold: Double = SILENCE_RMS_THRESHOLD.toDouble(),
        hangoverMs: Long = VOICE_HANGOVER_MS
    ): Boolean = when {
        playbackActive -> false
        speechStreak > 0 -> true
        msSinceLastSpeech in 0..hangoverMs -> true
        else -> rms >= silenceThreshold
    }

    /** True when a chunk is loud enough to extend the client-side speech hangover while listening. */
    fun isVoicedForStreaming(
        rms: Double,
        silenceThreshold: Double = SILENCE_RMS_THRESHOLD.toDouble()
    ): Boolean = rms >= silenceThreshold

    /**
     * Gemini Live API requires `realtimeInput.audioStreamEnd = true` whenever client-side silence
     * gating pauses an active audio stream; otherwise server VAD holds the turn open waiting for
     * more frames and subsequent questions hang.
     */
    fun shouldEmitAudioStreamEnd(
        wasStreamingSpeech: Boolean,
        willStreamCurrentChunk: Boolean,
        playbackActive: Boolean
    ): Boolean = wasStreamingSpeech && !willStreamCurrentChunk && !playbackActive

    /** True when a turn has produced neither audio nor turnComplete for too long. */
    fun isResponseOverdue(turnStartMs: Long, nowMs: Long, timeoutMs: Long = RESPONSE_TIMEOUT_MS): Boolean {
        if (turnStartMs <= 0L) return false
        return nowMs - turnStartMs >= timeoutMs
    }

    /** Defensive: a mute that has outlived its usefulness must never silence the microphone. */
    fun shouldForceUnmute(mutedSinceMs: Long, nowMs: Long, maxMuteMs: Long = MAX_MUTE_MS): Boolean {
        if (mutedSinceMs <= 0L) return false
        return nowMs - mutedSinceMs >= maxMuteMs
    }
}
