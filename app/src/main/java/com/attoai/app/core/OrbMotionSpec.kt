package com.attoai.app.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure motion model for the attoAI Sapphire Floating Voice Orb.
 *
 * Mirrors ATTOAI_ORB_MOTION_HANDOFF.md (UI/UX motion spec) so every timing curve can be
 * unit-tested on the JVM without Android or Compose. Rendering (VoiceOrb.kt) and the overlay
 * window (FloatingOrbService.kt) only read these numbers, they never invent their own.
 *
 * Performance contract: nothing here needs blur, shader, or RenderEffect — DiLink 3.0 safe.
 */
object OrbMotionSpec {

    // --- Wake word acknowledgement: one squash/stretch bounce -------------------------------
    const val WAKE_BOUNCE_MS = 420
    const val WAKE_BOUNCE_MAX_SCALE = 1.07f

    // --- Connecting / thinking / tool running: arc turns one full lap, then holds ----------
    const val SPIN_ONCE_MS = 1250

    // --- Listening: rim traveller + surface sweep + breathing ------------------------------
    const val LISTEN_RIM_MS = 2350
    const val LISTEN_SWEEP_MS = 2350
    const val LISTEN_BREATH_MS = 1350
    const val LISTEN_BREATH_MAX_SCALE = 1.115f
    const val LISTEN_SWEEP_BAND_WIDTH = 0.55f // fraction of sphere radius

    // --- Speaking: 4 rhythm-different bars + inner glass tilt ------------------------------
    val SPEAK_BAR_PERIODS_MS = intArrayOf(690, 770, 830, 900)
    val SPEAK_BAR_PHASE = FloatArray(4) { index -> index * 0.21f }
    const val SPEAK_BAR_MIN = 0.16f // fraction of sphere radius (half height)
    const val SPEAK_BAR_MAX = 0.52f
    const val SPEAK_TILT_MS = 1150
    const val SPEAK_TILT_MIN_DEG = -17f
    const val SPEAK_TILT_MAX_DEG = 22f

    // --- Alert / error: single expansion, then rest ----------------------------------------
    const val ALERT_PULSE_MS = 620
    const val ALERT_PULSE_MAX_SCALE = 1.18f

    // --- Touch & drag feedback -------------------------------------------------------------
    const val SNAP_BACK_MS = 220
    const val DRAG_COLLAPSE = 0.94f
    const val DRAG_TILT_MAX_DEG = 14f
    const val PRESS_SCALE = 0.97f

    /** Default simulated level when the platform gives no mic/TTS amplitude (spec 0.62). */
    const val DEFAULT_LEVEL = 0.62f
    /** Low-pass factor for audio level, so bars never jitter frame to frame. */
    const val LEVEL_SMOOTH = 0.22f

    private const val TWO_PI = 2.0 * PI

    fun clamp01(value: Float): Float = if (value < 0f) 0f else if (value > 1f) 1f else value

    fun easeOutCubic(t: Float): Float {
        val c = clamp01(t) - 1f
        return 1f + c * c * c
    }

    fun easeInOutSine(t: Float): Float =
        (0.5f - 0.5f * cos(PI * clamp01(t).toDouble())).toFloat()

    fun wrapDegrees(deg: Float): Float {
        val wrapped = deg % 360f
        return if (wrapped < 0f) wrapped + 360f else wrapped
    }

    /** 1.0 -> 1.115 -> 1.0 breathing, cycle [cycleMs]; t=0 sits at rest. */
    fun breathScale(t: Float, cycleMs: Int = LISTEN_BREATH_MS): Float {
        val phase = if (cycleMs <= 0) 0.0 else (t % cycleMs) / cycleMs.toDouble()
        val wave = (0.5 - 0.5 * cos(TWO_PI * phase)).toFloat()
        return 1f + (LISTEN_BREATH_MAX_SCALE - 1f) * wave
    }

    /** One squash/stretch bounce: 1.0 -> 1.07 -> 1.0 inside WAKE_BOUNCE_MS, then rests at 1.0. */
    fun wakeBounceScale(elapsedMs: Float, durationMs: Int = WAKE_BOUNCE_MS): Float {
        val p = clamp01(elapsedMs / durationMs.toFloat())
        val wave = sin(PI * p.toDouble()).toFloat()
        return 1f + (WAKE_BOUNCE_MAX_SCALE - 1f) * wave
    }

    /** Rotation for the loading arc: one lap in SPIN_ONCE_MS, then holds (no endless spinning). */
    fun spinDegrees(elapsedMs: Float, durationMs: Int = SPIN_ONCE_MS): Float =
        360f * clamp01(elapsedMs / durationMs.toFloat())

