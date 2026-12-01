package com.delamain.ops.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.delamain.ops.data.DelamainAvatarState
import com.delamain.ops.data.SubCore
import com.delamain.ops.ui.theme.DelamainAmber
import com.delamain.ops.ui.theme.DelamainCyan
import com.delamain.ops.ui.theme.DelamainCyanSoft
import com.delamain.ops.ui.theme.DelamainEmerald
import kotlin.math.PI
import kotlin.math.sin

/**
 * 120Hz procedural holographic Delamain core.
 * Reacts to IDLE, LISTENING, THINKING (Council), SPEAKING, and APPROVAL_REQUIRED states.
 * Note: To upgrade to custom .mp4 face clips later, swap this composable with an ExoPlayer
 * view mapped to assets/avatar/{idle,listening,thinking,speaking}.mp4.
 */
@Composable
fun HologramAvatar(
    avatarState: DelamainAvatarState,
    audioAmplitude: Float,
    activeCores: List<SubCore>,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "delamain_hologram")

    val orbitAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (avatarState == DelamainAvatarState.THINKING) 2200 else 8000, easing = LinearEasing)
        ),
        label = "orbit"
    )

    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val speechWave by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = LinearEasing)
        ),
        label = "speech_wave"
    )

    val primaryColor = when (avatarState) {
        DelamainAvatarState.APPROVAL_REQUIRED -> DelamainAmber
        DelamainAvatarState.LISTENING -> DelamainEmerald
        DelamainAvatarState.THINKING -> DelamainCyanSoft
        else -> DelamainCyan
    }

    val statusText = when (avatarState) {
        DelamainAvatarState.IDLE -> "DELAMAIN CORE // ONLINE"
        DelamainAvatarState.LISTENING -> "VOICE LINK // LISTENING"
        DelamainAvatarState.THINKING -> {
            val names = activeCores.joinToString(" • ") { it.shortCode }
            if (names.isNotBlank()) "ORCHESTRATING // $names" else "ORCHESTRATING SUB-CORES"
        }
        DelamainAvatarState.SPEAKING -> "TRANSMITTING // VOICE ACTIVE"
        DelamainAvatarState.APPROVAL_REQUIRED -> "TIER-2 AUTHORIZATION REQUIRED"
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(168.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val baseRadius = size.minDimension * 0.37f
                val reactiveBoost = when (avatarState) {
                    DelamainAvatarState.LISTENING -> audioAmplitude * 14f
                    DelamainAvatarState.SPEAKING -> (0.35f + 0.65f * kotlin.math.abs(sin(speechWave))) * 12f
                    DelamainAvatarState.THINKING -> pulse * 10f
                    else -> pulse * 4f
                }

                // Ambient holographic glow
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primaryColor.copy(alpha = 0.24f), Color.Transparent),
                        center = center,
                        radius = baseRadius * 1.45f + reactiveBoost
                    ),
                    radius = baseRadius * 1.45f + reactiveBoost,
                    center = center
                )

                // Outer rotating arc segments
                drawArc(
                    color = primaryColor.copy(alpha = 0.85f),
                    startAngle = orbitAngle,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(center.x - baseRadius - 10f, center.y - baseRadius - 10f),
                    size = Size((baseRadius + 10f) * 2f, (baseRadius + 10f) * 2f),
                    style = Stroke(width = 3.5f, cap = StrokeCap.Round)
                )
                drawArc(
                    color = primaryColor.copy(alpha = 0.45f),
                    startAngle = orbitAngle + 180f,
                    sweepAngle = 95f,
                    useCenter = false,
                    topLeft = Offset(center.x - baseRadius - 10f, center.y - baseRadius - 10f),
                    size = Size((baseRadius + 10f) * 2f, (baseRadius + 10f) * 2f),
                    style = Stroke(width = 2.5f, cap = StrokeCap.Round)
                )

                // Inner head/core silhouette frame
                drawCircle(
                    color = primaryColor.copy(alpha = 0.14f),
                    radius = baseRadius,
                    center = center
                )
                drawCircle(
                    color = primaryColor.copy(alpha = 0.7f),
                    radius = baseRadius,
                    center = center,
                    style = Stroke(width = 2.5f)
                )

                // Subtle CRT / holographic scanlines inside the core
                val scanStep = 8f
                var y = center.y - baseRadius + 8f
                while (y < center.y + baseRadius - 8f) {
                    drawLine(
                        color = primaryColor.copy(alpha = 0.08f),
                        start = Offset(center.x - baseRadius * 0.78f, y),
                        end = Offset(center.x + baseRadius * 0.78f, y),
                        strokeWidth = 1f
                    )
                    y += scanStep
                }

                // Optical nodes (Delamain eyes — slight horizontal scan when thinking)
                val eyeScanOffset = if (avatarState == DelamainAvatarState.THINKING) {
                    sin(orbitAngle * PI / 180.0).toFloat() * 6f
                } else 0f
                val eyeHeight = if (avatarState == DelamainAvatarState.IDLE && pulse > 0.96f) 2f else 9f
                val eyeY = center.y - baseRadius * 0.18f
                val eyeOffsetX = baseRadius * 0.32f

                drawRoundRect(
                    color = primaryColor,
                    topLeft = Offset(center.x - eyeOffsetX - 9f + eyeScanOffset, eyeY - eyeHeight / 2f),
                    size = Size(18f, eyeHeight),
                    cornerRadius = CornerRadius(4f, 4f)
                )
                drawRoundRect(
                    color = primaryColor,
                    topLeft = Offset(center.x + eyeOffsetX - 9f + eyeScanOffset, eyeY - eyeHeight / 2f),
                    size = Size(18f, eyeHeight),
                    cornerRadius = CornerRadius(4f, 4f)
                )

                // Voice equalizer / expressive mouth bars
                val barCount = 7
                val totalWidth = baseRadius * 0.95f
                val barSpacing = totalWidth / barCount
                val startX = center.x - totalWidth / 2f + barSpacing / 2f
                val mouthY = center.y + baseRadius * 0.28f

                for (i in 0 until barCount) {
                    val distanceFromMid = kotlin.math.abs(i - barCount / 2)
                    val envelope = 1f - (distanceFromMid * 0.18f)
                    val dynamicHeight = when (avatarState) {
                        DelamainAvatarState.SPEAKING -> {
                            val wave = kotlin.math.abs(sin(speechWave + i * 0.75f))
                            (6f + wave * 26f * envelope)
                        }
                        DelamainAvatarState.LISTENING -> {
                            (5f + (audioAmplitude.coerceAtLeast(0.15f)) * 28f * envelope)
                        }
                        DelamainAvatarState.THINKING -> {
                            val wave = kotlin.math.abs(sin(orbitAngle * 0.08f + i * 0.9f))
                            (5f + wave * 16f * envelope)
                        }
                        DelamainAvatarState.APPROVAL_REQUIRED -> 10f
                        DelamainAvatarState.IDLE -> 4f + pulse * 3f * envelope
                    }
                    val x = startX + i * barSpacing
                    drawLine(
                        color = primaryColor,
                        start = Offset(x, mouthY - dynamicHeight / 2f),
                        end = Offset(x, mouthY + dynamicHeight / 2f),
                        strokeWidth = 5f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = statusText,
            style = MaterialTheme.typography.labelSmall.copy(
                letterSpacing = 1.6.sp,
                fontWeight = FontWeight.Bold
            ),
            color = primaryColor
        )
    }
}
