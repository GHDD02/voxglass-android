package com.voxglass.app.engine

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException

/**
 * Native streaming audio/video decoder using MediaExtractor + MediaCodec (zero FFmpeg bloat).
 * Supports MP3, WAV, OGG/Opus (Telegram voices), M4A/AAC, FLAC, MP4, and WebM.
 */
object AudioDecoder {

    data class DecodedInfo(
        val durationSec: Float,
        val sourceSampleRate: Int,
        val sourceChannels: Int
    )

    suspend fun decodeTo16kMono(
        context: Context,
        uri: Uri,
        onInfo: (DecodedInfo) -> Unit = {},
        onChunk: suspend (pcm16k: FloatArray, progress: Float) -> Unit
    ): DecodedInfo {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                extractor.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            } ?: extractor.setDataSource(context, uri, null)

            var trackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    inputFormat = fmt
                    break
                }
            }
            require(trackIndex >= 0 && inputFormat != null) {
                "В файле не найдена аудиодорожка"
            }

            extractor.selectTrack(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("Неизвестный аудиоформат")
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            val durationSec = (durationUs / 1_000_000.0f).coerceAtLeast(0f)

            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                16_000
            }
            var channels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                1
            }
            var pcmEncoding = AudioFormat.ENCODING_PCM_16BIT
            if (inputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                pcmEncoding = inputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            }

            val info = DecodedInfo(durationSec, sampleRate, channels)
            onInfo(info)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val timeoutUs = 10_000L

            // Remainder buffer keeps integer decimation (e.g. 48k -> 16k) phase-continuous across frames.
            var monoRemainder = FloatArray(0)

            while (!outputDone) {
                currentCoroutineContext().ensureActive()

                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(timeoutUs)
                    if (inIndex >= 0) {
                        val inBuf = codec.getInputBuffer(inIndex)
                        if (inBuf != null) {
                            inBuf.clear()
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    0,
                                    0L,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inIndex,
                                    0,
                                    sampleSize,
                                    extractor.sampleTime.coerceAtLeast(0L),
                                    0
                                )
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                            pcmEncoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                        }
                    }

                    outIndex >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIndex)
                        if (outBuf != null && bufferInfo.size > 0) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val chunkBytes = ByteArray(bufferInfo.size)
                            outBuf.get(chunkBytes)

                            val interleaved = bytesToFloat(chunkBytes, pcmEncoding)
                            val monoChunk = AudioResampler.toMonoFloat(interleaved, interleaved.size, channels)

                            val combined = if (monoRemainder.isEmpty()) {
                                monoChunk
                            } else {
                                FloatArray(monoRemainder.size + monoChunk.size).also {
                                    monoRemainder.copyInto(it, 0)
                                    monoChunk.copyInto(it, monoRemainder.size)
                                }
                            }

                            val (toProcess, remainder) = splitForCleanResample(combined, sampleRate)
                            monoRemainder = remainder

                            if (toProcess.isNotEmpty()) {
                                val resampled = AudioResampler.resampleTo16k(toProcess, sampleRate)
                                if (resampled.isNotEmpty()) {
                                    val progress = if (durationUs > 0L) {
                                        (bufferInfo.presentationTimeUs.toFloat() / durationUs.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                    onChunk(resampled, progress)
                                }
                            }
                        }

                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (monoRemainder.isNotEmpty()) {
                val tail = AudioResampler.resampleTo16k(monoRemainder, sampleRate)
                if (tail.isNotEmpty()) {
                    onChunk(tail, 1f)
                }
            }

            return DecodedInfo(durationSec, sampleRate, channels)
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun splitForCleanResample(samples: FloatArray, srcRate: Int): Pair<FloatArray, FloatArray> {
        val factor = when (srcRate) {
            48_000 -> 3
            32_000 -> 2
            else -> return samples to FloatArray(0)
        }
        val usable = (samples.size / factor) * factor
        if (usable == samples.size) return samples to FloatArray(0)
        if (usable == 0) return FloatArray(0) to samples
        return samples.copyOfRange(0, usable) to samples.copyOfRange(usable, samples.size)
    }

    private fun bytesToFloat(bytes: ByteArray, pcmEncoding: Int): FloatArray {
        val bb = java.nio.ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val count = bytes.size / 4
                FloatArray(count) { bb.float.let { if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f } }
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                FloatArray(bytes.size) { ((bytes[it].toInt() and 0xFF) - 128) / 128f }
            }
            // Android 12+ AudioFormat.ENCODING_PCM_24BIT_PACKED (21)
            21 -> {
                val count = bytes.size / 3
                FloatArray(count) { i ->
                    val o = i * 3
                    val raw = (bytes[o].toInt() and 0xFF) or
                        ((bytes[o + 1].toInt() and 0xFF) shl 8) or
                        (bytes[o + 2].toInt() shl 16)
                    val signed = (raw shl 8) shr 8
                    (signed / 8_388_608f).coerceIn(-1f, 1f)
                }
            }
            // Android 12+ AudioFormat.ENCODING_PCM_32BIT (22)
            22 -> {
                val count = bytes.size / 4
                FloatArray(count) { (bb.int / 2_147_483_648f).coerceIn(-1f, 1f) }
            }
            else -> {
                val count = bytes.size / 2
                FloatArray(count) { (bb.short / 32768f).coerceIn(-1f, 1f) }
            }
        }
    }
}
