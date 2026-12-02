package com.attoai.app

import com.attoai.app.core.AlertManager
import com.attoai.app.core.AuditLogEntry
import com.attoai.app.core.AuditLogPort
import com.attoai.app.core.CarAlert
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.CsvSanitizer
import com.attoai.app.core.Gear
import com.attoai.app.core.InMemoryAuditLogStore
import com.attoai.app.core.ProactiveAlertEngine
import com.attoai.app.core.TyrePressures
import com.attoai.app.core.VerifyVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProactiveAlertAndAuditTest {

    @Test
    fun proactiveEngineEnforces4Rules10MinQuietWindowAnd6HourCooldown() {
        var now = 1_000_000L
        val mgr = AlertManager(nowMs = { now })
        val engine = ProactiveAlertEngine(alertManager = mgr, nowMs = { now })

        // Rule 1: low tyre (< 2.35)
        val lowTyreSnap = CarSnapshot(gear = Gear.P, speedKmh = 0, tyres = TyrePressures(2.20, 2.45, 2.45, 2.45))
        val a1 = engine.evaluateSnapshot(lowTyreSnap, "คุณพี่")
        assertNotNull(a1)
        assertTrue(a1!!.shortTitle.contains("31.9"))

        // Within 10-min quiet window: even another rule is suppressed
        now += 3L * 60_000L
        val lowBattSnap = CarSnapshot(gear = Gear.P, speedKmh = 0, batteryPercent = 15, rangeKm = 52)
        assertNull(engine.evaluateSnapshot(lowBattSnap, "คุณพี่"))

        // After 10-min quiet window: low battery triggers
        now += 8L * 60_000L
        mgr.dismissCurrent(applyCooldown = false)
        val a2 = engine.evaluateSnapshot(lowBattSnap, "คุณพี่")
        assertNotNull(a2)
        assertEquals("low_battery", a2!!.ruleKey)

        // Dismiss with 6-hour cooldown: same rule blocked for 6h
        mgr.dismissCurrent(applyCooldown = true)
        now += 15L * 60_000L
        assertNull(engine.evaluateSnapshot(lowBattSnap, "คุณพี่"))

        // Rule 2: open tailgate while driving
        val tailgateDriving = CarSnapshot(gear = Gear.D, speedKmh = 40, tailgateOpen = true)
        val a3 = engine.evaluateSnapshot(tailgateDriving, "คุณพี่")
        assertNotNull(a3)
        assertEquals("tailgate_open_driving", a3!!.ruleKey)

        // Rule 4: timer alert bypasses quiet window
        assertTrue(engine.offerTimerAlert(CarAlert("timer_1", "⏱ หมดเวลาแล้ว", "หมดเวลาต้มมาม่าแล้วค่ะ")))
    }

    @Test
    fun csvSanitizerEscapesFormulaInjectionAndAuditLogRedactsSecretsAndPrunes30Days() {
        assertEquals("'=CMD()", CsvSanitizer.escapeCell("=CMD()"))
        assertEquals("'+1+2", CsvSanitizer.escapeCell("+1+2"))
        assertEquals("'-2+3", CsvSanitizer.escapeCell("-2+3"))
        assertEquals("'@SUM(A1)", CsvSanitizer.escapeCell("@SUM(A1)"))
        assertEquals("normal_value", CsvSanitizer.escapeCell("normal_value"))

        val redacted = AuditLogPort.redactArgs(mapOf("api_key" to "secret123", "celsius" to 23))
        assertFalse(redacted.contains("secret123"))
        assertTrue(redacted.contains("***"))
        assertTrue(redacted.contains("celsius=23"))

        val now = 40L * 24L * 3600_000L
        val store = InMemoryAuditLogStore(nowMs = { now })
        store.record(AuditLogEntry("old1", now - 31L * 24L * 3600_000L, "ac_temp", "celsius=24", true, VerifyVerdict.OK, 10))
        store.record(AuditLogEntry("new1", now, "ac_temp", "=EVIL()", true, VerifyVerdict.OK, 12))
        assertEquals(1, store.entries.value.size)
        val csv = store.exportCsv()
        assertTrue(csv.contains("'=EVIL()"))
        store.clearAll()
        assertEquals(0, store.entries.value.size)
    }
}
