package com.example.mochi_pet.core.tools

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_extension.ExtensionAttachmentDescriptor
import com.example.mochi_extension.ExtensionConnectionState
import com.example.mochi_extension.ExtensionConnectionStatus
import com.example.mochi_extension.ExtensionToolDefinition
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.extensions.ExtensionImageAttachment
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.extensions.MochiExtensionClient
import com.example.mochi_pet.core.extensions.MochiExtensionSnapshot
import com.example.mochi_pet.core.extensions.OpenedExtensionAttachment
import com.example.mochi_pet.core.extensions.TermuxRuntimeState
import com.example.mochi_pet.core.extensions.TrustedExtension
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.maps.AmapCredentials
import com.example.mochi_pet.core.mcp.McpRemoteTool
import com.example.mochi_pet.core.mcp.McpException
import com.example.mochi_pet.core.mcp.McpServerRuntime
import com.example.mochi_pet.core.mcp.NOTION_SERVER_ID
import com.example.mochi_pet.core.mcp.McpStreamableHttpClient
import com.example.mochi_pet.core.mcp.TENCENT_DOCS_SERVER_ID
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.io.File
import java.time.LocalDate
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ToolCatalogTest {
    // The fake MCP client performs no HTTP; this literal keeps URL validation DNS-free.
    private val manualEndpoint = "https://203.0.113.1/mcp"

    @Test fun `card presentation has no user setting or catalog availability`() = runBlocking {
        assertTrue(repository.loadSummary().builtInTools.none { it.name == "present_card" })
        assertFalse(repository.isToolAvailable("present_card"))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.setBuiltInEnabled("present_card", true) }
        }
        Unit
    }

    @Test fun `availability batches read one catalog and one extension snapshot without retaining permission`() = runBlocking {
        repository.configureAmap("synthetic-key", "")
        repository.configureTencentDocs("synthetic-token")
        var reads = 0
        var journal = true
        val countedStore = object : DataStore<Preferences> by dataStore {
            override val data = dataStore.data.onStart { reads++ }
        }
        val extension = RecordingExtensionClient(TrustedExtension.WEBDAV)
        val catalog = DataStoreToolCatalogRepository(
            countedStore, PlaintextCipher, client, webdavClient = extension, journalEnabled = { journal },
        )
        catalog.setWebdavEnabled(true)
        val names = setOf("app_read", "media_read", "recall_memory", "amap_weather",
            "tencent_docs_get_content", "webdav_list", "webdav_read", "invented")
        reads = 0
        extension.snapshotCalls = 0
        assertEquals(names - "invented", catalog.availableToolNames(names))
        assertEquals(1, reads)
        assertEquals(1, extension.snapshotCalls)
        repository.setAppControlEnabled(false)
        repository.setAmapEnabled(false)
        repository.setServerEnabled(TENCENT_DOCS_SERVER_ID, false)
        journal = false
        extension.connected = false
        reads = 0
        assertEquals(setOf("media_read"), catalog.availableToolNames(names))
        assertEquals(1, reads)
        reads = 0
        assertFalse(catalog.isToolAvailable("app_read"))
        assertEquals(1, reads)
        reads = 0
        val snapshots = extension.snapshotCalls
        assertEquals(emptySet<String>(), catalog.availableToolNames(emptySet()))
        assertEquals(0, reads)
        assertEquals(snapshots, extension.snapshotCalls)
    }

    @Test fun `changed external schemas prepare after persistence without translating UI metadata`() = runBlocking {
        val prepared = mutableListOf<JsonObject>()
        client.tools = listOf(McpRemoteTool("read_record", "读取记录"))
        val catalog = DataStoreToolCatalogRepository(
            dataStore, PlaintextCipher, client,
            prepareModelSchemas = {
                prepared += it
                withTimeout(2_000) {
                    dataStore.edit { prefs -> prefs[stringPreferencesKey("preparation.probe")] = "complete" }
                }
            },
        )
        val summary = catalog.addManualServer(ManualMcpServerInput("Fixture", manualEndpoint, null))
        val server = summary.servers.single { !it.builtIn }
        assertEquals(1, prepared.size)
        assertEquals("读取记录", prepared.single().getValue("function").jsonObject.getValue("description").jsonPrimitive.content)
        catalog.setServerEnabled(server.id, false)
        assertEquals(1, prepared.size)
        assertEquals("读取记录", catalog.loadSummary().servers.single { it.id == server.id }.tools.single().description)
    }

    @Test fun `disclosure availability follows live group and connection switches`() = runBlocking {
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertTrue(catalog.isToolAvailable("app_read"))
        catalog.setAppControlEnabled(false)
        assertFalse(catalog.isToolAvailable("app_read"))
        assertTrue(catalog.isToolAvailable("media_read"))
        catalog.setMediaEnabled(false)
        assertFalse(catalog.isToolAvailable("media_read"))
        assertFalse(catalog.isToolAvailable("amap_search_poi"))
        catalog.configureAmap("synthetic-key", "")
        assertTrue(catalog.isToolAvailable("amap_search_poi"))
        catalog.setAmapEnabled(false)
        assertFalse(catalog.isToolAvailable("amap_search_poi"))
        assertFalse(catalog.isToolAvailable("invented_tool"))
    }

    @Test fun `native file and camera tools default on and retain explicit disablement across reload`() = runBlocking {
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        val names = com.example.mochi_pet.core.files.FILE_TOOL_NAMES + "camera_capture"
        for (name in names) assertTrue(catalog.isToolAvailable(name))
        catalog.setBuiltInEnabled("write_file", false)
        catalog.setBuiltInEnabled("deliver_file", false)
        catalog.setBuiltInEnabled("camera_capture", false)
        val restored = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertFalse(restored.isToolAvailable("write_file"))
        assertFalse(restored.isToolAvailable("deliver_file"))
        assertFalse(restored.isToolAvailable("camera_capture"))
        for (name in names - setOf("write_file", "deliver_file", "camera_capture")) {
            assertTrue(restored.isToolAvailable(name))
        }
    }

    @Test fun `memory recall has no independent catalog switch`() = runBlocking {
        var enabled = false
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client, journalEnabled = { enabled })
        assertFalse(catalog.isBuiltInEnabled("recall_memory"))
        enabled = true
        assertTrue(catalog.isBuiltInEnabled("recall_memory"))
        assertTrue(catalog.loadSummary().builtInTools.single { it.name == "recall_memory" }.enabled)
        assertTrue(runCatching { catalog.setBuiltInEnabled("recall_memory", false) }.isFailure)
        enabled = false
        assertFalse(catalog.loadSummary().builtInTools.single { it.name == "recall_memory" }.enabled)
    }
    @Test fun `app selection preserves explicit empty and non music choices across reload`() = runBlocking {
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertNull(catalog.mediaAppPackages())
        catalog.setMediaAppPackages(setOf("fixture.reader"))
        val reloaded = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertEquals(setOf("fixture.reader"), reloaded.mediaAppPackages())
        catalog.setMediaAppPackages(emptySet())
        assertEquals(emptySet<String>(), reloaded.mediaAppPackages())
        assertEquals(emptySet<String>(), reloaded.loadSummary().appControl.appPackages)
    }

    @Test
    fun `media is a separate default enabled provider with persistent master and child switches`() = runBlocking {
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        val names = com.example.mochi_pet.core.media.MEDIA_TOOL_NAMES
        val initial = catalog.loadSummary()
        assertTrue(initial.media.enabled)
        assertEquals(names, initial.media.tools.map { it.name }.toSet())
        assertTrue(initial.media.tools.all { it.enabled })
        assertTrue(initial.builtInTools.none { it.name in names })
        assertTrue(initial.readyToolNames().containsAll(names))
        catalog.setBuiltInEnabled("media_control", false)
        catalog.setBuiltInEnabled("app_click", false)
        val disabled = catalog.setMediaEnabled(false)
        assertTrue(disabled.readyToolNames().none { it in names })
        names.forEach { assertFalse(catalog.isBuiltInEnabled(it)) }
        val restored = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertFalse(restored.loadSummary().media.enabled)
        restored.setMediaEnabled(true)
        assertFalse(restored.isBuiltInEnabled("media_control"))
        assertFalse(restored.isBuiltInEnabled("app_click"))
        assertTrue(restored.isBuiltInEnabled("media_play_from_search"))
        assertTrue(restored.isBuiltInEnabled("media_volume"))
        assertTrue(restored.isBuiltInEnabled("media_read"))
    }

    @Test fun `renaming follow up keeps an opted out browser watch disabled`() = runBlocking {
        dataStore.edit {
            it[stringPreferencesKey("tools.catalog")] = """{"builtInEnabled":{"browser_follow_up":false}}"""
        }
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertFalse(catalog.isBuiltInEnabled("follow_up"))
        catalog.setBuiltInEnabled("follow_up", true)
        assertTrue(DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client).isBuiltInEnabled("follow_up"))
    }

    @Test fun `app and media switches migrate once and remain independent`() = runBlocking {
        dataStore.edit {
            it[stringPreferencesKey("tools.catalog")] = """{"mediaEnabled":false,"mediaAppPackages":[],"builtInEnabled":{"app_ui":false,"media_open":false,"media_control":false}}"""
        }
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        val initial = catalog.loadSummary()
        assertFalse(initial.appControl.enabled)
        assertEquals(emptySet<String>(), initial.appControl.appPackages)
        assertTrue(initial.appControl.tools.none { it.enabled })
        catalog.setAppControlEnabled(true)
        catalog.setBuiltInEnabled("app_read", true)
        assertFalse(catalog.isBuiltInEnabled("media_read"))
        assertFalse(catalog.isBuiltInEnabled("app_navigate"))
        assertFalse(catalog.isBuiltInEnabled("app_click"))
        assertTrue(catalog.loadSummary().readyToolNames().contains("app_read"))
        catalog.setMediaEnabled(true)
        catalog.setAppControlEnabled(false)
        val restored = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertTrue(restored.isBuiltInEnabled("media_read"))
        assertFalse(restored.isBuiltInEnabled("media_control"))
        assertFalse(restored.isBuiltInEnabled("app_read"))
        assertFalse(restored.isBuiltInEnabled("app_ui"))
        assertFalse(restored.isBuiltInEnabled("media_open"))
        val names = com.example.mochi_pet.core.apps.APP_TOOL_NAMES
        assertEquals(names, restored.loadSummary().appControl.tools.map { it.name }.toSet())
        assertTrue(restored.loadSummary().builtInTools.none { it.name in names })
    }

    @Test fun `disabled legacy app launch does not enable new navigation`() = runBlocking {
        dataStore.edit {
            it[stringPreferencesKey("tools.catalog")] = """{"builtInEnabled":{"media_open":false}}"""
        }
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client)
        assertFalse(catalog.isBuiltInEnabled("app_navigate"))
        assertTrue(catalog.isBuiltInEnabled("app_click"))
        catalog.setMediaEnabled(false)
        assertTrue(catalog.isBuiltInEnabled("app_read"))
        assertTrue(catalog.loadSummary().appControl.enabled)
    }

    @Test
    fun `WebDAV Skill readiness requires trusted enabled extension and both read tools`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.WEBDAV)
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client, webdavClient = extension)
        val required = setOf("webdav_list", "webdav_read")
        assertFalse(catalog.loadSummary().skillReadiness(required).isReady)
        val enabled = catalog.setWebdavEnabled(true)
        assertEquals(required, enabled.readyToolNames().filter { it.startsWith("webdav_") }.toSet())
        assertTrue(enabled.skillReadiness(required).isReady)
        assertFalse(enabled.copy(webdav = enabled.webdav.copy(trusted = false)).skillReadiness(required).isReady)
        backgroundScopes.forEach { assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty()) }
        val old = catalog.loadEnabledExtensionTools().first()
        catalog.setWebdavEnabled(false)
        catalog.setWebdavEnabled(true)
        assertEquals("PERMISSION_DENIED", old.execute(JsonObject(emptyMap()), termuxContext).code)
        assertTrue(extension.executions.isEmpty())
        catalog.setWebdavToolEnabled("webdav_read", false)
        assertFalse(catalog.loadSummary().skillReadiness(required).isReady)
        assertEquals(listOf("webdav_list"), catalog.loadEnabledExtensionTools().map { it.name })
        catalog.disconnectWebdav()
        assertTrue(catalog.loadEnabledExtensionTools().isEmpty())
    }

    @Test fun `WorkBuddy is opt-in foreground only and cannot expose internal receipt operations`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.WORKBUDDY)
        val checks = mutableListOf<Boolean>()
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client, workBuddyClient = extension,
            scheduleWorkBuddyCheck = { checks += it })
        assertTrue(catalog.loadEnabledExtensionTools().isEmpty())
        assertTrue("workbuddy_chat" in catalog.setWorkBuddyEnabled(true).readyToolNames())
        backgroundScopes.forEach { assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty()) }
        val chat = catalog.loadEnabledExtensionTools().single()
        assertEquals("INVALID_ARGS", chat.execute(buildJsonObject { put("action", "_ack") }, termuxContext).code)
        assertTrue(extension.executions.isEmpty())
        val read = buildJsonObject { put("action", "read") }
        assertEquals("ok", chat.execute(read, termuxContext).status)
        catalog.setWorkBuddyEnabled(false)
        assertEquals(listOf(true, false), checks)
        assertFalse(catalog.workBuddyUpdates.refresh(ExtensionToolScope.SCHEDULED))
        assertFalse(catalog.isToolAvailable("workbuddy_chat"))
        catalog.setWorkBuddyEnabled(true)
        assertEquals("PERMISSION_DENIED", chat.execute(read, termuxContext).code)
        assertEquals(1, extension.executions.size)
    }

    @Test fun `WorkBuddy files require independent enablement and revoke running and stale calls`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.WORKBUDDY)
        val checks = mutableListOf<Boolean>()
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client, workBuddyClient = extension,
            scheduleWorkBuddyCheck = { checks += it })
        assertTrue(runCatching { catalog.setWorkBuddyFilesEnabled(true) }.isFailure)
        catalog.setWorkBuddyEnabled(true)
        assertFalse(catalog.isToolAvailable("workbuddy_files"))
        assertEquals(listOf("workbuddy_chat"), catalog.loadEnabledExtensionTools().map { it.name })
        val chat = catalog.loadEnabledExtensionTools().single { it.name == "workbuddy_chat" }
        catalog.setWorkBuddyFilesEnabled(true)
        assertEquals("ok", chat.execute(buildJsonObject { put("action", "status") }, termuxContext).status)
        assertEquals(setOf("workbuddy_chat", "workbuddy_files"),
            catalog.availableToolNames(setOf("workbuddy_chat", "workbuddy_files")))
        backgroundScopes.forEach { assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty()) }
        val files = catalog.loadEnabledExtensionTools().single { it.name == "workbuddy_files" }
        assertEquals("ok", files.execute(buildJsonObject { put("action", "list") }, termuxContext).status)
        assertEquals(listOf(true), checks)
        extension.waitForCancellation = true
        val previousCalls = extension.executions.size
        val inFlight = async { files.execute(buildJsonObject { put("action", "read") }, termuxContext) }
        withTimeout(5000) { while (extension.executions.size <= previousCalls) kotlinx.coroutines.delay(10) }
        catalog.setWorkBuddyFilesEnabled(false)
        assertEquals("PERMISSION_DENIED", inFlight.await().code)
        assertTrue(extension.cancelled)
        extension.waitForCancellation = false
        assertEquals("ok", chat.execute(buildJsonObject { put("action", "status") }, termuxContext).status)
        catalog.setWorkBuddyFilesEnabled(true)
        assertEquals("PERMISSION_DENIED", files.execute(buildJsonObject { put("action", "list") }, termuxContext).code)
        catalog.setWorkBuddyEnabled(false)
        catalog.setWorkBuddyEnabled(true)
        assertFalse(catalog.isToolAvailable("workbuddy_files"))
    }

    @Test fun `HA requires explicit enablement and revokes stale registries without background access`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.HOMEASSISTANT)
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client, homeAssistantClient = extension)
        assertTrue(catalog.loadEnabledExtensionTools().isEmpty())
        assertFalse(catalog.loadSummary().homeAssistant.enabled)
        catalog.setHomeAssistantEnabled(true)
        val tools = catalog.loadEnabledExtensionTools()
        assertEquals(setOf("ha_fixture_read", "ha_fixture_control"), tools.map { it.name }.toSet())
        backgroundScopes.forEach { assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty()) }
        catalog.setHomeAssistantToolEnabled("ha_fixture_control", false)
        assertEquals("PERMISSION_DENIED", tools.last().execute(JsonObject(emptyMap()), termuxContext).code)
        assertTrue(extension.executions.isEmpty())
        assertEquals(setOf("ha_fixture_read"), catalog.availableToolNames(tools.map { it.name }.toSet()))
        catalog.setHomeAssistantEnabled(false)
        catalog.setHomeAssistantEnabled(true)
        assertEquals("PERMISSION_DENIED", tools.first().execute(JsonObject(emptyMap()), termuxContext).code)
        catalog.disconnectHomeAssistant()
        assertTrue(catalog.loadEnabledExtensionTools().isEmpty())
    }

    @Test fun `HA revocation cancels a dispatched request`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.HOMEASSISTANT).apply { waitForCancellation = true }
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client, homeAssistantClient = extension)
        catalog.setHomeAssistantEnabled(true)
        val tool = catalog.loadEnabledExtensionTools().first()
        val result = async { tool.execute(JsonObject(emptyMap()), termuxContext) }
        withTimeout(5_000) { extension.started.await() }
        catalog.setHomeAssistantEnabled(false)
        assertEquals("PERMISSION_DENIED", withTimeout(5_000) { result.await() }.code)
        assertTrue(extension.cancelled)
    }

    @Test
    fun `WebDAV revocation cancels an already dispatched call`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.WEBDAV).apply { waitForCancellation = true }
        val catalog = DataStoreToolCatalogRepository(dataStore, PlaintextCipher, client, webdavClient = extension)
        catalog.setWebdavEnabled(true)
        val tool = catalog.loadEnabledExtensionTools().first()
        val result = async { tool.execute(JsonObject(emptyMap()), termuxContext) }
        withTimeout(5_000) { extension.started.await() }
        catalog.setWebdavEnabled(false)
        assertEquals("PERMISSION_DENIED", withTimeout(5_000) { result.await() }.code)
        assertTrue(extension.cancelled)
    }

    @Test
    fun `Termux Skill requires connection and both tool switches`() {
        val summary = ToolCatalogSummary(termux = ExtensionProviderSummary(
            connected = true, enabled = true,
            tools = listOf(ExtensionToolSummary("termux_exec", "", "sensitive", true),
                ExtensionToolSummary("termux_task", "", "sensitive", false)),
        ))
        assertEquals(setOf("termux_exec"), summary.readyToolNames())
        assertTrue(summary.copy(termux = summary.termux.copy(connected = false)).readyToolNames().isEmpty())
        assertTrue(summary.copy(termux = summary.termux.copy(enabled = false)).readyToolNames().isEmpty())
        assertEquals(setOf("Termux extension"),
            summary.skillReadiness(setOf("termux_exec", "termux_task")).requirements.keys)
    }

    private val termuxArguments = buildJsonObject { put("command", "printf hello") }
    private val termuxContext = ToolExecutionContext(LocalDate.of(2026, 1, 1), MochiSurface.Face)
    private val backgroundScopes = listOf(ExtensionToolScope.SCHEDULED, ExtensionToolScope.SUBAGENT)

    private fun termuxRepository(
        termux: RecordingExtensionClient,
        runtime: TermuxRuntimeState,
    ) = DataStoreToolCatalogRepository(
        dataStore = dataStore,
        secretCipher = PlaintextCipher,
        mcpClient = client,
        termuxClient = termux,
        termuxRuntime = runtime,
        extensionClient = RecordingExtensionClient(TrustedExtension.MIJIA),
    )

    @Test
    fun `legacy background flags no longer restrict enabled Termux and background registries exclude Mi Home`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.TERMUX)
        val runtime = TermuxRuntimeState()
        for (legacy in listOf("", ""","termuxBackgroundEnabled":false""", ""","termuxBackgroundEnabled":true""")) {
            dataStore.edit {
                it[stringPreferencesKey("tools.catalog")] = """{"termuxEnabled":true,"mijiaEnabled":true$legacy}"""
            }
            val restored = termuxRepository(extension, runtime)
            assertTrue(restored.loadSummary().termux.enabled)
            assertFalse(dataStore.data.first()[stringPreferencesKey("tools.catalog")].orEmpty().contains("termuxBackgroundEnabled"))
            assertEquals(
                setOf("termux_exec", "termux_task", "mijia_list_devices"),
                restored.loadEnabledExtensionTools().map { it.name }.toSet(),
            )
            backgroundScopes.forEach { scope ->
                val tools = restored.loadEnabledExtensionTools(scope)
                assertEquals(setOf("termux_exec", "termux_task"), tools.map { it.name }.toSet())
                tools.forEach { tool ->
                    assertEquals("ok", withTimeout(5_000) { tool.execute(termuxArguments, termuxContext) }.status)
                    assertEquals(scope, extension.executions.last())
                }
            }
        }
        assertEquals(12, extension.executions.size)
        assertEquals("task-12", runtime.tasks.value.first().id)
    }

    @Test
    fun `foreground tools execute immediately without confirmation`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.TERMUX)
        val catalog = termuxRepository(extension, TermuxRuntimeState())
        catalog.setTermuxEnabled(true)
        val tool = catalog.loadEnabledExtensionTools().first { it.name == "termux_exec" }
        repeat(2) {
            assertEquals("ok", withTimeout(5_000) { tool.execute(termuxArguments, termuxContext) }.status)
        }
        assertEquals(listOf(ExtensionToolScope.FOREGROUND_MAIN, ExtensionToolScope.FOREGROUND_MAIN), extension.executions)
    }

    @Test
    fun `provider disable revokes all old registries even after reenable`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.TERMUX)
        val catalog = termuxRepository(extension, TermuxRuntimeState())
        catalog.setTermuxEnabled(true)
        val allScopes = listOf(ExtensionToolScope.FOREGROUND_MAIN) + backgroundScopes
        val staleTools = allScopes.map { scope ->
            catalog.loadEnabledExtensionTools(scope).first { it.name == "termux_exec" }
        }
        catalog.setTermuxEnabled(false)
        allScopes.forEach { assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty()) }
        catalog.setTermuxEnabled(true)
        staleTools.forEach {
            assertEquals("PERMISSION_DENIED", it.execute(termuxArguments, termuxContext).code)
        }
        assertTrue(extension.executions.isEmpty())
        assertEquals("ok", catalog.loadEnabledExtensionTools(ExtensionToolScope.SUBAGENT)
            .first { it.name == "termux_exec" }.execute(termuxArguments, termuxContext).status)
    }

    @Test
    fun `provider tool and connection switches remain authoritative for background shell`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.TERMUX)
        val catalog = termuxRepository(extension, TermuxRuntimeState())
        catalog.setTermuxEnabled(true)
        val stale = catalog.loadEnabledExtensionTools(ExtensionToolScope.SCHEDULED).first()
        catalog.setTermuxToolEnabled("termux_exec", false)
        backgroundScopes.forEach { scope ->
            assertEquals(listOf("termux_task"), catalog.loadEnabledExtensionTools(scope).map { it.name })
        }
        assertEquals("PERMISSION_DENIED", stale.execute(termuxArguments, termuxContext).code)
        catalog.setTermuxEnabled(false)
        backgroundScopes.forEach { assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty()) }
        catalog.setTermuxEnabled(true)
        backgroundScopes.forEach {
            assertEquals(listOf("termux_task"), catalog.loadEnabledExtensionTools(it).map { tool -> tool.name })
        }
        extension.connected = false
        backgroundScopes.forEach { assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty()) }
        extension.connected = true
        catalog.disconnectTermux()
        assertFalse(catalog.loadSummary().termux.enabled)
        assertTrue(extension.executions.isEmpty())
    }

    @Test
    fun `Termux is disabled by default and disconnected provider cannot be enabled`() = runBlocking {
        val extension = RecordingExtensionClient(TrustedExtension.TERMUX)
        val catalog = termuxRepository(extension, TermuxRuntimeState())
        assertFalse(catalog.loadSummary().termux.enabled)
        (listOf(ExtensionToolScope.FOREGROUND_MAIN) + backgroundScopes).forEach {
            assertTrue(catalog.loadEnabledExtensionTools(it).isEmpty())
        }
        catalog.setTermuxEnabled(true)
        extension.connected = false
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { catalog.setTermuxEnabled(true) }
        }
        assertFalse(catalog.setTermuxEnabled(false).termux.enabled)
    }

    private lateinit var directory: File
    private lateinit var scope: CoroutineScope
    private lateinit var client: RecordingMcpClient
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var repository: DataStoreToolCatalogRepository

    @Before
    fun setUp() {
        directory = createTempDirectory("mochi-tools-").toFile()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        client = RecordingMcpClient()
        dataStore = PreferenceDataStoreFactory.create(scope = scope) {
                File(directory, "tools.preferences_pb")
            }
        repository = DataStoreToolCatalogRepository(
            dataStore = dataStore,
            secretCipher = PlaintextCipher,
            mcpClient = client,
        )
    }

    private class RecordingExtensionClient(private val identity: TrustedExtension) : MochiExtensionClient {
        override val attachmentEvents = emptyFlow<ExtensionImageAttachment>()
        var connected = true
        var waitForCancellation = false
        var cancelled = false
        var snapshotCalls = 0
        val started = CompletableDeferred<Unit>()
        val executions = mutableListOf<ExtensionToolScope>()
        private val tools = when (identity) {
            TrustedExtension.TERMUX -> listOf("termux_exec", "termux_task")
            TrustedExtension.MIJIA -> listOf("mijia_list_devices")
            TrustedExtension.WEBDAV -> listOf("webdav_list", "webdav_read", "webdav_write", "webdav_manage", "webdav_transfer")
            TrustedExtension.HOMEASSISTANT -> listOf("ha_fixture_read", "ha_fixture_control")
            TrustedExtension.WORKBUDDY -> listOf("workbuddy_chat", "workbuddy_files")
        }.map {
            ExtensionToolDefinition(it, "", """{"type":"object","x-webdav-connection":"one","x-ha-revision":"one"}""", "sensitive",
                identity != TrustedExtension.WEBDAV || it in setOf("webdav_list", "webdav_read"))
        }

        override suspend fun snapshot() = MochiExtensionSnapshot(
            installed = true, trusted = true, identity = identity, tools = tools,
            connectionState = ExtensionConnectionState(
                if (connected) ExtensionConnectionStatus.CONNECTED else ExtensionConnectionStatus.DISCONNECTED,
                null, "fixture-revision", 0, 0,
            ),
        ).also { snapshotCalls++ }

        override fun agentTool(definition: ExtensionToolDefinition, scope: ExtensionToolScope) = object : AgentTool {
            override val name = definition.name
            override val schema = JsonObject(emptyMap())
            override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
                executions += scope
                started.complete(Unit)
                if (waitForCancellation) {
                    try { awaitCancellation() } finally { cancelled = true }
                }
                return ToolResultEnvelope.success(buildJsonObject {
                    put("task_id", "task-${executions.size}")
                    put("state", "submitted")
                })
            }
        }

        override suspend fun disconnect() { connected = false }
        override suspend fun openAttachment(descriptor: ExtensionAttachmentDescriptor): OpenedExtensionAttachment =
            error("No attachments in this test")
    }

    @After
    fun tearDown(): Unit = runBlocking {
        scope.coroutineContext.job.cancelAndJoin()
        directory.deleteRecursively()
    }

    @Test
    fun `ready Tool names require provider and individual switches`() {
        val summary = ToolCatalogSummary(
            builtInTools = listOf(
                BuiltInToolSummary("native_on", "On", "", true),
                BuiltInToolSummary("native_off", "Off", "", false),
            ),
            mijia = ExtensionProviderSummary(
                connected = true,
                enabled = true,
                tools = listOf(
                    ExtensionToolSummary("mijia_on", "", "read", true),
                    ExtensionToolSummary("mijia_off", "", "read", false),
                ),
            ),
        )

        assertEquals(
            setOf("native_on", "mijia_on"),
            summary.readyToolNames(),
        )
        assertFalse(
            summary.copy(
                mijia = summary.mijia.copy(enabled = false),
            ).readyToolNames().contains("mijia_on"),
        )
    }

    @Test
    fun `Skill readiness aggregates required Tools by provider`() {
        val summary = ToolCatalogSummary(
            agentBrowser = AgentBrowserProviderSummary(
                enabled = true,
                tools = listOf(
                    BuiltInToolSummary(
                        "browser_read",
                        "Read browser page",
                        "",
                        true,
                    ),
                    BuiltInToolSummary(
                        "browser_navigate",
                        "Navigate browser",
                        "",
                        false,
                    ),
                ),
            ),
            servers = listOf(
                McpServerSummary(
                    id = TENCENT_DOCS_SERVER_ID,
                    name = "Tencent Docs MCP",
                    endpoint = "https://docs.qq.com/openapi/mcp",
                    builtIn = true,
                    enabled = true,
                    connected = true,
                    authMode = McpAuthMode.TOKEN,
                    tools = listOf(
                        McpToolSummary(
                            remoteName = "query_space_node",
                            alias = "tencent_docs_query_space_node",
                            description = "",
                            enabled = true,
                        ),
                        McpToolSummary(
                            remoteName = "get_content",
                            alias = "tencent_docs_get_content",
                            description = "",
                            enabled = false,
                        ),
                    ),
                ),
                McpServerSummary(
                    id = NOTION_SERVER_ID,
                    name = "Notion MCP",
                    endpoint = "https://mcp.notion.com/mcp",
                    builtIn = true,
                    enabled = false,
                    connected = false,
                    authMode = McpAuthMode.OAUTH,
                    tools = emptyList(),
                ),
            ),
        )

        val readiness = summary.skillReadiness(
            setOf(
                "browser_read",
                "browser_navigate",
                "tencent_docs_query_space_node",
                "tencent_docs_get_content",
                "notion_search",
            ),
        )

        assertEquals(
            setOf("Agent Browser", "Notion MCP", "Tencent Docs MCP"),
            readiness.requirements.keys,
        )
        assertEquals(
            setOf("Agent Browser", "Notion MCP", "Tencent Docs MCP"),
            readiness.missingRequirements,
        )
        assertFalse(readiness.isReady)
        assertTrue(
            summary.copy(
                agentBrowser = summary.agentBrowser.copy(
                    tools = summary.agentBrowser.tools.map {
                        it.copy(enabled = true)
                    },
                ),
                servers = summary.servers.map { server ->
                    when (server.id) {
                        TENCENT_DOCS_SERVER_ID -> server.copy(
                            tools = server.tools.map {
                                it.copy(enabled = true)
                            },
                        )
                        NOTION_SERVER_ID -> server.copy(
                            enabled = true,
                            connected = true,
                            tools = listOf(
                                McpToolSummary(
                                    remoteName = "search",
                                    alias = "notion_search",
                                    description = "",
                                    enabled = true,
                                ),
                            ),
                        )
                        else -> server
                    }
                },
            ).skillReadiness(readiness.requiredTools).isReady,
        )
    }

    @Test
    fun `Tencent Docs token enables document writes and deletion by default`() =
        runBlocking {
            val initial = repository.loadSummary().servers.first {
                it.id == TENCENT_DOCS_SERVER_ID
            }

            assertFalse(initial.connected)
            assertFalse(initial.enabled)

            val configured = repository.configureTencentDocs("personal-token")
            val server = configured.servers.first {
                it.id == TENCENT_DOCS_SERVER_ID
            }

            assertEquals("personal-token", client.runtime?.authorizationHeader)
            assertTrue(server.connected)
            assertTrue(server.enabled)
            assertTrue(
                server.tools.first {
                    it.remoteName == "query_space_node"
                }.enabled,
            )
            assertTrue(
                server.tools.first {
                    it.remoteName == "search_space_file"
                }.enabled,
            )
            assertTrue(
                server.tools.first {
                    it.remoteName == "smartcanvas.update_element"
                }.enabled,
            )
            assertTrue(
                server.tools.first {
                    it.remoteName == "delete_space_node"
                }.enabled,
            )
            assertEquals(
                "List files and folders in a Tencent Docs workspace.",
                server.tools.first {
                    it.remoteName == "query_space_node"
                }.description,
            )

            val disconnected = repository.disconnectTencentDocs().servers
                .first { it.id == TENCENT_DOCS_SERVER_ID }
            assertFalse(disconnected.connected)
            assertFalse(disconnected.enabled)
        }

    @Test
    fun `Tencent Docs catalog excludes unknown tools instead of filling arbitrary slots`() =
        runBlocking {
            client.tools = buildList {
                repeat(40) { index ->
                    add(McpRemoteTool("minor_operation_$index"))
                }
                add(McpRemoteTool("get_content"))
                add(McpRemoteTool("manage.search_file"))
                add(McpRemoteTool("query_space_node"))
            }

            val server = repository.configureTencentDocs("personal-token")
                .servers.first { it.id == TENCENT_DOCS_SERVER_ID }

            assertEquals(3, server.tools.size)
            assertTrue(
                server.tools.any {
                    it.remoteName == "manage.search_file" && it.enabled
                },
            )
            assertTrue(
                server.tools.any {
                    it.remoteName == "query_space_node" && it.enabled
                },
            )
            assertTrue(
                server.tools.any {
                    it.remoteName == "get_content" && it.enabled
                },
            )
        }

    @Test
    fun `document defaults cover common operations but not sharing members or arbitrary tools`() = runBlocking {
        for ((id, defaults, excluded) in listOf(
            Triple(TENCENT_DOCS_SERVER_ID, tencentDocumentDefaults,
                setOf("manage.set_privilege", "manage.get_privilege", "manage.add_member", "unknown_create_file")),
            Triple(NOTION_SERVER_ID, notionDocumentDefaults,
                setOf("notion-get-users", "notion-get-teams", "notion-create-comment", "notion-spawn-session", "notion-delete-page")),
        )) {
            client.tools = (defaults + excluded).map { McpRemoteTool(it) }
            if (id == TENCENT_DOCS_SERVER_ID) {
                val fresh = repository.configureTencentDocs("fixture-token").servers.single { it.id == id }
                assertEquals(49, fresh.tools.size)
                val retained = fresh.tools.map { it.remoteName }.toSet()
                assertEquals(defaults.intersect(retained), fresh.tools.filter { it.enabled }.map { it.remoteName }.toSet())
            }
            for (batch in defaults.toList().chunked(24)) {
                seedDocumentServer(id, batch.toSet() + excluded)
                val server = repository.loadSummary().servers.single { it.id == id }
                assertEquals(batch.toSet(), server.tools.filter { it.enabled }.map { it.remoteName }.toSet())
                assertEquals(batch.toSet() + excluded, server.tools.map { it.remoteName }.toSet())
                assertTrue(repository.loadEnabledReadOnlyMcpTools().none {
                    it.name.contains("delete") || it.name.contains("create") ||
                        it.name.contains("update") || it.name.contains("move") || it.name.contains("duplicate")
                })
            }
        }
    }

    @Test
    fun `legacy catalog expands once and later manual switches survive`() = runBlocking {
        val oldTools = setOf("query_space_node", "get_content", "search_space_file", "delete_space_node") +
            (1..28).map { "old_tool_$it" }
        seedDocumentServer(TENCENT_DOCS_SERVER_ID, oldTools, selectionVersion = 0)
        client.tools = (tencentDocumentDefaults + oldTools).map { McpRemoteTool(it) }
        val upgraded = repository.loadSummary().servers.single { it.id == TENCENT_DOCS_SERVER_ID }
        assertEquals(tencentDocumentDefaults, upgraded.tools.map { it.remoteName }.toSet())
        assertEquals(tencentDocumentDefaults, upgraded.tools.filter { it.enabled }.map { it.remoteName }.toSet())
        assertEquals(1, client.listCalls)
        repository.setMcpToolEnabled(TENCENT_DOCS_SERVER_ID, "delete_space_node", false)
        repository.setServerEnabled(TENCENT_DOCS_SERVER_ID, false)
        val restored = repository.setServerEnabled(TENCENT_DOCS_SERVER_ID, true)
        assertFalse(restored.servers.single { it.id == TENCENT_DOCS_SERVER_ID }
            .tools.single { it.remoteName == "delete_space_node" }.enabled)
        assertEquals(1, client.listCalls)
        val persisted = dataStore.data.first()[stringPreferencesKey("tools.catalog")].orEmpty()
        assertTrue(persisted.contains("\"toolDefaultsVersion\":3"))
        assertTrue(persisted.contains("\"toolSelectionVersion\":2"))
    }

    @Test
    fun `54 candidates preserve original tools and enable exactly 47 document tools`() = runBlocking {
        val original = listOf(
            "query_space_node", "search_space_file", "manage.search_file", "get_content",
            "manage.query_folder_meta", "manage.create_file", "manage.export_file",
            "manage.get_privilege", "manage.set_privilege", "create_smartcanvas_by_markdown",
            "smartcanvas.find", "smartcanvas.append_insert_smartcanvas_by_markdown", "smartcanvas.update_element",
            "doc.resolve_document_structure", "doc.get_last_operable_pos", "doc.insert_paragraph_with_text",
            "doc.find_and_replace", "doc.insert_image", "doc.get_images", "doc.get_comments",
            "doc.insert_code_block", "doc.compare_documents", "sheet.get_sheet_info", "sheet.get_cell_data",
            "sheet.operation_sheet", "sheet.set_link", "sheet.set_freeze", "smartsheet.list_fields",
            "smartsheet.update_records", "slide_get_page_info", "slide_find_text", "slide_append_text",
        )
        client.tools = (tencentDocumentDefaults + original + listOf("ocr.extract")).reversed().map { McpRemoteTool(it) }
        val server = repository.configureTencentDocs("fixture-token").servers.single { it.id == TENCENT_DOCS_SERVER_ID }
        assertEquals(54, server.tools.size)
        assertEquals(tencentDocumentDefaults + original, server.tools.map { it.remoteName }.toSet())
        assertEquals(7, server.tools.count { !it.enabled })
        assertEquals(tencentDocumentDefaults,
            server.tools.filter { it.enabled }.map { it.remoteName }.toSet())
    }

    @Test
    fun `explicit tool dependencies do not invent unavailable Tencent search aliases`() = runBlocking {
        val required = setOf("tencent_docs_manage_search_file", "tencent_docs_query_space_node", "tencent_docs_get_content")
        for (search in listOf("search_space_file", "manage.search_file")) {
            client.tools = listOf(search, "query_space_node", "get_content").map { McpRemoteTool(it) }
            assertEquals(search == "manage.search_file",
                repository.configureTencentDocs("fixture-token").skillReadiness(required).isReady)
            assertFalse(repository.setMcpToolEnabled(TENCENT_DOCS_SERVER_ID, search, false).skillReadiness(required).isReady)
            repository.setMcpToolEnabled(TENCENT_DOCS_SERVER_ID, search, true)
            assertFalse(repository.setMcpToolEnabled(TENCENT_DOCS_SERVER_ID, "query_space_node", false).skillReadiness(required).isReady)
        }
    }

    @Test
    fun `failed catalog expansion is visible retryable and cancellation propagates`() = runBlocking {
        seedDocumentServer(TENCENT_DOCS_SERVER_ID, setOf("get_content"), selectionVersion = 0)
        client.listFailure = McpException("Offline")
        val failed = repository.loadSummary()
        assertTrue(failed.feedback.orEmpty().contains("could not be refreshed"))
        assertEquals(1, failed.servers.single { it.id == TENCENT_DOCS_SERVER_ID }.tools.size)
        client.listFailure = CancellationException("Stopped")
        assertThrows(CancellationException::class.java) {
            runBlocking { repository.loadSummary() }
        }
        client.listFailure = null
        val recovered = repository.loadSummary()
        assertNull(recovered.feedback)
        assertTrue(recovered.servers.single { it.id == TENCENT_DOCS_SERVER_ID }
            .tools.single { it.remoteName == "delete_space_node" }.enabled)
        assertEquals(3, client.listCalls)
    }

    @Test
    fun `current Smart Canvas schemas are default on and survive catalog v1 upgrade without resetting switches`() = runBlocking {
        val editSchema = Json.parseToJsonElement(
            """{"type":"object","properties":{"file_id":{"type":"string"},"action":{"type":"string"},"id":{"type":"string"},"content":{"type":"string","description":"MDX content"}},"required":["file_id","action"]}""",
        ).jsonObject
        val modern = listOf(
            McpRemoteTool("create_smartcanvas_by_mdx"),
            McpRemoteTool("smartcanvas.read", readOnlyHint = true),
            McpRemoteTool("smartcanvas.edit", inputSchema = editSchema),
        )
        val oldNames = setOf("get_content", "doc.insert_paragraph_with_text", "manage.set_privilege")
        client.tools = modern + oldNames.map { McpRemoteTool(it) } + McpRemoteTool("smartcanvas.unknown_operation")
        val fresh = repository.configureTencentDocs("fixture-token").servers.single { it.id == TENCENT_DOCS_SERVER_ID }
        assertTrue(modern.all { tool -> fresh.tools.single { it.remoteName == tool.name }.enabled })
        assertFalse(fresh.tools.any { it.remoteName == "smartcanvas.unknown_operation" })

        seedDocumentServer(TENCENT_DOCS_SERVER_ID, oldNames, enabled = false, selectionVersion = 1, defaultsVersion = 3)
        repository.loadSummary()
        assertEquals(1, client.listCalls)
        val upgraded = repository.setServerEnabled(TENCENT_DOCS_SERVER_ID, true).servers.single { it.id == TENCENT_DOCS_SERVER_ID }
        assertTrue(modern.all { tool -> upgraded.tools.single { it.remoteName == tool.name }.enabled })
        assertFalse(upgraded.tools.single { it.remoteName == "doc.insert_paragraph_with_text" }.enabled)
        assertTrue(upgraded.tools.single { it.remoteName == "manage.set_privilege" }.enabled)
        val edit = repository.loadEnabledMcpTools().single { it.name == "tencent_docs_smartcanvas_edit" }
        assertEquals(editSchema, edit.schema["function"]?.jsonObject?.get("parameters"))
        assertEquals("fixture-token", client.runtime?.authorizationHeader)
        assertFalse(repository.loadEnabledReadOnlyMcpTools().any {
            it.name in setOf("tencent_docs_create_smartcanvas_by_mdx", "tencent_docs_smartcanvas_edit")
        })
        repository.setMcpToolEnabled(TENCENT_DOCS_SERVER_ID, "smartcanvas.edit", false)
        repository.setServerEnabled(TENCENT_DOCS_SERVER_ID, false)
        val restored = repository.setServerEnabled(TENCENT_DOCS_SERVER_ID, true)
        assertFalse(restored.servers.single { it.id == TENCENT_DOCS_SERVER_ID }
            .tools.single { it.remoteName == "smartcanvas.edit" }.enabled)
        assertEquals(2, client.listCalls)
    }

    private suspend fun seedDocumentServer(
        id: String,
        tools: Set<String>,
        enabled: Boolean = true,
        selectionVersion: Int = 2,
        defaultsVersion: Int = 2,
    ) {
        val server = buildJsonObject {
            put("id", id)
            put("name", if (id == NOTION_SERVER_ID) "Notion" else "Tencent Docs")
            put("endpoint", if (id == NOTION_SERVER_ID) "https://mcp.notion.com/mcp" else "https://mcp.docs.qq.com/mcp")
            put("builtIn", true)
            put("enabled", enabled)
            put("authMode", if (id == NOTION_SERVER_ID) "OAUTH" else "TOKEN")
            put("accessToken", buildJsonObject { put("ciphertext", "fixture-token"); put("iv", "test") })
            put("toolDefaultsVersion", defaultsVersion)
            put("toolSelectionVersion", selectionVersion)
            put("tools", JsonArray(tools.map { name ->
                buildJsonObject {
                    put("definition", buildJsonObject { put("name", name) })
                    put("enabled", name == "manage.set_privilege")
                }
            }))
        }
        dataStore.edit {
            it[stringPreferencesKey("tools.catalog")] = buildJsonObject {
                put("servers", JsonArray(listOf(server)))
            }.toString()
        }
    }

    @Test
    fun `Amap credentials configure and disable provider`() = runBlocking {
        val connected = repository.configureAmap(
            webServiceKey = "map-key",
            securityKey = "security-key",
        )

        assertTrue(connected.amap.connected)
        assertTrue(connected.amap.enabled)
        assertEquals(6, connected.amap.tools.size)
        assertTrue(
            connected.amap.tools.all {
                it.name.startsWith("amap_")
            },
        )
        assertFalse(
            connected.builtInTools.any {
                it.name.startsWith("amap_")
            },
        )
        assertEquals(
            AmapCredentials("map-key", "security-key"),
            repository.loadAmapCredentials(),
        )

        val disabled = repository.setAmapEnabled(false)
        assertTrue(disabled.amap.connected)
        assertFalse(disabled.amap.enabled)
        assertEquals(null, repository.loadAmapCredentials())

        val disconnected = repository.disconnectAmap()
        assertFalse(disconnected.amap.connected)
    }

    @Test
    fun `selected Tool connections export secrets and enabled Tools`() =
        runBlocking {
            repository.configureAmap("map-key", "security-key")
            repository.configureTencentDocs("personal-token")
            val manual = repository.addManualServer(
                ManualMcpServerInput(
                    name = "Example MCP",
                    endpoint = manualEndpoint,
                    bearerToken = "mcp-token",
                ),
            ).servers.first { !it.builtIn }
            repository.setMcpToolEnabled(
                serverId = manual.id,
                remoteName = "get_content",
                enabled = true,
            )

            val shared = repository.exportSharedTools(
                ToolShareSelection(
                    includeAmap = true,
                    includeTencentDocs = true,
                    manualMcpServerIds = setOf(manual.id),
                ),
            )

            assertEquals("map-key", shared.amap?.credentials?.webServiceKey)
            assertEquals("personal-token", shared.tencentDocs?.token)
            assertEquals(
                setOf("get_content", "query_space_node", "search_space_file",
                    "smartcanvas.update_element", "delete_space_node"),
                shared.tencentDocs?.enabledToolNames,
            )
            assertEquals(
                "mcp-token",
                shared.manualMcpServers.single().bearerToken,
            )
            assertEquals(
                setOf("get_content"),
                shared.manualMcpServers.single().enabledToolNames,
            )
        }

    @Test
    fun `imported Tool connections are enabled with selected Tools`() =
        runBlocking {
            val prepared = repository.prepareSharedTools(
                SharedToolProviders(
                    amap = SharedAmapProvider(
                        credentials = AmapCredentials("map-key", null),
                        enabledToolNames = setOf("amap_weather"),
                    ),
                    tencentDocs = SharedTencentDocsProvider(
                        token = "personal-token",
                        enabledToolNames = setOf("get_content"),
                    ),
                    manualMcpServers = listOf(
                        SharedManualMcpServer(
                            name = "Example MCP",
                            endpoint = manualEndpoint,
                            bearerToken = "mcp-token",
                            enabledToolNames = setOf("get_content"),
                        ),
                    ),
                ),
            )
            val imported = repository.applySharedTools(prepared)

            assertTrue(imported.amap.connected)
            assertTrue(imported.amap.enabled)
            assertEquals(
                setOf("amap_weather"),
                imported.amap.tools
                    .filter(BuiltInToolSummary::enabled)
                    .mapTo(mutableSetOf(), BuiltInToolSummary::name),
            )
            val tencent = imported.servers.first {
                it.id == TENCENT_DOCS_SERVER_ID
            }
            assertTrue(tencent.enabled)
            assertEquals(
                setOf("get_content"),
                tencent.tools
                    .filter(McpToolSummary::enabled)
                    .mapTo(mutableSetOf(), McpToolSummary::remoteName),
            )
            val manual = imported.servers.single { !it.builtIn }
            assertTrue(manual.enabled)
            assertEquals(
                setOf("get_content"),
                manual.tools
                    .filter(McpToolSummary::enabled)
                    .mapTo(mutableSetOf(), McpToolSummary::remoteName),
            )
        }

    @Test
    fun `legacy map and Dianping settings are removed`() = runBlocking {
        val catalogKey = stringPreferencesKey("tools.catalog")
        dataStore.edit { preferences ->
            preferences[catalogKey] =
                """
                {
                  "builtInEnabled": {
                    "baidu_map_place": false,
                    "dianping_search_poi": true,
                    "browser_read": false
                  },
                  "baiduMapToken": {
                    "ciphertext": "legacy",
                    "iv": "legacy"
                  },
                  "baiduMapEnabled": true,
                  "servers": [
                    {
                      "id": "dianping",
                      "name": "Dianping MCP",
                      "endpoint": "https://poiopen.dianping.com/router",
                      "builtIn": true,
                      "enabled": true,
                      "authMode": "TOKEN"
                    }
                  ]
                }
                """.trimIndent()
        }

        val summary = repository.loadSummary()
        val persisted = dataStore.data.first()[catalogKey].orEmpty()

        assertFalse(summary.servers.any { it.id == "dianping" })
        assertFalse(persisted.contains("baiduMap"))
        assertFalse(persisted.contains("dianping"))
        assertFalse(repository.isBuiltInEnabled("browser_read"))
    }

    @Test
    fun `Agent Browser groups five tools behind provider switch`() =
        runBlocking {
            val initial = repository.loadSummary()

            assertTrue(initial.agentBrowser.enabled)
            assertEquals(
                setOf(
                    "browser_read",
                    "browser_navigate",
                    "browser_click",
                    "browser_input",
                    "browser_scroll",
                ),
                initial.agentBrowser.tools.mapTo(mutableSetOf()) { it.name },
            )
            assertFalse(
                initial.builtInTools.any { it.name.startsWith("browser_") },
            )
            assertTrue(repository.isBuiltInEnabled("browser_navigate"))

            val disabled = repository.setAgentBrowserEnabled(false)

            assertFalse(disabled.agentBrowser.enabled)
            assertFalse(repository.isBuiltInEnabled("browser_navigate"))
            assertTrue(repository.isBuiltInEnabled("follow_up"))
        }

    @Test
    fun `subagent MCP catalog exposes only enabled read only tools`() =
        runBlocking {
            client.tools = listOf(
                McpRemoteTool("query_space_node"),
                McpRemoteTool(
                    name = "custom_read",
                    readOnlyHint = true,
                ),
                McpRemoteTool("smartcanvas.update_element"),
            )
            repository.configureTencentDocs("personal-token")
            val tools = repository.loadEnabledReadOnlyMcpTools()
                .mapTo(mutableSetOf()) { it.name }

            assertTrue(tools.any { it.endsWith("query_space_node") })
            assertFalse(tools.any { it.endsWith("custom_read") })
            assertFalse(tools.any { it.endsWith("update_element") })
        }
}

