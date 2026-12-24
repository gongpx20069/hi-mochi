package com.example.mochi_pet.core.tools

import com.example.mochi_extension.ExtensionConnectionStatus
import com.example.mochi_pet.core.agent.PendingUpdate
import com.example.mochi_pet.core.agent.UpdateVersion
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.extensions.MochiExtensionClient
import com.example.mochi_pet.core.extensions.MochiExtensionSnapshot
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.model.MochiSurface
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class WorkBuddyUpdate(
    val connection: String,
    override val updatedAt: Long,
    override val result: String,
) : PendingUpdate {
    override val source = "workbuddy"
    override val key = "workbuddy:$connection"
    override val title = "WorkBuddy"
    override val revision = updatedAt
    override val state = if (result.isEmpty()) "waiting" else "message"
}

internal class WorkBuddyUpdates(
    private val client: MochiExtensionClient,
    private val scheduleCheck: (Boolean) -> Unit,
    private val enabledConnection: suspend () -> String?,
) {
    val current = MutableStateFlow<WorkBuddyUpdate?>(null)
    private val generation = MutableStateFlow(0L)
    private val mutex = Mutex()

    fun changed(enabled: Boolean) {
        if (!enabled) current.value = null
        generation.update { it + 1 }
        scheduleCheck(enabled)
    }

    suspend fun definition(connection: String?, name: String = "workbuddy_chat") = connection?.let {
        client.snapshot().definition(connection, name)
    }

    private fun MochiExtensionSnapshot.definition(connection: String, name: String) =
        tools.singleOrNull { connected && connectionState.accountLabel == connection && it.name == name }

    private fun MochiExtensionSnapshot.revoked(connection: String): Boolean =
        // Metadata is present only after a successful, validated Binder snapshot, not a binding failure.
        trusted && metadata != null && (
            connectionState.status == ExtensionConnectionStatus.DISCONNECTED ||
                connectionState.status == ExtensionConnectionStatus.AUTHORIZATION_EXPIRED ||
                connected && connectionState.accountLabel != connection
            )

    suspend fun status(targetId: String): String? = mutex.withLock {
        val connection = enabledConnection() ?: return@withLock null
        val data = call(connection, "_subscription", targetId = targetId)
        (data?.get("state") as? JsonPrimitive)?.content?.takeIf { enabledConnection() == connection }
    }

    private suspend fun call(
        connection: String, action: String, sent: Long? = null, targetId: String? = null,
        scope: ExtensionToolScope = ExtensionToolScope.FOREGROUND_MAIN,
        onRevoked: () -> Unit = {},
    ): JsonObject? {
        val snapshot = client.snapshot()
        if (snapshot.revoked(connection)) { onRevoked(); return null }
        val tool = client.agentTool(snapshot.definition(connection, "workbuddy_chat") ?: return null, scope)
        val result = tool.execute(buildJsonObject {
            put("action", action)
            put("_connection", connection)
            if (sent != null) put("sent", sent)
            if (targetId != null) put("target_id", targetId)
        }, ToolExecutionContext(LocalDate.now(), MochiSurface.Conversation))
        if (result.code == "PERMISSION_DENIED" && client.snapshot().revoked(connection)) onRevoked()
        return result.data as? JsonObject
    }

    suspend fun runForegroundChecks() = generation.collectLatest {
        while (refresh(ExtensionToolScope.FOREGROUND_MAIN)) delay(30_000)
    }

    suspend fun refresh(scope: ExtensionToolScope): Boolean = mutex.withLock {
        val version = generation.value
        try {
            val connection = enabledConnection() ?: return@withLock false
            var revoked = false
            val data = call(connection, "_check", scope = scope, onRevoked = { revoked = true })
            if (version != generation.value || enabledConnection() != connection) return@withLock false
            if (revoked) {
                current.value = null
                scheduleCheck(false)
                return@withLock false
            }
            val sent = (data?.get("sent") as? JsonPrimitive)?.longOrNull ?: return@withLock true
            val reply = (data["reply"] as? JsonPrimitive)?.content.orEmpty()
            current.value = if (sent > 0) WorkBuddyUpdate(connection, sent, reply) else null
            sent > 0 && reply.isEmpty()
        } catch (e: CancellationException) { throw e
        } catch (_: Exception) {
            true // Retry a transient disconnect without claiming completion.
        }
    }

    suspend fun acknowledge(versions: List<UpdateVersion>) = mutex.withLock {
        val update = current.value ?: return@withLock
        if (update.version in versions && update.connection == enabledConnection() &&
            call(update.connection, "_ack", update.updatedAt) != null) {
            current.compareAndSet(update, null)
        }
    }
}
