package com.attoai.app

import com.attoai.app.agent.GeminiLiveAgent
import com.attoai.app.car.FakeCarAdapter
import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GeminiLiveProtocolTest {

    @Test
    fun setupFrameEnablesServerVadGoogleSearchAndAudioTranscription() {
        val car = FakeCarAdapter()
        val agent = GeminiLiveAgent(
            toolRegistry = ToolRegistry(car),
            loadResumptionHandle = { null },
            saveResumptionHandle = { },
            currentSettings = { AppSettings(webSearchEnabled = true) },
            currentSnapshot = { car.snapshot.value }
        )

        val frame = agent.buildSetupFrame("gemini-3.8-live", AppSettings(webSearchEnabled = true), CarSnapshot())
        val setup = frame.getJSONObject("setup")
        assertEquals("models/gemini-3.8-live", setup.getString("model"))
        assertTrue(setup.has("inputAudioTranscription"))
        assertTrue(setup.has("outputAudioTranscription"))
        assertFalse(setup.has("realtimeInputConfig"))
        val toolsStr = setup.getJSONArray("tools").toString()
        assertTrue(toolsStr.contains("googleSearch"))
        assertTrue(toolsStr.contains("media_control"))
        assertTrue(toolsStr.contains("navigate_to"))
        assertTrue(toolsStr.contains("save_memory"))
        assertTrue(toolsStr.contains("set_timer"))
    }

    @Test
    fun handleServerJsonSetsConnectedOnSetupComplete() {
        val car = FakeCarAdapter()
        val agent = GeminiLiveAgent(
            toolRegistry = ToolRegistry(car),
            loadResumptionHandle = { null },
            saveResumptionHandle = { },
            currentSettings = { AppSettings() },
            currentSnapshot = { car.snapshot.value }
        )
        assertFalse(agent.isConnected.value)
        agent.handleServerJson("{\"setupComplete\":{}}")
        assertTrue(agent.isConnected.value)
    }
}
