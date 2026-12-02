package com.attoai.app

import com.attoai.app.core.RateLimitPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Timing/message logic for "you are being rate limited, wait N seconds".
 * Pure JVM — no Android, no sockets.
 */
class GeminiRateLimitPolicyTest {

    // 1
    @Test
    fun ladderIsTwoFourEightThenSixty() {
        assertEquals(2_000L, RateLimitPolicy.nextWaitMs(0, null))
        assertEquals(4_000L, RateLimitPolicy.nextWaitMs(1, null))
        assertEquals(8_000L, RateLimitPolicy.nextWaitMs(2, null))
        assertEquals(60_000L, RateLimitPolicy.nextWaitMs(3, null))
        assertEquals(60_000L, RateLimitPolicy.nextWaitMs(99, null))
        // negative/absent index behaves as the first rung
        assertEquals(2_000L, RateLimitPolicy.nextWaitMs(-1, null))
    }

    // 2
    @Test
    fun serverHintWinsAndIsClamped() {
        assertEquals(12_000L, RateLimitPolicy.nextWaitMs(0, 12_000L))
        assertEquals(RateLimitPolicy.MIN_WAIT_MS, RateLimitPolicy.nextWaitMs(0, 100L))
        assertEquals(RateLimitPolicy.MAX_WAIT_MS, RateLimitPolicy.nextWaitMs(0, 999_999L))
        // unusable hints fall back to the ladder
        assertEquals(2_000L, RateLimitPolicy.nextWaitMs(0, 0L))
        assertEquals(2_000L, RateLimitPolicy.nextWaitMs(0, -5L))
    }

    // 3
    @Test
    fun parsesRetryAfterSecondsAndDecimals() {
        assertEquals(12_000L, RateLimitPolicy.parseRetryAfter("12"))
        assertEquals(1_500L, RateLimitPolicy.parseRetryAfter(" 1.5 "))
        assertEquals(0L, RateLimitPolicy.parseRetryAfter("0"))
    }

    // 4
    @Test
    fun parsesRetryAfterHttpDate() {
        // 2015-10-21T07:28:00Z
        val now = 1_445_412_450_000L // 30 s before the date below
        assertEquals(30_000L, RateLimitPolicy.parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT", now))
        // a date in the past means "now", never a negative wait
        assertEquals(0L, RateLimitPolicy.parseRetryAfter("Wed, 21 Oct 2015 07:28:00 GMT", now + 120_000L))
    }

    // 5
    @Test
    fun rejectsInvalidRetryAfterValues() {
        assertNull(RateLimitPolicy.parseRetryAfter(null))
        assertNull(RateLimitPolicy.parseRetryAfter(""))
        assertNull(RateLimitPolicy.parseRetryAfter("soon"))
        assertNull(RateLimitPolicy.parseRetryAfter("-3"))
    }

    // 6
    @Test
    fun parsesRetryDelayFromGoogleErrorBody() {
        val detailsBody = """
            {"error":{"code":429,"message":"Resource has been exhausted (e.g. check quota).",
             "status":"RESOURCE_EXHAUSTED",
             "details":[{"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"12s"}]}}
        """.trimIndent()
        assertEquals(12_000L, RateLimitPolicy.parseRetryDelayFromErrorBody(detailsBody))

        assertEquals(
            1_500L,
            RateLimitPolicy.parseRetryDelayFromErrorBody(
                """{"error":{"details":[{"retryDelay":"1.5s"}]}}"""
            )
        )
        assertEquals(
            250L,
            RateLimitPolicy.parseRetryDelayFromErrorBody(
                """{"error":{"details":[{"retryDelay":"250ms"}]}}"""
            )
        )
        // fallback wording Google uses in quota messages
        assertEquals(
            44_889L,
            RateLimitPolicy.parseRetryDelayFromErrorBody(
                """{"error":{"code":429,"message":"You exceeded your current quota. Please retry in 44.889s."}}"""
            )
        )
    }

    // 7
    @Test
    fun ignoresGarbageErrorBodies() {
        assertNull(RateLimitPolicy.parseRetryDelayFromErrorBody(null))
        assertNull(RateLimitPolicy.parseRetryDelayFromErrorBody(""))
        assertNull(RateLimitPolicy.parseRetryDelayFromErrorBody("not json"))
        assertNull(RateLimitPolicy.parseRetryDelayFromErrorBody("{}"))
        assertNull(RateLimitPolicy.parseRetryDelayFromErrorBody("""{"error":{"details":[{"retryDelay":"soon"}]}}"""))
    }

    // 8
    @Test
    fun exhaustedMessageStatesHowLongToWait() {
        assertEquals(
            "ติดลิมิต Gemini — รอประมาณ 1 นาทีแล้วลองใหม่ครับ",
            RateLimitPolicy.exhaustedMessage(60_000L)
        )
        assertTrue(RateLimitPolicy.exhaustedMessage(8_000L).contains("8 วินาที"))
        assertTrue(RateLimitPolicy.exhaustedMessage(0L).contains("1 นาที"))
        assertEquals("1 นาที", RateLimitPolicy.humanWait(60_000L))
        assertEquals("2 นาที", RateLimitPolicy.humanWait(90_000L))
        assertEquals("1 วินาที", RateLimitPolicy.humanWait(400L))
    }

    // 9 — the guard that matters: a plain transport failure must not look like a rate limit.
    @Test
    fun ordinaryNetworkErrorIsNotARateLimit() {
        assertFalse(RateLimitPolicy.isRateLimitSignal(0, "Unable to resolve host \"generativelanguage.googleapis.com\""))
        assertFalse(RateLimitPolicy.isRateLimitSignal(1006, "Connection reset", null))
        assertFalse(RateLimitPolicy.isRateLimitSignal(0, null, null))
        // and the real signals still are
        assertTrue(RateLimitPolicy.isRateLimitSignal(429, "Too Many Requests"))
        assertTrue(RateLimitPolicy.isRateLimitSignal(1011, "You exceeded your current quota"))
        assertTrue(RateLimitPolicy.isRateLimitSignal(0, "RESOURCE_EXHAUSTED"))
        assertTrue(RateLimitPolicy.isRateLimitSignal(0, null, 3_000L))
    }

    // 10
    @Test
    fun parsedHintFeedsTheWaitAndTheMessage() {
        val hint = RateLimitPolicy.parseRetryAfter("12")
        assertEquals(12_000L, RateLimitPolicy.nextWaitMs(0, hint))
        assertTrue(RateLimitPolicy.exhaustedMessage(RateLimitPolicy.nextWaitMs(0, hint)).contains("12 วินาที"))
    }
}
