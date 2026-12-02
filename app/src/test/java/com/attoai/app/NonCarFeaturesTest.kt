package com.attoai.app

import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.ActiveTimer
import com.attoai.app.core.AlertManager
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarAlert
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.ClockPort
import com.attoai.app.core.DiagnosticsTracker
import com.attoai.app.core.HallucinationGuard
import com.attoai.app.core.InMemoryStore
import com.attoai.app.core.MediaPort
import com.attoai.app.core.MemoryCategory
import com.attoai.app.core.NavigationPort
import com.attoai.app.core.OfflineRuleEngine
import com.attoai.app.core.TimerPort
import com.attoai.app.core.ToolRegistry
import com.attoai.app.core.ToolResult
import com.attoai.app.core.TurnMetric
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NonCarFeaturesTest {

    private class StubMedia : MediaPort {
        var lastAction: String? = null
        override fun control(action: String): ToolResult {
            lastAction = action
            return ToolResult(true, "media:$action")
        }
    }

    private class StubNav : NavigationPort {
        var lastDest: String? = null
        override fun navigateTo(destination: String): ToolResult {
            lastDest = destination
            return ToolResult(true, "nav:$destination")
        }
    }

    private class StubTimer : TimerPort {
        override val activeTimers: StateFlow<List<ActiveTimer>> = MutableStateFlow(emptyList())
        var lastMinutes: Int? = null
        override fun startTimer(minutes: Int, label: String): ToolResult {
            lastMinutes = minutes
            return ToolResult(true, "timer:$minutes")
        }
        override fun cancelAll(): ToolResult = ToolResult(true, "cancelled")
    }

    private class StubClock : ClockPort {
        override fun nowTimeHm(): String = "15:20"
        override fun nowFullThai(): String = "วันอาทิตย์ 29 พ.ย. 2026 เวลา 15:20 น."
        override fun nowEpochMs(): Long = 1_700_000_000_000L
    }

    @Test
    fun memoryStoreSavesRecallsAndBuildsPromptSummary() = runTest {
        val mem = InMemoryStore()
        val reg = ToolRegistry(FakeCarAdapter(), memoryPort = mem)

        assertTrue(reg.execute("save_memory", mapOf("category" to "place", "key" to "บ้าน", "value" to "ลาดพร้าว 71"), AppSettings()).ok)
        assertTrue(reg.execute("save_memory", mapOf("category" to "note", "key" to "ซื้อของ", "value" to "ซื้อน้ำแข็งตอนเย็น"), AppSettings()).ok)

        val recall = reg.execute("recall_memory", mapOf("query" to "บ้าน"), AppSettings())
        assertTrue(recall.ok)
        assertTrue(recall.summary.contains("ลาดพร้าว 71"))
        assertTrue(mem.buildPromptSummary().contains("บ้าน"))
    }

    @Test
    fun offlineEngineRoutesMediaNavTimerTimeAndNotes() = runTest {
        val mem = InMemoryStore()
        val media = StubMedia()
        val nav = StubNav()
        val timer = StubTimer()
        val reg = ToolRegistry(FakeCarAdapter(), mem, media, nav, timer, StubClock())
        val offline = OfflineRuleEngine(reg)

        assertTrue(offline.handleThaiCommand("เปิดเพลง", AppSettings()).ok)
        assertEquals("play", media.lastAction)

        assertTrue(offline.handleThaiCommand("หยุดเพลง", AppSettings()).ok)
        assertEquals("pause", media.lastAction)

        assertTrue(offline.handleThaiCommand("เพลงถัดไป", AppSettings()).ok)
        assertEquals("next", media.lastAction)

        assertTrue(offline.handleThaiCommand("นำทางไป สยามพารากอน", AppSettings()).ok)
        assertEquals("สยามพารากอน", nav.lastDest)

        assertTrue(offline.handleThaiCommand("ตั้งเวลา 15 นาที", AppSettings()).ok)
        assertEquals(15, timer.lastMinutes)

        assertTrue(offline.handleThaiCommand("ตอนนี้กี่โมงแล้ว", AppSettings()).ok)

        assertTrue(offline.handleThaiCommand("จดไว้ว่าพรุ่งนี้ล้างรถ", AppSettings()).ok)
        assertEquals(1, mem.recall("ล้างรถ").size)
    }

    @Test
    fun alertManagerEnforcesSixHourCooldownOnDismiss() {
        var now = 1_000_000L
        val mgr = AlertManager(nowMs = { now }, cooldownMs = 6L * 3600L * 1000L)
        val alert = CarAlert("low_tyre_rl", "⚠ ลมยางหลังซ้าย 2.2", "เตือนลมยางอ่อน")

        assertTrue(mgr.offer(alert))
        mgr.dismissCurrent(applyCooldown = true)
        assertTrue(mgr.isInCooldown("low_tyre_rl"))
        assertFalse(mgr.offer(alert))

        now += 6L * 3600L * 1000L + 1L
        assertTrue(mgr.offer(alert))
    }

    @Test
    fun hallucinationGuardDetectsBatteryAndTempMismatch() {
        val snap = CarSnapshot(batteryPercent = 72, driverTempC = 24)
        assertTrue(HallucinationGuard.verify("แบตเหลือ 72 เปอร์เซ็นต์ค่าคุณพี่", snap).consistent)
        val badBatt = HallucinationGuard.verify("แบตเหลือ 95 เปอร์เซ็นต์ค่าคุณพี่", snap)
        assertFalse(badBatt.consistent)
        assertTrue(badBatt.correctedText!!.contains("72"))

        val badTemp = HallucinationGuard.verify("แอร์ตั้งไว้ 19 องศาค่ะ", snap)
        assertFalse(badTemp.consistent)
        assertTrue(badTemp.correctedText!!.contains("24"))
    }

    @Test
    fun diagnosticsComputesPercentilesAndExportsCsvWithoutSecrets() {
        val diag = DiagnosticsTracker()
        listOf(400L, 600L, 800L, 1200L).forEach { ttfa ->
            diag.record(TurnMetric(1_700_000_000_000L, "gemini-3.8-live", "Leda", 900L, ttfa, "ac_temp", 25L, true, "ok"))
        }
        val stats = diag.stats()
        assertEquals(4, stats.count)
        assertTrue(stats.p50TtfaMs in 400L..800L)
        assertTrue(stats.p95TtfaMs >= stats.p50TtfaMs)
        val csv = diag.exportCsv()
        assertTrue(csv.startsWith("timestamp,model,voice"))
        assertFalse(csv.contains("AIza"))
    }
}
