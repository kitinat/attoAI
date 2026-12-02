package com.attoai.app.core

/**
 * Rules for the 1 Hz car-telemetry poll (Option A: polling + delta gate).
 *
 * Measured on the real car: `status` ≈ 22 ms, `vehicle_info` ≈ 39 ms, so polling both once a second
 * costs ~6 % of one core — cheap. Everything here is pure so the behaviour is unit-tested without a
 * car: when to poll, how long to back off, when a snapshot is worth emitting, and how stale the
 * screen is.
 */
object CarPollPolicy {

    /** Normal cadence while the dashboard is on screen. */
    const val POLL_INTERVAL_MS = 1_000L

    /** Backoff ladder after consecutive failures: 1 s → 2 s → 5 s (capped). */
    const val BACKOFF_1_MS = 1_000L
    const val BACKOFF_2_MS = 2_000L
    const val BACKOFF_MAX_MS = 5_000L

    /** Three failed refreshes in a row = show "ข้อมูลค้าง" and a retry button. */
    const val STALE_AFTER_FAILURES = 3

    /**
     * Even when nothing changed, push one snapshot at least this often so the UI can prove it is
     * alive (and so the "updated X s ago" line never lies).
     */
    const val FORCE_EMIT_AFTER_MS = 2_000L

    /** While a write command is running the poll steps aside (writeInFlight) and re-checks this often. */
    const val WRITE_PAUSE_MS = 250L

    /** Poll only for a live car, with a working bridge, on screen, and no write in flight. */
    fun shouldPoll(
        useLiveBridge: Boolean,
        bridgeConnected: Boolean,
        appForeground: Boolean,
        writeInFlight: Boolean
    ): Boolean = useLiveBridge && bridgeConnected && appForeground && !writeInFlight

    /** Delay before the next attempt; 0 failures = the normal 1 s cadence. */
    fun nextDelayMs(consecutiveFailures: Int): Long = when {
        consecutiveFailures <= 0 -> POLL_INTERVAL_MS
        consecutiveFailures == 1 -> BACKOFF_1_MS
        consecutiveFailures == 2 -> BACKOFF_2_MS
        else -> BACKOFF_MAX_MS
    }

    fun isStale(consecutiveFailures: Int): Boolean = consecutiveFailures >= STALE_AFTER_FAILURES

    /**
     * Delta gate: emit only when the reading actually changed, or when the last emit is old enough
     * that the screen would look frozen. Stops the dashboard recomposing several times a second on
     * a weak head unit when nothing is moving.
     */
    fun shouldEmit(
        previous: CarSnapshot?,
        next: CarSnapshot?,
        nowMs: Long,
        lastEmitMs: Long,
        forceAfterMs: Long = FORCE_EMIT_AFTER_MS
    ): Boolean {
        if (next == null) return false
        val prev = previous ?: return true
        if (prev != next) return true
        return nowMs - lastEmitMs >= forceAfterMs
    }

    fun ageSeconds(lastUpdateMs: Long?, nowMs: Long): Long? =
        lastUpdateMs?.let { ((nowMs - it).coerceAtLeast(0L)) / 1000L }

    /** "อัปเดตล่าสุด: 3 วิที่แล้ว" — or a dash when nothing has arrived yet. */
    fun lastUpdatedLabel(lastUpdateMs: Long?, nowMs: Long): String {
        val age = ageSeconds(lastUpdateMs, nowMs) ?: return "อัปเดตล่าสุด: —"
        return if (age <= 1L) "อัปเดตล่าสุด: เมื่อสักครู่" else "อัปเดตล่าสุด: ${age} วิที่แล้ว"
    }

    /** Banner text for the stale state (used by the dashboard/CarScreen banner + retry button). */
    fun staleBannerText(lastUpdateMs: Long?, nowMs: Long): String {
        val age = ageSeconds(lastUpdateMs, nowMs)
        return if (age == null) "ข้อมูลค้าง — ยังไม่ได้รับข้อมูลจากรถ" else "ข้อมูลค้าง — อัปเดตล่าสุดเมื่อ ${age} วิที่แล้ว"
    }

    /** Banner text while the poll is failing; null once data flows again. */
    fun staleBanner(consecutiveFailures: Int, lastUpdateMs: Long?, nowMs: Long): String? {
        if (!isStale(consecutiveFailures)) return null
        val age = ageSeconds(lastUpdateMs, nowMs)
        return if (age == null) "ข้อมูลค้าง — ยังไม่ได้รับข้อมูลจากรถ" else "ข้อมูลค้าง — อัปเดตล่าสุดเมื่อ ${age} วิที่แล้ว"
    }
}
