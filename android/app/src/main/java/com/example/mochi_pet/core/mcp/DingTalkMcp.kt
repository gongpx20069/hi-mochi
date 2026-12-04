package com.example.mochi_pet.core.mcp

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class DingTalkService(val id: String, val label: String, val toolPrefix: String) {
    DOCUMENTS("dingtalk-docs", "DingTalk Docs MCP", "dingtalk_docs_"),
    CHAT("dingtalk-chat", "DingTalk Chat MCP", "dingtalk_chat_");

    fun accepts(tool: String): Boolean = this == CHAT || tool in DINGTALK_DOCUMENT_TOOLS

    companion object {
        fun forId(id: String): DingTalkService? = entries.firstOrNull { it.id == id }
    }
}

const val DINGTALK_MCP_ORIGIN = "https://mcp-gw.dingtalk.com"
const val DINGTALK_MARKET_URL = "https://mcp.dingtalk.com/"
const val DINGTALK_URL_ERROR = "Use the official DingTalk Streamable HTTP URL with one key parameter."
const val DINGTALK_DOCUMENTS_UNAVAILABLE = "No supported DingTalk document tools were found. Get the current Docs MCP URL from the marketplace."
const val DINGTALK_ACCESS_CHANGED = "DingTalk connection changed. Reconnect or start a new request."

val DINGTALK_READ_ONLY_TOOLS = setOf(
    "search_documents", "get_document_content", "get_document_info", "list_nodes", "list_document_blocks",
)
val DINGTALK_DOCUMENT_TOOLS = DINGTALK_READ_ONLY_TOOLS + setOf(
    "create_document", "update_document", "create_folder",
    "insert_document_block", "update_document_block", "delete_document_block",
)

fun dingTalkCredentialUrl(value: String): HttpUrl {
    require(value.length <= 8_192) { DINGTALK_URL_ERROR }
    val url = value.trim().toHttpUrlOrNull()
    require(url != null && url.scheme == "https" && url.host == "mcp-gw.dingtalk.com" &&
        url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
        url.pathSegments.size == 2 && url.pathSegments[0] in setOf("mserver", "server") &&
        url.pathSegments[1].matches(Regex("[A-Za-z0-9_-]+")) &&
        url.queryParameterNames == setOf("key") && url.queryParameterValues("key").size == 1 &&
        !url.queryParameter("key").isNullOrBlank() &&
        url.queryParameter("key")!!.none(Char::isISOControl)
    ) { DINGTALK_URL_ERROR }
    return url
}
