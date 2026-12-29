package com.voxglass.app

import com.voxglass.app.engine.copyStreamAutoGunzip
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class ModelInstallerTest {

    @Test
    fun copiesRawUncompressedBytesDirectly() {
        val payload = "RAW_TINYASR_MODEL_BYTES_123456".toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        copyStreamAutoGunzip(ByteArrayInputStream(payload), out)
        assertArrayEquals(payload, out.toByteArray())
    }

    @Test
    fun detectsAndGunzipsCompressedBytes() {
        val original = "GZIPPED_TINYASR_MODEL_BYTES_ABCDEF".repeat(10).toByteArray(Charsets.UTF_8)
        val gzBytes = ByteArrayOutputStream().also { baos ->
            GZIPOutputStream(baos).use { it.write(original) }
        }.toByteArray()

        val out = ByteArrayOutputStream()
        copyStreamAutoGunzip(ByteArrayInputStream(gzBytes), out)
        assertArrayEquals(original, out.toByteArray())
    }

    @Test
    fun handlesSingleByteStreamSafely() {
        val payload = byteArrayOf(0x42)
        val out = ByteArrayOutputStream()
        copyStreamAutoGunzip(ByteArrayInputStream(payload), out)
        assertArrayEquals(payload, out.toByteArray())
    }
}
