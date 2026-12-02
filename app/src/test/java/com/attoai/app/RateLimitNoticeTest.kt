package com.attoai.app

import com.attoai.app.core.RateLimitNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wording + countdown maths for the rate-limit notice shared by the banner, the orb notification
 * and the Thai speech, so screen, shade and speech can never disagree.
 */
class RateLimitNoticeTest {

    @Test
    fun countdownRoundsUpSoSevenPointTwoSecondsShowsEight() {
        val start = 1_000_000L
        assertEquals(8, RateLimitNotice.secondsLeft(start, 8_000L, start))
        assertEquals(8, RateLimitNotice.secondsLeft(start, 8_000L, start + 1L))
        assertEquals(1, RateLimitNotice.secondsLeft(start, 8_000L, start + 7_250L))
        assertEquals(0, RateLimitNotice.secondsLeft(start, 8_000L, start + 8_000L))
        assertEquals(0, RateLimitNotice.secondsLeft(start, 8_000L, start + 60_000L))
    }

    @Test
    fun bannerShowsSecondsAndAttemptNumber() {
        assertEquals(
            "⏳ ติดลิมิต Gemini · รอ 8 วิ (ครั้งที่ 1/4)",
            RateLimitNotice.banner(8, 1, 4)
        )
        assertEquals(
            "⏳ ติดลิมิต Gemini · รอ 3 วิ (ครั้งที่ 2/4)",
            RateLimitNotice.banner(3, 2, 4)
        )
    }

    @Test
    fun whenTheWaitIsOverTheBannerSaysItIsRetrying() {
        assertEquals(
            "⏳ ติดลิมิต Gemini · รอกำลังลองใหม่ (ครั้งที่ 4/4)",
            RateLimitNotice.banner(0, 4, 4)
        )
        assertEquals(RateLimitNotice.retryingBanner(2, 4), RateLimitNotice.banner(-3, 2, 4))
    }

    @Test
    fun notificationTextMatchesTheCountdown() {
        assertEquals("⏳ ติดลิมิต · รอ 5 วิ", RateLimitNotice.notification(5))
        assertEquals("⏳ ติดลิมิต · กำลังลองใหม่", RateLimitNotice.notification(0))
    }

    @Test
    fun speechUsesWholeSecondsAndTheLockedWording() {
        assertEquals("ติดลิมิตชั่วคราวครับ รอ 8 วินาทีนะ", RateLimitNotice.speak(8_000L))
        assertEquals("ติดลิมิตชั่วคราวครับ รอ 1 วินาทีนะ", RateLimitNotice.speak(200L))
        assertEquals("กลับมาใช้งานได้แล้วครับ", RateLimitNotice.speakCleared())
    }

    @Test
    fun clearedBannerIsTheSingleSourceForTheUi() {
        assertEquals("✅ กลับมาใช้งานได้แล้ว", RateLimitNotice.clearedBanner())
        assertEquals(3_000L, RateLimitNotice.CLEARED_VISIBLE_MS)
    }

    @Test
    fun speechIsThrottledToOnceEveryThirtySeconds() {
        val t0 = 5_000_000L
        assertTrue(RateLimitNotice.shouldAnnounce(null, t0))
        assertFalse(RateLimitNotice.shouldAnnounce(t0, t0 + 29_999L))
        assertTrue(RateLimitNotice.shouldAnnounce(t0, t0 + 30_000L))
    }

    @Test
    fun humanWaitFromThePolicyMatchesTheBannerWording() {
        // The policy helper is what the backend exposes; the notice must agree with it.
        assertEquals("8 วินาที", com.attoai.app.core.RateLimitPolicy.humanWait(8_000L))
        assertEquals("1 นาที", com.attoai.app.core.RateLimitPolicy.humanWait(60_000L))
    }
}
