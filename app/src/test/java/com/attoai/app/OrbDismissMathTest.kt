package com.attoai.app

import com.attoai.app.core.OrbDismissMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Drag-to-close threshold of the floating orb: the orb is only thrown away when its centre crosses
 * the dock safe line, so a normal drag to the lowest resting spot still snaps back instead.
 */
class OrbDismissMathTest {

    private val density = 2.625f                    // 440dpi phone, same as the QA emulator
    private val screenH = 2340
    private val dockSafe = (96 * density).toInt()   // 252 px above the AC dock
    private val orbSize = (74 * density).toInt()    // 194 px

    @Test
    fun throwAwayLineIsTheDockSafeLine() {
        assertEquals(screenH - dockSafe, OrbDismissMath.zoneTopPx(screenH, dockSafe))
    }

    @Test
    fun restingAboveTheDockIsNeverArmedAndCrossingItIs() {
        val line = OrbDismissMath.zoneTopPx(screenH, dockSafe)
        val restingTop = screenH - orbSize - dockSafe          // lowest legal resting spot
        assertFalse(OrbDismissMath.isArmed(restingTop, orbSize, line))
        // The boundary is the top position whose centre sits exactly on the line.
        val boundaryTop = line - orbSize / 2
        assertFalse(OrbDismissMath.isArmed(boundaryTop - 1, orbSize, line))
        assertTrue(OrbDismissMath.isArmed(boundaryTop, orbSize, line))
        assertTrue(OrbDismissMath.isArmed(OrbDismissMath.dragBottomLimitPx(screenH, orbSize), orbSize, line))
    }

    @Test
    fun dragCanReachTheScreenEdgeSoTheLineIsReachable() {
        assertEquals(screenH - orbSize, OrbDismissMath.dragBottomLimitPx(screenH, orbSize))
        assertTrue(OrbDismissMath.dragBottomLimitPx(screenH, orbSize) > screenH - dockSafe - orbSize)
    }
}