private class RecordingMcpClient : McpStreamableHttpClient() {
    var runtime: McpServerRuntime? = null
    var tools: List<McpRemoteTool>? = null
    var listCalls = 0
    var listFailure: Exception? = null

    override suspend fun listTools(
        server: McpServerRuntime,
    ): List<McpRemoteTool> {
        runtime = server
        listCalls++
        listFailure?.let { throw it }
        return tools ?: listOf(
            McpRemoteTool(
                name = "query_space_node",
                description = "\u67e5\u8be2\u7a7a\u95f4\u8282\u70b9",
            ),
            McpRemoteTool("search_space_file"),
            McpRemoteTool("get_content"),
            McpRemoteTool("smartcanvas.update_element"),
            McpRemoteTool("delete_space_node"),
        )
    }

}

private val notionDocumentDefaults = setOf(
        "notion-search", "notion-fetch", "notion-get-tool-access",
        "notion-create-pages", "notion-update-page", "notion-move-pages",
        "notion-duplicate-page", "notion-create-folder", "notion-create-database",
        "notion-update-data-source", "notion-create-view", "notion-update-view",
        "notion-query-data-sources", "notion-get-async-task",
    )

private val tencentDocumentDefaults = setOf(
        "query_space_node", "search_space_file", "manage.search_file", "get_content",
        "manage.query_folder_meta", "manage.create_file", "create_space_node", "delete_space_node",
        "create_smartcanvas_by_mdx", "smartcanvas.read", "smartcanvas.edit",
        "create_smartcanvas_by_markdown", "create_word_by_markdown", "create_excel_by_markdown",
        "create_slide_by_markdown", "create_mind_by_markdown", "create_flowchart_by_mermaid",
        "smartcanvas.get_top_level_pages", "smartcanvas.get_page_info", "smartcanvas.get_element_info",
        "smartcanvas.find", "smartcanvas.create_smartcanvas_element",
        "smartcanvas.append_insert_smartcanvas_by_markdown", "smartcanvas.update_element", "smartcanvas.delete_element",
        "doc.resolve_document_structure", "doc.get_last_operable_pos", "doc.insert_paragraph_with_text",
        "doc.find_and_replace", "doc.insert_image", "doc.get_images", "doc.insert_code_block",
        "sheet.get_sheet_info", "sheet.get_cell_data", "sheet.operation_sheet", "batch_update_sheet_range",
        "smartsheet.list_tables", "smartsheet.list_fields", "smartsheet.list_records", "smartsheet.add_fields",
        "smartsheet.add_records", "smartsheet.update_records", "smartsheet.delete_records", "smartsheet.add_view",
        "slide_get_page_info", "slide_find_text", "slide_append_text",
    )
private object PlaintextCipher : ApiKeyCipher {
    override fun encrypt(plaintext: String): EncryptedSecret =
        EncryptedSecret(ciphertext = plaintext, iv = "test")

    override fun decrypt(secret: EncryptedSecret): String = secret.ciphertext
}
