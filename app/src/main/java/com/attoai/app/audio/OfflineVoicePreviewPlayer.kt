package com.attoai.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import com.attoai.app.core.VoiceOption

class OfflineVoicePreviewPlayer(private val context: Context) {

    private var player: MediaPlayer? = null

    fun play(voice: VoiceOption, onDone: () -> Unit = {}) {
        stop()
        val resId = context.resources.getIdentifier(voice.rawResName, "raw", context.packageName)
        if (resId == 0) {
            onDone()
            return
        }
        runCatching {
            val mp = MediaPlayer.create(context, resId) ?: run {
                onDone()
                return
            }
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setOnCompletionListener {
                stop()
                onDone()
            }
            player = mp
            mp.start()
        }.onFailure {
            stop()
            onDone()
        }
    }

    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
    }
}
