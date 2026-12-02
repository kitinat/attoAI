package com.attoai.app

import com.attoai.app.core.OrbMotionSpec
import com.attoai.app.core.OrbState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the orb motion curves (ATTOAI_ORB_MOTION_HANDOFF.md).
 * Guards the durations/ranges UI/UX signed off, so a later tweak cannot silently drift.
 */
class OrbMotionMathTest {

    private val eps = 0.001f

    @Test
    fun `breathing rests at 1 and peaks at 1_115`() {
        assertEquals(1f, OrbMotionSpec.breathScale(0f), eps)
        val half = OrbMotionSpec.LISTEN_BREATH_MS / 2f
        assertEquals(
            OrbMotionSpec.LISTEN_BREATH_MAX_SCALE,
            OrbMotionSpec.breathScale(half),
            eps
        )
        // never exceeds the documented maximum
        var max = 1f
        for (ms in 0..2000) {
            max = maxOf(max, OrbMotionSpec.breathScale(ms.toFloat()))
        }
        assertTrue(max <= OrbMotionSpec.LISTEN_BREATH_MAX_SCALE + eps)
    }

    @Test
    fun `wake bounce peaks at 1_07 and settles back to 1`() {
        assertEquals(1f, OrbMotionSpec.wakeBounceScale(0f), eps)
        assertEquals(
            OrbMotionSpec.WAKE_BOUNCE_MAX_SCALE,
            OrbMotionSpec.wakeBounceScale(OrbMotionSpec.WAKE_BOUNCE_MS / 2f),
            eps
        )
        assertEquals(1f, OrbMotionSpec.wakeBounceScale(OrbMotionSpec.WAKE_BOUNCE_MS.toFloat()), eps)
        assertEquals(1f, OrbMotionSpec.wakeBounceScale(5000f), eps)
    }

    @Test
    fun `loading arc turns one full lap then holds`() {
        assertEquals(0f, OrbMotionSpec.spinDegrees(0f), eps)
        assertEquals(180f, OrbMotionSpec.spinDegrees(OrbMotionSpec.SPIN_ONCE_MS / 2f), eps)
        assertEquals(360f, OrbMotionSpec.spinDegrees(OrbMotionSpec.SPIN_ONCE_MS.toFloat()), eps)
        assertEquals(360f, OrbMotionSpec.spinDegrees(9000f), eps)
    }

    @Test
    fun `rim traveller stays inside one revolution`() {
        for (ms in 0..5000 step 37) {
            val deg = OrbMotionSpec.rimDegrees(ms.toFloat())
            assertTrue("deg=$deg", deg >= 0f && deg < 360f)
        }
        assertEquals(180f, OrbMotionSpec.rimDegrees(OrbMotionSpec.LISTEN_RIM_MS / 2f), 0.5f)
    }

    @Test
    fun `glass sweep maps the full surface`() {
        assertEquals(0f, OrbMotionSpec.sweepFraction(0f), eps)
        assertTrue(OrbMotionSpec.sweepFraction(OrbMotionSpec.LISTEN_SWEEP_MS * 0.75f) > 0.7f)
        for (ms in 0..3000 step 53) {
            val f = OrbMotionSpec.sweepFraction(ms.toFloat())
            assertTrue("f=$f", f >= 0f && f <= 1f)
        }
    }

    @Test
    fun `speaking tilt sweeps the documented -17 to +22 degrees`() {
        var min = 0f
        var max = 0f
        for (ms in 0..OrbMotionSpec.SPEAK_TILT_MS step 5) {
            val deg = OrbMotionSpec.tiltDegrees(ms.toFloat())
            min = minOf(min, deg)
            max = maxOf(max, deg)
        }
        assertEquals(OrbMotionSpec.SPEAK_TILT_MIN_DEG, min, 0.6f)
        assertEquals(OrbMotionSpec.SPEAK_TILT_MAX_DEG, max, 0.6f)
    }

