package com.example.mochi_workbuddy

import android.app.Application
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
            Json { ignoreUnknownKeys = true }.decodeFromString<Session>(plain.decodeToString())
                .takeIf { it.cookie.isNotBlank() } ?: Session()
        }.getOrDefault(Session())
        val downloader = WorkBuddyDownload()
        val files = WorkBuddyFiles(File(cacheDir, "workbuddy-files"), downloader::fetch)
        WorkBuddyStore(WorkBuddyApi(), initial, files) { session ->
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
    val cookie: String = "",
    val user: String = "",
    val client: String = "",
    val device: String = "",
    val deviceName: String = "",
    val messageId: String = "",
    val conversation: String = "",
    val before: List<String> = emptyList(),
    val submittedText: String = "",
    val sent: Long = 0,
    val reply: String = "",
    val outcome: String = "",
) {
    override fun toString() = "WorkBuddySession(redacted)"
}

internal class WorkBuddyStore(
    private val api: WorkBuddyRemote,
    private var session: Session,
    private val files: WorkBuddyFiles? = null,
    private val relayScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val persist: (Session) -> Unit,
) {
    private val lock = Mutex()
    private var idleClose: Job? = null
    val revision = MutableStateFlow(session.revision)

    private fun save(value: Session) {
        persist(value)
        session = value
        revision.value = value.revision
    }

    suspend fun openFile(id: String, connection: String): android.os.ParcelFileDescriptor = lock.withLock {
        check(session.revision.isNotEmpty() && session.revision == connection)
        val cache = checkNotNull(files)
        var descriptor: android.os.ParcelFileDescriptor? = null
        try {
            cache.withFile(id) { descriptor = android.os.ParcelFileDescriptor.open(it, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }
            cache.forget(id)
            checkNotNull(descriptor)
        } catch (error: Exception) {
            descriptor?.close()
            throw error
        }
    }

    suspend fun disconnect() = lock.withLock { closeRelay(); save(Session()); files?.clear() }

    suspend fun executeFiles(args: JsonObject): JsonObject = lock.withLock {
        check(session.revision.isNotEmpty() && session.revision == args.text("_connection"))
        try {
            checkNotNull(files).execute(args) { method, parameters -> invoke(session, method, parameters) }
        } catch (expired: AuthorizationExpired) {
            closeRelay()
            save(Session())
            files?.clear()
            throw expired
        }
    }

    suspend fun signIn(cookie: String): List<DesktopDevice> = lock.withLock {
        check(session.revision.isEmpty())
        val user = api.account(cookie)
        val devices = api.devices(cookie, user).mapNotNull(::desktopDevice)
        closeRelay()
        files?.clear()
        save(Session(cookie = cookie, user = user, client = UUID.randomUUID().toString()))
        devices
    }

    suspend fun chooseDevice(id: String) = lock.withLock {
        check(session.revision.isEmpty() && session.cookie.isNotEmpty())
        val device = api.devices(session.cookie, session.user).mapNotNull(::desktopDevice).single { it.id == id }
        check(device.allowed) { "Allow mobile connections on this computer first." }
        val next = session.copy(device = id, deviceName = device.name, revision = UUID.randomUUID().toString())
        invoke(next, "wb:conversations:list", buildJsonArray {
            addJsonObject { put("page", 1); put("size", 1) }
        })
        save(next)
    }

    private fun closeRelay() {
        idleClose?.cancel()
        idleClose = null
        api.close()
    }

    private suspend fun invoke(value: Session, method: String, args: JsonArray, onPublish: () -> Unit = {}): JsonElement {
        idleClose?.cancel()
        try {
            return api.invoke(value, method, args, onPublish)
        } finally {
            idleClose = relayScope.launch {
                delay(90_000)
                lock.withLock {
                    idleClose = null
                    api.close()
                }
            }
        }
    }

    private suspend fun remote(method: String, vararg args: JsonElement) =
        invoke(session, "wb:conversations:$method", JsonArray(args.toList()))

    private suspend fun history(id: String, before: String? = null): JsonElement =
        remote("requests", JsonPrimitive(id), buildJsonObject {
            put("byteLength", 65536); put("resultScope", "page")
            before?.let { put("beforeRequestId", it) }
        })

    suspend fun execute(args: JsonObject): JsonObject = lock.withLock {
        check(session.revision.isNotEmpty() && session.revision == args.text("_connection"))
        val action = args.text("action")
        val fields = when (action) {
            "status" -> setOf("message_id")
            "create", "_check" -> emptySet()
            "list" -> setOf("page")
            "read" -> setOf("conversation_id", "before_request_id", "limit", "request_id", "offset", "version")
            "send" -> setOf("conversation_id", "content")
            "cancel" -> setOf("conversation_id", "request_id")
            "_ack" -> setOf("sent")
            "_subscription" -> setOf("target_id")
            else -> throw IllegalArgumentException("Unknown WorkBuddy action.")
        }
        require(args.keys.all { it in fields || it == "action" || it == "_connection" })
        fun id(field: String) = requireNotNull(args.text(field)).also {
            require(it.length <= 256 && it.none(Char::isISOControl))
        }
        try {
            when (action) {
                "status" -> if ("message_id" in args) subscription(id("message_id")) else
                    buildJsonObject {
                        val device = api.devices(session.cookie, session.user).mapNotNull(::desktopDevice)
                            .singleOrNull { it.id == session.device }
                        put("online", device?.allowed == true); put("device_name", session.deviceName)
                    }
                "list" -> {
                    val page = args["page"]?.jsonPrimitive?.int ?: 1
                    require(page in 1..100)
                    val result = remote("list", buildJsonObject { put("page", page); put("size", 20) })
                    val entries = remoteItems(result)
                    buildJsonObject {
                        put("page", page); put("has_more", entries.size == 20)
                        put("conversations", JsonArray(entries.take(20).map { project(it, listOf("id", "title", "state")) }))
                    }
                }
                "create" -> {
                    check(session.sent == 0L) { "Read pending WorkBuddy report before creating another task." }
                    val result = remote("create", buildJsonObject {}).jsonObject
                    val info = (result["info"] as? JsonObject) ?: result
                    buildJsonObject { put("conversation_id", checkNotNull(info.text("id"))) }
                }
                "read" -> {
                    val request = args["request_id"]?.let { id("request_id") }
                    require(request != null || "offset" !in args && "version" !in args)
                    require(request == null || "limit" !in args)
                    val limit = args.integer("limit", 3, 1, 12)
                    val offset = args.integer("offset", 0, 0, MAX_TEXT_OFFSET)
                    val version = args.expectedVersion(offset)
                    val before = args["before_request_id"]?.let { id("before_request_id") }
                    val result = history(id("conversation_id"), before)
                    val records = remoteItems(result)
                    val selected = if (request == null) records.takeLast(limit) else listOf(
                        records.singleOrNull { it.text("id") == request }
                            ?: throw RemoteFailure("Request is not in this remote page. Read history again.")
                    )
                    val textLimit = 8000 / (2 * selected.size.coerceAtLeast(1))
                    buildJsonObject {
                        put("requests", JsonArray(selected.map { projectRequest(it, offset, textLimit, version) }))
                        put("text_scope", "returned_page")
                        if (before != null) put("page_before_request_id", before)
                        if (request == null) {
                            val older = records.size > selected.size ||
                                (result as? JsonObject)?.get("hasOlder")?.jsonPrimitive?.booleanOrNull == true
                            put("has_older", older)
                            if (older) selected.firstOrNull()?.text("id")?.let { put("before_request_id", it) }
                        }
                    }
                }
                "send" -> {
                    if (session.sent > 0) return@withLock buildJsonObject {
                        put("state", if (waiting()) "already_waiting" else "report_pending")
                        put("message_id", session.messageId)
                    }
                    val conversation = id("conversation_id")
                    val text = requireNotNull(args.text("content")).also { require(it.length <= 4000) }
                    val records = remoteItems(history(conversation))
                    check(records.none { it.text("state") in RUNNING }) { "Desktop task is already running." }
                    val receipt = UUID.randomUUID().toString()
                    save(session.copy(messageId = receipt, conversation = conversation,
                        before = records.mapNotNull { it.text("id") }, submittedText = text,
                        sent = System.currentTimeMillis(), reply = "", outcome = ""))
                    var published = false
                    try {
                        invoke(session, "wb:conversations:sendPrompt", buildJsonArray {
                            add(conversation)
                            addJsonArray { addJsonObject { put("type", "text"); put("text", text) } }
                            addJsonObject {}
                        }) { published = true }
                    } catch (error: Exception) {
                        if (!published || error is RequestNotAccepted) {
                            save(session.copy(sent = 0, reply = "", outcome = "not_accepted",
                                submittedText = "", before = emptyList()))
                        }
                        throw error
                    }
                    buildJsonObject { put("message_id", receipt); put("state", "submitted") }
                }
                "cancel" -> {
                    val conversation = id("conversation_id")
                    val latest = remoteItems(history(conversation)).lastOrNull()
                    check(latest?.text("id") == id("request_id") && latest?.text("state") in RUNNING) {
                        "Desktop request changed. Read the current task before cancelling."
                    }
                    remote("cancel", JsonPrimitive(conversation))
                    buildJsonObject { put("state", "cancel_requested") }
                }
                "_check" -> checkReply()
                "_subscription" -> subscription(id("target_id"))
                "_ack" -> {
                    if (session.sent == args["sent"]?.jsonPrimitive?.long && session.reply.isNotEmpty()) {
                        save(session.copy(sent = 0, reply = "", submittedText = "", before = emptyList()))
                    }
                    buildJsonObject {}
                }
                else -> throw IllegalArgumentException()
            }
        } catch (expired: AuthorizationExpired) {
            closeRelay()
            save(Session())
            files?.clear()
            throw expired
        }
    }

    private fun waiting() = session.sent > 0 && session.outcome.isEmpty() &&
        System.currentTimeMillis() - session.sent in 0..86_400_000L

    private fun subscription(id: String): JsonObject {
        check(session.messageId.isNotEmpty() && id == session.messageId)
        return buildJsonObject {
            put("state", session.outcome.ifEmpty { if (waiting()) "waiting" else "expired" })
        }
    }

    private suspend fun checkReply(): JsonObject {
        if (waiting()) {
            val records = remoteItems(history(session.conversation))
                .filter { it.text("id") !in session.before }
            val record = records.singleOrNull()
            if (records.size > 1 || record != null && messageText(record["userMessage"]) != session.submittedText) {
                save(session.copy(reply = "Conversation changed. Check WorkBuddy.", outcome = "conversation_changed"))
            } else if (record != null && record.text("state") in TERMINAL) {
                val state = record.text("state") ?: "unknown"
                save(session.copy(reply = "Desktop state: $state.\n${messageText(record["assistantMessage"]).take(1200)}",
                    outcome = "reply_received"))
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
