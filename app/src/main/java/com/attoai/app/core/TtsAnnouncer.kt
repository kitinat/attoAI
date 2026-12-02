package com.attoai.app.core

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * Thai speech for status announcements (currently the rate-limit notice).
 *
 * Framework TextToSpeech only — no dependency. Everything is best effort: a device without a Thai
 * voice, a failed engine init or a rejected utterance only logs and returns false, so the banner
 * and the orb keep working and nothing crashes.
 */
class TtsAnnouncer(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null

    @Volatile private var ready = false
    @Volatile private var thaiAvailable = false
    @Volatile private var lastSpokeAtMs: Long? = null

    /** Text that arrived while the engine was still initialising; spoken as soon as it is ready. */
    @Volatile private var pendingText: String? = null

    /** Start the engine early so the first warning can be spoken without a delay. */
    fun warmUp() {
        if (tts != null) return
        runCatching {
            tts = TextToSpeech(appContext) { status ->
                val engine = tts
                if (status != TextToSpeech.SUCCESS || engine == null) {
                    ready = false
                    Log.w(TAG, "TTS ไม่พร้อม: engine init failed (status=$status) — จะแสดงบนจออย่างเดียว")
                    return@TextToSpeech
                }
                val lang = engine.setLanguage(Locale("th", "TH"))
                thaiAvailable = lang != TextToSpeech.LANG_MISSING_DATA && lang != TextToSpeech.LANG_NOT_SUPPORTED
                ready = true
                Log.i(
                    TAG,
                    if (thaiAvailable) "TTS พร้อม: พบเสียงภาษาไทย" else "TTS พร้อมแต่ไม่มีเสียงไทย (lang=$lang) — จะไม่พูด"
                )
                // Speak the announcement that was requested during engine start-up.
                pendingText?.let { text ->
                    pendingText = null
                    if (thaiAvailable) speakNow(engine, text)
                }
            }
        }.onFailure {
            ready = false
            Log.w(TAG, "TTS ใช้งานไม่ได้: ${it.message}")
        }
    }

    /** True when the engine finished initialising and a Thai voice is installed. */
    fun isReady(): Boolean = ready && thaiAvailable

    /**
     * Speaks [text] once, throttled by [RateLimitNotice.REPEAT_THROTTLE_MS].
     * Returns true only when the utterance was actually queued.
     */
    fun announce(
        text: String,
        nowMs: Long = System.currentTimeMillis(),
        respectThrottle: Boolean = true
    ): Boolean {
        warmUp()
        val engine = tts
        if (engine == null || !isReady()) {
            // Cold start: keep the line and say it the moment the engine reports ready.
            pendingText = text
            Log.i(TAG, "TTS ยังไม่พร้อม — เก็บข้อความไว้พูดเมื่อพร้อม: $text")
            return false
        }
        if (respectThrottle && !RateLimitNotice.shouldAnnounce(lastSpokeAtMs, nowMs)) {
            Log.i(TAG, "ข้ามการพูด (throttle 30 วิ): $text")
            return false
        }
        return speakNow(engine, text, nowMs)
    }

    private fun speakNow(engine: TextToSpeech, text: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val result = runCatching {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
        }.getOrDefault(TextToSpeech.ERROR)
        if (result != TextToSpeech.SUCCESS) {
            Log.w(TAG, "พูดไม่สำเร็จ (code=$result): $text")
            return false
        }
        lastSpokeAtMs = nowMs
        Log.i(TAG, "พูด: $text")
        return true
    }

    fun shutdown() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
        thaiAvailable = false
    }

    private companion object {
        const val TAG = "AttoTts"
        const val UTTERANCE_ID = "attoai_status"
    }
}
