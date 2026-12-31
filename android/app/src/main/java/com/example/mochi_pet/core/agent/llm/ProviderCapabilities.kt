package com.example.mochi_pet.core.agent.llm

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class OutputLimitField(val wireName: String?) {
    NONE(null), MAX_TOKENS("max_tokens"), MAX_COMPLETION_TOKENS("max_completion_tokens"),
    MAX_OUTPUT_TOKENS("max_output_tokens"),
}

fun OpenAiProviderConfig.catalogProvider(): String? {
    if (providerType == ProviderType.AZURE_OPENAI) return null
    val url = endpoint.trimEnd('/').toHttpUrlOrNull() ?: return null
    if (url.scheme != "https" || url.port != 443 || url.query != null ||
        url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()
    ) return null
    val path = url.encodedPath.trimEnd('/').removeSuffix("/chat/completions").removeSuffix("/responses")
    return when ("${url.host}$path") {
        "api.openai.com/v1" -> "openai"
        "api.groq.com/openai/v1" -> "groq"
        "api-inference.modelscope.cn/v1" -> "modelscope"
        "api.deepseek.com", "api.deepseek.com/v1" -> "deepseek"
        "api.moonshot.cn/v1" -> "moonshotai-cn"
        "api.moonshot.ai/v1" -> "moonshotai"
        "open.bigmodel.cn/api/paas/v4" -> "zhipuai"
        "api.z.ai/api/paas/v4" -> "zai"
        "api.minimax.cn/v1" -> "minimax-cn"
        "api.minimax.io/v1" -> "minimax"
        "openrouter.ai/api/v1" -> "openrouter"
        else -> null
    }
}

internal fun OpenAiProviderConfig.isOfficialAzureEndpoint(): Boolean {
    val url = endpoint.toHttpUrlOrNull()
    return providerType == ProviderType.AZURE_OPENAI && url?.scheme == "https" &&
        url.port == 443 && url.host.endsWith(".openai.azure.com") &&
        url.query == null && url.fragment == null && url.username.isEmpty() && url.password.isEmpty()
}

fun OpenAiProviderConfig.outputLimitField(): OutputLimitField {
    val catalog = catalogProvider()
    val azure = isOfficialAzureEndpoint()
    if (catalog == null && !azure) return OutputLimitField.NONE
    return when {
        apiProtocol == ApiProtocol.RESPONSES -> OutputLimitField.MAX_OUTPUT_TOKENS
        azure || catalog == "openai" || catalog == "groq" -> OutputLimitField.MAX_COMPLETION_TOKENS
        else -> OutputLimitField.MAX_TOKENS
    }
}
