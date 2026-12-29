package com.voxglass.app

import com.voxglass.app.engine.AudioResampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioResamplerTest {

    @Test
    fun stereoToMonoAveragesChannels() {
        val stereo = floatArrayOf(0.5f, -0.5f, 0.8f, 0.4f, -0.6f, -0.2f)
        val mono = AudioResampler.toMonoFloat(stereo, stereo.size, channels = 2)
        assertEquals(3, mono.size)
        assertEquals(0.0f, mono[0], 1e-5f)
        assertEquals(0.6f, mono[1], 1e-5f)
        assertEquals(-0.4f, mono[2], 1e-5f)
    }

    @Test
    fun resample48kTo16kIsExact3To1() {
        val input = FloatArray(48_000) { 0.5f }
        val out = AudioResampler.resampleTo16k(input, 48_000)
        assertEquals(16_000, out.size)
        assertEquals(0.5f, out[100], 1e-4f)
    }

    @Test
    fun resample44k1To16kPreservesDuration() {
        val input = FloatArray(44_100) { 0.25f }
        val out = AudioResampler.resampleTo16k(input, 44_100)
        assertTrue("Expected ~16000 samples, got ${out.size}", abs(out.size - 16_000) <= 2)
        assertEquals(0.25f, out[500], 1e-3f)
    }

    @Test
    fun passthrough16kAndEmptyInput() {
        val sample = floatArrayOf(0.1f, -0.2f, 0.3f)
        assertEquals(sample, AudioResampler.resampleTo16k(sample, 16_000))
        assertEquals(0, AudioResampler.resampleTo16k(FloatArray(0), 48_000).size)
    }

    @Test
    fun surround51PrioritizesCenterAndDropsLfe() {
        // FL, FR, FC, LFE, BL, BR
        val frame = floatArrayOf(0.0f, 0.0f, 0.8f, 1.0f, 0.0f, 0.0f)
        val mono = AudioResampler.toMonoFloat(frame, frame.size, channels = 6)
        assertEquals(1, mono.size)
        // 0.50 * 0.8 = 0.40 (LFE=1.0 is completely ignored)
        assertEquals(0.40f, mono[0], 1e-5f)
    }
}
