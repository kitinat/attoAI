package com.attoai.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.attoai.app.R
import com.attoai.app.core.OrbMotionSpec
import com.attoai.app.core.OrbState

/**
 * Sapphire optical-glass Voice Orb — motion edition.
 *
 * Implements ATTOAI_ORB_MOTION_HANDOFF.md: breathing while listening, a light band sweeping the
 * glass, a rim traveller, four rhythm-different bars while speaking, a one-shot bounce on the wake
 * word, a one-shot alert expansion, a tilt that follows the finger while dragging, and a static
 * fallback when the system asks for reduced motion.
 *
 * Performance contract: transforms + gradients + stroked arcs only (no blur, no RenderEffect, no
 * shader allocation in the draw pass) — safe for the DiLink 3.0 head unit.
 */
@Composable
fun VoiceOrb(
    state: OrbState,
    modifier: Modifier = Modifier,
    visualSize: Dp = 64.dp,
    hitSize: Dp = 74.dp,
    alphaOverride: Float = 1f,
    interactive: Boolean = true,
    audioLevel: Float = OrbMotionSpec.DEFAULT_LEVEL,
    dragTiltDeg: Float = 0f,
    dragCollapse: Float = 0f,
    reduceMotion: Boolean? = null,
    onTap: () -> Unit = {},
    onDoubleTap: () -> Unit = {},
    onLongPress: () -> Unit = {}
) {
    val reduced = reduceMotion ?: rememberReduceMotion()
    val looping = !reduced && OrbMotionSpec.isContinuous(state)
    val t = rememberOrbClockMs(looping).toFloat()

    val breath = if (reduced) 1f else OrbMotionSpec.breathScale(t)
    val wake = if (state == OrbState.WAKE_HEARD && !reduced) {
        OrbMotionSpec.wakeBounceScale(t)
    } else {
        1f
    }
    val alertPop = if ((state == OrbState.ALERT || state == OrbState.ERROR) && !reduced) {
        OrbMotionSpec.alertScale(t)
    } else {
        1f
    }

    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = OrbMotionSpec.pressScale(pressed),
        animationSpec = tween(durationMillis = 160),
        label = "orb_press_scale"
    )
    val collapseScale by animateFloatAsState(
        targetValue = OrbMotionSpec.dragCollapseScale(dragCollapse),
        animationSpec = tween(durationMillis = 140),
        label = "orb_drag_collapse"
    )
    val dragTilt by animateFloatAsState(
        targetValue = dragTiltDeg,
        animationSpec = tween(durationMillis = 140),
        label = "orb_drag_tilt"
    )

    val ringColor = orbRingColor(state)
    val finalAlpha = alphaOverride * when (state) {
        OrbState.MUTED -> 0.56f
        OrbState.OFFLINE -> 0.72f
        else -> 1f
    }

    val orbInnerSize = visualSize * 0.84f
    val innerScale = breath * wake * alertPop * pressScale * collapseScale
    val innerTilt = dragTilt + if (state == OrbState.SPEAKING && !reduced) OrbMotionSpec.tiltDegrees(t) else 0f

    val gestureMod = if (interactive) {
        Modifier.pointerInput(Unit) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { onTap() },
                onDoubleTap = { onDoubleTap() },
                onLongPress = { onLongPress() }
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(maxOf(hitSize, visualSize))
            .alpha(finalAlpha)
            .then(gestureMod),
        contentAlignment = Alignment.Center
    ) {
        // Radial aura breathing behind the glass (gradient only, no blur)
        Canvas(modifier = Modifier.size(visualSize)) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val auraR = radius * 0.98f * if (state == OrbState.LISTENING && !reduced) breath else 1f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        ringColor.copy(alpha = if (state == OrbState.IDLE) 0.26f else 0.40f),
                        AttoTokens.AccentDeep.copy(alpha = 0.14f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = auraR
                ),
                radius = auraR,
                center = center
            )
        }

        // Bundled optical glass Sapphire artwork — transformed, never re-drawn
        Image(
            painter = painterResource(id = R.drawable.sapphire_orb_circle),
            contentDescription = orbStateThaiLabel(state),
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(orbInnerSize)
                .graphicsLayer {
                    scaleX = innerScale
                    scaleY = innerScale
                    rotationZ = innerTilt
                }
                .clip(CircleShape)
        )

        // Motion overlay: rim traveller, glass sweep, rhythm bars, marks
        Canvas(modifier = Modifier.size(visualSize)) {
            val radius = size.minDimension / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val sphereR = radius * 0.84f
            val amber = Color(0xFFFFB020)

            // Base rim
            drawCircle(
                color = ringColor.copy(alpha = if (state == OrbState.IDLE) 0.50f else 0.80f),
                radius = sphereR,
                center = center,
                style = Stroke(width = 1.6.dp.toPx())
            )

            when (state) {
                OrbState.IDLE -> Unit

                OrbState.WAKE_HEARD, OrbState.LISTENING -> {
                    // Travelling rim highlight: one lap per LISTEN_RIM_MS
                    val rimStart = if (reduced) 0f else OrbMotionSpec.rimDegrees(t)
                    val arcInset = radius * 0.03f
                    drawArc(
                        brush = Brush.sweepGradient(
                            colors = listOf(
                                Color.Transparent,
                                AttoTokens.AccentCyan.copy(alpha = 0.15f),
                                AttoTokens.AccentCyan.copy(alpha = 0.95f),
                                Color.Transparent
                            ),
                            center = center
                        ),
                        startAngle = rimStart,
                        sweepAngle = 62f,
                        useCenter = false,
                        topLeft = Offset(arcInset, arcInset),
                        size = Size(size.width - arcInset * 2, size.height - arcInset * 2),
                        style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round)
                    )

                    if (state == OrbState.LISTENING) {
                        // Light band sweeping across the glass surface
                        val sweepX = if (reduced) {
                            center.x
                        } else {
                            center.x + sphereR * (OrbMotionSpec.sweepFraction(t) * 2.4f - 1.2f)
                        }
                        val bandHalf = sphereR * OrbMotionSpec.LISTEN_SWEEP_BAND_WIDTH
                        val glass = Path().apply {
                            addOval(
                                Rect(
                                    center.x - sphereR, center.y - sphereR,
                                    center.x + sphereR, center.y + sphereR
                                )
                            )
                        }
                        clipPath(glass) {
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = 0.30f),
                                        AttoTokens.AccentCyan.copy(alpha = 0.18f),
                                        Color.Transparent
                                    ),
                                    startX = sweepX - bandHalf,
                                    endX = sweepX + bandHalf
                                ),
                                topLeft = Offset(sweepX - bandHalf, center.y - sphereR),
                                size = Size(bandHalf * 2f, sphereR * 2f)
                            )
                        }
                    }
                }

                OrbState.CONNECTING, OrbState.THINKING, OrbState.TOOL_RUNNING -> {
                    val inset = radius * 0.06f
                    val start = if (reduced) 0f else OrbMotionSpec.spinDegrees(t)
                    drawArc(
                        color = ringColor,
                        startAngle = start,
                        sweepAngle = 115f,
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2, size.height - inset * 2),
                        style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                OrbState.SPEAKING -> {
                    // Fixed frame; only the 4 bars and the inner glass move
                    drawCircle(
                        color = Color(0x88080911),
                        radius = sphereR * 0.50f,
                        center = center
                    )
                    val barGap = sphereR * 0.36f
                    val barWidth = (sphereR * 0.135f).coerceAtLeast(3.dp.toPx())
                    for (index in 0 until 4) {
                        val offsetX = (index - 1.5f) * barGap
                        val halfHeight = sphereR *
                            OrbMotionSpec.barHeightFraction(index, if (reduced) 0f else t, audioLevel)
                        drawLine(
                            color = AttoTokens.StatusOk,
                            start = Offset(center.x + offsetX, center.y - halfHeight),
                            end = Offset(center.x + offsetX, center.y + halfHeight),
                            strokeWidth = barWidth,
                            cap = StrokeCap.Round
                        )
                    }
                }

                OrbState.ALERT, OrbState.ERROR -> {
                    // One expanding ring (620 ms) then rest on the base rim
                    drawCircle(
                        color = ringColor.copy(alpha = if (alertPop > 1.001f) 0.85f else 0.55f),
                        radius = sphereR * alertPop,
                        center = center,
                        style = Stroke(width = 2.4.dp.toPx())
                    )
                    val markR = sphereR * 0.30f
                    if (state == OrbState.ALERT) {
                        // Exclamation mark
                        drawLine(
                            color = ringColor,
                            start = Offset(center.x, center.y - markR),
                            end = Offset(center.x, center.y + markR * 0.25f),
                            strokeWidth = 3.2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawCircle(
                            color = ringColor,
                            radius = 2.dp.toPx(),
                            center = Offset(center.x, center.y + markR * 0.72f)
                        )
                    } else {
                        // Cross mark
                        drawLine(
                            color = ringColor,
                            start = Offset(center.x - markR, center.y - markR),
                            end = Offset(center.x + markR, center.y + markR),
                            strokeWidth = 3.2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = ringColor,
                            start = Offset(center.x + markR, center.y - markR),
                            end = Offset(center.x - markR, center.y + markR),
                            strokeWidth = 3.2.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }

                OrbState.MUTED -> {
                    val d = sphereR * 0.46f
                    drawLine(
                        color = AttoTokens.StatusDanger,
                        start = Offset(center.x - d, center.y - d),
                        end = Offset(center.x + d, center.y + d),
                        strokeWidth = 3.4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                OrbState.WAITING -> {
                    // Amber hourglass: two triangles + a slow sand dot, no blur/RenderEffect.
                    val glassW = sphereR * 0.52f
                    val glassH = sphereR * 0.66f
                    drawRoundRect(
                        color = amber.copy(alpha = 0.20f),
                        topLeft = androidx.compose.ui.geometry.Offset(center.x - glassW, center.y - glassH),
                        size = androidx.compose.ui.geometry.Size(glassW * 2f, glassH * 2f),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(glassW * 0.30f)
                    )
                    val top = Path().apply {
                        moveTo(center.x - glassW * 0.78f, center.y - glassH * 0.74f)
                        lineTo(center.x + glassW * 0.78f, center.y - glassH * 0.74f)
                        lineTo(center.x, center.y + glassH * 0.02f)
                        close()
                    }
                    val bottom = Path().apply {
                        moveTo(center.x - glassW * 0.78f, center.y + glassH * 0.74f)
                        lineTo(center.x + glassW * 0.78f, center.y + glassH * 0.74f)
                        lineTo(center.x, center.y - glassH * 0.02f)
                        close()
                    }
                    drawPath(top, color = amber)
                    drawPath(bottom, color = amber)
                    // Sand falling: a dot that drifts to the lower bulb while the state is active.
                    val sandY = center.y + glassH * (0.06f + 0.62f * ((t / OrbMotionSpec.HOURGLASS_MS) % 1f))
                    drawCircle(color = amber, radius = sphereR * 0.075f, center = androidx.compose.ui.geometry.Offset(center.x, sandY))
                }

                OrbState.OFFLINE -> {
                    // Dashed standby rim, still and readable
                    drawCircle(
                        color = ringColor.copy(alpha = 0.70f),
                        radius = sphereR,
                        center = center,
                        style = Stroke(
                            width = 1.8.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(
                                floatArrayOf(5.dp.toPx(), 4.dp.toPx()), 0f
                            )
                        )
                    )
                }
            }
        }
    }
}

private fun orbRingColor(state: OrbState): Color = when (state) {
    OrbState.IDLE -> AttoTokens.AccentPrimary
    OrbState.WAKE_HEARD -> AttoTokens.AccentCyan
    OrbState.CONNECTING -> AttoTokens.AccentPrimary
    OrbState.LISTENING -> AttoTokens.AccentCyan
    OrbState.THINKING -> Color(0xFFA78BFA)
    OrbState.SPEAKING -> AttoTokens.StatusOk
    OrbState.TOOL_RUNNING -> AttoTokens.StatusOk
    OrbState.ALERT -> AttoTokens.StatusWarn
    OrbState.WAITING -> Color(0xFFFFB020)
    OrbState.MUTED -> AttoTokens.TextMuted
    OrbState.OFFLINE -> AttoTokens.TextMuted
    OrbState.ERROR -> AttoTokens.StatusDanger
}

/** Frame-clock time base: only runs while the state actually animates. */
@Composable
private fun rememberOrbClockMs(running: Boolean): Long {
    if (!running) return 0L
    val clock = produceState(0L, running) {
        val startNanos = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                value = (now - startNanos) / 1_000_000L
            }
        }
    }
    return clock.value
}

/** Honors the system "remove animations" / animator duration scale = 0 setting. */
@Composable
private fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching { !ValueAnimator.areAnimatorsEnabled() }.getOrDefault(false)
    }
}

fun orbStateThaiLabel(state: OrbState): String = when (state) {
    OrbState.IDLE -> "พร้อมฟัง · แตะเพื่อคุย"
    OrbState.WAKE_HEARD -> "ได้ยินคำเรียกแล้ว..."
    OrbState.CONNECTING -> "กำลังเชื่อมต่อ..."
    OrbState.LISTENING -> "กำลังฟังสด..."
    OrbState.THINKING -> "กำลังคิด..."
    OrbState.SPEAKING -> "กำลังตอบ (แตะเพื่อขัดจังหวะ)"
    OrbState.TOOL_RUNNING -> "กำลังสั่งงานรถ..."
    OrbState.ALERT -> "มีการแจ้งเตือนรถ"
    OrbState.MUTED -> "ปิดเสียงอยู่"
    OrbState.OFFLINE -> "โหมดออฟไลน์"
    OrbState.ERROR -> "เกิดข้อผิดพลาด"
    OrbState.WAITING -> "ติดลิมิต · กำลังรอสักครู่"
}
