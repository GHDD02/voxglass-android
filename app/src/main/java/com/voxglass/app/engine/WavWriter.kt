package com.voxglass.app.engine

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Streaming 16 kHz mono 16-bit PCM WAV writer so live recordings can be replayed with word seeking.
 */
class WavWriter(val file: File, private val sampleRate: Int = 16_000) : AutoCloseable {
    private var raf: RandomAccessFile? = null
    private var dataBytes: Long = 0L

    init {
        file.parentFile?.mkdirs()
        raf = RandomAccessFile(file, "rw").apply {
            setLength(0)
            write(ByteArray(44))
        }
    }

    @Synchronized
    fun writeFloatSamples(pcm: FloatArray, offset: Int = 0, length: Int = pcm.size - offset) {
        val out = raf ?: return
        if (length <= 0) return
        val bb = ByteBuffer.allocate(length * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until length) {
            val s = (pcm[offset + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
            bb.putShort(s)
        }
        val bytes = bb.array()
        out.write(bytes)
        dataBytes += bytes.size
    }

    @Synchronized
    override fun close() {
        val out = raf ?: return
        raf = null
        try {
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            val byteRate = sampleRate * 2
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt((36L + dataBytes).coerceAtMost(UInt.MAX_VALUE.toLong()).toInt())
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16) // PCM chunk size
            header.putShort(1) // PCM format
            header.putShort(1) // mono
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(2) // block align
            header.putShort(16) // bits per sample
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataBytes.coerceAtMost(UInt.MAX_VALUE.toLong()).toInt())
            out.seek(0)
            out.write(header.array())
        } finally {
            out.close()
        }
    }
}
