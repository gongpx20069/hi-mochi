package com.example.mochi_pet.platform.voice

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class WaveSpeech(
    val audio: ByteArray, val sampleRate: Int, val channels: Int, val encoding: Int, val frameBytes: Int,
    val offset: Int = 0, val length: Int = audio.size - offset,
)

internal fun decodeWaveSpeech(bytes: ByteArray): WaveSpeech {
    fun invalid(): Nothing = throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
    if (bytes.size < 12 || String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" ||
        String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") invalid()
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    var offset = 12
    var sampleRate = 0
    var channels = 0
    var bits = 0
    var encoding = 0
    var dataOffset = -1
    var dataLength = 0
    while (offset <= bytes.size - 8) {
        val size = buffer.getInt(offset + 4)
        if (size < 0 || size > bytes.size - offset - 8) invalid()
        when (String(bytes, offset, 4, Charsets.US_ASCII)) {
            "fmt " -> {
                if (size < 16) invalid()
                val format = buffer.getShort(offset + 8).toInt()
                channels = buffer.getShort(offset + 10).toInt()
                sampleRate = buffer.getInt(offset + 12)
                bits = buffer.getShort(offset + 22).toInt()
                encoding = when {
                    format == 1 && bits == 8 -> AudioFormat.ENCODING_PCM_8BIT
                    format == 1 && bits == 16 -> AudioFormat.ENCODING_PCM_16BIT
                    format == 3 && bits == 32 -> AudioFormat.ENCODING_PCM_FLOAT
                    else -> invalid()
                }
            }
            "data" -> { dataOffset = offset + 8; dataLength = size }
        }
        offset += 8 + size + size % 2
    }
    if (sampleRate !in 8_000..192_000 || channels !in 1..2 || encoding == 0) invalid()
    val frameBytes = bits / 8 * channels
    if (dataOffset < 0 || dataLength == 0 || dataLength % frameBytes != 0) invalid()
    return WaveSpeech(bytes, sampleRate, channels, encoding, frameBytes, dataOffset, dataLength)
}
