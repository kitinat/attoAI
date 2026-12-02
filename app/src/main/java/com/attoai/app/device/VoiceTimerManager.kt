package com.attoai.app.device

import android.media.AudioManager
import android.media.ToneGenerator
import com.attoai.app.core.ActiveTimer
import com.attoai.app.core.CarAlert
import com.attoai.app.core.ClockPort
import com.attoai.app.core.TimerPort
import com.attoai.app.core.ToolResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class SystemClockPort : ClockPort {
    override fun nowTimeHm(): String = SimpleDateFormat("HH:mm", Locale.US).format(Date())
    override fun nowFullThai(): String =
        SimpleDateFormat("EEEE d MMM yyyy เวลา HH:mm น.", Locale("th", "TH")).format(Date())
    override fun nowEpochMs(): Long = System.currentTimeMillis()
}

class VoiceTimerManager(
    private val onTimerFinished: (CarAlert) -> Unit
) : TimerPort {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = mutableMapOf<String, Job>()

    private val _activeTimers = MutableStateFlow<List<ActiveTimer>>(emptyList())
    override val activeTimers: StateFlow<List<ActiveTimer>> = _activeTimers.asStateFlow()

    override fun startTimer(minutes: Int, label: String): ToolResult {
        if (minutes !in 1..180) {
            return ToolResult(false, "ตั้งเวลาได้ตั้งแต่ 1 ถึง 180 นาทีค่ะ", error = "timer_out_of_range")
        }
        val id = UUID.randomUUID().toString().take(8)
        val cleanLabel = label.trim().ifEmpty { "เตือน $minutes นาที" }
        val totalSec = minutes * 60
        _activeTimers.value = _activeTimers.value + ActiveTimer(id, cleanLabel, totalSec, totalSec)

        jobs[id] = scope.launch {
            var rem = totalSec
            while (rem > 0 && isActive) {
                delay(1000L)
                rem -= 1
                _activeTimers.value = _activeTimers.value.map {
                    if (it.id == id) it.copy(remainingSec = rem) else it
                }
            }
            if (isActive) {
                _activeTimers.value = _activeTimers.value.filterNot { it.id == id }
                jobs.remove(id)
                runCatching {
                    val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
                    tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 600)
                    delay(700)
                    tg.release()
                }
                onTimerFinished(
                    CarAlert(
                        ruleKey = "timer_$id",
                        shortTitle = "⏰ ครบเวลา: $cleanLabel",
                        detailSpeech = "ครบเวลา $cleanLabel แล้วนะคะคุณพี่!"
                    )
                )
            }
        }
        return ToolResult(true, "ตั้งเวลา $minutes นาที ($cleanLabel) เรียบร้อยแล้ว", mapOf("minutes" to minutes, "label" to cleanLabel))
    }

    override fun cancelAll(): ToolResult {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _activeTimers.value = emptyList()
        return ToolResult(true, "ยกเลิกตัวจับเวลาทั้งหมดแล้ว")
    }
}
