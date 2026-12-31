package com.example.mochi_pet.platform.voice

import android.util.AtomicFile
import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale

internal class SpeechCueCache(private val directory: File) {
    fun read(key: String, wave: Boolean): ByteArray? = synchronized(lock) {
        val file = file(key)
        try {
            if (file.baseFile.length() !in 1..MAX_BYTES) return@synchronized null
            file.readFully().takeIf { valid(it, wave) }
        } catch (_: IOException) {
            null
        }
    }

    fun write(key: String, audio: ByteArray, wave: Boolean) = synchronized(lock) {
        if (!valid(audio, wave)) return@synchronized
        try {
            if (!directory.isDirectory && !directory.mkdirs()) return@synchronized
            val file = file(key)
            val stream = file.startWrite()
            try {
                stream.write(audio)
                file.finishWrite(stream)
            } catch (failure: IOException) {
                file.failWrite(stream)
            }
        } catch (_: IOException) {
            // Cache failures must not prevent a valid fixed cue from playing.
        }
    }

    private fun valid(audio: ByteArray, wave: Boolean): Boolean {
        if (audio.size !in 1..MAX_BYTES) return false
        return if (wave) try {
            decodeWaveSpeech(audio)
            true
        } catch (_: SpeechSynthesisException) {
            false
        } else audio.size % 2 == 0
    }

    private fun file(key: String): AtomicFile {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return AtomicFile(File(directory, "$digest.audio"))
    }

    companion object {
        private val lock = Any()
        private const val MAX_BYTES = 4 * 1024 * 1024

        fun retryKey(config: SpeechRuntimeConfig, locale: Locale, engine: String = ""): String {
            val voice = when (config) {
                is SpeechRuntimeConfig.System -> "system:$engine:${config.voice}"
                is SpeechRuntimeConfig.IFlytek -> "iflytek:${config.voice}"
                is SpeechRuntimeConfig.Azure -> "azure:${config.voice}"
                is SpeechRuntimeConfig.Doubao -> "doubao:${config.voice}"
            }
            return "recognition-retry-v2:${locale.toLanguageTag()}:$voice"
        }
    }
}
