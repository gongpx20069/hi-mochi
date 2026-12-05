package com.example.mochi_pet.core.tools

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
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
    private val oauth = FakeOAuth()
    private var now = 1_000L
    private val repo = DataStoreToolCatalogRepository(store, FixtureCipher, mcp,
        nowMillis = { now }, dingTalkOAuthClient = oauth)
    private val docs = DingTalkService.DOCUMENTS
    private val chat = DingTalkService.CHAT
    private val context = ToolExecutionContext(LocalDate.of(2026, 12, 4), MochiSurface.Conversation)
    private val url = "$DINGTALK_MCP_ORIGIN/mserver/fixture-docs?key=synthetic-credential"

    @After fun close() {
        scope.cancel()
        directory.deleteRecursively()
    }

    @Test fun `one connection encrypts shared OAuth tokens and excludes sharing and destructive defaults`() = runBlocking {
        mcp.names = DINGTALK_DOCUMENT_TOOLS.map { docs.toolPrefix + it }.toSet() +
            DINGTALK_CHAT_TOOLS.map { chat.toolPrefix + it } + "dingtalk_docs_create_file"
        val summary = repo.connectDingTalk {}
        val server = summary.servers.single { it.id == DINGTALK_SERVER_ID }
        assertTrue(server.connected && server.enabled)
        assertEquals(DINGTALK_DOCUMENT_TOOLS.map { docs.toolPrefix + it }.toSet(),
            server.tools.filter { it.remoteName.startsWith(docs.toolPrefix) }.map { it.remoteName }.toSet())
        assertFalse(server.tools.single { it.remoteName == "dingtalk_docs_delete_document_block" }.enabled)
        assertTrue(server.tools.filter { it.remoteName.startsWith(chat.toolPrefix) }.none { it.enabled })
        assertEquals(DINGTALK_MCP_ORIGIN, server.endpoint)
        assertFalse(summary.toString().contains("synthetic-access"))
        val raw = store.data.first()[stringPreferencesKey("tools.catalog")].orEmpty()
        assertFalse(raw.contains("synthetic-access"))
        assertFalse(raw.contains("synthetic-refresh"))
        val reopened = DataStoreToolCatalogRepository(store, FixtureCipher, mcp, nowMillis = { now }, dingTalkOAuthClient = oauth)
        assertTrue(reopened.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
        assertEquals(DINGTALK_READ_ONLY_TOOLS.map { docs.toolPrefix + it }.toSet(),
            reopened.loadEnabledReadOnlyMcpTools().map { it.name }.toSet())
        assertEquals("ok", reopened.loadEnabledMcpTools().first().execute(buildJsonObject {}, context).status)
        assertEquals(DINGTALK_MCP_ORIGIN, mcp.lastRuntime!!.endpoint)
        assertEquals("Bearer synthetic-access", mcp.lastRuntime!!.authorizationHeader)
        assertEquals(SharedToolProviders(), repo.exportSharedTools(ToolShareSelection()))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repo.exportSharedTools(ToolShareSelection(manualMcpServerIds = setOf(DINGTALK_SERVER_ID))) }
        }
        Unit
    }

    @Test fun `chat switches are independent and never treated as read only by annotation`() = runBlocking {
        val summary = repo.connectDingTalk {}
        val chatServer = summary.servers.single { it.id == DINGTALK_SERVER_ID }
        assertTrue(chatServer.connected)
        assertTrue(chatServer.tools.filter { it.remoteName.startsWith(chat.toolPrefix) }.none { it.enabled })
        repo.setMcpToolEnabled(DINGTALK_SERVER_ID, "dingtalk_chat_send_personal_message", true)
        val names = repo.loadEnabledMcpTools().map { it.name }
        assertTrue(names.contains("dingtalk_chat_send_personal_message"))
        assertFalse(names.contains("dingtalk_chat_list_top_conversations"))
        assertTrue(repo.loadEnabledReadOnlyMcpTools().none { it.name.startsWith(chat.toolPrefix) })
        repo.disconnectDingTalk()
        assertFalse(repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
    }

    @Test fun `captured tools cannot execute after switches reconnect or disconnect`() = runBlocking {
        repo.connectDingTalk {}
        val tool = repo.loadEnabledMcpTools().single()
        repo.setMcpToolEnabled(DINGTALK_SERVER_ID, "dingtalk_docs_search_documents", false)
        repo.setMcpToolEnabled(DINGTALK_SERVER_ID, "dingtalk_docs_search_documents", true)
        assertEquals("PERMISSION_DENIED", tool.execute(buildJsonObject {}, context).code)
        val second = repo.loadEnabledMcpTools().single()
        repo.setServerEnabled(DINGTALK_SERVER_ID, false)
        repo.setServerEnabled(DINGTALK_SERVER_ID, true)
        assertEquals("PERMISSION_DENIED", second.execute(buildJsonObject {}, context).code)
        val third = repo.loadEnabledMcpTools().single()
        repo.connectDingTalk {}
        assertEquals("PERMISSION_DENIED", third.execute(buildJsonObject {}, context).code)
        val fresh = repo.loadEnabledMcpTools().single()
        assertEquals("ok", fresh.execute(buildJsonObject {}, context).status)
        repo.disconnectDingTalk()
        assertEquals("PERMISSION_DENIED", fresh.execute(buildJsonObject {}, context).code)
        assertEquals(1, mcp.calls)
    }

    @Test fun `reconnect preserves tool choices and applies defaults only to new tools`() = runBlocking {
        mcp.names = mcp.names + "dingtalk_docs_update_document"
        repo.connectDingTalk {}
        repo.setMcpToolEnabled(DINGTALK_SERVER_ID, "dingtalk_docs_update_document", false)
        repo.setMcpToolEnabled(DINGTALK_SERVER_ID, "dingtalk_chat_send_personal_message", true)
        mcp.names = mcp.names + "dingtalk_docs_create_document" + "dingtalk_docs_delete_document_block"
        val tools = repo.connectDingTalk {}.servers.single { it.id == DINGTALK_SERVER_ID }
            .tools.associateBy { it.remoteName }
        assertFalse(tools.getValue("dingtalk_docs_update_document").enabled)
        assertTrue(tools.getValue("dingtalk_chat_send_personal_message").enabled)
        assertFalse(tools.getValue("dingtalk_chat_list_top_conversations").enabled)
        assertTrue(tools.getValue("dingtalk_docs_create_document").enabled)
        assertFalse(tools.getValue("dingtalk_docs_delete_document_block").enabled)
    }

    @Test fun `late discovery and cancellation cannot restore disconnected credentials`() = runBlocking {
        mcp.release = CompletableDeferred()
        val pending = async { runCatching { repo.connectDingTalk {} } }
        withTimeout(5_000) { mcp.started.await() }
        repo.disconnectDingTalk()
        mcp.release!!.complete(Unit)
        assertTrue(pending.await().exceptionOrNull() is IllegalStateException)
        assertFalse(repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
        mcp.started = CompletableDeferred()
        mcp.release = CompletableDeferred()
        val cancelled = async { repo.connectDingTalk {} }
        withTimeout(5_000) { mcp.started.await() }
        cancelled.cancelAndJoin()
        assertFalse(repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
    }

    @Test fun `missing document capability fails explicitly without saving OAuth credentials`() = runBlocking {
        mcp.names = setOf("dingtalk_chat_send_personal_message")
        val error = runCatching { repo.connectDingTalk {} }.exceptionOrNull()
        assertEquals(DINGTALK_DOCUMENTS_UNAVAILABLE, error!!.message)
        assertFalse(repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
        assertFalse(store.data.first()[stringPreferencesKey("tools.catalog")].orEmpty().contains("synthetic-access"))
    }

    @Test fun `DingTalk Skills are opt in and scoped only to their own enabled provider`() {
        val documentSkill = AgentResources.catalog.builtInSkills.single { it.id == "builtin:dingtalk-docs-knowledge" }
        val chatSkill = AgentResources.catalog.builtInSkills.single { it.id == "builtin:dingtalk-chat" }
        assertFalse(documentSkill.enabled)
        assertFalse(chatSkill.enabled)
        val documentTool = "dingtalk_docs_search_documents"
        val chatTool = "dingtalk_chat_send_personal_message"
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
        repo.connectDingTalk {}
        val tool = repo.loadEnabledMcpTools().single()
        ToolSchemaLanguage.requireEnglish(tool.schema)
        assertEquals(mcpToolSchema(tool.name, McpRemoteTool("search_documents",
            AgentResources.catalog.dingTalkDocumentDescriptions.getValue("search_documents"))), tool.schema)
        mcp.description = "Official English description with current constraints"
        repo.connectDingTalk {}
        assertEquals(mcp.description, repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.tools.first().description)
    }

    @Test fun `document and chat execution share one serialized token refresh`() = runBlocking {
        repo.connectDingTalk {}
        repo.setMcpToolEnabled(DINGTALK_SERVER_ID, "dingtalk_chat_list_top_conversations", true)
        now = 4_000_000L
        val results = repo.loadEnabledMcpTools().map { tool -> async { tool.execute(buildJsonObject {}, context) } }.awaitAll()
        assertTrue(results.all { it.status == "ok" })
        assertEquals(1, oauth.refreshes)
        assertEquals(1, oauth.accessChecks)
        assertEquals("Bearer synthetic-refreshed-access", mcp.lastRuntime!!.authorizationHeader)
    }

    @Test fun `rotated credentials survive failed checks and reopening without permitting unchecked calls`() = runBlocking {
        repo.connectDingTalk {}
        now = 4_000_000L
        oauth.accessError = DINGTALK_SERVICE_UNAVAILABLE
        assertEquals("PERMISSION_DENIED", repo.loadEnabledMcpTools().single().execute(buildJsonObject {}, context).code)
        assertEquals(0, mcp.calls)
        val reopened = DataStoreToolCatalogRepository(store, FixtureCipher, mcp, nowMillis = { now }, dingTalkOAuthClient = oauth)
        val tool = reopened.loadEnabledMcpTools().single()
        oauth.accessError = DINGTALK_ORG_ACCESS
        assertEquals("PERMISSION_DENIED", tool.execute(buildJsonObject {}, context).code)
        assertEquals(0, mcp.calls)
        oauth.accessError = null
        assertEquals("ok", tool.execute(buildJsonObject {}, context).status)
        assertEquals(1, oauth.refreshes)
        assertEquals(3, oauth.accessChecks)
        assertEquals(listOf("synthetic-refreshed-access"), oauth.checkedTokens.distinct())
        assertEquals("Bearer synthetic-refreshed-access", mcp.lastRuntime!!.authorizationHeader)
        assertEquals("ok", tool.execute(buildJsonObject {}, context).status)
        assertEquals(3, oauth.accessChecks)
        now += 4_000_000L
        assertEquals("ok", tool.execute(buildJsonObject {}, context).status)
        assertEquals(listOf("synthetic-refresh", "synthetic-refreshed-token"), oauth.refreshTokens)
    }

    @Test fun `cancelled access check remains pending and resumes without another token exchange`() = runBlocking {
        repo.connectDingTalk {}
        now = 4_000_000L
        oauth.accessRelease = CompletableDeferred()
        val tool = repo.loadEnabledMcpTools().single()
        val pending = async { tool.execute(buildJsonObject {}, context) }
        withTimeout(5_000) { oauth.accessStarted.await() }
        pending.cancelAndJoin()
        assertEquals(0, mcp.calls)
        oauth.accessRelease!!.complete(Unit)
        assertEquals("ok", tool.execute(buildJsonObject {}, context).status)
        assertEquals(1, oauth.refreshes)
        assertEquals(2, oauth.accessChecks)
    }

    @Test fun `late access check cannot restore or execute a disconnected connection`() = runBlocking {
        repo.connectDingTalk {}
        now = 4_000_000L
        oauth.accessRelease = CompletableDeferred()
        val tool = repo.loadEnabledMcpTools().single()
        val pending = async { tool.execute(buildJsonObject {}, context) }
        withTimeout(5_000) { oauth.accessStarted.await() }
        repo.disconnectDingTalk()
        oauth.accessRelease!!.complete(Unit)
        assertEquals("PERMISSION_DENIED", pending.await().code)
        assertEquals(0, mcp.calls)
        assertFalse(repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
    }

    @Test fun `disconnect during refresh cannot restore or execute the old connection`() = runBlocking {
        repo.connectDingTalk {}
        now = 4_000_000L
        oauth.release = CompletableDeferred()
        val tool = repo.loadEnabledMcpTools().single()
        val pending = async { tool.execute(buildJsonObject {}, context) }
        withTimeout(5_000) { oauth.started.await() }
        repo.disconnectDingTalk()
        oauth.release!!.complete(Unit)
        assertEquals("PERMISSION_DENIED", pending.await().code)
        assertEquals(0, mcp.calls)
        assertFalse(repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
    }

    @Test fun `legacy credentials remain inactive until successful replacement and survive failed discovery`() = runBlocking {
        val encoded = FixtureCipher.encrypt(url).ciphertext
        val key = stringPreferencesKey("tools.catalog")
        store.edit {
            it[key] = """{"servers":[{"id":"dingtalk-docs","name":"Legacy","endpoint":"$DINGTALK_MCP_ORIGIN","builtIn":true,"enabled":true,"authMode":"TOKEN","credentialUrl":{"ciphertext":"$encoded","iv":"fixture"},"tools":[{"definition":{"name":"search_documents","description":"Fixture"},"enabled":true}]}]}"""
        }
        assertTrue(repo.loadSummary().servers.none { it.id == docs.id || it.id == chat.id })
        assertTrue(repo.loadEnabledMcpTools().isEmpty())
        val names = mcp.names
        mcp.names = setOf("dingtalk_chat_send_personal_message")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.connectDingTalk {} } }
        assertTrue(store.data.first()[key]!!.contains(encoded))
        mcp.names = names
        repo.connectDingTalk {}
        assertFalse(store.data.first()[key]!!.contains(encoded))
        assertTrue(repo.loadSummary().servers.single { it.id == DINGTALK_SERVER_ID }.connected)
    }

    private class FakeOAuth : DingTalkOAuthClient() {
        var refreshes = 0
        val refreshTokens = mutableListOf<String>()
        var accessChecks = 0
        val checkedTokens = mutableListOf<String>()
        var accessError: String? = null
        val accessStarted = CompletableDeferred<Unit>()
        var accessRelease: CompletableDeferred<Unit>? = null
        var started = CompletableDeferred<Unit>()
        var release: CompletableDeferred<Unit>? = null
        override suspend fun authorize(openAuthorization: suspend (String) -> Unit): DingTalkTokens =
            DingTalkTokens("fixture-client", "synthetic-access", "synthetic-refresh", 3600, "fixture-subject")
        override suspend fun refresh(clientId: String, refreshToken: String, identity: String?): DingTalkTokens {
            refreshes++
            refreshTokens.add(refreshToken)
            started.complete(Unit)
            release?.await()
            return DingTalkTokens(clientId, "synthetic-refreshed-access", "synthetic-refreshed-token", 3600, identity)
        }
        override suspend fun checkAccess(token: String) {
            accessChecks++
            checkedTokens.add(token)
            accessStarted.complete(Unit)
            accessRelease?.await()
            accessError?.let { throw McpAuthenticationException(it) }
        }
    }

    private class FakeMcp : McpStreamableHttpClient() {
        var names = setOf("dingtalk_docs_search_documents") + DINGTALK_CHAT_TOOLS.map { "dingtalk_chat_$it" }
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
