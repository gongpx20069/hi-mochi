package com.example.mochi_pet.platform.voice

import android.app.Application
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PcmSpeechPlayerTest {
    @Test fun `WAV playback writes only the sample range from the original buffer`() = runTest {
        val samples = byteArrayOf(1, 2, 3, 4)
        val wave = ByteBuffer.allocate(60).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(52).put("WAVEfmt ".toByteArray()).putInt(16)
            putShort(1).putShort(2).putInt(16_000).putInt(64_000).putShort(4).putShort(16)
            put("data".toByteArray()).putInt(samples.size).put(samples)
            put("JUNK".toByteArray()).putInt(4).putInt(123)
        }.array()
        val file = File.createTempFile("wave-range", ".wav", RuntimeEnvironment.getApplication().cacheDir)
        val written = mutableListOf<Byte>()
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, bytes, _ -> written.addAll(bytes.toList()) }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            file.writeBytes(wave)
            AndroidPcmSpeechPlayer().playWave(file)
            assertArrayEquals(samples, written.toByteArray())
            written.clear()
            AndroidPcmSpeechPlayer().playWave(wave)
            assertArrayEquals(samples, written.toByteArray())
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener)
            file.delete()
        }
    }
}
