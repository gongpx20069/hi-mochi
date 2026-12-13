package com.example.mochi_pet.core.channels

import kotlinx.serialization.Serializable

@Serializable
enum class ChannelKind { FEISHU, DINGTALK, WECHAT }

@Serializable
data class ChannelConnection(
    val id: String,
    val name: String,
    val kind: ChannelKind,
    val accountId: String,
    val ownerId: String,
    val enabled: Boolean = false,
    val revision: Long = 0,
)

data class ChannelDraft(
    val id: String? = null,
    val name: String,
    val kind: ChannelKind,
    val appId: String,
    val secret: String,
    val ownerId: String,
    val token: String = "",
    val baseUrl: String = "",
) {
    override fun toString() = "ChannelDraft(kind=$kind, credentials=redacted)"
}

@Serializable
data class ChannelCredentials(
    val appId: String,
    val secret: String,
    val token: String = "",
    val baseUrl: String = "",
) {
    override fun toString() = "ChannelCredentials(redacted)"
}

@Serializable
data class ChannelInbound(
    val connectionId: String,
    val messageId: String,
    val conversationId: String,
    val senderId: String,
    val text: String,
    val replyContext: String = "",
    @kotlinx.serialization.Transient
    val attachments: List<ChannelAttachment> = emptyList(),
    val attachmentError: String? = null,
    @kotlinx.serialization.Transient
    val deliveryId: String? = null,
) {
    override fun toString() = "ChannelInbound(content=redacted)"
}
