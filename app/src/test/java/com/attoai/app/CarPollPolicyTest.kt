package com.attoai.app

import com.attoai.app.core.CarPollPolicy
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.Gear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Realtime panel = 1 Hz poll + delta gate + backoff + stale banner. All of it is pure logic so it
 * can be pinned without a car.
 */
class CarPollPolicyTest {

    // --- when to poll ---------------------------------------------------------------------

    @Test
    fun pollsOnlyForALiveCarOnScreenWithNoWriteInFlight() {
        assertTrue(
            CarPollPolicy.shouldPoll(
                useLiveBridge = true, bridgeConnected = true, appForeground = true, writeInFlight = false
            )
        )
        // Leaving the app stops the loop (no background wake-ups).
        assertFalse(
            CarPollPolicy.shouldPoll(
                useLiveBridge = true, bridgeConnected = true, appForeground = false, writeInFlight = false
            )
        )
        // A write command owns the socket for its duration: the poll steps aside.
        assertFalse(
            CarPollPolicy.shouldPoll(
                useLiveBridge = true, bridgeConnected = true, appForeground = true, writeInFlight = true
            )
        )
        // Simulator mode and a dead bridge never poll.
        assertFalse(
            CarPollPolicy.shouldPoll(
                useLiveBridge = false, bridgeConnected = true, appForeground = true, writeInFlight = false
            )
        )
        assertFalse(
            CarPollPolicy.shouldPoll(
                useLiveBridge = true, bridgeConnected = false, appForeground = true, writeInFlight = false
            )
        )
    }

    // --- cadence + backoff ----------------------------------------------------------------

    @Test
    fun normalCadenceIsOneSecondAndBackoffLadderIsOneTwoFive() {
        assertEquals(1_000L, CarPollPolicy.POLL_INTERVAL_MS)
        assertEquals(1_000L, CarPollPolicy.nextDelayMs(0))
        assertEquals(1_000L, CarPollPolicy.nextDelayMs(1))
        assertEquals(2_000L, CarPollPolicy.nextDelayMs(2))
        assertEquals(5_000L, CarPollPolicy.nextDelayMs(3))
        // Never unbounded: even a long outage stays at the 5 s cap.
        assertEquals(5_000L, CarPollPolicy.nextDelayMs(50))
        assertEquals(5_000L, CarPollPolicy.BACKOFF_MAX_MS)
    }

    @Test
    fun threeFailuresInARowAreStaleAndTwoAreNot() {
        assertFalse(CarPollPolicy.isStale(0))
        assertFalse(CarPollPolicy.isStale(2))
        assertTrue(CarPollPolicy.isStale(3))
        assertTrue(CarPollPolicy.isStale(4))
        assertEquals(3, CarPollPolicy.STALE_AFTER_FAILURES)
    }

    // --- delta gate -----------------------------------------------------------------------

    private fun snap(battery: Int?, gear: Gear = Gear.P) =
        CarSnapshot(gear = gear, batteryPercent = battery, speedKmh = 0)

    @Test
    fun anUnchangedReadingIsNotReEmittedUntilTheForceWindowPasses() {
        val a = snap(63)
        val b = snap(63)
        assertEquals(a, b)

        // Same data 50 ms later → no emit (dashboard would recompose for nothing).
        assertFalse(CarPollPolicy.shouldEmit(previous = a, next = b, nowMs = 1_050L, lastEmitMs = 1_000L))
        // Still identical 1 s later → still no emit.
        assertFalse(CarPollPolicy.shouldEmit(previous = a, next = b, nowMs = 2_000L, lastEmitMs = 1_000L))
        // Past the 2 s force window → emit so the UI can prove it is alive.
        assertTrue(CarPollPolicy.shouldEmit(previous = a, next = b, nowMs = 3_000L, lastEmitMs = 1_000L))
    }

    @Test
    fun aChangedReadingIsEmittedImmediately() {
        val before = snap(63)
        val after = snap(62)
        assertTrue(CarPollPolicy.shouldEmit(previous = before, next = after, nowMs = 1_010L, lastEmitMs = 1_000L))
        // First snapshot after start always goes through.
        assertTrue(CarPollPolicy.shouldEmit(previous = null, next = after, nowMs = 1_010L, lastEmitMs = 0L))
        // Nothing to show → never emit.
        assertFalse(CarPollPolicy.shouldEmit(previous = before, next = null, nowMs = 5_000L, lastEmitMs = 0L))
    }

    // --- freshness text -------------------------------------------------------------------

    @Test
    fun theAgeLineCountsSecondsSinceTheLastGoodRefresh() {
        val now = 10_000L
        assertEquals(0L, CarPollPolicy.ageSeconds(10_000L, now))
        assertEquals(3L, CarPollPolicy.ageSeconds(7_000L, now))
        // Clock going backwards must never produce a negative age.
        assertEquals(0L, CarPollPolicy.ageSeconds(11_000L, now))
        assertNull(CarPollPolicy.ageSeconds(null, now))

        assertEquals("อัปเดตล่าสุด: —", CarPollPolicy.lastUpdatedLabel(null, now))
        assertEquals("อัปเดตล่าสุด: เมื่อสักครู่", CarPollPolicy.lastUpdatedLabel(9_500L, now))
        assertEquals("อัปเดตล่าสุด: 3 วิที่แล้ว", CarPollPolicy.lastUpdatedLabel(7_000L, now))
    }

    @Test
    fun theStaleBannerNamesTheAgeAndDisappearsWhenDataFlows() {
        val now = 20_000L
        assertNull(CarPollPolicy.staleBanner(consecutiveFailures = 2, lastUpdateMs = 10_000L, nowMs = now))
        assertEquals(
            "ข้อมูลค้าง — อัปเดตล่าสุดเมื่อ 10 วิที่แล้ว",
            CarPollPolicy.staleBanner(consecutiveFailures = 3, lastUpdateMs = 10_000L, nowMs = now)
        )
        assertEquals(
            "ข้อมูลค้าง — ยังไม่ได้รับข้อมูลจากรถ",
            CarPollPolicy.staleBannerText(null, now)
        )
        // Recovery clears it.
        assertNull(CarPollPolicy.staleBanner(consecutiveFailures = 0, lastUpdateMs = now, nowMs = now))
    }
}