    @Test
    fun `four speaking bars run out of phase inside the level bound`() {
        val t = 137f
        val heights = (0 until 4).map { OrbMotionSpec.barHeightFraction(it, t, 0.62f) }
        heights.forEach {
            assertTrue("height=$it", it >= OrbMotionSpec.SPEAK_BAR_MIN - eps && it <= OrbMotionSpec.SPEAK_BAR_MAX + eps)
        }
        // at least two bars differ visibly -> not a single pulsing block
        assertTrue(heights.max() - heights.min() > 0.03f)
        // louder level => taller bars on average
        val quiet = (0 until 4).map { OrbMotionSpec.barHeightFraction(it, t, 0.2f) }.average()
        val loud = (0 until 4).map { OrbMotionSpec.barHeightFraction(it, t, 1.0f) }.average()
        assertTrue(loud > quiet)
    }

    @Test
    fun `alert ring expands once and rests on the rim`() {
        assertEquals(1f, OrbMotionSpec.alertScale(0f), eps)
        assertEquals(
            OrbMotionSpec.ALERT_PULSE_MAX_SCALE,
            OrbMotionSpec.alertScale(OrbMotionSpec.ALERT_PULSE_MS / 2f),
            eps
        )
        assertEquals(1f, OrbMotionSpec.alertScale(OrbMotionSpec.ALERT_PULSE_MS.toFloat()), eps)
        assertEquals(1f, OrbMotionSpec.alertScale(4000f), eps)
    }

    @Test
    fun `drag tilt and collapse follow the finger`() {
        assertEquals(0f, OrbMotionSpec.dragTiltDegrees(0f, 200), eps)
        assertEquals(
            OrbMotionSpec.DRAG_TILT_MAX_DEG,
            OrbMotionSpec.dragTiltDegrees(10_000f, 200),
            eps
        )
        assertEquals(
            -OrbMotionSpec.DRAG_TILT_MAX_DEG,
            OrbMotionSpec.dragTiltDegrees(-10_000f, 200),
            eps
        )
        assertEquals(1f, OrbMotionSpec.dragCollapseScale(0f), eps)
        assertEquals(OrbMotionSpec.DRAG_COLLAPSE, OrbMotionSpec.dragCollapseScale(1f), eps)
    }

    @Test
    fun `snap back eases out monotonically to the target`() {
        assertEquals(0f, OrbMotionSpec.snapEase(0f), eps)
        assertEquals(1f, OrbMotionSpec.snapEase(1f), eps)
        var previous = 0f
        for (step in 0..20) {
            val v = OrbMotionSpec.snapEase(step / 20f)
            assertTrue("non monotonic at $step", v >= previous - eps)
            previous = v
        }
        // decelerating: most of the distance covered in the first half
        assertTrue(OrbMotionSpec.snapEase(0.5f) > 0.75f)
    }

    @Test
    fun `audio level smoothing approaches the target without overshoot`() {
        var level = 0f
        repeat(30) { level = OrbMotionSpec.smoothLevel(level, 1f) }
        assertTrue(level > 0.95f && level <= 1f)
        assertEquals(0f, OrbMotionSpec.smoothLevel(0f, 1f, factor = 0f), eps)
        assertEquals(1f, OrbMotionSpec.smoothLevel(0f, 1f, factor = 1f), eps)
    }

    @Test
    fun `state motion classification matches the spec`() {
        listOf(
            OrbState.CONNECTING, OrbState.THINKING, OrbState.TOOL_RUNNING,
            OrbState.LISTENING, OrbState.SPEAKING
        ).forEach { assertTrue("$it should loop", OrbMotionSpec.isContinuous(it)) }

        listOf(OrbState.WAKE_HEARD, OrbState.ALERT, OrbState.ERROR).forEach {
            assertTrue("$it should be one-shot", OrbMotionSpec.isOneShot(it))
            assertFalse("$it must not loop", OrbMotionSpec.isContinuous(it))
        }

        // resting states must stay still (spec: idle/muted/offline never animate)
        listOf(OrbState.IDLE, OrbState.MUTED, OrbState.OFFLINE).forEach {
            assertFalse("$it must not loop", OrbMotionSpec.isContinuous(it))
            assertFalse("$it must not be one-shot", OrbMotionSpec.isOneShot(it))
        }
    }
}
