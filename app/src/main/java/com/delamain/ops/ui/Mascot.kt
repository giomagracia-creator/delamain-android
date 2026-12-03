package com.delamain.ops.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import com.delamain.ops.data.DelEmotion
import com.delamain.ops.data.DelamainAvatarState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Mascot palette: warm clay body, ice-white eyes, one glow colour per mood. */
private val BodyTop = Color(0xFFFF9466)
private val BodyBottom = Color(0xFFD9583A)
private val BodyEdge = Color(0xFFFFB48F)
private val FaceScreen = Color(0xFF120D12)
private val EyeColor = Color(0xFFFFF4EA)
private val Blush = Color(0x66FF6F91)

private fun moodGlow(state: DelamainAvatarState): Color = when (state) {
    DelamainAvatarState.IDLE -> Color(0xFFFF8A5B)
    DelamainAvatarState.LISTENING -> Color(0xFF3DDCFF)
    DelamainAvatarState.THINKING -> Color(0xFFA98BFF)
    DelamainAvatarState.SPEAKING -> Color(0xFFFFC46B)
    DelamainAvatarState.APPROVAL_REQUIRED -> Color(0xFFFFB300)
    DelamainAvatarState.WORKING -> Color(0xFF4DF2C4)
    DelamainAvatarState.HAPPY -> Color(0xFF7CFF8A)
    DelamainAvatarState.CONFUSED -> Color(0xFFFF5C7A)
}

/** Short label for what the mascot is doing, shown under it. */
fun moodLabel(state: DelamainAvatarState): String = when (state) {
    DelamainAvatarState.IDLE -> "ready"
    DelamainAvatarState.LISTENING -> "listening"
    DelamainAvatarState.THINKING -> "thinking"
    DelamainAvatarState.SPEAKING -> "talking"
    DelamainAvatarState.APPROVAL_REQUIRED -> "needs your ok"
    DelamainAvatarState.WORKING -> "working"
    DelamainAvatarState.HAPPY -> "done!"
    DelamainAvatarState.CONFUSED -> "hmm…"
}

fun moodColor(state: DelamainAvatarState): Color = moodGlow(state)

/**
 * Del, Delamain's mascot: a friendly floating block robot drawn entirely in code.
 * Every mood has its own eyes, mouth, antenna and glow; it bobs, blinks, looks around
 * and lip-syncs to the voice amplitude while speaking.
 */
