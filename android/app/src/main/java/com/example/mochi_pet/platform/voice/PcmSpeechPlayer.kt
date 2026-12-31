package com.example.mochi_pet.platform.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal fun interface PcmSpeechPlayer {
    suspend fun play(audio: ByteArray)
    suspend fun playWave(audio: ByteArray) { throw SpeechSynthesisException(SynthesisFailure.PLAYBACK) }
    suspend fun playWave(file: File) {
        if (file.length() !in 1..32L * 1024 * 1024) throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        playWave(file.readBytes())
    }
}

internal fun speechPlaybackAudioAttributes(communication: Boolean = false): AudioAttributes =
    AudioAttributes.Builder()
        .setUsage(if (communication) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

internal class AndroidPcmSpeechPlayer(
    private val outputDeviceId: Int? = null,
    private val communication: Boolean = false,
) : PcmSpeechPlayer {
    override suspend fun play(audio: ByteArray) =
        play(WaveSpeech(audio, SYNTHESIS_SAMPLE_RATE, 1, AudioFormat.ENCODING_PCM_16BIT, 2))

    override suspend fun playWave(audio: ByteArray) {
        if (audio.size !in 1..32 * 1024 * 1024) throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        play(decodeWaveSpeech(audio))
    }

    private suspend fun play(speech: WaveSpeech) {
        val audio = speech.audio
        val channels = if (speech.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val format = AudioFormat.Builder()
            .setEncoding(speech.encoding)
            .setSampleRate(speech.sampleRate)
            .setChannelMask(channels)
            .build()
        val minimumBuffer = AudioTrack.getMinBufferSize(
            speech.sampleRate,
            channels,
            speech.encoding,
        )
        if (minimumBuffer <= 0) throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(speechPlaybackAudioAttributes(communication))
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(minimumBuffer, 8_192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (_: UnsupportedOperationException) {
            throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        }

        var guard: PlaybackRouteGuard? = null
        try {
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
            }
            val played = withTimeoutOrNull(
                speech.length * 1_000L / (speech.sampleRate * speech.frameBytes) + 5_000,
            ) {
                guard = outputDeviceId?.let { PlaybackRouteGuard(track, it) { check(track.setVolume(0f) == AudioTrack.SUCCESS) } }
                track.play()
                var primingFrames = 0
                guard?.let {
                    // Start the actual output muted; only silence is queued until its route is verified.
                    val silence = ByteArray(speech.sampleRate / 50 * speech.frameBytes) {
                        if (speech.encoding == AudioFormat.ENCODING_PCM_8BIT) 128.toByte() else 0
                    }
                    val primed = track.write(silence, 0, silence.size, AudioTrack.WRITE_NON_BLOCKING)
                    if (primed <= 0 || primed % speech.frameBytes != 0) throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
                    primingFrames = primed / speech.frameBytes
                    it.confirm()
                    it.unmute { check(track.setVolume(1f) == AudioTrack.SUCCESS) }
                }
                var offset = speech.offset
                val end = speech.offset + speech.length
                android.util.Log.i("MochiSpeech", "playback_started restricted=${outputDeviceId != null}")
                while (offset < end) {
                    currentCoroutineContext().ensureActive()
                    guard?.checkRoute()
                    val written = track.write(
                        audio,
                        offset,
                        minOf(8_192, end - offset),
                        AudioTrack.WRITE_NON_BLOCKING,
                    )
                    if (written < 0) throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
                    offset += written
                    if (written == 0) delay(10)
                }
                while (track.playbackHeadPosition.toLong() < speech.length / speech.frameBytes.toLong() + primingFrames) {
                    guard?.checkRoute()
                    delay(10)
                }
                true
            }
            if (played != true) throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        } catch (_: IllegalStateException) {
            throw SpeechSynthesisException(SynthesisFailure.PLAYBACK)
        } finally {
            try {
                guard?.close()
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.pause()
                track.flush()
            } finally {
                track.release()
            }
        }
    }
}
