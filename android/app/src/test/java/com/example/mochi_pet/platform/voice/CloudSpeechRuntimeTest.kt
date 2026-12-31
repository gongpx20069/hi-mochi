package com.example.mochi_pet.platform.voice

import android.os.Looper
import android.media.AudioAttributes
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.speech.SpeechRecognizer
import android.os.Bundle
import org.robolectric.shadows.ShadowSpeechRecognizer
import com.example.mochi_pet.R
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import com.example.mochi_pet.core.settings.SpeechSettingsInput
import com.example.mochi_pet.core.settings.SpeechSettingsRepository
import com.example.mochi_pet.core.settings.SpeechSettingsSummary
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowTextToSpeech
import org.robolectric.util.ReflectionHelpers
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudSpeechRuntimeTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun `fixed retry cue survives runtime recreation but ordinary speech is never cached`() {
        val cache = SpeechCueCache(File(temporary.root, "cues"))
        val spoken = mutableListOf<String>()
        val synth = SpeechSynthesizer { _, text, _ -> spoken += text; byteArrayOf(0, 0) }
        val first = runtime(synthesizer = synth, cache = cache)
        first.speak("Ignored arbitrary text", SpeechPurpose.RECOGNITION_RETRY)
        idle()
        first.close()
        idle()
        val second = runtime(synthesizer = synth, cache = SpeechCueCache(File(temporary.root, "cues")))
        second.speak("Another ignored text", SpeechPurpose.RECOGNITION_RETRY)
        idle()
        assertEquals(listOf(AppLanguage.localizedContext(RuntimeEnvironment.getApplication())
            .getString(R.string.recognition_retry_cue)), spoken)
        second.speak("Ordinary answer")
        idle()
        second.speak("Ordinary answer")
        idle()
        assertEquals(3, spoken.size)
        assertEquals(1, File(temporary.root, "cues").listFiles()!!.size)
    }

    @Test fun `changing voice regenerates a fixed cue without retaining credentials in its key`() {
        val cache = SpeechCueCache(File(temporary.root, "cues"))
        var voiceId = "one"
        var synthesized = 0
        val voice = runtime(cache = cache,
            synthesizer = SpeechSynthesizer { _, _, _ -> synthesized++; byteArrayOf(0, 0) },
            recognitionConfig = { SpeechRuntimeConfig.IFlytek("app", "key", "secret", voice = voiceId) })
        repeat(2) {
            voice.speak("", SpeechPurpose.RECOGNITION_RETRY)
            idle()
        }
        voiceId = "two"
        voice.speak("", SpeechPurpose.RECOGNITION_RETRY)
        idle()
        assertEquals(2, synthesized)
        val key = SpeechCueCache.retryKey(SpeechRuntimeConfig.IFlytek("private-app", "private-key", "private-secret"),
            java.util.Locale.CHINA)
        assertEquals(false, key.contains("private"))
        assertTrue(key != SpeechCueCache.retryKey(SpeechRuntimeConfig.IFlytek("private-app", "private-key", "private-secret"),
            java.util.Locale.US))
    }

    @Test fun `old retry cue wording is regenerated once instead of replaying the previous revision`() {
        val cache = SpeechCueCache(File(temporary.root, "cues"))
        val config = SpeechRuntimeConfig.IFlytek("test-app", "test-key", "test-secret")
        cache.write("recognition-retry-v1:${AppLanguage.resolveContentLocale().toLanguageTag()}:iflytek:${config.voice}",
            byteArrayOf(1, 1), wave = false)
        val spoken = mutableListOf<String>()
        val voice = runtime(cache = cache, recognitionConfig = { config },
            synthesizer = SpeechSynthesizer { _, text, _ -> spoken += text; byteArrayOf(0, 0) },
            player = PcmSpeechPlayer { org.junit.Assert.assertArrayEquals(byteArrayOf(0, 0), it) })
        repeat(2) {
            voice.speak("", SpeechPurpose.RECOGNITION_RETRY)
            idle()
        }
        assertEquals(listOf(AppLanguage.localizedContext(RuntimeEnvironment.getApplication())
            .getString(R.string.recognition_retry_cue)), spoken)
    }

    @Test fun `invalid cached PCM regenerates the cue and cache write failure does not stop playback`() {
        val directory = File(temporary.root, "cues")
        var synthesized = 0
        var played = 0
        val synth = SpeechSynthesizer { _, _, _ -> synthesized++; byteArrayOf(0, 0) }
        val player = PcmSpeechPlayer { played++ }
        val voice = runtime(synthesizer = synth, player = player)
        voice.speak("", SpeechPurpose.RECOGNITION_RETRY)
        idle()
        directory.listFiles()!!.single().writeBytes(byteArrayOf(0))
        voice.speak("", SpeechPurpose.RECOGNITION_RETRY)
        idle()
        assertEquals(2, synthesized)
        assertEquals(2, played)
        voice.close()
        idle()
        val unwritableCache = SpeechCueCache(temporary.newFile("not-a-directory"))
        runtime(synthesizer = synth, player = player, cache = unwritableCache)
            .speak("", SpeechPurpose.RECOGNITION_RETRY)
        idle()
        assertEquals(3, played)
    }

    @Test fun `offline retry cue plays from memory reuses its cache and regenerates corrupt WAV`() {
        val locale = AppLanguage.resolveContentLocale()
        ShadowTextToSpeech.addLanguageAvailability(locale)
        ShadowTextToSpeech.addVoice(Voice("offline", locale, 300, 300, false, emptySet()))
        var played = 0
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(synthesisEnabled = false, player = object : PcmSpeechPlayer {
            override suspend fun play(audio: ByteArray) = error("WAV expected")
            override suspend fun playWave(file: File) = error("Retry cues must reuse the in-memory WAV")
            override suspend fun playWave(audio: ByteArray) {
                org.junit.Assert.assertArrayEquals(byteArrayOf(0, 0, 0, 0),
                    decodeWaveSpeech(audio).let { it.audio.copyOfRange(it.offset, it.offset + it.length) })
                played++
            }
        })
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.SUCCESS)
        idle()
        voice.speak("", SpeechPurpose.RECOGNITION_RETRY) { results += it }
        idle()
        val file = ReflectionHelpers.getField<File>(voice, "systemSpeechFile")
        val pcm = temporary.newFile("sample.pcm").apply { writeBytes(byteArrayOf(0, 0, 0, 0)) }
        file.writeBytes(pcm16Wav(pcm))
        tts.utteranceProgressListener.onDone(ReflectionHelpers.getField(voice, "activeUtteranceId"))
        idle()
        assertEquals(1, played)
        voice.speak("", SpeechPurpose.RECOGNITION_RETRY) { results += it }
        idle()
        assertEquals(2, played)
        assertEquals(false, file.exists())
        assertEquals(null, tts.lastSpokenText)
        assertEquals(listOf(SpeechPlaybackResult.COMPLETED, SpeechPlaybackResult.COMPLETED), results)
        File(temporary.root, "cues").listFiles()!!.single().writeBytes(byteArrayOf(0, 0))
        voice.speak("", SpeechPurpose.RECOGNITION_RETRY) { results += it }
        idle()
        assertEquals(2, played)
        val replacement = ReflectionHelpers.getField<File>(voice, "systemSpeechFile")
        replacement.writeBytes(pcm16Wav(pcm))
        tts.utteranceProgressListener.onDone(ReflectionHelpers.getField(voice, "activeUtteranceId"))
        idle()
        assertEquals(3, played)
        assertEquals(false, replacement.exists())
        assertEquals(List(3) { SpeechPlaybackResult.COMPLETED }, results)
    }

    @Test fun `recognition retry includes silence and no match but excludes network errors`() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val voice = runtime(recognitionConfig = { SpeechRuntimeConfig.System() })
        for (error in listOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
            voice.startListening({}, {})
            idle()
            val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
            val state = ReflectionHelpers.callInstanceMethod<Any>(recognizer, "getState")
            ReflectionHelpers.getField<android.speech.RecognitionListener>(state, "recognitionListener").onBeginningOfSpeech()
            recognizer.triggerOnError(error)
            idle()
            assertEquals(error != SpeechRecognizer.ERROR_NETWORK, voice.state.value.retryableRecognition)
        }
        voice.startListening({}, {})
        idle()
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnError(SpeechRecognizer.ERROR_NO_MATCH)
        idle()
        assertTrue(voice.state.value.retryableRecognition)
    }

    @Test fun `cloud silence offers a retry without becoming an error and stale silence cannot restart it`() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val voice = runtime(recognitionConfig = { SpeechRuntimeConfig.System() })
        var empty = 0
        voice.startListening({}, { empty++ })
        idle()
        val version = ReflectionHelpers.getField<Long>(voice, "interactionVersion")
        ReflectionHelpers.callInstanceMethod<Unit>(voice, "onCaptureSilence",
            ReflectionHelpers.ClassParameter.from(Long::class.javaPrimitiveType, version))
        idle()
        assertEquals(1, empty)
        assertTrue(voice.state.value.retryableRecognition)
        assertEquals(null, voice.state.value.errorMessage)
        voice.startListening({}, { empty++ })
        idle()
        ReflectionHelpers.callInstanceMethod<Unit>(voice, "onCaptureSilence",
            ReflectionHelpers.ClassParameter.from(Long::class.javaPrimitiveType, version))
        idle()
        assertEquals(1, empty)
        assertTrue(voice.state.value.isListening)
        assertEquals(false, voice.state.value.retryableRecognition)
    }

    @Test
    fun `speech playback follows media volume rather than hidden assistant stream`() {
        val attributes = speechPlaybackAudioAttributes()
        assertEquals(AudioAttributes.USAGE_MEDIA, attributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, attributes.contentType)
    }

    private var runtime: AndroidVoiceRuntime? = null
    private var settingsReads = 0

    @Test fun `finishing before speech settings load completes never starts capture`() {
        val config = CompletableDeferred<SpeechRuntimeConfig>()
        val voice = runtime(recognitionConfig = { config.await() })
        var empty = 0
        voice.startListening({ error("No audio was captured") }, { empty++ }, manualEndpoint = true)
        idle()
        voice.finishListening()
        idle()
        config.complete(SpeechRuntimeConfig.System())
        idle()
        assertEquals(1, empty)
        assertEquals(false, voice.state.value.isListening)
    }

    @Test fun `manual system finish delivers final transcript but cancellation discards it`() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val voice = runtime(recognitionConfig = { SpeechRuntimeConfig.System() })
        val words = mutableListOf<String>()
        voice.startListening(words::add, {}, manualEndpoint = true)
        idle()
        val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        voice.finishListening()
        idle()
        recognizer.triggerOnResults(Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Dictated text"))
        })
        idle()
        assertEquals(listOf("Dictated text"), words)
        voice.startListening(words::add, {}, manualEndpoint = true)
        idle()
        val cancelledRecognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        voice.stopListening()
        idle()
        voice.startListening(words::add, {}, manualEndpoint = true)
        idle()
        cancelledRecognizer.triggerOnResults(Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("Cancelled text"))
        })
        idle()
        assertEquals(listOf("Dictated text"), words)
        assertTrue(voice.state.value.isListening)
        shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer()).triggerOnResults(Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("New text"))
        })
        idle()
        assertEquals(listOf("Dictated text", "New text"), words)
    }

    @Test fun `unresponsive system finalization ends with an explicit timeout`() {
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        val voice = runtime(recognitionConfig = { SpeechRuntimeConfig.System() })
        var empty = 0
        voice.startListening({ error("No result was delivered") }, { empty++ }, manualEndpoint = true)
        idle()
        voice.finishListening()
        idle()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(21))
        assertEquals(1, empty)
        assertEquals(false, voice.state.value.isListening)
        assertEquals("Speech recognition timed out. Please try again.", voice.state.value.errorMessage)
    }

    @Test
    fun `reply speaks link labels before splitting cloud synthesis requests`() {
        val spoken = mutableListOf<String>()
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(synthesizer = SpeechSynthesizer { _, text, _ ->
            spoken += text
            byteArrayOf(0, 0)
        })
        val destination = "https://example.com/" + "path".repeat(100)
        voice.speak("See [the guide]($destination) and https://example.org.") { results += it }
        idle()
        assertEquals(listOf("See the guide and"), spoken)
        assertEquals(listOf(SpeechPlaybackResult.COMPLETED), results)
    }

    @Test
    fun `system speech receives link labels without reading bare URLs`() {
        val locale = AppLanguage.resolveContentLocale()
        ShadowTextToSpeech.addLanguageAvailability(locale)
        ShadowTextToSpeech.addVoice(Voice("offline", locale, 300, 300, false, emptySet()))
        val voice = runtime(synthesisEnabled = false)
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.SUCCESS)
        idle()
        voice.speak("See [the guide](https://example.com) or https://example.org.")
        idle()
        assertEquals("See the guide or", tts.lastSpokenText)
    }

    @Test fun `restricted system synthesis never uses engine playback and releases its temporary audio`() {
        val locale = AppLanguage.resolveContentLocale()
        ShadowTextToSpeech.addLanguageAvailability(locale)
        ShadowTextToSpeech.addVoice(Voice("offline", locale, 300, 300, false, emptySet()))
        val files = mutableListOf<File>()
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(synthesisEnabled = false, policy = VoiceAudioPolicy(outputDeviceId = 1, enableBriefing = false),
            player = object : PcmSpeechPlayer {
                override suspend fun play(audio: ByteArray) = error("System audio must retain its WAV format")
                override suspend fun playWave(file: File) { assertTrue(file.exists()); files += file }
            })
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.SUCCESS)
        idle()
        voice.speak("Restricted answer") { results += it }
        idle()
        ReflectionHelpers.getField<String?>(voice, "activeUtteranceId")?.let { tts.utteranceProgressListener.onDone(it) }
        idle()
        assertEquals("Restricted answer", tts.lastSynthesizeToFileText)
        assertEquals(null, tts.lastSpokenText)
        assertEquals(1, files.size)
        assertEquals(false, files.single().exists())
        assertEquals(listOf(SpeechPlaybackResult.COMPLETED), results)
    }

    @Test fun `closing before queued system playback starts deletes its synthesized audio`() {
        val locale = AppLanguage.resolveContentLocale()
        ShadowTextToSpeech.addLanguageAvailability(locale)
        ShadowTextToSpeech.addVoice(Voice("offline", locale, 300, 300, false, emptySet()))
        val dispatcher = StandardTestDispatcher()
        val voice = runtime(
            synthesisEnabled = false,
            policy = VoiceAudioPolicy(outputDeviceId = 1, enableBriefing = false),
            dispatcher = dispatcher,
            player = object : PcmSpeechPlayer {
                override suspend fun play(audio: ByteArray) = error("Playback must be cancelled")
                override suspend fun playWave(file: File) = error("Playback must be cancelled")
            },
        )
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.SUCCESS)
        idle()
        voice.speak("Cancelled answer")
        idle()
        dispatcher.scheduler.runCurrent()
        idle()
        val file = ReflectionHelpers.getField<File>(voice, "systemSpeechFile")
        assertTrue(file.exists())
        tts.utteranceProgressListener.onDone(ReflectionHelpers.getField(voice, "activeUtteranceId"))
        idle()
        voice.close()
        idle()
        dispatcher.scheduler.runCurrent()
        assertEquals(false, file.exists())
    }

    @Test fun `remote briefing after recognition uses offline speech without cloud settings or capture`() {
        val locale = AppLanguage.resolveContentLocale()
        ShadowTextToSpeech.addLanguageAvailability(locale)
        ShadowTextToSpeech.addVoice(Voice("offline", locale, 300, 300, false, emptySet()))
        val voice = runtime(synthesizer = SpeechSynthesizer { _, _, _ -> error("Briefings must stay local") })
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.SUCCESS)
        idle()
        voice.speak("Remote task ended.", SpeechPurpose.WAKE_BRIEFING)
        idle()
        assertEquals("Remote task ended.", tts.lastSpokenText)
        assertEquals(0, settingsReads)
        assertEquals(false, voice.state.value.isListening)
    }

    @Test fun `remote briefing without an offline speech engine fails explicitly instead of hanging`() {
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(synthesizer = SpeechSynthesizer { _, _, _ -> error("Briefings must stay local") })
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.ERROR)
        idle()
        voice.speak("Remote task ended.", SpeechPurpose.WAKE_BRIEFING) { results += it }
        idle()
        assertEquals(listOf(SpeechPlaybackResult.FAILED), results)
        assertTrue(voice.state.value.errorMessage != null)
        assertEquals(0, settingsReads)
    }

    @Test fun `preview uses the selected inactive account without switching normal speech`() {
        val configs = mutableListOf<SpeechRuntimeConfig.IFlytek>()
        val voice = runtime(synthesizer = SpeechSynthesizer { config, _, _ ->
            configs += config as SpeechRuntimeConfig.IFlytek
            byteArrayOf(0, 0)
        })
        voice.speak("preview", SpeechPurpose.PREVIEW, "x4_yezi", "inactive")
        idle()
        voice.speak("normal reply")
        idle()
        assertEquals(listOf("other-key", "test-key"), configs.map { it.apiKey })
        assertEquals("x4_yezi", configs.first().voice)
    }

    @Test
    fun `preview overrides only invocation voice and bypasses reply synthesis opt out`() {
        val configs = mutableListOf<SpeechRuntimeConfig>()
        val voice = runtime(
            synthesisEnabled = false,
            synthesizer = SpeechSynthesizer { config, _, _ ->
                configs += config
                byteArrayOf(0, 0)
            },
        )
        voice.speak("test", SpeechPurpose.PREVIEW, previewVoiceId = "x4_yezi")
        idle()
        val previewConfig = configs.single() as SpeechRuntimeConfig.IFlytek
        assertEquals("x4_yezi", previewConfig.voice)
        assertEquals("test-key", previewConfig.apiKey)
        voice.speak("normal reply")
        idle()
        assertEquals(1, configs.size)
    }

    @After
    fun tearDown() {
        runtime?.close()
        idle()
    }

    @Test
    fun `cloud completion waits until playback drains`() {
        val drained = CompletableDeferred<Unit>()
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(player = PcmSpeechPlayer { drained.await() })
        voice.speak("test") { results += it }
        idle()
        assertTrue(results.isEmpty())
        drained.complete(Unit)
        idle()
        assertEquals(listOf(SpeechPlaybackResult.COMPLETED), results)
    }

    @Test
    fun `cloud failure is visible and cannot masquerade as completion`() {
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(
            synthesizer = SpeechSynthesizer { _, _, _ ->
                throw SpeechSynthesisException(SynthesisFailure.AUTHORIZATION)
            },
        )
        voice.speak("test") { results += it }
        idle()
        assertEquals(listOf(SpeechPlaybackResult.FAILED), results)
        assertEquals(SynthesisFailure.AUTHORIZATION.message, voice.state.value.errorMessage)
        assertTrue(voice.state.value.offerSpeechSettings)
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun `Chinese wake acknowledgement plays the shared cue without a working TTS engine`() {
        val drained = CompletableDeferred<Unit>()
        val played = mutableListOf<ByteArray>()
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(
            synthesizer = SpeechSynthesizer { _, _, _ -> error("Wake must remain local") },
            player = PcmSpeechPlayer { played += it; drained.await() },
        )
        val tts = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
        tts.onInitListener.onInit(TextToSpeech.ERROR)
        idle()
        voice.speak("嗯？", SpeechPurpose.WAKE_ACKNOWLEDGEMENT) { results += it }
        idle()
        val expected = RuntimeEnvironment.getApplication().resources.openRawResource(R.raw.wake_ack).use { it.readBytes() }
        assertTrue(expected.contentEquals(played.single()))
        val durationSeconds = played.single().size.toDouble() / (SYNTHESIS_SAMPLE_RATE * 2)
        assertTrue(durationSeconds in 0.3..0.5)
        assertEquals(0, played.single().size % 2)
        assertTrue(played.single().any { it != 0.toByte() })
        assertTrue(results.isEmpty())
        drained.complete(Unit)
        idle()
        assertEquals(listOf(SpeechPlaybackResult.COMPLETED), results)
        assertEquals(null, tts.lastSpokenText)
        assertEquals(0, settingsReads)
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun `English wake uses the same cue and cancellation suppresses its completion`() {
        var released = false
        val played = mutableListOf<ByteArray>()
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(player = PcmSpeechPlayer {
            played += it
            try { awaitCancellation() } finally { released = true }
        })
        voice.speak("Yes?", SpeechPurpose.WAKE_ACKNOWLEDGEMENT) { results += it }
        idle()
        val expected = RuntimeEnvironment.getApplication().resources.openRawResource(R.raw.wake_ack).use { it.readBytes() }
        assertTrue(expected.contentEquals(played.single()))
        assertTrue(played.single().isNotEmpty())
        voice.stopSpeaking()
        idle()
        assertTrue(released)
        assertTrue(results.isEmpty())
        assertEquals(0, settingsReads)
    }

    @Test
    fun `communication cue leaves replies on the media player`() {
        val played = mutableListOf<String>()
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(
            player = PcmSpeechPlayer { played += "reply" },
            policy = VoiceAudioPolicy(outputDeviceId = 1, cueOutputDeviceId = 2),
        )
        ReflectionHelpers.setField(voice, "cuePlayer", PcmSpeechPlayer { played += "cue" })
        voice.speak("Yes?", SpeechPurpose.WAKE_ACKNOWLEDGEMENT) { results += it }
        idle()
        voice.speak("Reply") { results += it }
        idle()
        assertEquals(listOf("cue", "reply"), played)
        assertEquals(List(2) { SpeechPlaybackResult.COMPLETED }, results)
        assertEquals(AudioAttributes.USAGE_VOICE_COMMUNICATION, speechPlaybackAudioAttributes(communication = true).usage)
    }

    @Test
    fun `bundled cue playback failure is explicit without suggesting TTS setup`() {
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(player = PcmSpeechPlayer { throw SpeechSynthesisException(SynthesisFailure.PLAYBACK) })
        voice.speak("Yes?", SpeechPurpose.WAKE_ACKNOWLEDGEMENT) { results += it }
        idle()
        assertEquals(listOf(SpeechPlaybackResult.FAILED), results)
        assertEquals(SynthesisFailure.PLAYBACK.message, voice.state.value.errorMessage)
        assertEquals(false, voice.state.value.offerSpeechSettings)
        assertEquals(0, settingsReads)
    }
    @Test
    fun `interruption releases playback without invoking stale completion`() {
        var released = false
        val results = mutableListOf<SpeechPlaybackResult>()
        val voice = runtime(
            player = PcmSpeechPlayer {
                try {
                    awaitCancellation()
                } finally {
                    released = true
                }
            },
        )
        voice.speak("test") { results += it }
        idle()
        voice.stopSpeaking()
        idle()
        assertTrue(released)
        assertTrue(results.isEmpty())
    }

    @Test
    fun `queued old completion cannot complete a newer utterance`() {
        val drained = CompletableDeferred<Unit>()
        var playCount = 0
        val results = mutableListOf<String>()
        val voice = runtime(
            player = PcmSpeechPlayer {
                playCount += 1
                if (playCount == 2) drained.await()
            },
        )
        voice.speak("first") { results += "first" }
        voice.speak("second") { results += "second" }
        idle()
        assertTrue(results.isEmpty())
        drained.complete(Unit)
        idle()
        assertEquals(listOf("second"), results)
    }

    @Test
    fun `stopping synthesis cancels its network operation and prevents playback`() {
        var cancelled = false
        var played = false
        val voice = runtime(
            synthesizer = SpeechSynthesizer { _, _, _ ->
                try {
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            },
            player = PcmSpeechPlayer { played = true },
        )
        voice.speak("test")
        idle()
        voice.stopSpeaking()
        idle()
        assertTrue(cancelled)
        assertEquals(false, played)
    }

    private fun runtime(
        synthesizer: SpeechSynthesizer = SpeechSynthesizer { _, _, _ -> byteArrayOf(0, 0) },
        player: PcmSpeechPlayer = PcmSpeechPlayer {},
        synthesisEnabled: Boolean = true,
        recognitionConfig: suspend () -> SpeechRuntimeConfig = { SpeechRuntimeConfig.IFlytek("test-app", "test-key", "test-secret") },
        policy: VoiceAudioPolicy = VoiceAudioPolicy(),
        dispatcher: CoroutineDispatcher = Dispatchers.Unconfined,
        cache: SpeechCueCache = SpeechCueCache(File(temporary.root, "cues")),
    ): AndroidVoiceRuntime = AndroidVoiceRuntime(
        context = RuntimeEnvironment.getApplication(),
        speechSettingsRepository = object : SpeechSettingsRepository by com.example.mochi_pet.core.settings.DataStoreSpeechSettingsRepository(
            com.example.mochi_pet.core.settings.SpeechPreferencesDataStore(),
            com.example.mochi_pet.core.settings.SpeechFakeCipher(),
        ) {
            override suspend fun loadSummary() = SpeechSettingsSummary(synthesisEnabled = synthesisEnabled)
            override suspend fun save(input: SpeechSettingsInput) = error("Not used")
            override suspend fun loadRuntimeConfig(): SpeechRuntimeConfig {
                settingsReads += 1
                return recognitionConfig()
            }
            override suspend fun loadSynthesisConfig(): SpeechRuntimeConfig =
                if (synthesisEnabled) loadRuntimeConfig() else SpeechRuntimeConfig.System()
            override suspend fun loadProfileRuntimeConfig(id: String): SpeechRuntimeConfig {
                check(id == "inactive")
                return SpeechRuntimeConfig.IFlytek("other-app", "other-key", "other-secret")
            }
        },
        synthesizer = synthesizer,
        pcmPlayer = player,
        ioDispatcher = dispatcher,
        audioPolicy = policy,
        cueCache = cache,
    ).also {
        runtime = it
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
}
