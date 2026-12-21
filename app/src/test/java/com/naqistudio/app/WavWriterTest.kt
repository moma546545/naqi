package com.naqistudio.app

import com.naqistudio.app.core.audio.WavWriter
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavWriterTest {

    @Test
    fun writesValidRiffWaveHeaderAndPcm16DataSize() {
        val tmp = File.createTempFile("naqi_test_", ".wav")
        try {
            val samples = FloatArray(200) { if (it % 2 == 0) 0.5f else -0.5f }
            WavWriter(tmp, sampleRateHz = 44100, channels = 2, format = WavWriter.Format.PCM_16).use { writer ->
                writer.writeSamples(samples)
            }
            val bytes = tmp.readBytes()
            val expectedDataBytes = 200 * 2
            assertEquals(44 + expectedDataBytes, bytes.size)

            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals(36 + expectedDataBytes, buf.getInt(4))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            assertEquals(1.toShort(), buf.getShort(20)) // PCM tag
            assertEquals(2.toShort(), buf.getShort(22)) // stereo
            assertEquals(44100, buf.getInt(24))
            assertEquals(16.toShort(), buf.getShort(34))
            assertEquals("data", String(bytes, 36, 4, Charsets.US_ASCII))
            assertEquals(expectedDataBytes, buf.getInt(40))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun writesValidFloat32Header() {
        val tmp = File.createTempFile("naqi_test_f32_", ".wav")
        try {
            val samples = floatArrayOf(0f, 0.25f, -0.25f, 1.0f)
            WavWriter(tmp, sampleRateHz = 16000, channels = 1, format = WavWriter.Format.FLOAT_32).use { writer ->
                writer.writeSamples(samples)
            }
            val bytes = tmp.readBytes()
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(44 + 16, bytes.size)
            assertEquals(3.toShort(), buf.getShort(20)) // IEEE float tag
            assertEquals(32.toShort(), buf.getShort(34))
        } finally {
            tmp.delete()
        }
    }
}
