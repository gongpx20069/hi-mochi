package com.example.mochi_workbuddy

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.*

internal class WorkBuddyEnvelope(private val credentials: JsonObject) {
    private val fields = listOf("v", "msgId", "partIndex", "partTotal", "eventId", "seq", "ts",
        "iv", "ciphertext", "tag", "keyVersion", "senderDeviceId", "eventType")
    private val base64 = Base64.getEncoder()
    private val decoder = Base64.getDecoder()

    private fun key(table: String, channel: String): ByteArray {
        val keys = credentials.getValue(table).jsonObject
        val colon = channel.indexOf(':')
        val hash = channel.indexOf('#')
        val normalized = if (colon > 0 && hash > colon) channel.take(colon + 1) + channel.substring(hash) else channel
        val value = keys.text(channel) ?: keys.text(normalized) ?: keys.text(channel.substringBeforeLast(':') + ":*")
        return decoder.decode(checkNotNull(value) { "Channel permission not granted." }).also { require(it.size == 32) }
    }

    private fun signature(envelope: JsonObject, channel: String): ByteArray {
        val canonical = buildJsonObject { fields.forEach { name -> envelope[name]?.let { put(name, it) } } }
        return Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(key("signingKeys", channel), "HmacSHA256"))
        }.doFinal(canonical.toString().encodeToByteArray())
    }

    private fun cipher(mode: Int, envelope: JsonObject, channel: String): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            val iv = decoder.decode(envelope.getValue("iv").jsonPrimitive.content)
            require(iv.size == 12)
            init(mode, SecretKeySpec(key("encryptionKeys", channel), "AES"), GCMParameterSpec(128, iv))
            val aad = listOf("msgId", "partIndex", "partTotal", "keyVersion")
                .joinToString("|") { envelope.getValue(it).jsonPrimitive.content }
            updateAAD(aad.encodeToByteArray())
        }

    fun encode(payload: JsonObject, channel: String, sender: String): JsonObject {
        val raw = payload.toString().encodeToByteArray()
        require(raw.size <= 16000) { "Request too large." }
        val header = buildJsonObject {
            put("v", 1); put("msgId", UUID.randomUUID().toString())
            put("partIndex", 0); put("partTotal", 1); put("eventId", UUID.randomUUID().toString())
            put("ts", System.currentTimeMillis())
            put("iv", base64.encodeToString(ByteArray(12).apply { SecureRandom().nextBytes(this) }))
            put("keyVersion", credentials.getValue("keyVersion")); put("senderDeviceId", sender)
        }
        val encrypted = cipher(Cipher.ENCRYPT_MODE, header, channel).doFinal(raw)
        val unsigned = JsonObject(header + mapOf(
            "ciphertext" to JsonPrimitive(base64.encodeToString(encrypted.copyOfRange(0, encrypted.size - 16))),
            "tag" to JsonPrimitive(base64.encodeToString(encrypted.takeLast(16).toByteArray())),
        ))
        return JsonObject(unsigned + ("sig" to JsonPrimitive(base64.encodeToString(signature(unsigned, channel)))))
    }

    fun decode(envelope: JsonObject, channel: String): ByteArray {
        require(envelope["v"]?.jsonPrimitive?.intOrNull == 1 &&
            envelope["keyVersion"] == credentials["keyVersion"])
        val count = envelope.getValue("partTotal").jsonPrimitive.int
        require(count in 1..1024 && envelope.getValue("partIndex").jsonPrimitive.int in 0 until count)
        require(envelope.text("msgId")?.length in 1..128)
        val encoded = envelope.getValue("ciphertext").jsonPrimitive.content
        require(encoded.length <= 2_000_000)
        val supplied = decoder.decode(envelope.getValue("sig").jsonPrimitive.content)
        require(MessageDigest.isEqual(signature(envelope, channel), supplied)) { "Invalid reply signature." }
        val tag = decoder.decode(envelope.getValue("tag").jsonPrimitive.content)
        require(tag.size == 16)
        return cipher(Cipher.DECRYPT_MODE, envelope, channel).doFinal(decoder.decode(encoded) + tag)
    }
}
