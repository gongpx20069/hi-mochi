package com.example.mochi_pet.platform.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.mochi_pet.R
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.settings.SpeechRuntimeConfig
import com.example.mochi_pet.core.settings.SpeechProvider
import com.example.mochi_pet.core.settings.SpeechSettingsRepository
import com.example.mochi_pet.core.voice.MAX_TRANSCRIPT_CHARS
import com.example.mochi_pet.core.voice.SpeechPlaybackResult
import com.example.mochi_pet.core.voice.SpeechPurpose
import com.example.mochi_pet.core.voice.WakeBriefingResult
import com.example.mochi_pet.platform.wake.BriefingKeywordDetector
import com.example.mochi_pet.core.voice.SpeechVoice
import com.example.mochi_pet.core.voice.IFLYTEK_BASIC_VOICES
import com.example.mochi_pet.core.voice.DOUBAO_VOICES
import com.example.mochi_pet.core.voice.VoiceRuntime
import com.example.mochi_pet.core.voice.VoiceRuntimeEvent
import com.example.mochi_pet.core.voice.VoiceRuntimeState
import com.example.mochi_pet.core.voice.reduceVoiceRuntimeState
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AndroidVoiceRuntime internal constructor(
    context: Context,
    private val speechSettingsRepository: SpeechSettingsRepository,
    private val synthesizer: SpeechSynthesizer = CloudSpeechSynthesizer(),
    pcmPlayer: PcmSpeechPlayer? = null,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val audioPolicy: VoiceAudioPolicy = VoiceAudioPolicy(),
    private val cueCache: SpeechCueCache = SpeechCueCache(File(context.noBackupFilesDir, "speech-cues")),
) : VoiceRuntime, AutoCloseable {
    private val replyPlayer = pcmPlayer ?: AndroidPcmSpeechPlayer(audioPolicy.outputDeviceId)
    private val cuePlayer = pcmPlayer ?: audioPolicy.cueOutputDeviceId?.let {
        AndroidPcmSpeechPlayer(it, communication = true)
    } ?: replyPlayer
    private val applicationContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val audioFocus = AndroidAudioFocusCoordinator(applicationContext)
    private val mutableState = MutableStateFlow(
        VoiceRuntimeState(
            recognitionAvailable = recognitionAvailable(applicationContext),
        ),
    )
    private var finalTranscriptCallback: ((String) -> Unit)? = null
    private var noResultCallback: (() -> Unit)? = null
    private var speechCompletionCallback: ((SpeechPlaybackResult) -> Unit)? = null
    private var synthesisJob: Job? = null
    private var activeUtteranceId: String? = null
    private var systemSpeechFile: File? = null
    private var systemCueCacheKey: String? = null
    private var heardSpeech = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null
    private var latestPartialTranscript = ""
    private var speechCapture: RecordedSpeechCapture? = null
    private var iflytekLiveSession: IFlytekLiveSpeechSession? = null
    private var transcriptionJob: Job? = null
    private var interactionVersion = 0L
    private var briefing: ListeningBriefing? = null
    @Volatile private var briefingDetector: BriefingKeywordDetector? = null
    @Volatile private var detectBriefingWake = false
    private var dismissedBriefingWake = false
    private var briefingText = ""
    private var activeSpeechPurpose = SpeechPurpose.REPLY
    private var closed = false
    private var manualEndpoint = false
    private var finishRequested = false
    private var systemRecognitionActive = false
    private val finishRecognitionTimeout = Runnable {
        if (finishRequested && systemRecognitionActive) {
            finishRecognition(errorMessage = "Speech recognition timed out. Please try again.")
        }
    }

    override val state: StateFlow<VoiceRuntimeState> = mutableState.asStateFlow()

    init {
        if (audioPolicy.enableBriefing) scope.launch {
            try {
                val detector = BriefingKeywordDetector(applicationContext)
                mainHandler.post {
                    if (closed) detector.close() else briefingDetector = detector
                }
            } catch (_: IOException) {
                Log.w(SPEECH_LOG_TAG, "briefing_keyword_model_unavailable")
            } catch (_: RuntimeException) {
                Log.w(SPEECH_LOG_TAG, "briefing_keyword_initialization_failed")
            } catch (_: LinkageError) {
                Log.w(SPEECH_LOG_TAG, "briefing_keyword_runtime_unavailable")
            }
        }
        mainHandler.post {
            if (closed) return@post
            textToSpeech = TextToSpeech(applicationContext) { status ->
                val languageStatus = if (status == TextToSpeech.SUCCESS) {
                    textToSpeech?.setLanguage(
                        AppLanguage.resolveContentLocale(),
                    )
                } else {
                    TextToSpeech.LANG_NOT_SUPPORTED
                }
                val ready =
                    status == TextToSpeech.SUCCESS &&
                        languageStatus != TextToSpeech.LANG_MISSING_DATA &&
                        languageStatus != TextToSpeech.LANG_NOT_SUPPORTED
                dispatch(
                    VoiceRuntimeEvent.Availability(
                        recognitionAvailable =
                            mutableState.value.recognitionAvailable,
                        ttsReady = ready,
                    ),
                )
                textToSpeech?.setOnUtteranceProgressListener(
                    SpeechProgressCallbacks(),
                )
            }
        }
    }

    override fun startListening(
        onFinalTranscript: (String) -> Unit,
        onNoResult: () -> Unit,
        manualEndpoint: Boolean,
    ) = listen(onFinalTranscript, onNoResult, null, manualEndpoint)

    override fun startListeningWithBriefing(
        text: String,
        onBriefingResult: (WakeBriefingResult) -> Unit,
        onFinalTranscript: (String) -> Unit,
        onNoResult: () -> Unit,
    ) = listen(onFinalTranscript, onNoResult, ListeningBriefing(text, onBriefingResult))

    private fun listen(
        onFinalTranscript: (String) -> Unit,
        onNoResult: () -> Unit,
        candidate: ListeningBriefing?,
        manualEndpoint: Boolean = false,
    ) {
        mainHandler.post {
            if (closed) return@post
            textToSpeech?.stop()
            finishSpeech(invokeCompletion = false)
            if (
                !audioFocus.requestRecognitionFocus {
                    mainHandler.post {
                        cancelRecognition()
                        finishRecognition(
                            errorMessage = "Microphone audio focus was lost",
                        )
                    }
                }
            ) {
                dispatch(
                    VoiceRuntimeEvent.Failed(
                        "Microphone audio focus is unavailable",
                    ),
                )
                onNoResult()
                candidate?.onResult?.invoke(WakeBriefingResult.SKIPPED)
                return@post
            }
            cancelRecognition()
            textToSpeech?.stop()
            this.manualEndpoint = manualEndpoint
            finishRequested = false
            systemRecognitionActive = false
            finalTranscriptCallback = onFinalTranscript
            noResultCallback = onNoResult
            latestPartialTranscript = ""
            heardSpeech = false
            briefing = candidate
            briefingText = ""
            dismissedBriefingWake = false
            val version = ++interactionVersion
            dispatch(VoiceRuntimeEvent.ListeningStarted)
            transcriptionJob = scope.launch {
                val config = try {
                    speechSettingsRepository.loadRuntimeConfig()
                } catch (error: IllegalStateException) {
                    mainHandler.post {
                        if (version == interactionVersion) {
                            finishRecognition(
                                errorMessage =
                                    error.message
                                        ?: "Speech settings are incomplete",
                                offerSpeechSettings = true,
                            )
                        }
                    }
                    return@launch
                }
                mainHandler.post {
                    if (version != interactionVersion) {
                        return@post
                    }
                    if (finishRequested) {
                        finishRecognition()
                        return@post
                    }
                    when (config) {
                        is SpeechRuntimeConfig.System -> {
                            finishBriefing(WakeBriefingResult.SKIPPED)
                            startSystemRecognition()
                        }
                        is SpeechRuntimeConfig.IFlytek ->
                            startIFlytekLiveCapture(config, version)
                        is SpeechRuntimeConfig.Doubao, is SpeechRuntimeConfig.Azure ->
                            startCloudCapture(config, version)
                    }
                }
            }
        }
    }

    override fun finishListening() {
        mainHandler.post {
            if (finalTranscriptCallback == null || finishRequested) return@post
            finishRequested = true
            speechCapture?.complete()
            if (systemRecognitionActive) {
                speechRecognizer?.stopListening()
                mainHandler.postDelayed(finishRecognitionTimeout, 20_000)
            }
        }
    }

    override fun stopListening() {
        mainHandler.post {
            interactionVersion += 1
            cancelRecognition()
            finalTranscriptCallback = null
            noResultCallback = null
            latestPartialTranscript = ""
            audioFocus.abandon()
            dispatch(VoiceRuntimeEvent.ListeningStopped)
        }
    }

    override fun speak(
        text: String,
        purpose: SpeechPurpose,
        previewVoiceId: String?,
        previewProfileId: String?,
        onCompleted: (SpeechPlaybackResult) -> Unit,
    ) {
        val bounded = (
            if (purpose == SpeechPurpose.RECOGNITION_RETRY)
                AppLanguage.localizedContext(applicationContext).getString(R.string.recognition_retry_cue)
            else if (purpose == SpeechPurpose.PREVIEW) text
            else speechText(text, AppLanguage.localizedContext(applicationContext).getString(R.string.markdown_code_speech_cue))
        ).trim().take(MAX_TRANSCRIPT_CHARS)
        mainHandler.post {
            if (closed) return@post
            val simultaneousBriefing = purpose == SpeechPurpose.WAKE_BRIEFING && briefing != null
            if (simultaneousBriefing && briefing?.interrupted != false) return@post
            textToSpeech?.stop()
            finishSpeech(invokeCompletion = false)
            activeSpeechPurpose = purpose
            if (bounded.isEmpty()) {
                onCompleted(SpeechPlaybackResult.COMPLETED)
                return@post
            }
            val utteranceId = UUID.randomUUID().toString()
            activeUtteranceId = utteranceId
            speechCompletionCallback = onCompleted
            dispatch(VoiceRuntimeEvent.SpeakingStarted)
            if (
                !simultaneousBriefing && !audioFocus.requestSpeechFocus(pauseMusic = audioPolicy.pauseOtherAudio) {
                    mainHandler.post {
                        if (utteranceId == activeUtteranceId) {
                            textToSpeech?.stop()
                            failSpeech("Speech audio focus was lost")
                        }
                    }
                }
            ) {
                failSpeech("Speech audio focus is unavailable")
                return@post
            }
            if (purpose == SpeechPurpose.WAKE_BRIEFING) {
                speakSystem(bounded, utteranceId, localOnly = true)
                return@post
            }
            val locale = AppLanguage.resolveContentLocale()
            synthesisJob = scope.launch {
                var provider = "settings"
                val failure = try {
                    if (purpose == SpeechPurpose.WAKE_ACKNOWLEDGEMENT) {
                        provider = "bundled"
                        val audio = applicationContext.resources.openRawResource(R.raw.wake_ack).use { it.readBytes() }
                        ensureActive()
                        mainHandler.post {
                            if (utteranceId == activeUtteranceId) dispatch(VoiceRuntimeEvent.PlaybackStarted)
                        }
                        cuePlayer.play(audio)
                    } else {
                        val savedConfig = if (purpose == SpeechPurpose.PREVIEW) {
                            if (previewProfileId == null) speechSettingsRepository.loadRuntimeConfig()
                            else speechSettingsRepository.loadProfileRuntimeConfig(previewProfileId)
                        } else {
                            speechSettingsRepository.loadSynthesisConfig()
                        }
                        val config = if (purpose == SpeechPurpose.PREVIEW && previewVoiceId != null) {
                            when (savedConfig) {
                                is SpeechRuntimeConfig.System -> savedConfig.copy(voice = previewVoiceId)
                                is SpeechRuntimeConfig.IFlytek -> savedConfig.copy(voice = previewVoiceId)
                                is SpeechRuntimeConfig.Azure -> savedConfig.copy(voice = previewVoiceId)
                                is SpeechRuntimeConfig.Doubao -> savedConfig.copy(voice = previewVoiceId)
                            }
                        } else {
                            savedConfig
                        }
                        provider = config.synthesisProviderName()
                        val player = if (purpose == SpeechPurpose.INPUT_PROMPT || purpose == SpeechPurpose.RECOGNITION_RETRY)
                            cuePlayer else replyPlayer
                        val cacheKey = if (purpose == SpeechPurpose.RECOGNITION_RETRY)
                            SpeechCueCache.retryKey(config, locale,
                                if (config is SpeechRuntimeConfig.System) textToSpeech?.defaultEngine.orEmpty() else "")
                            else null
                        val cached = cacheKey?.let { cueCache.read(it, config is SpeechRuntimeConfig.System) }
                        Log.i(SPEECH_LOG_TAG, "synthesis_started provider=$provider")
                        if (cached != null) {
                            ensureActive()
                            mainHandler.post {
                                if (utteranceId == activeUtteranceId) dispatch(VoiceRuntimeEvent.PlaybackStarted)
                            }
                            if (config is SpeechRuntimeConfig.System) {
                                val file = File.createTempFile("voice-output-", ".wav", applicationContext.cacheDir)
                                try {
                                    file.writeBytes(cached)
                                    player.playWave(file)
                                } finally { file.delete() }
                            } else player.play(cached)
                        } else when (config) {
                            is SpeechRuntimeConfig.System -> {
                                mainHandler.post {
                                    if (utteranceId == activeUtteranceId) {
                                        systemCueCacheKey = cacheKey
                                        speakSystem(bounded, utteranceId, localOnly = true, voiceId = config.voice)
                                    }
                                }
                                return@launch
                            }
                            else -> synthesisChunks(bounded).forEach { chunk ->
                                ensureActive()
                                if (chunk.isNotBlank()) {
                                    val audio = synthesizer.synthesize(config, chunk, locale)
                                    ensureActive()
                                    cacheKey?.let { cueCache.write(it, audio, wave = false) }
                                    mainHandler.post {
                                        if (utteranceId == activeUtteranceId) dispatch(VoiceRuntimeEvent.PlaybackStarted)
                                    }
                                    player.play(audio)
                                }
                            }
                        }
                    }
                    null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: SpeechSynthesisException) {
                    error
                } catch (_: IOException) {
                    SpeechSynthesisException(if (provider == "bundled") SynthesisFailure.PLAYBACK else SynthesisFailure.NETWORK)
                } catch (_: GeneralSecurityException) {
                    SpeechSynthesisException(SynthesisFailure.SETTINGS)
                } catch (_: IllegalStateException) {
                    SpeechSynthesisException(SynthesisFailure.SETTINGS)
                } catch (_: IllegalArgumentException) {
                    SpeechSynthesisException(SynthesisFailure.SETTINGS)
                }
                if (failure != null) {
                    Log.w(
                        SPEECH_LOG_TAG,
                        "synthesis_failed provider=$provider ${failure.safeDiagnostic()}",
                    )
                } else {
                    Log.i(SPEECH_LOG_TAG, "synthesis_completed provider=$provider")
                }
                mainHandler.post {
                    if (utteranceId == activeUtteranceId) {
                        if (failure == null) {
                            finishSpeech()
                        } else {
                            failSpeech(
                                failure.failure.message,
                                failure.providerCode?.let { "$provider $it" }
                                    ?: failure.httpStatus?.let { "HTTP $it" },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun speakSystem(
        text: String,
        utteranceId: String,
        localOnly: Boolean = false,
        voiceId: String = "",
    ) {
        val tts = textToSpeech
        if (tts == null || (!mutableState.value.ttsReady && voiceId.isBlank())) {
            failSpeech(SynthesisFailure.PLAYBACK.message)
            return
        }
        val languageStatus = if (voiceId.isBlank()) {
            tts.setLanguage(AppLanguage.resolveContentLocale())
        } else {
            TextToSpeech.LANG_AVAILABLE
        }
        if (
            languageStatus == TextToSpeech.LANG_MISSING_DATA ||
            languageStatus == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            failSpeech(SynthesisFailure.PLAYBACK.message)
            return
        }
        if (localOnly) {
            val language = AppLanguage.resolveContentLocale().language
            val voice = tts.voices?.filter {
                !it.isNetworkConnectionRequired &&
                    TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features &&
                    if (voiceId.isBlank()) it.locale.language == language else it.name == voiceId
            }?.minByOrNull { it.latency }
            if (voice == null || tts.setVoice(voice) == TextToSpeech.ERROR) {
                failSpeech(SynthesisFailure.PLAYBACK.message)
                return
            }
        }
        val result = if (audioPolicy.outputDeviceId != null || activeSpeechPurpose == SpeechPurpose.RECOGNITION_RETRY) {
            try {
                val file = File.createTempFile("voice-output-", ".wav", applicationContext.cacheDir)
                systemSpeechFile = file
                tts.synthesizeToFile(text.take(TextToSpeech.getMaxSpeechInputLength()), null, file, utteranceId)
            } catch (_: IOException) {
                TextToSpeech.ERROR
            }
        } else tts.speak(
            text.take(TextToSpeech.getMaxSpeechInputLength()),
            TextToSpeech.QUEUE_FLUSH,
            null,
            utteranceId,
        )
        if (result == TextToSpeech.ERROR) {
            failSpeech(SynthesisFailure.PLAYBACK.message)
        }
    }

    override fun stopSpeaking() {
        mainHandler.post {
            finishBriefing(WakeBriefingResult.INTERRUPTED)
            textToSpeech?.stop()
            finishSpeech(invokeCompletion = false)
        }
    }

    override suspend fun availableVoices(provider: SpeechProvider, profileId: String?): List<SpeechVoice> =
        when (provider) {
            SpeechProvider.IFLYTEK -> IFLYTEK_BASIC_VOICES
            SpeechProvider.DOUBAO -> DOUBAO_VOICES
            SpeechProvider.AZURE -> {
                val config = if (profileId == null) speechSettingsRepository.loadRuntimeConfig()
                    else speechSettingsRepository.loadProfileRuntimeConfig(profileId)
                check(config is SpeechRuntimeConfig.Azure) { "Save the connection settings first" }
                AzureSpeechVoices().load(config)
            }
            SpeechProvider.SYSTEM -> withContext(Dispatchers.Main.immediate) {
                val voices = textToSpeech?.voices.orEmpty()
                    .filter {
                        !it.isNetworkConnectionRequired &&
                            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
                    }
                    .map { SpeechVoice(it.name, it.name, it.locale.toLanguageTag(), "Offline") }
                    .sortedWith(compareBy({ it.languageTag }, { it.name }))
                check(voices.isNotEmpty()) { "No offline voices installed. Open system speech settings." }
                voices
            }
        }

    override fun close() {
        if (Looper.myLooper() == mainHandler.looper) closeOnMain() else mainHandler.post { closeOnMain() }
    }

    private fun closeOnMain() {
        if (!closed) {
            closed = true
            interactionVersion += 1
            finalTranscriptCallback = null
            noResultCallback = null
            finishSpeech(invokeCompletion = false)
            audioFocus.abandon()
            cancelRecognition()
            briefingDetector?.close()
            briefingDetector = null
            speechRecognizer?.destroy()
            speechRecognizer = null
            textToSpeech?.stop()
            textToSpeech?.shutdown()
            textToSpeech = null
            dispatch(VoiceRuntimeEvent.ListeningStopped)
            scope.cancel()
        }
    }

    private fun dispatch(event: VoiceRuntimeEvent) {
        mutableState.update { reduceVoiceRuntimeState(it, event) }
    }

    private fun startSystemRecognition() {
        val recognizer = if (recognitionAvailable(applicationContext)) {
            createSpeechRecognizer(applicationContext).apply {
                setRecognitionListener(RecognitionCallbacks(interactionVersion))
            }
        } else null
        speechRecognizer = recognizer
        if (recognizer == null) {
            finishRecognition(
                errorMessage =
                    "Android speech recognition is unavailable. " +
                        "You can set up cloud speech in Settings.",
                offerSpeechSettings = true,
            )
            return
        }
        try {
            systemRecognitionActive = true
            recognizer.startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE,
                        AppLanguage.resolveContentLocale().toLanguageTag(),
                    )
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                    putExtra(
                        RecognizerIntent
                            .EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                        MINIMUM_SPEECH_LENGTH_MILLIS,
                    )
                    putExtra(
                        RecognizerIntent
                            .EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                        POSSIBLY_COMPLETE_SILENCE_MILLIS,
                    )
                    putExtra(
                        RecognizerIntent
                            .EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                        COMPLETE_SILENCE_MILLIS,
                    )
                    deviceRecognitionExtras(Build.MANUFACTURER)
                        .forEach { (name, value) ->
                            when (value) {
                                is Boolean -> putExtra(name, value)
                                is String -> putExtra(name, value)
                            }
                        }
                },
            )
        } catch (_: SecurityException) {
            finishRecognition(
                errorMessage = "Microphone permission is required",
            )
        }
    }

    private fun startCloudCapture(
        config: SpeechRuntimeConfig,
        version: Long,
    ) {
        prepareBriefingCapture()
        val capture = RecordedSpeechCapture(
            context = applicationContext,
            allowedInputTypes = audioPolicy.inputDeviceTypes,
            endOnSilence = !manualEndpoint,
            echoCancellation = briefing != null,
            noSpeechTimeoutSeconds = if (briefing != null) 10f else 8f,
            onSilence = { onCaptureSilence(version) },
            onReady = { ready -> mainHandler.post { briefingCaptureReady(ready, version) } },
            onSpeechStarted = { mainHandler.post {
                if (version == interactionVersion) heardSpeech = true
                interruptBriefing(version)
            } },
            onAudioSamples = { samples, count -> inspectBriefingWake(samples, count, version) },
            onCaptured = { file ->
                mainHandler.post {
                    if (version != interactionVersion) {
                        file.delete()
                    } else {
                        speechCapture = null
                        transcribeCapturedSpeech(config, file, version)
                    }
                }
            },
            onFailure = { message ->
                mainHandler.post {
                    speechCapture = null
                    if (version == interactionVersion) {
                        finishRecognition(errorMessage = message)
                    }
                }
            },
        )
        speechCapture = capture
        try {
            capture.start()
        } catch (_: SecurityException) {
            speechCapture = null
            capture.close()
            finishRecognition(
                errorMessage = "Microphone permission is required",
            )
        }
    }

    private fun startIFlytekLiveCapture(
        config: SpeechRuntimeConfig.IFlytek,
        version: Long,
    ) {
        prepareBriefingCapture()
        lateinit var capture: RecordedSpeechCapture
        val session = IFlytekLiveSpeechSession(
            appId = config.appId,
            apiKey = config.apiKey,
            apiSecret = config.apiSecret,
            locale = AppLanguage.resolveContentLocale(),
            onProviderEndpoint = {
                mainHandler.post {
                    if (version == interactionVersion) {
                        capture.complete()
                    }
                }
            },
        )
        iflytekLiveSession = session
        capture = RecordedSpeechCapture(
            context = applicationContext,
            allowedInputTypes = audioPolicy.inputDeviceTypes,
            endOnSilence = !manualEndpoint,
            onAudioSamples = { samples, count ->
                session.acceptPcm(samples, count)
                inspectBriefingWake(samples, count, version)
            },
            echoCancellation = briefing != null,
            onReady = { ready -> mainHandler.post { briefingCaptureReady(ready, version) } },
            onSpeechStarted = { mainHandler.post {
                if (version == interactionVersion) heardSpeech = true
                interruptBriefing(version)
            } },
            vadMinimumSilenceSeconds =
                IFLYTEK_LOCAL_VAD_FALLBACK_SECONDS,
            noSpeechTimeoutSeconds =
                if (briefing != null) 10f else IFLYTEK_NO_SPEECH_TIMEOUT_SECONDS,
            onSilence = { onCaptureSilence(version) },
            onCaptured = { file ->
                mainHandler.post {
                    if (version != interactionVersion) {
                        file.delete()
                        session.close()
                    } else {
                        speechCapture = null
                        session.finish()
                        awaitIFlytekLiveResult(
                            config = config,
                            session = session,
                            file = file,
                            version = version,
                        )
                    }
                }
            },
            onFailure = { message ->
                mainHandler.post {
                    speechCapture = null
                    if (iflytekLiveSession === session) {
                        iflytekLiveSession = null
                    }
                    session.close()
                    if (version == interactionVersion) {
                        finishRecognition(errorMessage = message)
                    }
                }
            },
        )
        speechCapture = capture
        try {
            capture.start()
        } catch (_: SecurityException) {
            speechCapture = null
            iflytekLiveSession = null
            capture.close()
            session.close()
            finishRecognition(
                errorMessage = "Microphone permission is required",
            )
        }
    }

    private fun awaitIFlytekLiveResult(
        config: SpeechRuntimeConfig.IFlytek,
        session: IFlytekLiveSpeechSession,
        file: File,
        version: Long,
    ) {
        transcriptionJob = scope.launch {
            val endpointAt = SystemClock.elapsedRealtime()
            try {
                val transcript = try {
                    session.awaitResult().also {
                        Log.i(
                            SPEECH_LOG_TAG,
                            "transcription_completed provider=iflytek" +
                                " mode=live postEndpointLatencyMs=" +
                                (SystemClock.elapsedRealtime() - endpointAt),
                        )
                    }
                } catch (error: SpeechTranscriptionException) {
                    Log.w(
                        SPEECH_LOG_TAG,
                        "transcription_failed provider=iflytek mode=live" +
                            " retryable=${error.retryable}",
                    )
                    if (!error.retryable) {
                        throw error
                    }
                    transcribeWithRetry(
                        transcriber = IFlytekSpeechTranscriber(
                            appId = config.appId,
                            apiKey = config.apiKey,
                            apiSecret = config.apiSecret,
                        ),
                        file = file,
                        providerName = "iflytek",
                        attemptCount =
                            MAX_CLOUD_RECOGNITION_ATTEMPTS - 1,
                        attemptOffset = 1,
                    )
                }
                mainHandler.post {
                    if (version == interactionVersion) {
                        completeRecognition(transcript)
                    }
                }
            } catch (_: CancellationException) {
                Unit
            } catch (error: SpeechTranscriptionException) {
                mainHandler.post {
                    if (version == interactionVersion) {
                        finishRecognition(
                            errorMessage = error.message
                                ?: "Speech recognition failed",
                            offerSpeechSettings = true,
                            retryableRecognition = error.noMatch,
                        )
                    }
                }
            } finally {
                file.delete()
                session.close()
                mainHandler.post {
                    if (iflytekLiveSession === session) {
                        iflytekLiveSession = null
                    }
                }
            }
        }
    }

    private fun transcribeCapturedSpeech(
        config: SpeechRuntimeConfig,
        file: File,
        version: Long,
    ) {
        transcriptionJob = scope.launch {
            try {
                val transcriber = when (config) {
                    is SpeechRuntimeConfig.System ->
                        error("System recognition does not use captured audio")
                    is SpeechRuntimeConfig.IFlytek ->
                        IFlytekSpeechTranscriber(
                            appId = config.appId,
                            apiKey = config.apiKey,
                            apiSecret = config.apiSecret,
                        )
                    is SpeechRuntimeConfig.Doubao -> DoubaoSpeechTranscriber(config.apiKey)
                    is SpeechRuntimeConfig.Azure ->
                        AzureSpeechTranscriber(
                            endpoint = config.endpoint,
                            apiKey = config.apiKey,
                        )
                }
                val providerName = config.synthesisProviderName()
                Log.i(
                    SPEECH_LOG_TAG,
                    "transcription_queued provider=$providerName audioMs=" +
                        pcmDurationMillis(file),
                )
                val transcript = transcribeWithRetry(
                    transcriber = transcriber,
                    file = file,
                    providerName = providerName,
                )
                mainHandler.post {
                    if (version == interactionVersion) {
                        completeRecognition(transcript)
                    }
                }
            } catch (_: CancellationException) {
                Unit
            } catch (error: SpeechTranscriptionException) {
                mainHandler.post {
                    if (version == interactionVersion) {
                        finishRecognition(
                            errorMessage = error.message
                                ?: "Speech recognition failed",
                            offerSpeechSettings = true,
                            retryableRecognition = error.noMatch,
                        )
                    }
                }
            } finally {
                file.delete()
            }
        }
    }

    private suspend fun transcribeWithRetry(
        transcriber: CloudSpeechTranscriber,
        file: File,
        providerName: String,
        attemptCount: Int = MAX_CLOUD_RECOGNITION_ATTEMPTS,
        attemptOffset: Int = 0,
    ): String {
        var lastError: SpeechTranscriptionException? = null
        repeat(attemptCount) { index ->
            val attemptNumber = attemptOffset + index + 1
            val startedAt = SystemClock.elapsedRealtime()
            try {
                val transcript = transcriber.transcribe(
                    pcmFile = file,
                    locale = AppLanguage.resolveContentLocale(),
                )
                Log.i(
                    SPEECH_LOG_TAG,
                    "transcription_completed provider=$providerName" +
                        " attempt=$attemptNumber latencyMs=" +
                        (SystemClock.elapsedRealtime() - startedAt),
                )
                return transcript
            } catch (error: SpeechTranscriptionException) {
                Log.w(
                    SPEECH_LOG_TAG,
                    "transcription_failed provider=$providerName" +
                        " attempt=$attemptNumber latencyMs=" +
                        (SystemClock.elapsedRealtime() - startedAt) +
                        " retryable=${error.retryable}",
                )
                lastError = error
                if (
                    !error.retryable ||
                    index == attemptCount - 1
                ) {
                    throw error
                }
                delay(cloudRetryDelayMillis(index + 1))
            }
        }
        throw checkNotNull(lastError)
    }

    private fun onCaptureSilence(version: Long) {
        mainHandler.post {
            if (version == interactionVersion && noResultCallback != null) {
                speechCapture = null
                finishRecognition(errorMessage = if (manualEndpoint) "No speech was detected" else null,
                    retryableRecognition = !manualEndpoint)
            }
        }
    }

    private fun finishRecognition(
        errorMessage: String? = null,
        offerSpeechSettings: Boolean = false,
        retryableRecognition: Boolean = false,
    ) {
        val noResult = noResultCallback
        cancelRecognition()
        finalTranscriptCallback = null
        noResultCallback = null
        latestPartialTranscript = ""
        audioFocus.abandon()
        if (errorMessage == null) {
            dispatch(if (retryableRecognition) VoiceRuntimeEvent.NoSpeech else VoiceRuntimeEvent.ListeningStopped)
        } else {
            dispatch(
                VoiceRuntimeEvent.Failed(
                    message = errorMessage,
                    offerSpeechSettings = offerSpeechSettings,
                    retryableRecognition = retryableRecognition,
                ),
            )
        }
        noResult?.invoke()
    }

    private fun completeRecognition(transcript: String) {
        val callback = finalTranscriptCallback
        val cleaned = briefingTranscript(transcript, briefingText, dismissedBriefingWake)
        if (cleaned.isBlank()) {
            finishRecognition(errorMessage = if (heardSpeech) "Speech was not recognized" else "No speech was detected",
                retryableRecognition = true)
            return
        }
        cancelRecognition()
        finalTranscriptCallback = null
        noResultCallback = null
        latestPartialTranscript = ""
        audioFocus.abandon()
        dispatch(VoiceRuntimeEvent.ListeningStopped)
        callback?.invoke(cleaned.trim().take(MAX_TRANSCRIPT_CHARS))
    }

    private fun cancelRecognition() {
        mainHandler.removeCallbacks(finishRecognitionTimeout)
        systemRecognitionActive = false
        detectBriefingWake = false
        finishBriefing(WakeBriefingResult.INTERRUPTED)
        transcriptionJob?.cancel()
        transcriptionJob = null
        speechCapture?.close()
        speechCapture = null
        iflytekLiveSession?.close()
        iflytekLiveSession = null
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    private fun failSpeech(message: String, diagnosticCode: String? = null) {
        if (activeSpeechPurpose == SpeechPurpose.WAKE_BRIEFING) {
            mutableState.update { it.copy(errorMessage = message, offerSpeechSettings = true, diagnosticCode = diagnosticCode) }
        } else dispatch(VoiceRuntimeEvent.Failed(
            message,
            offerSpeechSettings = activeSpeechPurpose != SpeechPurpose.WAKE_ACKNOWLEDGEMENT,
            diagnosticCode = diagnosticCode,
        ))
        finishSpeech(result = SpeechPlaybackResult.FAILED)
    }

    private fun finishSpeech(
        invokeCompletion: Boolean = true,
        result: SpeechPlaybackResult = SpeechPlaybackResult.COMPLETED,
    ) {
        val completion = speechCompletionCallback
        activeUtteranceId = null
        speechCompletionCallback = null
        synthesisJob?.cancel()
        synthesisJob = null
        systemSpeechFile?.delete()
        systemSpeechFile = null
        systemCueCacheKey = null
        dispatch(VoiceRuntimeEvent.SpeakingStopped)
        if (!mutableState.value.isListening) audioFocus.abandon()
        if (invokeCompletion) {
            completion?.invoke(result)
        }
    }

    private fun prepareBriefingCapture() {
        if (briefing == null) return
        val detector = briefingDetector
        if (detector == null) finishBriefing(WakeBriefingResult.SKIPPED)
        else {
            try {
                detector.reset()
                detectBriefingWake = true
            } catch (_: RuntimeException) {
                Log.w(SPEECH_LOG_TAG, "briefing_keyword_reset_failed")
                finishBriefing(WakeBriefingResult.SKIPPED)
            }
        }
    }

    private fun briefingCaptureReady(echoReady: Boolean, version: Long) {
        if (version != interactionVersion || briefing == null) return
        if (!echoReady) {
            finishBriefing(WakeBriefingResult.SKIPPED)
            return
        }
        val candidate = briefing ?: return
        // Capture is already live. Immediate user speech wins this short local silence window.
        mainHandler.postDelayed({
            if (version == interactionVersion && briefing === candidate && !candidate.interrupted) {
                candidate.playing = true
                speak(candidate.text, SpeechPurpose.WAKE_BRIEFING, null) { result ->
                    if (version == interactionVersion && briefing === candidate) {
                        finishBriefing(if (result == SpeechPlaybackResult.COMPLETED) WakeBriefingResult.COMPLETED else WakeBriefingResult.FAILED)
                    }
                }
            }
        }, 400)
    }

    private fun interruptBriefing(version: Long) {
        if (version != interactionVersion) return
        val candidate = briefing ?: return
        candidate.interrupted = true
        if (candidate.playing) {
            textToSpeech?.stop()
            finishSpeech(invokeCompletion = false)
        }
    }

    private fun inspectBriefingWake(samples: ShortArray, count: Int, version: Long) {
        if (!detectBriefingWake) return
        val detected = try {
            briefingDetector?.accept(samples, count) == true
        } catch (_: RuntimeException) {
            detectBriefingWake = false
            Log.w(SPEECH_LOG_TAG, "briefing_keyword_detection_failed")
            mainHandler.post { if (version == interactionVersion) finishBriefing(WakeBriefingResult.SKIPPED) }
            false
        }
        if (detected) {
            mainHandler.post {
                if (version == interactionVersion && briefing != null) {
                    interruptBriefing(version)
                    dismissedBriefingWake = true
                    finishBriefing(WakeBriefingResult.DISMISSED)
                }
            }
        }
    }

    private fun finishBriefing(result: WakeBriefingResult) {
        val candidate = briefing ?: return
        briefing = null
        detectBriefingWake = false
        if (candidate.playing && result != WakeBriefingResult.COMPLETED) {
            textToSpeech?.stop()
            finishSpeech(invokeCompletion = false)
        }
        candidate.onResult(result)
    }

    private class ListeningBriefing(val text: String, val onResult: (WakeBriefingResult) -> Unit) {
        var interrupted = false
        var playing = false
    }

    private inner class RecognitionCallbacks(private val version: Long) : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit

        override fun onBeginningOfSpeech() {
            if (version == interactionVersion && systemRecognitionActive) heardSpeech = true
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onError(error: Int) {
            if (version != interactionVersion || !systemRecognitionActive) return
            if (
                finalTranscriptCallback == null &&
                !mutableState.value.isListening
            ) {
                return
            }
            if (
                error in RECOVERABLE_NO_MATCH_ERRORS &&
                latestPartialTranscript.isNotBlank()
            ) {
                completeRecognition(latestPartialTranscript)
            } else if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT && !manualEndpoint) {
                finishRecognition(retryableRecognition = true)
            } else {
                finishRecognition(
                    errorMessage = systemRecognitionErrorMessage(error),
                    offerSpeechSettings =
                        error in SYSTEM_PROVIDER_GUIDANCE_ERRORS,
                    retryableRecognition = error == SpeechRecognizer.ERROR_NO_MATCH,
                )
            }
        }

        override fun onResults(results: Bundle?) {
            if (version != interactionVersion || !systemRecognitionActive) return
            val transcript = preferredRecognitionTranscript(
                finalCandidates = results?.getStringArrayList(
                    SpeechRecognizer.RESULTS_RECOGNITION,
                ),
                latestPartialTranscript = latestPartialTranscript,
            )
            completeRecognition(transcript)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (version != interactionVersion || !systemRecognitionActive) return
            val transcript = partialResults
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
                ?.take(MAX_TRANSCRIPT_CHARS)
                .orEmpty()
            if (transcript.isNotEmpty()) {
                latestPartialTranscript = transcript
            }
            dispatch(VoiceRuntimeEvent.PartialTranscript(transcript))
        }

        override fun onEvent(
            eventType: Int,
            params: Bundle?,
        ) = Unit
    }

    private inner class SpeechProgressCallbacks : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            mainHandler.post {
                if (utteranceId != null && utteranceId == activeUtteranceId) {
                    if (activeSpeechPurpose == SpeechPurpose.WAKE_BRIEFING) briefingText = briefing?.text.orEmpty()
                    if (systemSpeechFile == null) dispatch(VoiceRuntimeEvent.PlaybackStarted)
                }
            }
        }

        override fun onDone(utteranceId: String?) {
            mainHandler.post {
                if (utteranceId != null && utteranceId == activeUtteranceId) {
                    val file = systemSpeechFile
                    if (file == null) finishSpeech() else {
                        val cacheKey = systemCueCacheKey
                        val player = if (activeSpeechPurpose == SpeechPurpose.INPUT_PROMPT ||
                            activeSpeechPurpose == SpeechPurpose.RECOGNITION_RETRY) cuePlayer else replyPlayer
                        synthesisJob = scope.launch {
                            val success = try {
                                if (cacheKey != null && file.length() in 1..4 * 1024 * 1024) {
                                    cueCache.write(cacheKey, file.readBytes(), wave = true)
                                }
                                mainHandler.post {
                                    if (utteranceId == activeUtteranceId) dispatch(VoiceRuntimeEvent.PlaybackStarted)
                                }
                                player.playWave(file)
                                true
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                false
                            } finally {
                                file.delete()
                            }
                            mainHandler.post {
                                if (utteranceId == activeUtteranceId) {
                                    if (success) finishSpeech() else failSpeech(SynthesisFailure.PLAYBACK.message)
                                }
                            }
                        }
                    }
                }
            }
        }

        @Deprecated("Deprecated by Android")
        override fun onError(utteranceId: String?) {
            handleSpeechError(utteranceId)
        }

        override fun onError(
            utteranceId: String?,
            errorCode: Int,
        ) {
            handleSpeechError(utteranceId)
        }

        private fun handleSpeechError(utteranceId: String?) {
            mainHandler.post {
                if (utteranceId != null && utteranceId == activeUtteranceId) {
                    failSpeech(SynthesisFailure.PLAYBACK.message)
                }
            }
        }
    }

    private companion object {
        const val SPEECH_LOG_TAG = "MochiSpeech"
        const val IFLYTEK_LOCAL_VAD_FALLBACK_SECONDS = 1.5f
        const val IFLYTEK_NO_SPEECH_TIMEOUT_SECONDS = 3.0f
        const val MINIMUM_SPEECH_LENGTH_MILLIS = 1_000L
        const val POSSIBLY_COMPLETE_SILENCE_MILLIS = 1_500L
        const val COMPLETE_SILENCE_MILLIS = 2_500L
        const val MAX_CLOUD_RECOGNITION_ATTEMPTS = 3
        val RECOVERABLE_NO_MATCH_ERRORS = setOf(
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        )
        val SYSTEM_PROVIDER_GUIDANCE_ERRORS = setOf(
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SERVER,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        )
    }
}

private fun pcmDurationMillis(file: File): Long =
    file.length() * 1_000L / (16_000L * 2L)

internal fun briefingTranscript(transcript: String, spoken: String, wakeDetected: Boolean): String {
    fun normalized(value: String) = value.filter(Char::isLetterOrDigit).lowercase()
    if (spoken.isNotBlank() && normalized(transcript) == normalized(spoken)) return ""
    return if (wakeDetected) transcript.trim().replaceFirst(
        Regex("^(?:(?:hi|hey|嗨|嘿)\\s*(?:mochi|moki|莫奇|摩奇|麻薯)|老\\s*莫\\s*老\\s*莫)[\\s，,。.!！?？:：]*", RegexOption.IGNORE_CASE), "",
    ) else transcript
}

private fun recognitionAvailable(context: Context): Boolean =
    SpeechRecognizer.isRecognitionAvailable(context) ||
        (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        )

private fun createSpeechRecognizer(context: Context): SpeechRecognizer =
    if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    ) {
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    } else {
        SpeechRecognizer.createSpeechRecognizer(context)
    }

internal fun deviceRecognitionExtras(
    manufacturer: String,
): Map<String, Any> =
    if (manufacturer.equals("Xiaomi", ignoreCase = true)) {
        mapOf(
            XIAOMI_USE_LOCAL_EXTRA to true,
            XIAOMI_SCENE_EXTRA to "default",
        )
    } else {
        emptyMap()
    }

internal fun preferredRecognitionTranscript(
    finalCandidates: List<String>?,
    latestPartialTranscript: String,
): String =
    finalCandidates
        ?.firstOrNull(String::isNotBlank)
        ?.trim()
        ?.take(MAX_TRANSCRIPT_CHARS)
        ?: latestPartialTranscript.trim().take(MAX_TRANSCRIPT_CHARS)

internal fun cloudRetryDelayMillis(attempt: Int): Long =
    when (attempt) {
        1 -> 800L
        else -> 2_000L
    }

private fun systemRecognitionErrorMessage(error: Int): String =
    when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Microphone permission is required"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
            "Android speech recognition is busy. Try again."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER,
        -> "Android speech recognition is unstable. Try again, or set up " +
            "cloud speech in Settings for more reliable recognition."
        SpeechRecognizer.ERROR_NO_MATCH,
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
        -> "Android did not recognize that. Try speaking again, or set up " +
            "cloud speech in Settings."
        else -> "Android speech recognition failed"
    }

private const val XIAOMI_USE_LOCAL_EXTRA = "useLocal"
private const val XIAOMI_SCENE_EXTRA = "scene"
