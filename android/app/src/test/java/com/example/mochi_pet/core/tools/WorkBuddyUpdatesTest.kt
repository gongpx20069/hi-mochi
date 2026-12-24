package com.example.mochi_pet.core.tools

import com.example.mochi_extension.ExtensionConnectionState
import com.example.mochi_extension.ExtensionConnectionStatus
import com.example.mochi_extension.ExtensionMetadata
import com.example.mochi_extension.ExtensionToolDefinition
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.extensions.MochiExtensionClient
import com.example.mochi_pet.core.extensions.MochiExtensionSnapshot
import com.example.mochi_pet.core.extensions.TrustedExtension
import com.example.mochi_pet.core.extensions.UnavailableExtensionClient
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WorkBuddyUpdatesTest {
    private class Fixture {
        var connection = "grant"
        var snapshot = MochiExtensionSnapshot(
            installed = true, trusted = true, identity = TrustedExtension.WORKBUDDY,
            metadata = ExtensionMetadata(1, 1, "workbuddy", "WorkBuddy", "fixture", "service", "setup", "1", 1, emptyList()),
            connectionState = ExtensionConnectionState(ExtensionConnectionStatus.CONNECTED, null, connection, 0, 0),
            tools = listOf(ExtensionToolDefinition("workbuddy_chat", "", "{}", "read", true)),
        )
        var snapshotGate: CompletableDeferred<Unit>? = null
        var snapshots = 0
        var calls = 0
        var expireOnCheck = false
        var failure: ToolErrorCode? = null
        var reply = ""
        val scheduled = mutableListOf<Boolean>()
        private val client = object : MochiExtensionClient by UnavailableExtensionClient {
            override suspend fun snapshot(): MochiExtensionSnapshot {
                snapshots++
                snapshotGate?.await()
                return snapshot
            }
            override fun agentTool(definition: ExtensionToolDefinition, scope: ExtensionToolScope) = object : AgentTool {
                override val name = definition.name
                override val schema = buildJsonObject {}
                override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
                    calls++
                    if (expireOnCheck) {
                        snapshot = snapshot.copy(
                            connectionState = ExtensionConnectionState(ExtensionConnectionStatus.DISCONNECTED, null, null, 0, 0),
                            tools = emptyList(),
                        )
                        return ToolResultEnvelope.error(ToolErrorCode.PERMISSION_DENIED, "Authorization expired.")
                    }
                    failure?.let { return ToolResultEnvelope.error(it, "Temporary failure.") }
                    return ToolResultEnvelope.success(buildJsonObject { put("sent", 123); put("reply", reply) })
                }
            }
        }
        val updates = WorkBuddyUpdates(client, { scheduled += it }, { connection })
    }

    @Test fun `authorization expiry during a check clears waiting and stops foreground and background checks`() = runTest {
        val fixture = Fixture()
        backgroundScope.launch { fixture.updates.runForegroundChecks() }
        runCurrent()
        assertEquals("waiting", fixture.updates.current.value?.state)
        fixture.expireOnCheck = true
        advanceTimeBy(30_000)
        runCurrent()
        assertNull(fixture.updates.current.value)
        assertEquals(listOf(false), fixture.scheduled)
        val snapshots = fixture.snapshots
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(snapshots, fixture.snapshots)
        assertFalse(fixture.updates.refresh(ExtensionToolScope.SCHEDULED))
        assertEquals(2, fixture.calls)
    }

    @Test fun `confirmed disconnect or changed revision stops the old receipt before calling its tool`() = runTest {
        for (status in listOf(ExtensionConnectionStatus.DISCONNECTED, ExtensionConnectionStatus.CONNECTED)) {
            val fixture = Fixture()
            assertTrue(fixture.updates.refresh(ExtensionToolScope.FOREGROUND_MAIN))
            fixture.snapshot = fixture.snapshot.copy(
                connectionState = ExtensionConnectionState(status, null, "new-grant", 0, 0))
            assertFalse(fixture.updates.refresh(ExtensionToolScope.FOREGROUND_MAIN))
            assertNull(fixture.updates.current.value)
            assertEquals(listOf(false), fixture.scheduled)
            assertEquals(1, fixture.calls)
        }
    }

    @Test fun `temporary binding and tool failures preserve waiting and resume polling`() = runTest {
        val fixture = Fixture()
        backgroundScope.launch { fixture.updates.runForegroundChecks() }
        runCurrent()
        val connected = fixture.snapshot
        fixture.snapshot = MochiExtensionSnapshot(
            installed = true, trusted = true, identity = TrustedExtension.WORKBUDDY, detail = "Binding timed out.")
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals("waiting", fixture.updates.current.value?.state)
        assertTrue(fixture.scheduled.isEmpty())
        assertEquals(1, fixture.calls)
        fixture.snapshot = connected
        for (failure in listOf(ToolErrorCode.PROVIDER_ERROR, ToolErrorCode.PERMISSION_DENIED)) {
            fixture.failure = failure
            advanceTimeBy(30_000)
            runCurrent()
            assertEquals("waiting", fixture.updates.current.value?.state)
            assertTrue(fixture.scheduled.isEmpty())
        }
        fixture.failure = null
        fixture.reply = "Reply received"
        advanceTimeBy(30_000)
        runCurrent()
        assertEquals("message", fixture.updates.current.value?.state)
        assertEquals(fixture.reply, fixture.updates.current.value?.result)
        assertEquals(4, fixture.calls)
        val snapshots = fixture.snapshots
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(snapshots, fixture.snapshots)
    }

    @Test fun `a stale refresh cannot cancel checks for a newly enabled connection`() = runTest {
        val fixture = Fixture()
        assertTrue(fixture.updates.refresh(ExtensionToolScope.FOREGROUND_MAIN))
        val gate = CompletableDeferred<Unit>()
        fixture.snapshotGate = gate
        val old = async { fixture.updates.refresh(ExtensionToolScope.SCHEDULED) }
        runCurrent()
        fixture.connection = "new-grant"
        fixture.snapshot = fixture.snapshot.copy(
            connectionState = fixture.snapshot.connectionState.copy(accountLabel = fixture.connection))
        fixture.updates.changed(true)
        gate.complete(Unit)
        assertFalse(old.await())
        assertEquals(listOf(true), fixture.scheduled)
        assertTrue(fixture.updates.refresh(ExtensionToolScope.FOREGROUND_MAIN))
        assertEquals(fixture.connection, fixture.updates.current.value?.connection)
    }
}
