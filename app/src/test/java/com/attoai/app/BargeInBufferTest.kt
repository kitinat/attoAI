package com.attoai.app

import com.attoai.app.audio.BargeInBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BargeInBufferTest {
    @Test
    fun speakerEchoNeverReachesTheLiveStream() {
        val gate = BargeInBuffer()
        repeat(10) {
            assertTrue(gate.offer(byteArrayOf(it.toByte()), 1_800.0, 1_000L, 1_000.0, 0).isEmpty())
        }
    }

    @Test
    fun confirmedInterruptionSendsOnsetAndTriggerOnceInOrder() {
        val gate = BargeInBuffer()
        val speech = List(5) { byteArrayOf(it.toByte()) }
        speech.dropLast(1).forEach {
            assertTrue(gate.offer(it, 3_300.0, 1_000L, 2_000.0, 0).isEmpty())
        }
        assertEquals(speech, gate.offer(speech.last(), 3_300.0, 1_000L, 2_000.0, 0))
        assertTrue(gate.offer(speech.first(), 3_300.0, 1_000L, 2_000.0, 0).isEmpty())
    }

    @Test
    fun aQuietFrameDropsStaleCandidateAudioBeforeTheNextInterruption() {
        val gate = BargeInBuffer()
        repeat(4) {
            assertTrue(gate.offer(byteArrayOf(1), 3_300.0, 1_000L, 2_000.0, 0).isEmpty())
        }
        assertTrue(gate.offer(byteArrayOf(2), 1_800.0, 1_000L, 2_000.0, 0).isEmpty())
        assertTrue(gate.offer(byteArrayOf(3), 3_300.0, 1_000L, 2_000.0, 0).isEmpty())
    }
}