@Composable
fun DelMascot(
    state: DelamainAvatarState,
    audioAmplitude: Float,
    modifier: Modifier = Modifier,
    emotion: DelEmotion = DelEmotion.NEUTRAL,
    /** Extra lean in degrees, e.g. while flying across the screen. */
    lean: Float = 0f
) {
    val infinite = rememberInfiniteTransition(label = "del")

    // Free-running clock (radians) that drives bobbing, wandering eyes and orbits.
    val t by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(3600, easing = LinearEasing)),
        label = "clock"
    )
    val fast by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "fast"
    )
    // 1 = eyes open, ~0 = closed. Blinks briefly every ~4.2 s.
    val blink by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 4200
                1f at 0
                1f at 3900
                0.08f at 3990
                1f at 4100
            }
        ),
        label = "blink"
    )

    // Occasional cheeky wink while idle (left eye only), every ~9 s.
    val wink by infinite.animateFloat(
        initialValue = 1f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            keyframes {
                durationMillis = 9300
                1f at 0
                1f at 8700
                0.08f at 8850
                0.08f at 9050
                1f at 9200
            }
        ),
        label = "wink"
    )
    val showsEmotion = emotion != DelEmotion.NEUTRAL &&
        (state == DelamainAvatarState.IDLE || state == DelamainAvatarState.SPEAKING || state == DelamainAvatarState.HAPPY)
    val glow by animateColorAsState(
        if (showsEmotion) emotionGlow(emotion) else moodGlow(state),
        tween(450),
        label = "glow"
    )
    val ampRaw by animateFloatAsState(
        if (audioAmplitude.isNaN()) 0f else audioAmplitude.coerceIn(0f, 1f),
        spring(),
        label = "amp"
    )
    val amp = ampRaw.coerceIn(0f, 1f)
    val tilt by animateFloatAsState(
        when (state) {
            DelamainAvatarState.CONFUSED -> -9f
            DelamainAvatarState.THINKING -> 5f
            DelamainAvatarState.LISTENING -> -4f
            else -> 0f
        },
        spring(dampingRatio = 0.45f),
        label = "tilt"
    )
    val squash by animateFloatAsState(
        if (state == DelamainAvatarState.HAPPY) 1f else 0f,
        spring(dampingRatio = 0.3f, stiffness = 300f),
        label = "squash"
    )

    Canvas(modifier = modifier) {
        val s = size.minDimension
        val cx = size.width / 2f
        val bobSpeed = if (state == DelamainAvatarState.HAPPY || state == DelamainAvatarState.WORKING) 2f else 1f
        val bob = sin(t * bobSpeed) * s * 0.025f + (if (state == DelamainAvatarState.HAPPY) -abs(sin(fast)) * s * 0.04f else 0f)
        val cy = size.height * 0.47f + bob

        // Soft glow behind the body.
        drawCircle(
            brush = Brush.radialGradient(
                listOf(glow.copy(alpha = 0.38f), glow.copy(alpha = 0.10f), Color.Transparent),
                center = Offset(cx, cy),
                radius = s * 0.58f
            ),
            radius = s * 0.58f,
            center = Offset(cx, cy)
        )

        // Listening: rings that pulse with your voice.
        if (state == DelamainAvatarState.LISTENING) {
            for (i in 0..2) {
                val phase = ((t / (2 * PI).toFloat()) * 3f + i / 3f) % 1f
                drawCircle(
                    color = glow.copy(alpha = ((1f - phase) * (0.35f + amp * 0.5f)).coerceIn(0f, 1f)),
                    radius = s * (0.36f + phase * 0.22f + amp * 0.05f),
                    center = Offset(cx, cy),
                    style = Stroke(width = s * 0.008f)
                )
            }
        }

        // Ground shadow that shrinks as Del floats up.
        drawOval(
            color = Color.Black.copy(alpha = 0.35f),
            topLeft = Offset(cx - s * 0.2f + bob * 0.4f, size.height * 0.9f),
            size = Size(s * 0.4f - bob * 0.8f, s * 0.05f)
        )

        val headW = s * 0.6f * (1f + squash * 0.06f)
        val headH = s * 0.5f * (1f - squash * 0.05f)
        val head = Rect(cx - headW / 2, cy - headH / 2, cx + headW / 2, cy + headH / 2)

        rotate(tilt + lean, pivot = Offset(cx, cy)) {
            drawAntenna(state, head, s, glow, t, fast)
            drawEars(head, s, state, fast)

            // Body block.
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(BodyTop, BodyBottom), startY = head.top, endY = head.bottom),
                topLeft = head.topLeft,
                size = head.size,
                cornerRadius = CornerRadius(s * 0.13f)
            )
            drawRoundRect(
                color = BodyEdge.copy(alpha = 0.55f),
                topLeft = head.topLeft,
                size = head.size,
                cornerRadius = CornerRadius(s * 0.13f),
                style = Stroke(width = s * 0.008f)
            )
            // Glossy highlight.
            drawRoundRect(
                color = Color.White.copy(alpha = 0.16f),
                topLeft = Offset(head.left + s * 0.05f, head.top + s * 0.025f),
                size = Size(headW * 0.5f, s * 0.04f),
                cornerRadius = CornerRadius(s * 0.02f)
            )

            // Face screen.
            val face = Rect(head.left + s * 0.06f, head.top + s * 0.07f, head.right - s * 0.06f, head.bottom - s * 0.06f)
            drawRoundRect(
                color = FaceScreen,
                topLeft = face.topLeft,
                size = face.size,
                cornerRadius = CornerRadius(s * 0.09f)
            )
            drawRoundRect(
                brush = Brush.verticalGradient(listOf(glow.copy(alpha = 0.10f), Color.Transparent), startY = face.top, endY = face.bottom),
                topLeft = face.topLeft,
                size = face.size,
                cornerRadius = CornerRadius(s * 0.09f)
            )

            if (showsEmotion) {
                drawEmotionFace(emotion, state == DelamainAvatarState.SPEAKING, face, s, t, fast, blink, amp, glow)
            } else {
                drawFace(state, face, s, t, fast, blink, amp, glow, if (state == DelamainAvatarState.IDLE) wink else 1f)
            }
        }
    }
}

