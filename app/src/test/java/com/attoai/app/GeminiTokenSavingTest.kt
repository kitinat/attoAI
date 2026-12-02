package com.attoai.app

import com.attoai.app.agent.GeminiLiveAgent
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.PromptBuilder
import com.attoai.app.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiTokenSavingTest {

    private fun testAgent(): GeminiLiveAgent {
        val car = FakeCarAdapter()
        return GeminiLiveAgent(
            toolRegistry = ToolRegistry(car),
            loadResumptionHandle = { null },
            saveResumptionHandle = {},
            currentSettings = { AppSettings() },
            currentSnapshot = { car.snapshot.value }
        )
    }

    @Test
    fun `item 1 - default auto-sleep is 30s within 20-90s range`() {
        val settings = AppSettings()
        assertEquals(30, settings.autoSleepSec)
        assertTrue(settings.autoSleepSec in GeminiLiveAgent.AUTO_SLEEP_MIN_SEC..GeminiLiveAgent.AUTO_SLEEP_MAX_SEC)
    }

    @Test
    fun `item 2 - setup frame sets contextWindowCompression triggerTokens and targetTokens`() {
        val frame = testAgent().buildSetupFrame("gemini-3.8-live", AppSettings(), CarSnapshot())
        val compression = frame.getJSONObject("setup").getJSONObject("contextWindowCompression")
        assertEquals(GeminiLiveAgent.CONTEXT_TRIGGER_TOKENS, compression.getInt("triggerTokens"))
        assertEquals(
            GeminiLiveAgent.CONTEXT_TARGET_TOKENS,
            compression.getJSONObject("slidingWindow").getInt("targetTokens")
        )
    }

    @Test
    fun `item 4 - system prompt stays compact while preserving core rules and persona`() {
        val prompt = PromptBuilder.buildSystemInstruction(AppSettings(), CarSnapshot(), "12:00")
        assertTrue("Expected compact prompt < 900 chars, got ${prompt.length}", prompt.length < 900)
        assertTrue(prompt.contains("คุณพี่"))
        assertTrue(prompt.contains("Gen Z"))
        assertTrue(prompt.contains("ตัดมุกกวนทิ้งทันที"))
    }

    @Test
    fun `item 5 - googleSearch is off by default and omitted from default setup frame`() {
        val settings = AppSettings()
        assertFalse(settings.webSearchEnabled)
        val frame = testAgent().buildSetupFrame("gemini-3.8-live", settings, CarSnapshot())
        val toolsStr = frame.getJSONObject("setup").getJSONArray("tools").toString()
        assertFalse("googleSearch must be omitted by default", toolsStr.contains("googleSearch"))
    }
}
