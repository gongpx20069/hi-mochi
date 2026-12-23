package com.example.mochi_workbuddy

import android.app.Application
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

class WorkBuddyApp : Application() {
    internal val store by lazy {
        val file = AtomicFile(File(noBackupFilesDir, "workbuddy.bin"))
        val alias = "mochi_workbuddy_v1"
        fun cipher(mode: Int, iv: ByteArray? = null): Cipher {
            val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val key = keys.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            }.generateKey()
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                if (iv == null) init(mode, key) else init(mode, key, GCMParameterSpec(128, iv))
            }
        }
        val initial = runCatching {
            val bytes = file.readFully()
            val plain = cipher(Cipher.DECRYPT_MODE, bytes.copyOfRange(0, 12)).doFinal(bytes, 12, bytes.size - 12)
            Json.decodeFromString<Session>(plain.decodeToString())
        }.getOrDefault(Session())
        WorkBuddyStore(WorkBuddyApi(), initial) { session ->
            if (session == Session()) file.delete() else {
                val cipher = cipher(Cipher.ENCRYPT_MODE)
                val bytes = cipher.iv + cipher.doFinal(Json.encodeToString(session).encodeToByteArray())
                val stream = file.startWrite()
                try {
                    stream.write(bytes)
                    file.finishWrite(stream)
                } catch (e: Exception) {
                    file.failWrite(stream)
                    throw e
                }
            }
        }
    }
}

@Serializable
internal data class Session(
    val revision: String = "",
    val access: String = "",
    val refresh: String = "",
    val expires: Long = 0,
    val verifier: String = "",
    val started: Long = 0,
    val messageId: String = "",
    val sent: Long = 0,
    val reply: String = "",
    val outcome: String = "",
) {
    override fun toString() = "WorkBuddySession(redacted)"
}

internal fun challenge(verifier: String) =
    MessageDigest.getInstance("SHA-256").digest(verifier.encodeToByteArray()).toHexString()

internal class WorkBuddyStore(
    private val api: WorkBuddyApi,
    private var session: Session,
    private val persist: (Session) -> Unit,
) {
    private val lock = Mutex()
    val revision = MutableStateFlow(session.revision)

    private fun save(value: Session) {
        persist(value)
        session = value
        revision.value = value.revision
    }

    suspend fun disconnect() = lock.withLock { save(Session()) }

    suspend fun begin(): String = lock.withLock {
        check(session.revision.isEmpty())
        val verifier = ByteArray(32).apply { SecureRandom().nextBytes(this) }.toHexString()
        save(Session(verifier = verifier, started = System.currentTimeMillis()))
        challenge(verifier)
    }

    suspend fun complete(state: String, ticket: String) = lock.withLock {
        require(session.verifier.isNotEmpty() && state == challenge(session.verifier))
        require(System.currentTimeMillis() - session.started in 0..600_000L && ticket.length in 1..8192)
        val body = buildJsonObject { put("ticket", ticket); put("verifier", session.verifier) }
        val tokens = api.token(body)
        save(Session(revision = UUID.randomUUID().toString()).withTokens(tokens))
    }

    private fun Session.withTokens(tokens: JsonObject) = copy(
        access = requireNotNull(tokens.text("access_token")),
        refresh = requireNotNull(tokens.text("refresh_token")),
        expires = System.currentTimeMillis() + tokens.getValue("expires_in").jsonPrimitive.long.coerceIn(1, 86400) * 1000,
    )

    private suspend fun access(): String {
        if (session.expires <= System.currentTimeMillis() + 60_000) {
            val tokens = api.token(buildJsonObject { put("refresh_token", session.refresh) })
            save(session.withTokens(tokens))
        }
        currentCoroutineContext().ensureActive()
        return session.access
    }

    suspend fun execute(args: JsonObject): JsonObject = lock.withLock {
        check(session.revision.isNotEmpty() && session.revision == args.text("_connection"))
        val action = args.text("action")
        require(args.keys.all { it == "action" || it == "_connection" ||
            (action == "send" && it == "content") || (action == "_ack" && it == "sent") ||
            (action == "_subscription" && it == "target_id") })
        try {
            when (action) {
                "status" -> buildJsonObject { put("online", api.status(access())) }
                "send" -> {
                    if (session.sent > 0) return@withLock buildJsonObject {
                        put("state", if (waiting()) "already_waiting" else "report_pending")
                    }
                    val id = api.send(access(), requireNotNull(args.text("content")))
                    save(session.copy(messageId = id, sent = System.currentTimeMillis(), reply = "", outcome = ""))
                    buildJsonObject { put("message_id", id); put("state", "submitted") }
                }
                "read" -> buildJsonObject { put("messages", api.read(access(), null)) }
                "_check" -> checkReply()
                "_subscription" -> {
                    check(session.messageId.isNotEmpty() && args.text("target_id") == session.messageId)
                    buildJsonObject {
                        put("state", session.outcome.ifEmpty { if (waiting()) "waiting" else "expired" })
                    }
                }
                "_ack" -> {
                    if (session.sent == args["sent"]?.jsonPrimitive?.long && session.reply.isNotEmpty()) {
                        save(session.copy(sent = 0, reply = ""))
                    }
                    buildJsonObject {}
                }
                else -> throw IllegalArgumentException()
            }
        } catch (expired: AuthorizationExpired) {
            save(Session())
            throw expired
        }
    }

    private fun waiting() = session.sent > 0 && session.outcome.isEmpty() &&
        System.currentTimeMillis() - session.sent in 0..86_400_000L

    private suspend fun checkReply(): JsonObject {
        if (waiting()) {
            val messages = api.read(access(), session.messageId)
            if (messages.any { it.jsonObject.text("role") == "user" }) {
                save(session.copy(reply = "Conversation changed. Check WorkBuddy.", outcome = "conversation_changed"))
            } else {
                messages.lastOrNull()?.jsonObject?.text("text")?.let {
                    save(session.copy(reply = it, outcome = "reply_received"))
                }
            }
        } else if (session.sent > 0 && session.reply.isEmpty()) {
            save(session.copy(reply = "No confirmed reply within 24 hours. Check WorkBuddy.", outcome = "expired"))
        }
        return buildJsonObject {
            put("sent", session.sent)
            put("reply", session.reply)
        }
    }
}