private fun DrawScope.drawAntenna(state: DelamainAvatarState, head: Rect, s: Float, glow: Color, t: Float, fast: Float) {
    val baseX = head.center.x
    val sway = when (state) {
        DelamainAvatarState.WORKING -> sin(fast) * s * 0.02f
        DelamainAvatarState.CONFUSED -> sin(fast * 2) * s * 0.03f
        else -> sin(t) * s * 0.012f
    }
    val tip = Offset(baseX + sway, head.top - s * 0.13f)
    drawLine(BodyBottom, Offset(baseX, head.top), tip, strokeWidth = s * 0.018f, cap = StrokeCap.Round)
    val pulse = 0.75f + 0.25f * sin(fast)
    drawCircle(glow.copy(alpha = 0.35f * pulse), radius = s * 0.05f, center = tip)
    drawCircle(glow, radius = s * 0.028f, center = tip)

    // Thinking: little orbiting dots around the antenna tip.
    if (state == DelamainAvatarState.THINKING) {
        for (i in 0..2) {
            val a = fast + i * (2 * PI / 3).toFloat()
            drawCircle(
                glow.copy(alpha = 0.9f),
                radius = s * 0.011f,
                center = Offset(tip.x + cos(a) * s * 0.06f, tip.y + sin(a) * s * 0.03f)
            )
        }
    }
}

private fun DrawScope.drawEars(head: Rect, s: Float, state: DelamainAvatarState, fast: Float) {
    val wiggle = if (state == DelamainAvatarState.HAPPY) sin(fast * 2) * s * 0.01f else 0f
    val earW = s * 0.05f
    val earH = s * 0.16f
    listOf(head.left - earW * 0.7f, head.right - earW * 0.3f).forEachIndexed { i, x ->
        drawRoundRect(
            color = BodyBottom,
            topLeft = Offset(x, head.center.y - earH / 2 + if (i == 0) wiggle else -wiggle),
            size = Size(earW, earH),
            cornerRadius = CornerRadius(earW / 2)
        )
    }
}

