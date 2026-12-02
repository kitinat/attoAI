package com.attoai.app.audio

import com.attoai.app.core.ConversationTimingPolicy

/** Holds only consecutive, above-threshold mic frames until an interruption is confirmed. */
internal class BargeInBuffer {
    private val frames = ArrayDeque<ByteArray>()

    fun offer(
        pcm: ByteArray,
        rms: Double,
        playbackAgeMs: Long,
        playbackPeakRms: Double,
        escalations: Int
    ): List<ByteArray> {
        if (rms < ConversationTimingPolicy.bargeInThreshold(playbackPeakRms, escalations)) {
            clear()
            return emptyList()
        }
        frames.addLast(pcm)
        if (frames.size > ConversationTimingPolicy.BARGE_IN_CHUNKS) frames.removeFirst()
        if (!ConversationTimingPolicy.shouldBargeIn(
                playbackActive = true,
                rms = rms,
                consecutiveSpeechChunks = frames.size,
                msSincePlaybackStart = playbackAgeMs,
                playbackPeakRms = playbackPeakRms,
                escalations = escalations
            )
        ) return emptyList()
        return frames.toList().also { clear() }
    }

    fun clear() = frames.clear()
}
