package com.example.mochi_pet.core.agent.llm

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

enum class ProviderType {
    OPENAI,
    AZURE_OPENAI,
    CUSTOM,
}

@Serializable
enum class ApiProtocol { CHAT_COMPLETIONS, RESPONSES }

const val DEFAULT_MULTIMODAL_INPUT_ENABLED = true

class OpenAiProviderConfig(
    val providerType: ProviderType = ProviderType.CUSTOM,
    val endpoint: String,
    val apiKey: String,
    val model: String,
    val apiVersion: String = DEFAULT_AZURE_API_VERSION,
    val timeoutSeconds: Long = 60,
    val maxResponseBytes: Long = 2L * 1024L * 1024L,
    val imageInputEnabled: Boolean = DEFAULT_MULTIMODAL_INPUT_ENABLED,
    val apiProtocol: ApiProtocol = ApiProtocol.CHAT_COMPLETIONS,
    val contextIdentity: String? = null,
) {
    init {
        require(endpoint.isNotBlank()) { "Provider endpoint must not be empty" }
        require(apiKey.isNotBlank()) { "Provider API key must not be empty" }
        require(model.isNotBlank()) { "Provider model must not be empty" }
        if (providerType == ProviderType.AZURE_OPENAI && apiProtocol == ApiProtocol.CHAT_COMPLETIONS) {
            require(apiVersion.isNotBlank()) {
                "Azure OpenAI API version must not be empty"
            }
        }
        require(timeoutSeconds in 1..300) {
            "Provider timeout must be between 1 and 300 seconds"
        }
        require(maxResponseBytes in 1..10L * 1024L * 1024L) {
            "Provider response limit must be between 1 byte and 10 MiB"
        }
    }
}

@Serializable
data class OpenAiImageUrl(
    val url: String,
    val detail: String = "auto",
)

@Serializable
data class OpenAiChatContentPart(
    val type: String,
    val text: String? = null,
    @SerialName("image_url")
    val imageUrl: OpenAiImageUrl? = null,
)

@Serializable(with = OpenAiChatMessageSerializer::class)
data class OpenAiChatMessage(
    val role: String,
    val content: String? = null,
    val contentParts: List<OpenAiChatContentPart>? = null,
    @SerialName("tool_calls")
    val toolCalls: List<OpenAiToolCall>? = null,
    @SerialName("tool_call_id")
    val toolCallId: String? = null,
    val name: String? = null,
    val reasoningContent: String? = null,
    // Same-run opaque continuation only; the chat serializer deliberately excludes it.
    val responsesOutput: JsonArray? = null,
)

object OpenAiChatMessageSerializer : KSerializer<OpenAiChatMessage> {
    override val descriptor: SerialDescriptor =
        buildClassSerialDescriptor("OpenAiChatMessage")

    override fun serialize(
        encoder: Encoder,
        value: OpenAiChatMessage,
    ) {
        require(encoder is JsonEncoder)
        encoder.encodeJsonElement(
            buildJsonObject {
                put("role", value.role)
                when {
                    value.contentParts != null -> put(
                        "content",
                        encoder.json.encodeToJsonElement(
                            kotlinx.serialization.builtins.ListSerializer(
                                OpenAiChatContentPart.serializer(),
                            ),
                            value.contentParts,
                        ),
                    )
                    value.content != null -> put(
                        "content",
                        value.content,
                    )
                    else -> put("content", JsonNull)
                }
                value.toolCalls?.let {
                    put(
                        "tool_calls",
                        encoder.json.encodeToJsonElement(
                            kotlinx.serialization.builtins.ListSerializer(
                                OpenAiToolCall.serializer(),
                            ),
                            it,
                        ),
                    )
                }
                value.toolCallId?.let { put("tool_call_id", it) }
                value.name?.let { put("name", it) }
                value.reasoningContent?.let { put("reasoning_content", it) }
            },
        )
    }

    override fun deserialize(decoder: Decoder): OpenAiChatMessage {
        require(decoder is JsonDecoder)
        val value = decoder.decodeJsonElement().jsonObject
        val contentValue = value["content"]
        return OpenAiChatMessage(
            role = value.getValue("role").jsonPrimitive.content,
            content = (contentValue as? JsonPrimitive)?.contentOrNull,
            contentParts = (contentValue as? JsonArray)?.let {
                decoder.json.decodeFromJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(
                        OpenAiChatContentPart.serializer(),
                    ),
                    it,
                )
            },
            toolCalls = (value["tool_calls"] as? JsonArray)?.let {
                decoder.json.decodeFromJsonElement(
                    kotlinx.serialization.builtins.ListSerializer(
                        OpenAiToolCall.serializer(),
                    ),
                    it,
                )
            },
            toolCallId = value["tool_call_id"]
                ?.jsonPrimitive?.contentOrNull,
            name = value["name"]?.jsonPrimitive?.contentOrNull,
            reasoningContent = value["reasoning_content"]?.jsonPrimitive?.contentOrNull,
        )
    }
}

@Serializable
data class OpenAiFunctionCall(
    val name: String,
    val arguments: String,
)

@Serializable
data class OpenAiToolCall(
    val id: String,
    val type: String = "function",
    val function: OpenAiFunctionCall,
)