private fun DrawScope.drawFace(
    state: DelamainAvatarState,
    face: Rect,
    s: Float,
    t: Float,
    fast: Float,
    blink: Float,
    amp: Float,
    glow: Color,
    leftWink: Float = 1f
) {
    // Where the eyes look.
    val look = when (state) {
        DelamainAvatarState.THINKING -> Offset(s * 0.025f, -s * 0.025f)
        DelamainAvatarState.WORKING -> Offset(sin(fast) * s * 0.02f, s * 0.012f)
        DelamainAvatarState.IDLE -> Offset(sin(t) * s * 0.018f, cos(t * 0.5f) * s * 0.006f)
        else -> Offset.Zero
    }
    val eyeY = face.top + face.height * 0.42f + look.y
    val eyeGap = face.width * 0.2f
    val leftEye = Offset(face.center.x - eyeGap + look.x, eyeY)
    val rightEye = Offset(face.center.x + eyeGap + look.x, eyeY)
    val eyeW = s * 0.065f
    val eyeH = s * 0.10f
    val mouthY = face.top + face.height * 0.74f
    val stroke = s * 0.022f

    when (state) {
        DelamainAvatarState.HAPPY -> {
            // ^ ^ eyes and a big open grin.
            listOf(leftEye, rightEye).forEach { c ->
                val p = Path().apply {
                    moveTo(c.x - eyeW * 0.7f, c.y + eyeH * 0.15f)
                    quadraticBezierTo(c.x, c.y - eyeH * 0.55f, c.x + eyeW * 0.7f, c.y + eyeH * 0.15f)
                }
                drawPath(p, EyeColor, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            val grin = Path().apply {
                moveTo(face.center.x - s * 0.08f, mouthY - s * 0.02f)
                quadraticBezierTo(face.center.x, mouthY + s * 0.09f, face.center.x + s * 0.08f, mouthY - s * 0.02f)
                close()
            }
            drawPath(grin, glow)
            drawBlush(leftEye, rightEye, s)
        }

        DelamainAvatarState.CONFUSED -> {
            // One eye squints, the other goes wide; wobbly mouth.
            drawEye(leftEye, eyeW * 0.9f, eyeH * 0.45f * blink)
            drawEye(rightEye, eyeW * 1.1f, eyeH * 1.1f * blink)
            drawLine(EyeColor, Offset(leftEye.x - eyeW, leftEye.y - eyeH * 0.8f), Offset(leftEye.x + eyeW * 0.6f, leftEye.y - eyeH * 0.6f), stroke * 0.7f, StrokeCap.Round)
            drawWavyMouth(face.center.x, mouthY, s, fast, glow)
        }

        DelamainAvatarState.APPROVAL_REQUIRED -> {
            // Hopeful eyes with worried brows looking right at you.
            drawEye(leftEye, eyeW * 1.05f, eyeH * 1.05f * blink)
            drawEye(rightEye, eyeW * 1.05f, eyeH * 1.05f * blink)
            drawLine(EyeColor, Offset(leftEye.x - eyeW, leftEye.y - eyeH * 0.75f), Offset(leftEye.x + eyeW * 0.6f, leftEye.y - eyeH * 0.95f), stroke * 0.7f, StrokeCap.Round)
            drawLine(EyeColor, Offset(rightEye.x + eyeW, rightEye.y - eyeH * 0.75f), Offset(rightEye.x - eyeW * 0.6f, rightEye.y - eyeH * 0.95f), stroke * 0.7f, StrokeCap.Round)
            drawWavyMouth(face.center.x, mouthY, s, fast * 0.5f, glow)
        }

        DelamainAvatarState.LISTENING -> {
            drawEye(leftEye, eyeW * 1.1f, eyeH * 1.15f * blink)
            drawEye(rightEye, eyeW * 1.1f, eyeH * 1.15f * blink)
            drawCircle(glow, radius = s * (0.022f + amp * 0.02f), center = Offset(face.center.x, mouthY), style = Stroke(stroke * 0.8f))
        }

        DelamainAvatarState.SPEAKING -> {
            drawEye(leftEye, eyeW, eyeH * blink)
            drawEye(rightEye, eyeW, eyeH * blink)
            val open = s * (0.012f + (0.3f + 0.7f * abs(sin(fast * 1.7f))) * (0.02f + amp * 0.05f))
            drawRoundRect(
                color = glow,
                topLeft = Offset(face.center.x - s * 0.06f, mouthY - open / 2),
                size = Size(s * 0.12f, open),
                cornerRadius = CornerRadius(open / 2)
            )
            drawBlush(leftEye, rightEye, s)
        }

        DelamainAvatarState.THINKING -> {
            drawEye(leftEye, eyeW, eyeH * 0.8f * blink)
            drawEye(rightEye, eyeW, eyeH * 0.8f * blink)
            val shift = sin(t * 2) * s * 0.02f
            drawLine(glow, Offset(face.center.x - s * 0.04f + shift, mouthY), Offset(face.center.x + s * 0.03f + shift, mouthY - s * 0.008f), stroke, StrokeCap.Round)
        }

        DelamainAvatarState.WORKING -> {
            // Focused: slightly narrowed eyes, determined little mouth.
            drawEye(leftEye, eyeW, eyeH * 0.65f * blink)
            drawEye(rightEye, eyeW, eyeH * 0.65f * blink)
            drawLine(glow, Offset(face.center.x - s * 0.035f, mouthY), Offset(face.center.x + s * 0.035f, mouthY), stroke, StrokeCap.Round)
        }

        DelamainAvatarState.IDLE -> {
            drawEye(leftEye, eyeW, eyeH * blink * leftWink)
            drawEye(rightEye, eyeW, eyeH * blink)
            val smile = Path().apply {
                moveTo(face.center.x - s * 0.06f, mouthY - s * 0.01f)
                quadraticBezierTo(face.center.x, mouthY + s * 0.045f, face.center.x + s * 0.06f, mouthY - s * 0.01f)
            }
            drawPath(smile, glow, style = Stroke(stroke, cap = StrokeCap.Round))
            drawBlush(leftEye, rightEye, s)
        }
    }
}

private fun DrawScope.drawEye(center: Offset, w: Float, h: Float) {
    val hh = h.coerceAtLeast(w * 0.18f)
    drawRoundRect(
        color = EyeColor.copy(alpha = 0.25f),
        topLeft = Offset(center.x - w * 0.8f, center.y - hh * 0.8f),
        size = Size(w * 1.6f, hh * 1.6f),
        cornerRadius = CornerRadius(w * 0.8f)
    )
    drawRoundRect(
        color = EyeColor,
        topLeft = Offset(center.x - w / 2, center.y - hh / 2),
        size = Size(w, hh),
        cornerRadius = CornerRadius(w / 2)
    )
    // Tiny sparkle.
    if (hh > w * 0.6f) {
        drawCircle(Color.White, radius = w * 0.14f, center = Offset(center.x + w * 0.15f, center.y - hh * 0.22f))
    }
}

private fun DrawScope.drawBlush(left: Offset, right: Offset, s: Float) {
    drawOval(Blush, topLeft = Offset(left.x - s * 0.07f, left.y + s * 0.06f), size = Size(s * 0.06f, s * 0.025f))
    drawOval(Blush, topLeft = Offset(right.x + s * 0.01f, right.y + s * 0.06f), size = Size(s * 0.06f, s * 0.025f))
}

private fun DrawScope.drawWavyMouth(cx: Float, y: Float, s: Float, phase: Float, color: Color) {
    val p = Path().apply {
        moveTo(cx - s * 0.06f, y)
        for (i in 1..4) {
            val x = cx - s * 0.06f + i * s * 0.03f
            val dy = if (i % 2 == 0) -s * 0.012f else s * 0.012f
            quadraticBezierTo(x - s * 0.015f, y + dy * (1f + 0.3f * sin(phase)), x, y)
        }
    }
    drawPath(p, color, style = Stroke(s * 0.018f, cap = StrokeCap.Round))
}

private fun emotionGlow(emotion: DelEmotion): Color = when (emotion) {
    DelEmotion.HAPPY -> Color(0xFF7CFF8A)
    DelEmotion.EXCITED -> Color(0xFFFFD84D)
    DelEmotion.LOVE -> Color(0xFFFF6FAE)
    DelEmotion.SAD -> Color(0xFF6FA8FF)
    DelEmotion.CURIOUS -> Color(0xFFA98BFF)
    DelEmotion.SURPRISED -> Color(0xFF3DDCFF)
    DelEmotion.NEUTRAL -> Color(0xFFFF8A5B)
}

/** Faces for Del's emotions. While speaking, the mouth keeps lip-syncing on top of the emotional eyes. */
private fun DrawScope.drawEmotionFace(
    emotion: DelEmotion,
    speaking: Boolean,
    face: Rect,
    s: Float,
    t: Float,
    fast: Float,
    blink: Float,
    amp: Float,
    glow: Color
) {
    val eyeY = face.top + face.height * 0.42f
    val eyeGap = face.width * 0.2f
    val left = Offset(face.center.x - eyeGap, eyeY)
    val right = Offset(face.center.x + eyeGap, eyeY)
    val eyeW = s * 0.065f
    val eyeH = s * 0.10f
    val mouthY = face.top + face.height * 0.74f
    val stroke = s * 0.022f

    // Eyes
    when (emotion) {
        DelEmotion.HAPPY, DelEmotion.EXCITED -> listOf(left, right).forEach { c ->
            val bounce = if (emotion == DelEmotion.EXCITED) abs(sin(fast * 2)) * s * 0.01f else 0f
            val p = Path().apply {
                moveTo(c.x - eyeW * 0.7f, c.y + eyeH * 0.15f - bounce)
                quadraticBezierTo(c.x, c.y - eyeH * 0.55f - bounce, c.x + eyeW * 0.7f, c.y + eyeH * 0.15f - bounce)
            }
            drawPath(p, EyeColor, style = Stroke(stroke, cap = StrokeCap.Round))
        }
        DelEmotion.LOVE -> listOf(left, right).forEach { c ->
            val beat = 1f + 0.12f * abs(sin(fast))
            drawHeart(c, s * 0.06f * beat, Color(0xFFFF6FAE))
        }
        DelEmotion.SAD -> {
            listOf(left, right).forEachIndexed { i, c ->
                drawEye(Offset(c.x, c.y + eyeH * 0.15f), eyeW, eyeH * 0.6f * blink)
                val dir = if (i == 0) 1 else -1
                drawLine(
                    EyeColor,
                    Offset(c.x - eyeW * dir, c.y - eyeH * 0.55f),
                    Offset(c.x + eyeW * 0.6f * dir, c.y - eyeH * 0.85f),
                    stroke * 0.7f,
                    StrokeCap.Round
                )
            }
            // A little tear that slides down.
            val tearY = right.y + eyeH * 0.5f + ((t / (2 * PI).toFloat()) % 1f) * s * 0.06f
            drawCircle(Color(0xFF8CCBFF), radius = s * 0.012f, center = Offset(right.x + eyeW * 0.4f, tearY))
        }
        DelEmotion.CURIOUS -> {
            drawEye(left, eyeW, eyeH * 0.8f * blink)
            drawEye(right, eyeW * 1.15f, eyeH * 1.2f * blink)
            drawLine(EyeColor, Offset(right.x - eyeW, right.y - eyeH * 1.05f), Offset(right.x + eyeW, right.y - eyeH * 1.25f), stroke * 0.7f, StrokeCap.Round)
        }
        DelEmotion.SURPRISED -> listOf(left, right).forEach { c ->
            drawCircle(EyeColor.copy(alpha = 0.25f), radius = eyeW * 1.15f, center = c)
            drawCircle(EyeColor, radius = eyeW * 0.85f * blink.coerceAtLeast(0.2f), center = c)
            drawCircle(Color.White, radius = eyeW * 0.2f, center = Offset(c.x + eyeW * 0.25f, c.y - eyeW * 0.25f))
        }
        DelEmotion.NEUTRAL -> {
            drawEye(left, eyeW, eyeH * blink)
            drawEye(right, eyeW, eyeH * blink)
        }
    }

    // Mouth: lip-sync while speaking, otherwise an emotional shape.
    if (speaking) {
        val open = s * (0.012f + (0.3f + 0.7f * abs(sin(fast * 1.7f))) * (0.02f + amp * 0.05f))
        val width = if (emotion == DelEmotion.SAD) s * 0.09f else s * 0.12f
        drawRoundRect(
            color = glow,
            topLeft = Offset(face.center.x - width / 2, mouthY - open / 2),
            size = Size(width, open),
            cornerRadius = CornerRadius(open / 2)
        )
    } else {
        when (emotion) {
            DelEmotion.HAPPY, DelEmotion.LOVE -> {
                val smile = Path().apply {
                    moveTo(face.center.x - s * 0.07f, mouthY - s * 0.012f)
                    quadraticBezierTo(face.center.x, mouthY + s * 0.055f, face.center.x + s * 0.07f, mouthY - s * 0.012f)
                }
                drawPath(smile, glow, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            DelEmotion.EXCITED -> {
                val grin = Path().apply {
                    moveTo(face.center.x - s * 0.08f, mouthY - s * 0.02f)
                    quadraticBezierTo(face.center.x, mouthY + s * 0.09f, face.center.x + s * 0.08f, mouthY - s * 0.02f)
                    close()
                }
                drawPath(grin, glow)
            }
            DelEmotion.SAD -> {
                val frown = Path().apply {
                    moveTo(face.center.x - s * 0.055f, mouthY + s * 0.02f)
                    quadraticBezierTo(face.center.x, mouthY - s * 0.03f, face.center.x + s * 0.055f, mouthY + s * 0.02f)
                }
                drawPath(frown, glow, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            DelEmotion.CURIOUS -> drawLine(glow, Offset(face.center.x - s * 0.02f, mouthY + s * 0.005f), Offset(face.center.x + s * 0.045f, mouthY - s * 0.01f), stroke, StrokeCap.Round)
            DelEmotion.SURPRISED -> drawCircle(glow, radius = s * 0.03f, center = Offset(face.center.x, mouthY), style = Stroke(stroke * 0.9f))
            DelEmotion.NEUTRAL -> drawLine(glow, Offset(face.center.x - s * 0.04f, mouthY), Offset(face.center.x + s * 0.04f, mouthY), stroke, StrokeCap.Round)
        }
    }

    if (emotion == DelEmotion.HAPPY || emotion == DelEmotion.LOVE || emotion == DelEmotion.EXCITED) {
        drawBlush(left, right, s)
    }
}

private fun DrawScope.drawHeart(center: Offset, size: Float, color: Color) {
    val p = Path().apply {
        moveTo(center.x, center.y + size * 0.9f)
        cubicTo(center.x - size * 1.4f, center.y, center.x - size * 0.7f, center.y - size * 1.1f, center.x, center.y - size * 0.35f)
        cubicTo(center.x + size * 0.7f, center.y - size * 1.1f, center.x + size * 1.4f, center.y, center.x, center.y + size * 0.9f)
        close()
    }
    drawPath(p, color)
    drawCircle(Color.White.copy(alpha = 0.7f), radius = size * 0.18f, center = Offset(center.x - size * 0.4f, center.y - size * 0.35f))
}
