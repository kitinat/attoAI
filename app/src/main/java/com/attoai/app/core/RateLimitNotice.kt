package com.attoai.app.core

/**
 * Wording and countdown maths for a Gemini rate-limit episode.
 *
 * Pure: the UI, the overlay notification and the TTS announcer all read their strings from here,
 * so what the screen shows, what the shade shows and what is spoken can never disagree.
 */
object RateLimitNotice {

    /** Never speak the warning more than once per 30 s. */
    const val REPEAT_THROTTLE_MS = 30_000L

    /** How long the "back online" banner stays on screen. */
    const val CLEARED_VISIBLE_MS = 3_000L

    /** Whole seconds left of the wait, rounded up so 7.2 s shows as "8". */
    fun secondsLeft(startedAtMs: Long, waitMs: Long, nowMs: Long): Int {
        val remaining = (startedAtMs + waitMs - nowMs).coerceAtLeast(0L)
        return ((remaining + 999L) / 1000L).toInt()
    }

    /** "⏳ ติดลิมิต Gemini · รอ 8 วิ (ครั้งที่ 1/4)" */
    fun banner(secondsLeft: Int, attempt: Int, maxAttempts: Int): String =
        if (secondsLeft > 0) "⏳ ติดลิมิต Gemini · รอ $secondsLeft วิ (ครั้งที่ $attempt/$maxAttempts)"
        else retryingBanner(attempt, maxAttempts)

    /** The wait is over but the session has not come back yet. */
    fun retryingBanner(attempt: Int, maxAttempts: Int): String =
        "⏳ ติดลิมิต Gemini · รอกำลังลองใหม่ (ครั้งที่ $attempt/$maxAttempts)"

    /** Text for the Floating Orb notification while the app is in the background. */
    fun notification(secondsLeft: Int): String =
        if (secondsLeft > 0) "⏳ ติดลิมิต · รอ $secondsLeft วิ" else "⏳ ติดลิมิต · กำลังลองใหม่"

    /** "ติดลิมิตชั่วคราวครับ รอ 8 วินาทีนะ" — spoken once per episode. */
    fun speak(waitMs: Long): String =
        "ติดลิมิตชั่วคราวครับ รอ ${((waitMs + 999L) / 1000L).coerceAtLeast(1L)} วินาทีนะ"

    fun speakCleared(): String = "กลับมาใช้งานได้แล้วครับ"

    fun clearedBanner(): String = "✅ กลับมาใช้งานได้แล้ว"

    /** True when it is fine to speak again (first time, or more than the throttle window ago). */
    fun shouldAnnounce(lastAnnouncedAtMs: Long?, nowMs: Long): Boolean =
        lastAnnouncedAtMs == null || nowMs - lastAnnouncedAtMs >= REPEAT_THROTTLE_MS
}