    /** Rim traveller position for listening: one lap every LISTEN_RIM_MS. */
    fun rimDegrees(elapsedMs: Float, periodMs: Int = LISTEN_RIM_MS): Float {
        if (periodMs <= 0) return 0f
        return wrapDegrees((elapsedMs % periodMs) / periodMs.toFloat() * 360f)
    }

    /** 0..1 position of the light band that sweeps across the glass surface. */
    fun sweepFraction(elapsedMs: Float, periodMs: Int = LISTEN_SWEEP_MS): Float {
        if (periodMs <= 0) return 0.5f
        return (elapsedMs % periodMs) / periodMs.toFloat()
    }

    /** Inner glass tilt while speaking: -17 deg -> +22 deg -> back, period SPEAK_TILT_MS. */
    fun tiltDegrees(elapsedMs: Float, periodMs: Int = SPEAK_TILT_MS): Float {
        if (periodMs <= 0) return 0f
        val phase = (elapsedMs % periodMs) / periodMs.toDouble()
        val mid = (SPEAK_TILT_MIN_DEG + SPEAK_TILT_MAX_DEG) / 2f
        val amp = (SPEAK_TILT_MAX_DEG - SPEAK_TILT_MIN_DEG) / 2f
        return mid - amp * cos(TWO_PI * phase).toFloat()
    }

    /**
     * Half-height of speaking bar [index] (0..3) as a fraction of the sphere radius.
     * Each bar runs its own period so the four never pulse in sync.
     */
    fun barHeightFraction(index: Int, elapsedMs: Float, level: Float = DEFAULT_LEVEL): Float {
        val period = SPEAK_BAR_PERIODS_MS[abs(index) % SPEAK_BAR_PERIODS_MS.size]
        val phase = (((elapsedMs % period) / period) + SPEAK_BAR_PHASE[abs(index) % SPEAK_BAR_PHASE.size]) % 1f
        val oscillation = (0.5f + 0.5f * sin(TWO_PI * phase.toDouble()).toFloat()).coerceIn(0f, 1f)
        val loudness = clamp01(level).coerceAtLeast(0.15f)
        return SPEAK_BAR_MIN + (SPEAK_BAR_MAX - SPEAK_BAR_MIN) * (0.35f + 0.65f * oscillation) * loudness
    }

    /** Ring scale for alert/error: 1.0 -> 1.18 -> 1.0 inside ALERT_PULSE_MS, then rests at 1.0. */
    fun alertScale(elapsedMs: Float, durationMs: Int = ALERT_PULSE_MS): Float {
        val p = clamp01(elapsedMs / durationMs.toFloat())
        return 1f + (ALERT_PULSE_MAX_SCALE - 1f) * sin(PI * p.toDouble()).toFloat()
    }

    /** Snap-back easing: fast start, soft landing (approx. the design's spring curve). */
    fun snapEase(t: Float): Float = easeOutCubic(t)

    /** Low-pass so a raw mic/TTS level does not make the bars buzz. */
    fun smoothLevel(previous: Float, target: Float, factor: Float = LEVEL_SMOOTH): Float {
        val f = clamp01(factor)
        return previous + (clamp01(target) - previous) * f
    }

    /** Overall scale for a touch press (0 at touch-down = full 0.97x). */
    fun pressScale(pressed: Boolean): Float = if (pressed) PRESS_SCALE else 1f

    /** Drag feedback: collapse 0..1 and tilt from the horizontal finger offset. */
    fun dragTiltDegrees(dxPx: Float, orbPx: Int): Float {
        if (orbPx <= 0) return 0f
        return (dxPx / orbPx * DRAG_TILT_MAX_DEG).coerceIn(-DRAG_TILT_MAX_DEG, DRAG_TILT_MAX_DEG)
    }

    fun dragCollapseScale(dragProgress: Float): Float =
        1f - (1f - DRAG_COLLAPSE) * clamp01(dragProgress)

    /** True when the state needs a per-frame clock (looping motion). */
    fun isContinuous(state: OrbState): Boolean = when (state) {
        OrbState.CONNECTING, OrbState.THINKING, OrbState.TOOL_RUNNING,
        OrbState.LISTENING, OrbState.SPEAKING, OrbState.WAITING -> true
        else -> false
    }

    /** One fall of sand in the WAITING hourglass. */
    const val HOURGLASS_MS = 1600f

    /** True when the state plays a one-shot animation on entry. */
    fun isOneShot(state: OrbState): Boolean = when (state) {
        OrbState.WAKE_HEARD, OrbState.ALERT, OrbState.ERROR -> true
        else -> false
    }
}