@Serializable
data class OpenAiChatRequest(
    val model: String? = null,
    val messages: List<OpenAiChatMessage>,
    val tools: List<JsonObject> = emptyList(),
    @kotlinx.serialization.Transient
    val outputTokenLimit: Int? = null,
    @kotlinx.serialization.Transient
    val measurement: com.example.mochi_pet.core.diagnostics.RequestMeasurement =
        com.example.mochi_pet.core.diagnostics.RequestMeasurement(),
)

@Serializable
data class OpenAiChatResponse(
    val choices: List<OpenAiChoice> = emptyList(),
    val error: OpenAiError? = null,
    val usage: OpenAiUsage? = null,
)

@Serializable
data class OpenAiUsage(
    @SerialName("prompt_tokens") val inputTokens: Long? = null,
    @SerialName("completion_tokens") val outputTokens: Long? = null,
    @SerialName("prompt_tokens_details") val inputDetails: OpenAiUsageDetails? = null,
    @SerialName("completion_tokens_details") val outputDetails: OpenAiUsageDetails? = null,
) {
    val validInput: Long? get() = inputTokens?.takeIf { it in 1..16_777_216 }
}

@Serializable
data class OpenAiUsageDetails(
    @SerialName("cached_tokens") val cachedTokens: Long? = null,
    @SerialName("reasoning_tokens") val reasoningTokens: Long? = null,
)

@Serializable
data class OpenAiChoice(
    val message: OpenAiChatMessage,
)

@Serializable
data class OpenAiError(
    val message: String? = null,
    val type: String? = null,
    val code: String? = null,
)

internal fun OpenAiError.contextLimit(httpStatus: Int?, secrets: List<String>): ProviderContextLimitException? {
    val context = Regex("maximum context length is ([\\d,]+) tokens", RegexOption.IGNORE_CASE)
        .find(message.orEmpty())?.groupValues?.get(1)?.replace(",", "")?.toLongOrNull()
        ?.takeIf { it in 1..16_777_216 }
    return if (code in setOf("context_length_exceeded", "context_window_exceeded") || context != null) {
        ProviderContextLimitException(contextTokens = context, httpStatus = httpStatus,
            providerCode = com.example.mochi_pet.core.diagnostics.safeProviderCode(code, secrets))
    } else null
}

interface OpenAiChatClient {
    suspend fun complete(
        config: OpenAiProviderConfig,
        request: OpenAiChatRequest,
    ): OpenAiChatResponse
}

sealed class OpenAiProviderException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

class ProviderConfigurationException(message: String) :
    OpenAiProviderException(message)

enum class ProviderHttpErrorReason { MODELSCOPE_ACCOUNT_BINDING_REQUIRED }

class ProviderHttpException(
    val statusCode: Int,
    message: String,
    val reason: ProviderHttpErrorReason? = null,
    val errorCode: String? = null,
) : OpenAiProviderException(message)

enum class ProviderProtocolReason(val code: String, val description: String) {
    UNKNOWN("protocol.unknown", "The response did not match the selected protocol; no more specific reason was available."),
    INVALID_JSON("protocol.invalid_json", "The response could not be decoded as the selected protocol's JSON."),
    ERROR_PAYLOAD("protocol.error_payload", "The provider returned an error payload instead of a completed response."),
    INCOMPLETE("protocol.incomplete", "The provider marked the response as incomplete."),
    OUTPUT_LIMIT("protocol.output_limit", "The provider stopped the response at its output token limit."),
    CONTENT_FILTER("protocol.content_filter", "The provider stopped the response because of content filtering."),
    NOT_COMPLETED("protocol.not_completed", "The provider did not mark the response as completed."),
    REFUSED("protocol.refused", "The provider returned a refusal instead of an answer."),
    COMMENTARY_ONLY("protocol.commentary_only", "The response contained only progress commentary, with no final answer or tool call."),
    EMPTY_OUTPUT("protocol.empty_output", "The response contained no final answer or tool call."),
    INVALID_OUTPUT_TYPE("protocol.invalid_output_type", "The response contained an unsupported output item or content type."),
    INVALID_OUTPUT_STATUS("protocol.invalid_output_status", "An output item was not marked as completed."),
    INVALID_ROLE("protocol.invalid_role", "An output message did not have the assistant role."),
    INVALID_TOOL_CALL("protocol.invalid_tool_call", "A tool call had missing or malformed fields."),
    DUPLICATE_TOOL_CALLS("protocol.duplicate_tool_calls", "The response contained duplicate tool call IDs."),
    MALFORMED_FIELDS("protocol.malformed_fields", "The response had a missing or malformed required field."),
}

class ProviderProtocolException(
    message: String,
    val reason: ProviderProtocolReason = ProviderProtocolReason.UNKNOWN,
    cause: Throwable? = null,
    val httpStatus: Int? = null,
    val providerCode: String? = null,
) :
    OpenAiProviderException(message, cause)

class ProviderNetworkException(
    message: String,
    cause: Throwable? = null,
) : OpenAiProviderException(message, cause)

class ProviderResponseTooLargeException(message: String) :
    OpenAiProviderException(message)

class ProviderContextLimitException(
    val contextTokens: Long? = null,
    val inputTokens: Long? = null,
    val httpStatus: Int? = null,
    val providerCode: String? = null,
) : OpenAiProviderException("Provider rejected the input context length")

const val DEFAULT_AZURE_API_VERSION = "2024-10-21"
