package com.voxglass.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.voxglass.app.ui.theme.LocalGlassPalette

@Composable
fun WaveformCanvas(
    amplitudes: List<Float>,
    progress: Float,
    durationSec: Float,
    bookmarkTimesSec: List<Float>,
    matchTimesSec: List<Float>,
    isRecording: Boolean,
    isPaused: Boolean,
    onSeek: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
    height: Dp = 54.dp
) {
    val palette = LocalGlassPalette.current
    val gestureModifier = if (onSeek != null && durationSec > 0f) {
        Modifier
            .pointerInput(durationSec) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek(frac * durationSec)
                }
            }
            .pointerInput(durationSec) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeek(frac * durationSec)
                }
            }
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .then(gestureModifier)
    ) {
        val w = size.width
        val h = size.height
        val midY = h / 2f
        val barCount = 56
        val slot = w / barCount
        val barWidth = (slot * 0.56f).coerceAtLeast(2.dp.toPx())
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

        val sampled = if (amplitudes.isEmpty()) {
            List(barCount) { idx ->
                val wave = kotlin.math.sin(idx * 0.35).toFloat() * 0.14f
                (0.22f + wave).coerceIn(0.10f, 0.45f)
            }
        } else if (amplitudes.size >= barCount) {
            val start = amplitudes.size - barCount
            amplitudes.subList(start, amplitudes.size)
        } else {
            List(barCount - amplitudes.size) { 0.08f } + amplitudes
        }

        val clampedProgress = progress.coerceIn(0f, 1f)

        for (i in 0 until barCount) {
            val amp = sampled[i].coerceIn(0.08f, 1f)
            val barH = (h * 0.72f * amp).coerceAtLeast(4.dp.toPx())
            val x = i * slot + (slot - barWidth) / 2f
            val y = midY - barH / 2f
            val frac = i.toFloat() / (barCount - 1).coerceAtLeast(1)

            val color = when {
                isRecording && isPaused -> palette.wavePaused
                isRecording -> if (frac > 0.78f) palette.waveLive2 else palette.waveLive
                onSeek != null && frac <= clampedProgress -> palette.waveLive
                else -> palette.waveIdle
            }

            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = corner
            )
        }

        if (durationSec > 0f) {
            // Cyan search match ticks along top edge
            matchTimesSec.forEach { t ->
                val fx = (t / durationSec).coerceIn(0f, 1f) * w
                drawRoundRect(
                    color = palette.accent,
                    topLeft = Offset(fx - 1.5.dp.toPx(), 1.dp.toPx()),
                    size = Size(3.dp.toPx(), 6.dp.toPx()),
                    cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                )
            }

            // Amber bookmark pins
            bookmarkTimesSec.forEach { t ->
                val fx = (t / durationSec).coerceIn(0f, 1f) * w
                drawLine(
                    color = palette.amber.copy(alpha = 0.7f),
                    start = Offset(fx, 8.dp.toPx()),
                    end = Offset(fx, h - 4.dp.toPx()),
                    strokeWidth = 1.5.dp.toPx()
                )
                drawCircle(
                    color = palette.starColor,
                    radius = 3.5.dp.toPx(),
                    center = Offset(fx, 6.dp.toPx())
                )
            }

            // Playback cursor line
            if (onSeek != null && !isRecording && clampedProgress > 0f) {
                val px = clampedProgress * w
                drawLine(
                    color = palette.ink,
                    start = Offset(px, 2.dp.toPx()),
                    end = Offset(px, h - 2.dp.toPx()),
                    strokeWidth = 2.dp.toPx()
                )
            }
        }
    }
}
