package com.example.mochi_pet.core.agent.context

import com.example.mochi_pet.core.agent.llm.OpenAiChatMessage
import com.example.mochi_pet.core.agent.llm.OpenAiChatRequest
import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType
import java.util.IdentityHashMap
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class TokenEstimate(val tokens: Long, val uncertain: Boolean = false)

class RequestTokenEstimator(
    private val count: (String) -> Int = { encoding.countTokensOrdinary(it) },
) {
    private val messages = IdentityHashMap<OpenAiChatMessage, TokenEstimate>()
    private val schemas = IdentityHashMap<JsonObject, Long>()
    private val opaqueOutput = IdentityHashMap<JsonArray, Long>()

    fun recordOutput(message: OpenAiChatMessage, outputTokens: Long?) {
        val output = message.responsesOutput ?: return
        if (outputTokens != null && outputTokens in 1..16_777_216) opaqueOutput[output] = outputTokens
    }

    suspend fun estimate(request: OpenAiChatRequest): TokenEstimate = withContext(Dispatchers.Default) {
        var total = 3L
        var uncertain = false
        for (message in request.messages) {
            currentCoroutineContext().ensureActive()
            val estimate = messages[message] ?: message(message).also { messages[message] = it }
            total += estimate.tokens
            uncertain = uncertain || estimate.uncertain
        }

        for (schema in request.tools) {
            total += schemas[schema] ?: text(schema.toString()).also { schemas[schema] = it }
        }
        TokenEstimate(total, uncertain)
    }

    fun retain(retained: List<OpenAiChatMessage>) {
        val keepMessages = Collections.newSetFromMap(IdentityHashMap<OpenAiChatMessage, Boolean>())
        keepMessages.addAll(retained)
        messages.keys.retainAll(keepMessages)
        val keepOutput = Collections.newSetFromMap(IdentityHashMap<JsonArray, Boolean>())
        retained.mapNotNullTo(keepOutput) { it.responsesOutput }
        opaqueOutput.keys.retainAll(keepOutput)
    }

    suspend fun text(value: String): Long = withContext(Dispatchers.Default) {
        var tokens = 0L
        var start = 0
        while (start < value.length) {
            currentCoroutineContext().ensureActive()
            var end = minOf(start + 16_384, value.length)
            if (end < value.length && Character.isHighSurrogate(value[end - 1])) end--
            tokens += count(value.substring(start, end))
            start = end
        }
        tokens
    }

    private suspend fun message(value: OpenAiChatMessage): TokenEstimate {
        var tokens = 8L
        var uncertain = false
        val output = value.responsesOutput
        if (output != null) {
            var reasoningCounted = false
            for (element in output) {
                val item = element as? JsonObject ?: continue
                when (item.string("type")) {
                    "reasoning" -> {
                        uncertain = true
                        // Output usage is a conservative allowance, not ciphertext tokenization.
                        if (!reasoningCounted) tokens += opaqueOutput[output] ?: 8192L
                        reasoningCounted = true
                    }
                    "function_call" -> tokens += text(item.string("name") + item.string("arguments")) + 16
                    "message" -> for (part in item["content"] as? JsonArray ?: JsonArray(emptyList())) {
                        tokens += text((part as? JsonObject)?.string("text").orEmpty())
                    }
                }
            }
        } else {
            tokens += text(value.content.orEmpty()) + text(value.reasoningContent.orEmpty())
            for (part in value.contentParts.orEmpty()) {
                if (part.type == "image_url") {
                    uncertain = true
                    tokens += 4096
                } else tokens += text(part.text.orEmpty())
            }
            for (call in value.toolCalls.orEmpty()) {
                tokens += text(call.function.name + call.function.arguments) + 16
            }
        }
        return TokenEstimate(tokens, uncertain)
    }

    private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private companion object {
        val encoding by lazy { Encodings.newLazyEncodingRegistry().getEncoding(EncodingType.O200K_BASE) }
    }
}
