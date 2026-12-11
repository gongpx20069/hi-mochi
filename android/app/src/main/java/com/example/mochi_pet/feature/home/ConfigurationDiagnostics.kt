package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.resources.AgentPromptMessage
import android.Manifest
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.agent.llm.*
import com.example.mochi_pet.core.diagnostics.*
import com.example.mochi_pet.core.settings.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun configurationProbes(app: MochiApplication): List<ConfigurationProbe> {
    val discoveryErrors = mutableListOf<ConfigurationProbe>()
    val models = discoverProfiles("model", "LLM providers", RepairTarget.MODEL, discoveryErrors) {
        app.providerSettingsRepository.loadProfiles()
    }
    val speech = discoverProfiles("speech", "Speech providers", RepairTarget.SPEECH, discoveryErrors) {
        app.speechSettingsRepository.loadProfiles()
    }
    return discoveryErrors + buildList {
        if (models != null && models.profiles.isEmpty()) add(ConfigurationProbe("model", "LLM providers", RepairTarget.MODEL) {
            listOf(ConfigurationCheck("model", "LLM providers", CheckStatus.ATTENTION,
                "Save the endpoint, model and API key in Settings.", RepairTarget.MODEL))
        })
        models?.profiles.orEmpty().sortedByDescending { it.id == models?.activeId }.forEach { profile ->
            add(ConfigurationProbe("model:${profile.id}", profile.name, RepairTarget.MODEL,
                isActive = profile.id == models?.activeId) {
                listOf(checkSavedModel(app.providerSettingsRepository, app.openAiChatClient, profile))
            })
        }
        speech?.profiles.orEmpty().sortedByDescending { it.id == speech?.activeId }.forEach { profile ->
            add(ConfigurationProbe("speech:${profile.id}", profile.name, RepairTarget.SPEECH,
                isActive = profile.id == speech?.activeId) {
                val id = "speech:${profile.id}"
                val settings = profile.settings
                val microphone = ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                val detail = when {
                    !settings.isReady -> "Complete and save this provider's required configuration."
                    settings.provider == SpeechProvider.SYSTEM -> {
                        val voice = app.voiceRuntime.state.value
                        when {
                            !voice.recognitionAvailable -> "No Android recognition service is available. Install one or configure cloud speech."
                            !voice.ttsReady -> "Android speech output is not ready. Check the installed engine and voice data."
                            !microphone ->
                                "Allow microphone access in Android app permissions. No audio was recorded."
                            else -> "Android recognition and playback services are available. No audio was recorded or played; real speech quality is not tested."
                        }
                    }
                    else -> try {
                        com.example.mochi_pet.platform.voice.SpeechConnectionProbe().check(
                            app.speechSettingsRepository.loadProfileRuntimeConfig(profile.id))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: OpenAiProviderException) {
                        return@ConfigurationProbe listOf(ConfigurationCheck(id, profile.name, CheckStatus.ATTENTION,
                            "Speech provider check failed.", RepairTarget.SPEECH,
                            failure = providerFailure(error).copy(message = safeProviderMessage(error.message)),
                            stage = "Speech authentication",
                        ))
                    }
                }
                listOf(ConfigurationCheck(id, profile.name,
                    if (!settings.isReady || settings.provider == SpeechProvider.SYSTEM &&
                        (!app.voiceRuntime.state.value.recognitionAvailable || !app.voiceRuntime.state.value.ttsReady || !microphone)
                    ) CheckStatus.ATTENTION else CheckStatus.NOT_TESTED,
                    detail, if (settings.provider == SpeechProvider.SYSTEM && !microphone) RepairTarget.PERMISSIONS
                        else RepairTarget.SPEECH, stage = "Speech authentication",
                ))
            })
        }
    }
}

private suspend fun <T : Any> discoverProfiles(
    id: String, title: String, target: RepairTarget, failures: MutableList<ConfigurationProbe>,
    load: suspend () -> T,
): T? = try {
    withTimeoutOrNull(5_000) { load() } ?: throw ProviderConfigurationException("Provider catalog read timed out")
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    failures += ConfigurationProbe(id, title, target) { throw error }
    null
}

private suspend fun checkSavedModel(
    settings: ProviderSettingsRepository, client: OpenAiChatClient, profile: ProviderProfileSummary,
): ConfigurationCheck {
    val id = "model:${profile.id}"
    if (!profile.settings.isReady) return ConfigurationCheck(id, profile.name, CheckStatus.ATTENTION,
        "Save the endpoint, model and API key in Settings.", RepairTarget.MODEL)
    return try {
        checkModel(settings.loadProfileRuntimeConfig(profile.id), client, id, profile.name)
    } catch (error: CancellationException) {
        throw error
    } catch (error: OpenAiProviderException) {
        ConfigurationCheck(id, profile.name, CheckStatus.ATTENTION, "LLM provider check failed.", RepairTarget.MODEL,
            failure = providerFailure(error).copy(message = safeProviderMessage(error.message)),
            stage = "Fixed-text model request")
    }
}

internal suspend fun checkModelProvider(settings: ProviderSettingsRepository, client: OpenAiChatClient): ConfigurationCheck {
    if (!settings.loadSummary().isReady) return ConfigurationCheck("model", "AI Provider", CheckStatus.ATTENTION,
        "Save the endpoint, model and API key in Settings.", RepairTarget.MODEL)
    return checkModel(settings.loadRuntimeConfig(), client, "model", "AI Provider")
}

private suspend fun checkModel(
    config: OpenAiProviderConfig, client: OpenAiChatClient, id: String, title: String,
): ConfigurationCheck {
    val response = client.complete(config, OpenAiChatRequest(
        model = config.model,
        messages = listOf(OpenAiChatMessage(role = "user", content = AgentPromptMessage.DIAGNOSTIC_REPLY.text)),
        measurement = RequestMeasurement(purpose = RequestPurpose.DIAGNOSTIC),
    ))
    val message = response.choices.firstOrNull()?.message
    if (message?.role != "assistant" || message.content.isNullOrBlank() || !message.toolCalls.isNullOrEmpty()) {
        throw ProviderProtocolException("Invalid diagnostic response")
    }
    return ConfigurationCheck(id, title, CheckStatus.PASSED,
        "A fixed-text model request succeeded. Tool calling and image input were not tested.",
        RepairTarget.MODEL, stage = "Fixed-text model request")
}
