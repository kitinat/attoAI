package com.attoai.app

import com.attoai.app.core.AppSettings
import com.attoai.app.core.CarSnapshot
import com.attoai.app.core.DrivingMode
import com.attoai.app.core.PromptBuilder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {

    @Test
    fun systemPromptUsesKhunPeeAndGenZStyle() {
        val prompt = PromptBuilder.buildSystemInstruction(AppSettings(), CarSnapshot(), "14:30")
        assertTrue(prompt.contains("คุณพี่"))
        assertTrue(prompt.contains("Gen Z"))
        assertTrue(prompt.contains("ตัดมุกกวนทิ้งทันที"))
        assertFalse(prompt.contains("บอส"))
    }

    @Test
    fun passengerModeSoftensTone() {
        val prompt = PromptBuilder.buildSystemInstruction(
            AppSettings(drivingMode = DrivingMode.PASSENGER),
            CarSnapshot(),
            "14:30"
        )
        assertTrue(prompt.contains("โหมดผู้โดยสาร"))
        assertTrue(prompt.contains("\"mode\":\"passenger\""))
    }
}
