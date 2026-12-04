package com.example.mochi_pet.core.tools

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage
import com.example.mochi_pet.core.mcp.*
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import com.example.mochi_pet.core.skills.readiness
import com.example.mochi_pet.core.skills.resolveTools
import java.io.File
import java.time.LocalDate
import java.util.Base64
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DingTalkToolCatalogTest {
    private val directory = createTempDirectory("mochi-dingtalk-").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = PreferenceDataStoreFactory.create(scope = scope) { File(directory, "tools.preferences_pb") }
    private val mcp = FakeMcp()
    private val repo = DataStoreToolCatalogRepository(store, FixtureCipher, mcp)
    private val docs = DingTalkService.DOCUMENTS
    private val chat = DingTalkService.CHAT
    private val context = ToolExecutionContext(LocalDate.of(2026, 12, 4), MochiSurface.Conversation)
    private val url = "$DINGTALK_MCP_ORIGIN/mserver/fixture-docs?key=synthetic-credential"

    @After fun close() {
        scope.cancel()
        directory.deleteRecursively()
    }

    @Test fun `document selection encrypts complete URL and excludes chat sharing and destructive defaults`() = runBlocking {
        mcp.names = DINGTALK_DOCUMENT_TOOLS + "send_message" + "create_file"
        val summary = repo.configureDingTalk(docs, url)
        val server = summary.servers.single { it.id == docs.id }
        assertTrue(server.connected && server.enabled)
        assertEquals(DINGTALK_DOCUMENT_TOOLS, server.tools.map { it.remoteName }.toSet())
        assertFalse(server.tools.single { it.remoteName == "delete_document_block" }.enabled)
        assertTrue(server.tools.filterNot { it.remoteName == "delete_document_block" }.all { it.enabled })
        assertEquals(DINGTALK_MCP_ORIGIN, server.endpoint)
        assertFalse(summary.toString().contains("synthetic-credential"))
        val raw = store.data.first()[stringPreferencesKey("tools.catalog")].orEmpty()
        assertFalse(raw.contains("synthetic-credential"))
        assertFalse(raw.contains("/mserver/fixture-docs"))
        val reopened = DataStoreToolCatalogRepository(store, FixtureCipher, mcp)
        assertTrue(reopened.loadSummary().servers.single { it.id == docs.id }.connected)
        assertEquals(DINGTALK_READ_ONLY_TOOLS.map { mcpToolAlias(docs.id, it) }.toSet(),
            reopened.loadEnabledReadOnlyMcpTools().map { it.name }.toSet())
        assertEquals("ok", reopened.loadEnabledMcpTools().first().execute(buildJsonObject {}, context).status)
        assertEquals(url, mcp.lastRuntime!!.endpoint)
        assertNull(mcp.lastRuntime!!.authorizationHeader)
        assertEquals(SharedToolProviders(), repo.exportSharedTools(ToolShareSelection()))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repo.exportSharedTools(ToolShareSelection(manualMcpServerIds = setOf(docs.id))) }
        }
        Unit
    }

    @Test fun `chat tools are explicitly selected independent and never treated as read only by annotation`() = runBlocking {
        repo.configureDingTalk(docs, url)
        mcp.names = setOf("fixture_list_chats", "fixture_send_message")
        val summary = repo.configureDingTalk(chat, url.replace("fixture-docs", "fixture-chat"))
        val chatServer = summary.servers.single { it.id == chat.id }
        assertTrue(chatServer.connected)
        assertTrue(chatServer.tools.none { it.enabled })
        repo.setMcpToolEnabled(chat.id, "fixture_send_message", true)
        val names = repo.loadEnabledMcpTools().map { it.name }
        assertTrue(names.contains(mcpToolAlias(chat.id, "fixture_send_message")))
        assertFalse(names.contains(mcpToolAlias(chat.id, "fixture_list_chats")))
        assertTrue(repo.loadEnabledReadOnlyMcpTools().none { it.name.startsWith(chat.toolPrefix) })
        repo.disconnectDingTalk(chat)
        assertTrue(repo.loadSummary().servers.single { it.id == docs.id }.connected)
        assertFalse(repo.loadSummary().servers.single { it.id == chat.id }.connected)
    }

    @Test fun `captured tools cannot execute after switches reconnect or disconnect`() = runBlocking {
        repo.configureDingTalk(docs, url)
        val tool = repo.loadEnabledMcpTools().single()
        repo.setMcpToolEnabled(docs.id, "search_documents", false)
        repo.setMcpToolEnabled(docs.id, "search_documents", true)
        assertEquals("PERMISSION_DENIED", tool.execute(buildJsonObject {}, context).code)
        val second = repo.loadEnabledMcpTools().single()
        repo.setServerEnabled(docs.id, false)
        repo.setServerEnabled(docs.id, true)
        assertEquals("PERMISSION_DENIED", second.execute(buildJsonObject {}, context).code)
        val third = repo.loadEnabledMcpTools().single()
        repo.configureDingTalk(docs, url.replace("synthetic-credential", "new-synthetic-credential"))
        assertEquals("PERMISSION_DENIED", third.execute(buildJsonObject {}, context).code)
        val fresh = repo.loadEnabledMcpTools().single()
        assertEquals("ok", fresh.execute(buildJsonObject {}, context).status)
        repo.disconnectDingTalk(docs)
        assertEquals("PERMISSION_DENIED", fresh.execute(buildJsonObject {}, context).code)
        assertEquals(1, mcp.calls)
    }

    @Test fun `late discovery and cancellation cannot restore disconnected credentials`() = runBlocking {
        mcp.release = CompletableDeferred()
        val pending = async { runCatching { repo.configureDingTalk(docs, url) } }
        withTimeout(5_000) { mcp.started.await() }
        repo.disconnectDingTalk(docs)
        mcp.release!!.complete(Unit)
        assertTrue(pending.await().exceptionOrNull() is IllegalStateException)
        assertFalse(repo.loadSummary().servers.single { it.id == docs.id }.connected)
        mcp.started = CompletableDeferred()
        mcp.release = CompletableDeferred()
        val cancelled = async { repo.configureDingTalk(docs, url) }
        withTimeout(5_000) { mcp.started.await() }
        cancelled.cancelAndJoin()
        assertFalse(repo.loadSummary().servers.single { it.id == docs.id }.connected)
    }

    @Test fun `unsupported documents and invalid URLs fail explicitly without exposing credential`() = runBlocking {
        for (invalid in listOf(
            url.replace("https:", "http:"), url.replace("mcp-gw.dingtalk.com", "example.com"),
            "$url&key=other", "$url#fragment", url.replace("?key=", "?token="),
            "$url&redirect=https://example.com", url.replace("/fixture-docs", "/../fixture-docs"),
        )) {
            val error = runCatching { repo.configureDingTalk(docs, invalid) }.exceptionOrNull()
            assertNotNull(error)
            assertFalse(error!!.message.orEmpty().contains("synthetic-credential"))
        }
        assertEquals(0, mcp.discoveries)
        mcp.names = setOf("send_message")
        val error = runCatching { repo.configureDingTalk(docs, url) }.exceptionOrNull()
        assertEquals(DINGTALK_DOCUMENTS_UNAVAILABLE, error!!.message)
        assertFalse(repo.loadSummary().servers.single { it.id == docs.id }.connected)
    }

    @Test fun `DingTalk Skills are opt in and scoped only to their own enabled provider`() {
        val documentSkill = AgentResources.catalog.builtInSkills.single { it.id == "builtin:dingtalk-docs-knowledge" }
        val chatSkill = AgentResources.catalog.builtInSkills.single { it.id == "builtin:dingtalk-chat" }
        assertFalse(documentSkill.enabled)
        assertFalse(chatSkill.enabled)
        val documentTool = mcpToolAlias(docs.id, "search_documents")
        val chatTool = mcpToolAlias(chat.id, "fixture_send_message")
        assertTrue(documentSkill.readiness(setOf(documentTool)).isReady)
        assertFalse(chatSkill.readiness(setOf(documentTool)).isReady)
        assertEquals(setOf(chatTool), chatSkill.resolveTools(setOf(documentTool, chatTool)).toolNames)
        assertFalse(chatSkill.readiness(emptySet()).isReady)
    }

    @Test fun `manual connection and sharing reject gateway credentials before network or persistence`() = runBlocking {
        for (endpoint in listOf(url, url.replace(".com/", ".com:80/"))) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repo.addManualServer(ManualMcpServerInput("Fixture", endpoint, null)) }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { repo.prepareSharedTools(SharedToolProviders(manualMcpServers = listOf(
                    SharedManualMcpServer("Fixture", endpoint, enabledToolNames = emptySet()),
                ))) }
            }
        }
        assertEquals(0, mcp.discoveries)
        assertFalse(store.data.first()[stringPreferencesKey("tools.catalog")].orEmpty().contains("synthetic-credential"))
    }

    @Test fun `bundled document summaries translate non-English discovery without changing schemas`() = runBlocking {
        mcp.description = "搜索可访问的文档"
        repo.configureDingTalk(docs, url)
        val tool = repo.loadEnabledMcpTools().single()
        ToolSchemaLanguage.requireEnglish(tool.schema)
        assertEquals(mcpToolSchema(tool.name, McpRemoteTool("search_documents",
            AgentResources.catalog.dingTalkDocumentDescriptions.getValue("search_documents"))), tool.schema)
        mcp.description = "Official English description with current constraints"
        repo.configureDingTalk(docs, url)
        assertEquals(mcp.description, repo.loadSummary().servers.single { it.id == docs.id }.tools.single().description)
    }

    private class FakeMcp : McpStreamableHttpClient() {
        var names = setOf("search_documents")
        var description = "Fixture tool"
        var discoveries = 0
        var calls = 0
        var lastRuntime: McpServerRuntime? = null
        var started = CompletableDeferred<Unit>()
        var release: CompletableDeferred<Unit>? = null
        override suspend fun listTools(server: McpServerRuntime): List<McpRemoteTool> {
            discoveries++
            started.complete(Unit)
            release?.await()
            return names.map { McpRemoteTool(it, description, readOnlyHint = true) }
        }
        override suspend fun callTool(server: McpServerRuntime, toolName: String, arguments: JsonObject): JsonObject {
            calls++
            lastRuntime = server
            return buildJsonObject {}
        }
    }

    private object FixtureCipher : ApiKeyCipher {
        override fun encrypt(plaintext: String) =
            EncryptedSecret(Base64.getEncoder().encodeToString(plaintext.toByteArray()), "fixture")
        override fun decrypt(secret: EncryptedSecret) = String(Base64.getDecoder().decode(secret.ciphertext))
    }
}
