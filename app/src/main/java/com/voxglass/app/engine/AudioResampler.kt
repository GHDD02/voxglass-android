package com.voxglass.app.engine

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor

/**
 * Downmixes interleaved multi-channel audio to mono float [-1, 1] and resamples cleanly to 16 kHz.
 * Uses windowed anti-aliasing for integer downsampling (e.g. 48 kHz Opus -> 16 kHz) and smooth linear
 * resampling with box pre-filtering for fractional rates (e.g. 44.1 kHz -> 16 kHz).
 */
object AudioResampler {
    const val TARGET_SAMPLE_RATE = 16_000

    fun toMonoFloat(
        samples: FloatArray,
        sampleCount: Int,
        channels: Int
    ): FloatArray {
        val ch = channels.coerceAtLeast(1)
        val frames = sampleCount / ch
        if (frames <= 0) return FloatArray(0)
        if (ch == 1) return samples.copyOf(frames)
        val out = FloatArray(frames)
        if (ch == 6) {
            // Standard 5.1 layout: FL, FR, FC, LFE, BL, BR — prioritize center dialogue and drop LFE boom
            for (i in 0 until frames) {
                val b = i * 6
                val v = 0.20f * samples[b] +
                    0.20f * samples[b + 1] +
                    0.50f * samples[b + 2] +
                    0.05f * samples[b + 4] +
                    0.05f * samples[b + 5]
                out[i] = if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f
            }
            return out
        }
        val inv = 1f / ch
        for (i in 0 until frames) {
            var sum = 0f
            val base = i * ch
            for (c in 0 until ch) {
                sum += samples[base + c]
            }
            val v = sum * inv
            out[i] = if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f
        }
        return out
    }

    fun resampleTo16k(mono: FloatArray, srcRate: Int): FloatArray {
        if (mono.isEmpty() || srcRate <= 0) return FloatArray(0)
        if (srcRate == TARGET_SAMPLE_RATE) return mono

        // Fast, clean Hann-weighted decimation for exact 48 kHz -> 16 kHz (Opus / video audio)
        if (srcRate == 48_000) {
            val outLen = mono.size / 3
            if (outLen == 0) return FloatArray(0)
            val out = FloatArray(outLen)
            for (i in 0 until outLen) {
                val base = i * 3
                out[i] = (0.25f * mono[base] + 0.50f * mono[base + 1] + 0.25f * mono[base + 2]).coerceIn(-1f, 1f)
            }
            return out
        }

        // Fast, clean 2:1 anti-aliased decimation for 32 kHz -> 16 kHz
        if (srcRate == 32_000) {
            val outLen = mono.size / 2
            if (outLen == 0) return FloatArray(0)
            val out = FloatArray(outLen)
            for (i in 0 until outLen) {
                val base = i * 2
                out[i] = (0.5f * (mono[base] + mono[base + 1])).coerceIn(-1f, 1f)
            }
            return out
        }

        val ratio = srcRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
        val outLen = floor(mono.size / ratio).toInt()
        if (outLen <= 0) return FloatArray(0)
        val out = FloatArray(outLen)

        if (ratio > 1.0) {
            // Downsampling with short Hann-windowed low-pass around fractional position
            val halfSpan = ratio.toInt().coerceIn(1, 6)
            for (i in 0 until outLen) {
                val center = i * ratio
                val cIdx = center.toInt()
                val start = (cIdx - halfSpan).coerceAtLeast(0)
                val end = (cIdx + halfSpan).coerceAtMost(mono.lastIndex)
                var sum = 0.0
                var weightSum = 0.0
                val width = halfSpan + 1.0
                for (j in start..end) {
                    val dist = (j - center) / width
                    if (dist > -1.0 && dist < 1.0) {
                        val w = 0.5 * (1.0 + cos(PI * dist))
                        sum += mono[j] * w
                        weightSum += w
                    }
                }
                out[i] = if (weightSum > 0.0) (sum / weightSum).toFloat().coerceIn(-1f, 1f) else 0f
            }
        } else {
            // Upsampling (e.g. 8 kHz telephony -> 16 kHz) with linear interpolation
            for (i in 0 until outLen) {
                val pos = i * ratio
                val idx = pos.toInt()
                val frac = (pos - idx).toFloat()
                val s0 = mono[idx.coerceAtMost(mono.lastIndex)]
                val s1 = mono[(idx + 1).coerceAtMost(mono.lastIndex)]
                out[i] = (s0 + (s1 - s0) * frac).coerceIn(-1f, 1f)
            }
        }
        return out
    }
}
