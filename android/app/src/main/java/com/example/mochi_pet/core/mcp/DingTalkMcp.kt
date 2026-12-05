package com.example.mochi_pet.core.mcp

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.*

enum class DingTalkService(val id: String, val label: String, val toolPrefix: String, val endpoint: String) {
    DOCUMENTS("dingtalk-docs", "DingTalk Docs", "dingtalk_docs_",
        "$DINGTALK_MCP_ORIGIN/server/91e17caf44f6ca1ed9c6ce614221a518ac93300ece63ca8d7e9b133f912e0607"),
    CHAT("dingtalk-chat", "DingTalk Chat", "dingtalk_chat_",
        "$DINGTALK_MCP_ORIGIN/server/0a1609437385696b77fc4771c3ddaf5656b487f809966c0cc8d4755e7b1d3b74");

    fun accepts(tool: String): Boolean =
        tool in if (this == DOCUMENTS) DINGTALK_DOCUMENT_TOOLS else DINGTALK_CHAT_TOOLS

    companion object {
        fun forId(id: String): DingTalkService? = entries.firstOrNull { it.id == id }
        fun forTool(name: String): DingTalkService? = entries.firstOrNull { name.startsWith(it.toolPrefix) }
    }
}

const val DINGTALK_MCP_ORIGIN = "https://mcp-gw.dingtalk.com"
const val DINGTALK_SERVER_ID = "dingtalk"
const val DINGTALK_SETUP_URL = "https://github.com/DingTalk-Real-AI/dingtalk-workspace-cli"
const val DINGTALK_DOCUMENTS_UNAVAILABLE = "DingTalk Workspace document or messaging tools are missing. Check organizational permissions."
const val DINGTALK_ACCESS_CHANGED = "DingTalk connection changed. Reconnect or start a new request."
const val DINGTALK_ENCRYPTED_UNSUPPORTED = "Encrypted message content cannot be read on this device. Open it in DingTalk."

val DINGTALK_READ_ONLY_TOOLS = setOf(
    "search_documents", "get_document_content", "get_document_info", "list_nodes", "list_document_blocks",
)
val DINGTALK_DOCUMENT_TOOLS = DINGTALK_READ_ONLY_TOOLS + setOf(
    "create_document", "update_document", "create_folder",
    "insert_document_block", "update_document_block", "delete_document_block",
)
val DINGTALK_CHAT_TOOLS = setOf(
    "list_top_conversations", "list_conversation_message_v2", "list_individual_chat_message", "send_personal_message",
)

private val dingTalkCiphertext = Regex("""^[A-Za-z0-9+/=\r\n\t ]{32,}\|\|\d+\|\|\d+\|\|\d+$""")

internal fun rejectEncryptedDingTalkContent(value: JsonElement, depth: Int = 0) {
    if (depth > 64) throw McpException("DingTalk response nesting exceeded the supported limit.")
    when (value) {
        is JsonObject -> value.values.forEach { rejectEncryptedDingTalkContent(it, depth + 1) }
        is JsonArray -> value.forEach { rejectEncryptedDingTalkContent(it, depth + 1) }
        is JsonPrimitive -> if (value.isString) {
            val text = value.content.trim()
            if (dingTalkCiphertext.matches(text)) throw McpException(DINGTALK_ENCRYPTED_UNSUPPORTED)
            if (text.startsWith('{') || text.startsWith('[')) {
                val nested = try { Json.parseToJsonElement(text) } catch (_: SerializationException) { null }
                if (nested != null) rejectEncryptedDingTalkContent(nested, depth + 1)
            }
        }
    }
}
