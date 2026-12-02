package com.attoai.app.core

import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Pure rate-limit timing logic for the Gemini Live session (no Android, no I/O).
 *
 * Goals:
 * - Prefer the wait time the server tells us (`Retry-After` header / `retryDelay` in the error
 *   body) over guessing, so the user-facing countdown matches reality.
 * - Fall back to a fixed ladder (2 s → 4 s → 8 s) and, once retries are used up, tell the user
 *   roughly how long to wait before trying again (60 s).
 * - Never treat an ordinary transport failure (DNS, reset) as a rate limit.
 */
object RateLimitPolicy {

    /** HTTP 429 (or a "quota"/"resource exhausted" socket close). */
    const val KIND_RATE_LIMIT = "rate_limit"

    /** Socket closed with 1011 / quota text — usually the per-model free-tier allowance. */
    const val KIND_QUOTA = "quota"

    /** Attempts that actually wait before reconnecting (2 s, 4 s, 8 s, then the final rung). */
    const val DEFAULT_MAX_ATTEMPTS = 4

    const val MIN_WAIT_MS = 1_000L
    const val MAX_WAIT_MS = 120_000L

    private val LADDER_MS = longArrayOf(2_000L, 4_000L, 8_000L)
    private const val EXHAUSTED_WAIT_MS = 60_000L

    private val HTTP_DATE: DateTimeFormatter = DateTimeFormatter.RFC_1123_DATE_TIME
    private val DURATION = Regex("""^(\d+(?:\.\d+)?)\s*(ms|s|m)?$""")
    private val RETRY_IN_TEXT = Regex("""retry in\s+(\d+(?:\.\d+)?)\s*s""", RegexOption.IGNORE_CASE)

    /**
     * Wait before reconnect attempt number [attemptIndex] (0-based).
     * A positive [serverHintMs] wins (clamped to [MIN_WAIT_MS]..[MAX_WAIT_MS]);
     * otherwise 2 s / 4 s / 8 s, and 60 s once the ladder is used up.
     */
    fun nextWaitMs(attemptIndex: Int, serverHintMs: Long?): Long {
        val hint = serverHintMs?.takeIf { it > 0 }
        if (hint != null) return hint.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS)
        val index = attemptIndex.coerceAtLeast(0)
        return if (index < LADDER_MS.size) LADDER_MS[index] else EXHAUSTED_WAIT_MS
    }

    /** The "come back later" wait used when no retry is left. */
    fun fallbackWaitMs(): Long = EXHAUSTED_WAIT_MS

    /**
     * `Retry-After` as delay-seconds ("12", "1.5") or as an HTTP-date.
     * Returns null when the value is missing or unparseable.
     */
    fun parseRetryAfter(value: String?, nowMs: Long = System.currentTimeMillis()): Long? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null

        raw.toLongOrNull()?.let { seconds ->
            return if (seconds >= 0) seconds * 1_000L else null
        }
        raw.toDoubleOrNull()?.let { seconds ->
            return if (seconds >= 0) (seconds * 1_000.0).toLong() else null
        }

        val target = runCatching { ZonedDateTime.parse(raw, HTTP_DATE) }.getOrNull() ?: return null
        return (target.toInstant().toEpochMilli() - nowMs).coerceAtLeast(0L)
    }

    /**
     * Google's error body: `error.details[].retryDelay = "12s"` (RetryInfo), plus the fallback
     * sentence "Please retry in 12.5s." that quota messages carry.
     */
    fun parseRetryDelayFromErrorBody(json: String?): Long? {
        val raw = json?.trim().orEmpty()
        if (raw.isEmpty()) return null

        val obj = runCatching { JSONObject(raw) }.getOrNull()
        if (obj != null) {
            val error = obj.optJSONObject("error")
            val details = error?.optJSONArray("details")
            if (details != null) {
                for (i in 0 until details.length()) {
                    val detail = details.optJSONObject(i) ?: continue
                    parseDuration(detail.optString("retryDelay"))?.let { return it }
                }
            }
            parseDuration(error?.optString("retryDelay"))?.let { return it }
            parseRetryInText(error?.optString("message")).let { if (it != null) return it }
            parseRetryInText(obj.optString("message")).let { if (it != null) return it }
        }
        return parseRetryInText(raw)
    }

    /**
     * True when this termination is a rate limit / quota signal rather than a plain network
     * failure. A DNS error, a reset or an abnormal close without quota wording is NOT one.
     */
    fun isRateLimitSignal(code: Int, reason: String?, retryAfterMs: Long? = null): Boolean =
        code == 429 || retryAfterMs != null || GeminiErrorFormatter.isQuotaError(code, reason)

    /** "ติดลิมิต Gemini — รอประมาณ 1 นาทีแล้วลองใหม่ครับ" */
    fun exhaustedMessage(waitMs: Long): String {
        val wait = if (waitMs <= 0L) EXHAUSTED_WAIT_MS else waitMs.coerceIn(MIN_WAIT_MS, MAX_WAIT_MS)
        return "ติดลิมิต Gemini — รอประมาณ ${humanWait(wait)}แล้วลองใหม่ครับ"
    }

    /** "8 วินาที" / "1 นาที" — used inside the message and by the UI countdown later. */
    fun humanWait(waitMs: Long): String = when {
        waitMs < 60_000L -> "${(waitMs / 1_000L).coerceAtLeast(1L)} วินาที"
        else -> "${(waitMs + 59_999L) / 60_000L} นาที"
    }

    private fun parseDuration(value: String?): Long? {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val match = DURATION.matchEntire(raw) ?: return null
        val amount = match.groupValues[1].toDoubleOrNull() ?: return null
        val ms = when (match.groupValues[2].lowercase()) {
            "", "s" -> amount * 1_000.0
            "ms" -> amount
            "m" -> amount * 60_000.0
            else -> return null
        }
        return if (ms >= 0.0) ms.toLong() else null
    }

    private fun parseRetryInText(text: String?): Long? {
        val raw = text?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val match = RETRY_IN_TEXT.find(raw) ?: return null
        val seconds = match.groupValues[1].toDoubleOrNull() ?: return null
        return (seconds * 1_000.0).toLong()
    }
}
