package com.example.mochi_pet.platform.voice

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class WaveSpeechTest {
    @Test fun `system synthesis keeps sample rate channels and sample bytes`() {
        val wave = wave()
        val decoded = decodeWaveSpeech(wave)
        assertEquals(16_000, decoded.sampleRate)
        assertEquals(2, decoded.channels)
        assertEquals(4, decoded.frameBytes)
        assertEquals(AudioFormat.ENCODING_PCM_16BIT, decoded.encoding)
        assertSame(wave, decoded.audio)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), decoded.audio.copyOfRange(decoded.offset, decoded.offset + decoded.length))
    }

    @Test fun `truncated unknown and malformed system audio cannot reach playback`() {
        val badLength = wave().apply { ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).putInt(40, Int.MAX_VALUE) }
        val badEncoding = wave().apply { this[20] = 9 }
        for (bytes in listOf(byteArrayOf(), wave().copyOf(30), badLength, badEncoding)) {
            assertThrows(SpeechSynthesisException::class.java) { decodeWaveSpeech(bytes) }
        }
    }

    @Test fun `sample range excludes the WAV header and trailing metadata without copying`() {
        val original = wave()
        val bytes = ByteBuffer.allocate(original.size + 12).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(original).put("JUNK".toByteArray()).putInt(4).putInt(123)
            putInt(4, capacity() - 8)
        }.array()
        val decoded = decodeWaveSpeech(bytes)
        assertSame(bytes, decoded.audio)
        assertEquals(44, decoded.offset)
        assertEquals(4, decoded.length)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), bytes.copyOfRange(decoded.offset, decoded.offset + decoded.length))
    }

    private fun wave(): ByteArray = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()).putInt(40).put("WAVEfmt ".toByteArray()).putInt(16)
        putShort(1).putShort(2).putInt(16_000).putInt(64_000).putShort(4).putShort(16)
        put("data".toByteArray()).putInt(4).put(byteArrayOf(1, 2, 3, 4))
    }.array()
}
