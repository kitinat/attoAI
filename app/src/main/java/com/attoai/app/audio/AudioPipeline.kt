package com.attoai.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import android.os.SystemClock
import android.util.Log
import com.attoai.app.core.ConversationTimingPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class AudioPipeline(private val context: Context) {
    private sealed interface Playback {
        data class Chunk(val turn: Long, val pcm: ByteArray, val duck: Boolean) : Playback
        data class End(val turn: Long, val onDrained: () -> Unit) : Playback
        data class Reset(val release: Boolean) : Playback
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val queue = Channel<Playback>(Channel.UNLIMITED)
    @Volatile private var recordJob: Job? = null
    @Volatile private var playbackTurn = 0L
    @Volatile var isPlaying = false
        private set
    @Volatile private var playbackPeakRms = 0.0
    @Volatile private var playbackStartMs = 0L
    @Volatile private var tailMuteUntilMs = 0L
    @Volatile private var streamedChunks = 0L
    @Volatile private var droppedSilenceChunks = 0L

    // Only the playback worker touches the track, frame count, or audio routing.
    private var audioTrack: AudioTrack? = null
    private var writtenFrames = 0L
    private var focusRequest: AudioFocusRequest? = null
    private var previousAudioMode: Int? = null

    init {
        scope.launch {
            for (command in queue) {
                when (command) {
                    is Playback.Chunk -> runCatching { writeAudio(command) }.onFailure {
                        Log.w("AttoAudio", "Could not play audio", it)
                        resetTrack(release = true)
                    }
                    is Playback.End -> {
                        runCatching { drain(command.turn) }.onFailure {
                            Log.w("AttoAudio", "Could not drain audio", it)
                            resetTrack(release = true)
                        }
                        complete(command)
                    }
                    is Playback.Reset -> resetTrack(command.release)
                }
            }
        }
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun startContinuousMic(
        onPcmChunk: (ByteArray) -> Unit,
        onError: (String) -> Unit,
        onBargeIn: () -> Unit,
        onAudioStreamEnd: () -> Unit
    ) {
        if (!hasMicPermission()) {
            onError("ยังไม่ได้อนุญาตไมโครโฟน กรุณากดอนุญาตก่อนนะคะ")
            return
        }
        stopListening()
        streamedChunks = 0L
        droppedSilenceChunks = 0L
        recordJob = scope.launch {
            val sampleRate = 16000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(6400)

            val recorder = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull()

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                onError("เปิดไมโครโฟนไม่ได้")
                return@launch
            }

            val aec = if (AcousticEchoCanceler.isAvailable()) {
                runCatching { AcousticEchoCanceler.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
            } else null
            val ns = if (NoiseSuppressor.isAvailable()) {
                runCatching { NoiseSuppressor.create(recorder.audioSessionId)?.apply { enabled = true } }.getOrNull()
            } else null

            val buf = ByteArray(3200) // 100 ms at 16 kHz, PCM16 mono.
            val bargeIn = BargeInBuffer()
            val recentCuts = ArrayDeque<Long>()
            var candidateTurn = -1L
            var lastSpeechAt = 0L
            var streaming = false
            var interrupting = false
            try {
                recorder.startRecording()
                while (isActive) {
                    val read = recorder.read(buf, 0, buf.size)
                    if (!isActive) break
                    if (read < 0) {
                        onError("อ่านเสียงจากไมโครโฟนไม่ได้")
                        break
                    }
                    if (read == 0) continue
                    val rms = ConversationTimingPolicy.rmsOfPcm16(buf, read)
                    val now = SystemClock.elapsedRealtime()
                    val turn = playbackTurn
                    if (isPlaying) {
                        if (candidateTurn != turn) {
                            bargeIn.clear()
                            candidateTurn = turn
                            streaming = false
                            interrupting = false
                            lastSpeechAt = 0L
                        }
                        while (recentCuts.isNotEmpty() &&
                            now - recentCuts.first() > ConversationTimingPolicy.REPEAT_WINDOW_MS
                        ) recentCuts.removeFirst()
                        val buffered = bargeIn.offer(
                            buf.copyOf(read), rms, now - playbackStartMs, playbackPeakRms,
                            ConversationTimingPolicy.escalationsFor(recentCuts.size)
                        )
                        if (buffered.isEmpty() || !interruptPlayback(turn, onBargeIn)) {
                            droppedSilenceChunks++
                            continue
                        }
                        recentCuts.addLast(now)
                        Log.i("AttoEcho", "Barge-in confirmed, frames=${buffered.size}, rms=${rms.toInt()}")
                        streaming = true
                        interrupting = true
                        lastSpeechAt = now
                        streamedChunks += buffered.size
                        droppedSilenceChunks -= (buffered.size - 1).toLong()
                        buffered.forEach(onPcmChunk)
                        continue
                    }

                    bargeIn.clear()
                    candidateTurn = -1L
                    if (!interrupting && now < tailMuteUntilMs) {
                        droppedSilenceChunks++
                        continue
                    }
                    if (ConversationTimingPolicy.isVoicedForStreaming(rms)) lastSpeechAt = now
                    val speechAge = if (lastSpeechAt == 0L) Long.MAX_VALUE else now - lastSpeechAt
                    val shouldStream = ConversationTimingPolicy.shouldStreamChunk(
                        playbackActive = false, rms = rms, speechStreak = 0, msSinceLastSpeech = speechAge
                    )
                    if (shouldStream) {
                        streaming = true
                        streamedChunks++
                        onPcmChunk(buf.copyOf(read))
                    } else {
                        if (ConversationTimingPolicy.shouldEmitAudioStreamEnd(streaming, shouldStream, false)) {
                            streaming = false
                            interrupting = false
                            onAudioStreamEnd()
                        }
                        droppedSilenceChunks++
                    }
                }
            } catch (error: IllegalStateException) {
                if (isActive) onError("เริ่มรับเสียงจากไมโครโฟนไม่ได้")
            } finally {
                runCatching { recorder.stop() }
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { recorder.release() }
            }
        }
    }

    fun stopListening() {
        recordJob?.cancel()
        recordJob = null
    }

    fun streamStats(): StreamStats = StreamStats(
        streamed = streamedChunks,
        droppedSilence = droppedSilenceChunks
    )

    data class StreamStats(val streamed: Long, val droppedSilence: Long) {
        val total: Long get() = streamed + droppedSilence
        val savedPercent: Int
            get() = if (total <= 0L) 0 else ((droppedSilence * 100L) / total).toInt()
    }

    @Synchronized
    fun playPcm24k(pcm: ByteArray, duckMusic: Boolean, accept: () -> Boolean) {
        if (pcm.isEmpty() || !accept()) return
        if (!isPlaying) {
            playbackTurn++
            playbackStartMs = SystemClock.elapsedRealtime()
            playbackPeakRms = 0.0
        }
        playbackPeakRms = maxOf(playbackPeakRms * 0.9, ConversationTimingPolicy.rmsOfPcm16(pcm))
        isPlaying = true
        queue.trySend(Playback.Chunk(playbackTurn, pcm, duckMusic))
    }

    @Synchronized
    fun finishPlayback(onDrained: () -> Unit) {
        if (isPlaying) queue.trySend(Playback.End(playbackTurn, onDrained))
        else onDrained()
    }

    @Synchronized
    private fun interruptPlayback(turn: Long, onBargeIn: () -> Unit): Boolean {
        if (!isPlaying || playbackTurn != turn) return false
        onBargeIn()
        stopPlayback()
        return true
    }

    @Synchronized
    fun stopPlayback(release: Boolean = false) {
        if (!isPlaying && !release) return
        playbackTurn++
        closePlaybackGate()
        queue.trySend(Playback.Reset(release))
    }

    fun releasePlayback() = stopPlayback(release = true)

    private fun closePlaybackGate() {
        tailMuteUntilMs = SystemClock.elapsedRealtime() + ConversationTimingPolicy.PLAYBACK_TAIL_MUTE_MS
        isPlaying = false
    }

    private suspend fun writeAudio(chunk: Playback.Chunk) {
        if (chunk.turn != playbackTurn) return
        val track = audioTrack ?: openTrack()
        if (chunk.duck && focusRequest == null) requestDuckFocus()
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) track.play()
        var offset = 0
        var lastProgress = SystemClock.elapsedRealtime()
        while (offset < chunk.pcm.size && chunk.turn == playbackTurn) {
            val count = track.write(chunk.pcm, offset, chunk.pcm.size - offset, AudioTrack.WRITE_NON_BLOCKING)
            check(count >= 0) { "AudioTrack returned $count" }
            if (count == 0) {
                check(SystemClock.elapsedRealtime() - lastProgress < STALL_TIMEOUT_MS) { "AudioTrack write stalled" }
                delay(POLL_MS)
            } else {
                offset += count
                writtenFrames += count / 2
                lastProgress = SystemClock.elapsedRealtime()
            }
        }
    }

    private fun openTrack(): AudioTrack {
        if (previousAudioMode == null) {
            val previous = audioManager.mode
            runCatching { audioManager.mode = AudioManager.MODE_IN_COMMUNICATION }
                .onSuccess { previousAudioMode = previous }
        }
        val minBuffer = AudioTrack.getMinBufferSize(24_000, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(9_600)
        return AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            .setAudioFormat(AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(24_000)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build())
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minBuffer * 2)
            .build()
            .also { audioTrack = it }
    }

    private suspend fun drain(turn: Long) {
        val track = audioTrack ?: return
        var previousHead = -1L
        var lastProgress = SystemClock.elapsedRealtime()
        while (turn == playbackTurn) {
            val head = track.playbackHeadPosition.toLong() and 0xFFFF_FFFFL
            if (head >= writtenFrames) return
            if (head != previousHead) {
                previousHead = head
                lastProgress = SystemClock.elapsedRealtime()
            }
            check(SystemClock.elapsedRealtime() - lastProgress < STALL_TIMEOUT_MS) { "AudioTrack drain stalled" }
            delay(POLL_MS)
        }
    }

    private fun complete(end: Playback.End) {
        synchronized(this) {
            if (end.turn != playbackTurn) return
            closePlaybackGate()
        }
        end.onDrained()
    }

    private fun resetTrack(release: Boolean) {
        audioTrack?.let { track ->
            runCatching { track.pause() }
            runCatching { track.flush() }
            if (release) runCatching { track.release() }
        }
        writtenFrames = 0L
        if (release) {
            audioTrack = null
            runCatching { abandonFocus() }
            previousAudioMode?.let { previous -> runCatching { audioManager.mode = previous } }
            previousAudioMode = null
        }
    }

    private companion object {
        const val POLL_MS = 10L
        const val STALL_TIMEOUT_MS = 3_000L
    }

    private fun requestDuckFocus() {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .build()
        focusRequest = req
        audioManager.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
}
