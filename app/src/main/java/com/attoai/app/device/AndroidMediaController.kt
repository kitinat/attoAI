package com.attoai.app.device

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import com.attoai.app.core.MediaPort
import com.attoai.app.core.ToolResult

class AndroidMediaController(context: Context) : MediaPort {

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    override fun control(action: String): ToolResult {
        return when (action.lowercase()) {
            "play" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY, "เล่นเพลงแล้ว")
            "pause", "stop" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE, "หยุดเพลงชั่วคราวแล้ว")
            "toggle" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "สลับเล่น/หยุดเพลงแล้ว")
            "next" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "ข้ามไปเพลงถัดไปแล้ว")
            "previous", "prev" -> sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "ย้อนกลับเพลงก่อนหน้าแล้ว")
            "volume_up" -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                ToolResult(true, "เพิ่มเสียงเพลงให้แล้ว", mapOf("action" to "volume_up"))
            }
            "volume_down" -> {
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                ToolResult(true, "ลดเสียงเพลงให้แล้ว", mapOf("action" to "volume_down"))
            }
            else -> ToolResult(false, "ไม่รู้จักคำสั่งสื่อ: $action", error = "invalid_media_action")
        }
    }

    private fun sendMediaKey(keyCode: Int, summary: String): ToolResult {
        val now = SystemClock.uptimeMillis()
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        audioManager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
        return ToolResult(true, summary, mapOf("keyCode" to keyCode))
    }
}
