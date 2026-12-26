package com.example.mochi_pet.core.tools

import android.util.Base64
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.AgentToolJson
import com.example.mochi_pet.core.agentlink.AgentLinkClient
import com.example.mochi_pet.core.agentlink.AgentLinkState
import com.example.mochi_pet.core.extensions.MochiExtensionSnapshot
import com.example.mochi_pet.core.extensions.MochiExtensionClient
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import com.example.mochi_pet.core.extensions.UnavailableExtensionClient
import com.example.mochi_pet.core.maps.AmapCredentials
import com.example.mochi_pet.core.mcp.McpAgentTool
import com.example.mochi_pet.core.mcp.McpAuthenticationException
import com.example.mochi_pet.core.mcp.FEISHU_SERVER_ID
import com.example.mochi_pet.core.mcp.FEISHU_MCP_ENDPOINT
import com.example.mochi_pet.core.mcp.McpException
import com.example.mochi_pet.core.mcp.McpRemoteTool
import com.example.mochi_pet.core.mcp.McpServerRuntime
import com.example.mochi_pet.core.mcp.DingTalkService
import com.example.mochi_pet.core.mcp.DINGTALK_MCP_ORIGIN
import com.example.mochi_pet.core.mcp.DINGTALK_READ_ONLY_TOOLS
import com.example.mochi_pet.core.mcp.DINGTALK_DOCUMENTS_UNAVAILABLE
import com.example.mochi_pet.core.mcp.DINGTALK_ACCESS_CHANGED
import com.example.mochi_pet.core.mcp.DINGTALK_SERVER_ID
import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.mcp.McpStreamableHttpClient
import com.example.mochi_pet.core.mcp.NOTION_MCP_ENDPOINT
import com.example.mochi_pet.core.mcp.NOTION_SERVER_ID
import com.example.mochi_pet.core.mcp.TENCENT_DOCS_MCP_ENDPOINT
import com.example.mochi_pet.core.mcp.TENCENT_DOCS_SERVER_ID
import com.example.mochi_pet.core.mcp.mcpToolAlias
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import com.example.mochi_pet.core.rest.RestApiChange
import com.example.mochi_pet.core.rest.RestApiException
import com.example.mochi_pet.core.rest.RestAgentTool
import com.example.mochi_pet.core.rest.RestAuth
import com.example.mochi_pet.core.rest.RestConnection
import com.example.mochi_pet.core.rest.RestConnectionInput
import com.example.mochi_pet.core.rest.RestConnectionSummary
import com.example.mochi_pet.core.rest.RestHttpTransport
import com.example.mochi_pet.core.rest.RestTestResult
import com.example.mochi_pet.core.rest.RestToolDefinition
import com.example.mochi_pet.core.rest.RestTransport
import com.example.mochi_pet.core.rest.prepareRestRequest
import com.example.mochi_pet.core.rest.redactRestResponse
import com.example.mochi_pet.core.rest.restResponseFields
import com.example.mochi_pet.core.rest.restToolAlias
import com.example.mochi_pet.core.rest.selectRestOutput
import com.example.mochi_pet.core.rest.validateRestConnection
import com.example.mochi_pet.core.rest.validateRestTool
import com.example.mochi_pet.core.skills.SkillReadiness
import com.example.mochi_pet.core.skills.MochiSkill
import com.example.mochi_pet.core.skills.readiness
import com.example.mochi_pet.core.skills.requiredToolNames
import com.example.mochi_pet.core.web.PublicWebUrlPolicy
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

data class BuiltInToolDescriptor(
    val name: String,
    val displayName: String,
    val description: String,
    val defaultEnabled: Boolean,
)

data class ToolCatalogSummary(
    val builtInTools: List<BuiltInToolSummary> = emptyList(),
    val amap: AmapProviderSummary = AmapProviderSummary(),
    val agentBrowser: AgentBrowserProviderSummary = AgentBrowserProviderSummary(),
    val mijia: ExtensionProviderSummary = ExtensionProviderSummary(),
    val termux: ExtensionProviderSummary = ExtensionProviderSummary(),
    val agentLink: AgentLinkState = AgentLinkState(),
    val servers: List<McpServerSummary> = emptyList(),
    val restConnections: List<RestConnectionSummary> = emptyList(),
    val isLoading: Boolean = false,
    val feedback: String? = null,
    val webdav: ExtensionProviderSummary = ExtensionProviderSummary(),
    val homeAssistant: ExtensionProviderSummary = ExtensionProviderSummary(),
    val workBuddy: ExtensionProviderSummary = ExtensionProviderSummary(),
    val media: MediaProviderSummary = MediaProviderSummary(),
    val appControl: AppControlProviderSummary = AppControlProviderSummary(),
)

data class MediaProviderSummary(
    val enabled: Boolean = true,
    val tools: List<BuiltInToolSummary> = emptyList(),
)

data class AppControlProviderSummary(
    val enabled: Boolean = true,
    val tools: List<BuiltInToolSummary> = emptyList(),
    val appPackages: Set<String>? = null,
)

data class AmapProviderSummary(
    val connected: Boolean = false,
    val enabled: Boolean = false,
    val tools: List<BuiltInToolSummary> = emptyList(),
)

data class AgentBrowserProviderSummary(
    val enabled: Boolean = true,
    val tools: List<BuiltInToolSummary> = emptyList(),
)

data class ExtensionProviderSummary(
    val installed: Boolean = false,
    val trusted: Boolean = false,
    val connected: Boolean = false,
    val enabled: Boolean = false,
    val status: String = "disconnected",
    val detail: String? = null,
    val versionName: String? = null,
    val accountLabel: String? = null,
    val selectedHomeCount: Int = 0,
    val selectedDeviceCount: Int = 0,
    val configurationPackage: String? = null,
    val configurationActivity: String? = null,
    val tools: List<ExtensionToolSummary> = emptyList(),
)

data class ExtensionToolSummary(
    val name: String,
    val description: String,
    val riskLevel: String,
    val enabled: Boolean,
    val displayName: String = name,
)

data class BuiltInToolSummary(
    val name: String,
    val displayName: String,
    val description: String,
    val enabled: Boolean,
)

data class McpServerSummary(
    val id: String,
    val name: String,
    val endpoint: String,
    val builtIn: Boolean,
    val enabled: Boolean,
    val connected: Boolean,
    val authMode: McpAuthMode,
    val tools: List<McpToolSummary>,
)

data class McpToolSummary(
    val remoteName: String,
    val alias: String,
    val description: String,
    val enabled: Boolean,
)

fun ToolCatalogSummary.readyToolNames(): Set<String> =
    buildSet {
        builtInTools.filterToReadyNames(this)
        if (agentBrowser.enabled) {
            agentBrowser.tools.filterToReadyNames(this)
        }
        if (media.enabled) {
            media.tools.filterToReadyNames(this)
        }
        if (appControl.enabled) {
            appControl.tools.filterToReadyNames(this)
        }
        if (amap.connected && amap.enabled) {
            amap.tools.filterToReadyNames(this)
        }
        if (mijia.connected && mijia.enabled) {
            mijia.tools.filter { it.enabled }.mapTo(this) { it.name }
        }
        if (termux.connected && termux.enabled) {
            termux.tools.filter { it.enabled }.mapTo(this) { it.name }
        }
        if (webdav.installed && webdav.trusted && webdav.connected && webdav.enabled) {
            webdav.tools.filter { it.enabled }.mapTo(this) { it.name }
        }
        if (homeAssistant.installed && homeAssistant.trusted && homeAssistant.connected && homeAssistant.enabled) {
            homeAssistant.tools.filter { it.enabled }.mapTo(this) { it.name }
        }
        if (workBuddy.installed && workBuddy.trusted && workBuddy.connected && workBuddy.enabled) {
            workBuddy.tools.filter { it.enabled }.mapTo(this) { it.name }
        }
        if (agentLink.authorized && agentLink.connected && agentLink.enabled) {
            addAll(agentLink.enabledTools)
        }
        servers.filter { it.connected && it.enabled }.forEach { server ->
            server.tools.filter { it.enabled }.mapTo(this) { it.alias }
        }
        restConnections.filter { it.connection.enabled }.forEach { summary ->
            summary.connection.tools.filter { it.enabled }.mapTo(this) {
                restToolAlias(summary.connection.id, it.id)
            }
        }
    }

fun ToolCatalogSummary.skillReadiness(
    requiredToolNames: Set<String>,
): SkillReadiness {
    val readyToolNames = readyToolNames()
    return SkillReadiness(
        requiredTools = requiredToolNames,
        readyTools = requiredToolNames.intersect(readyToolNames),
        requirements = requiredToolNames
            .groupBy { skillRequirementName(it) }
            .mapValues { (_, tools) -> tools.toSet() },
    )
}

fun ToolCatalogSummary.skillReadiness(skill: MochiSkill): SkillReadiness =
    skill.readiness(readyToolNames() + "request_user_assistance").copy(
        requirements = skill.requiredToolNames.groupBy { skillRequirementName(it) }
            .mapValues { (_, tools) -> tools.toSet() },
    )

private fun ToolCatalogSummary.skillRequirementName(
    toolName: String,
): String =
    when {
        toolName.startsWith("browser_") -> "Agent Browser"
        toolName in com.example.mochi_pet.core.media.MEDIA_TOOL_NAMES -> "Media Control"
        toolName in com.example.mochi_pet.core.apps.APP_TOOL_NAMES -> "App Control"
        toolName.startsWith("amap_") -> "Amap Maps"
        toolName.startsWith("mijia_") -> "Mi Home extension"
        toolName.startsWith("termux_") -> "Termux extension"
        toolName.startsWith("webdav_") -> "WebDAV Files extension"
        toolName.startsWith("ha_") -> "Home Assistant extension"
        toolName.startsWith("agentlink_") -> "AgentLink"
        toolName.startsWith("notion_") ->
            servers.firstOrNull { it.id == NOTION_SERVER_ID }?.name
                ?: "Notion MCP"
        toolName.startsWith("tencent_docs_") ->
            servers.firstOrNull { it.id == TENCENT_DOCS_SERVER_ID }?.name
                ?: "Tencent Docs MCP"
        toolName.startsWith("feishu_") -> "Feishu MCP"
        toolName.startsWith("dingtalk_docs_") -> DingTalkService.DOCUMENTS.label
        toolName.startsWith("dingtalk_chat_") -> DingTalkService.CHAT.label
        else -> servers.firstNotNullOfOrNull { server ->
            server.tools
                .firstOrNull { it.alias == toolName }
                ?.let { server.name }
        } ?: builtInTools
            .firstOrNull { it.name == toolName }
            ?.displayName
            ?: toolName
    }

private fun List<BuiltInToolSummary>.filterToReadyNames(
    destination: MutableSet<String>,
) {
    filter { it.enabled }.mapTo(destination) { it.name }
}

data class ManualMcpServerInput(
    val name: String,
    val endpoint: String,
    val bearerToken: String?,
)

data class ToolShareSelection(
    val includeAmap: Boolean = false,
    val includeTencentDocs: Boolean = false,
    val manualMcpServerIds: Set<String> = emptySet(),
)

@Serializable
data class SharedToolProviders(
    val amap: SharedAmapProvider? = null,
    val tencentDocs: SharedTencentDocsProvider? = null,
    val manualMcpServers: List<SharedManualMcpServer> = emptyList(),
)

@Serializable
data class SharedAmapProvider(
    val credentials: AmapCredentials,
    val enabledToolNames: Set<String>,
)

@Serializable
data class SharedTencentDocsProvider(
    val token: String,
    val enabledToolNames: Set<String>,
)

@Serializable
data class SharedManualMcpServer(
    val name: String,
    val endpoint: String,
    val bearerToken: String? = null,
    val enabledToolNames: Set<String>,
)

class PreparedSharedToolImport internal constructor(
    internal val providers: SharedToolProviders,
    internal val tencentTools: List<McpRemoteTool>?,
    internal val manualServers: List<PreparedSharedManualMcpServer>,
)

internal data class PreparedSharedManualMcpServer(
    val id: String,
    val name: String,
    val endpoint: String,
    val bearerToken: String?,
    val enabledToolNames: Set<String>,
    val tools: List<McpRemoteTool>,
)

enum class McpAuthMode {
    NONE,
    BEARER,
    TOKEN,
    OAUTH,
}

interface ToolCatalogRepository {
    suspend fun changeRestApi(change: RestApiChange): ToolCatalogSummary =
        throw UnsupportedOperationException("REST API tools are unavailable.")

    suspend fun testRestApi(
        input: RestConnectionInput,
        tool: RestToolDefinition,
        arguments: kotlinx.serialization.json.JsonObject,
    ): RestTestResult = throw UnsupportedOperationException("REST API tools are unavailable.")

    suspend fun loadEnabledRestTools(): List<AgentTool> = emptyList()

    suspend fun loadSummary(): ToolCatalogSummary

    suspend fun setBuiltInEnabled(
        name: String,
        enabled: Boolean,
    ): ToolCatalogSummary

    suspend fun beginNotionAuthorization(): String

    suspend fun completeNotionAuthorization(callbackUri: String): ToolCatalogSummary

    suspend fun disconnectNotion(): ToolCatalogSummary

    suspend fun authorizeFeishu(
        credentials: FeishuAppCredentials,
        openAuthorization: suspend (String) -> Unit,
    ): ToolCatalogSummary

    suspend fun disconnectFeishu(): ToolCatalogSummary

    suspend fun configureTencentDocs(token: String): ToolCatalogSummary

    suspend fun disconnectTencentDocs(): ToolCatalogSummary

    suspend fun configureAmap(
        webServiceKey: String,
        securityKey: String,
    ): ToolCatalogSummary

    suspend fun disconnectAmap(): ToolCatalogSummary

    suspend fun setAmapEnabled(enabled: Boolean): ToolCatalogSummary

    suspend fun setAgentBrowserEnabled(enabled: Boolean): ToolCatalogSummary

    suspend fun setMediaEnabled(enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("Media Control is unavailable")

    suspend fun setAppControlEnabled(enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("App Control is unavailable")

    suspend fun mediaAppPackages(): Set<String>? = null

    suspend fun setMediaAppPackages(packages: Set<String>): ToolCatalogSummary =
        throw UnsupportedOperationException("App selection is unavailable")

    suspend fun setMijiaEnabled(enabled: Boolean): ToolCatalogSummary

    suspend fun setMijiaToolEnabled(
        name: String,
        enabled: Boolean,
    ): ToolCatalogSummary

    suspend fun disconnectMijia(): ToolCatalogSummary

    suspend fun setTermuxEnabled(enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("Termux extension is unavailable")

    suspend fun setTermuxToolEnabled(name: String, enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("Termux extension is unavailable")

    suspend fun disconnectTermux(): ToolCatalogSummary =
        throw UnsupportedOperationException("Termux extension is unavailable")

    suspend fun setWebdavEnabled(enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("WebDAV extension is unavailable")

    suspend fun setWebdavToolEnabled(name: String, enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("WebDAV extension is unavailable")

    suspend fun disconnectWebdav(): ToolCatalogSummary =
        throw UnsupportedOperationException("WebDAV extension is unavailable")

    suspend fun setHomeAssistantEnabled(enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("Home Assistant extension is unavailable")

    suspend fun setHomeAssistantToolEnabled(name: String, enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("Home Assistant extension is unavailable")

    suspend fun disconnectHomeAssistant(): ToolCatalogSummary =
        throw UnsupportedOperationException("Home Assistant extension is unavailable")

    suspend fun setWorkBuddyEnabled(enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("WorkBuddy extension is unavailable")

    suspend fun setWorkBuddyFilesEnabled(enabled: Boolean): ToolCatalogSummary =
        throw UnsupportedOperationException("WorkBuddy extension is unavailable")

    suspend fun disconnectWorkBuddy(): ToolCatalogSummary =
        throw UnsupportedOperationException("WorkBuddy extension is unavailable")

    suspend fun loadAmapCredentials(): AmapCredentials?

    suspend fun exportSharedTools(
        selection: ToolShareSelection,
    ): SharedToolProviders

    suspend fun prepareSharedTools(
        providers: SharedToolProviders,
    ): PreparedSharedToolImport

    suspend fun applySharedTools(
        prepared: PreparedSharedToolImport,
    ): ToolCatalogSummary

    suspend fun addManualServer(input: ManualMcpServerInput): ToolCatalogSummary

    suspend fun connectDingTalk(openAuthorization: suspend (String) -> Unit): ToolCatalogSummary =
        throw UnsupportedOperationException("DingTalk MCP is unavailable")

    suspend fun disconnectDingTalk(): ToolCatalogSummary =
        throw UnsupportedOperationException("DingTalk MCP is unavailable")

    suspend fun removeManualServer(id: String): ToolCatalogSummary

    suspend fun setServerEnabled(
        id: String,
        enabled: Boolean,
    ): ToolCatalogSummary

    suspend fun setMcpToolEnabled(
        serverId: String,
        remoteName: String,
        enabled: Boolean,
    ): ToolCatalogSummary

    suspend fun isBuiltInEnabled(name: String): Boolean

    suspend fun isToolAvailable(name: String): Boolean = isBuiltInEnabled(name)

    suspend fun availableToolNames(names: Set<String>): Set<String> =
        names.filterTo(mutableSetOf()) { isToolAvailable(it) }

    suspend fun loadEnabledMcpTools(): List<AgentTool>

    suspend fun loadEnabledReadOnlyMcpTools(): List<AgentTool>

    suspend fun loadEnabledExtensionTools(
        scope: ExtensionToolScope = ExtensionToolScope.FOREGROUND_MAIN,
    ): List<AgentTool>
}

class DataStoreToolCatalogRepository(
    private val dataStore: DataStore<Preferences>,
    private val secretCipher: ApiKeyCipher,
    private val mcpClient: McpStreamableHttpClient,
    private val oauthClient: McpOAuthClient = McpOAuthClient(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val extensionClient: MochiExtensionClient =
        UnavailableExtensionClient,
    private val agentLinkClient: AgentLinkClient? = null,
    private val termuxClient: MochiExtensionClient = UnavailableExtensionClient,
    private val termuxRuntime: com.example.mochi_pet.core.extensions.TermuxRuntimeState =
        com.example.mochi_pet.core.extensions.TermuxRuntimeState(),
    private val feishuOAuthClient: FeishuOAuthClient = FeishuOAuthClient(),
    private val restTransport: RestTransport = RestHttpTransport(),
    private val webdavClient: MochiExtensionClient = UnavailableExtensionClient,
    private val journalEnabled: suspend () -> Boolean = { false },
    private val prepareModelSchemas: suspend (List<JsonObject>) -> Unit = {},
    private val dingTalkOAuthClient: DingTalkOAuthClient = DingTalkOAuthClient(),
    private val homeAssistantClient: MochiExtensionClient = UnavailableExtensionClient,
    private val workBuddyClient: MochiExtensionClient = UnavailableExtensionClient,
    private val workBuddyWorkspace: com.example.mochi_pet.core.files.WorkspaceFiles? = null,
    scheduleWorkBuddyCheck: (Boolean) -> Unit = {},
) : ToolCatalogRepository {
    internal val workBuddyUpdates = WorkBuddyUpdates(workBuddyClient, scheduleWorkBuddyCheck) { loadCatalog().workBuddyConnection }
    private val tencentCatalogMutex = Mutex()
    private val feishuAuthorizationMutex = Mutex()
    private val feishuRefreshMutex = Mutex()
    private val dingTalkRefreshMutex = Mutex()
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    override suspend fun changeRestApi(change: RestApiChange): ToolCatalogSummary {
        when (change) {
            is RestApiChange.SaveConnection -> {
                val requested = change.input.connection
                validateRestConnection(requested)
                val current = loadCatalog().restConnections.firstOrNull { it.connection.id == requested.id }
                require(current != null || requested.revision.isEmpty()) { "REST connection no longer exists." }
                val secret = resolveRestSecret(change.input, current)
                require(secret.isEmpty() || !json.encodeToString(requested).contains(secret)) { "Keep credentials only in the Token field." }
                val encrypted = secret.takeIf { it.isNotEmpty() }?.let(::encrypt)
                updateCatalog { catalog ->
                    val latest = catalog.restConnections.firstOrNull { it.connection.id == requested.id }
                    require(latest?.connection?.revision == current?.connection?.revision &&
                        (latest == null || latest.connection.revision == requested.revision)
                    ) { "REST connection changed. Reopen the editor." }
                    require(latest != null || catalog.restConnections.size < 20) { "At most 20 REST connections are supported." }
                    val saved = PersistedRestConnection(
                        requested.copy(
                            baseUrl = validateRestConnection(requested).toString(),
                            tools = latest?.connection?.tools.orEmpty(),
                            enabled = latest?.connection?.enabled ?: false,
                            revision = UUID.randomUUID().toString(),
                        ),
                        encrypted,
                    )
                    catalog.copy(restConnections = catalog.restConnections.filterNot { it.connection.id == requested.id } + saved)
                }
            }
            else -> updateCatalog { catalog ->
                val id = when (change) {
                    is RestApiChange.SaveTool -> change.connectionId
                    is RestApiChange.SetEnabled -> change.connectionId
                    is RestApiChange.Delete -> change.connectionId
                    is RestApiChange.SaveConnection -> error("Handled above")
                }
                val stored = catalog.restConnections.firstOrNull { it.connection.id == id }
                    ?: throw IllegalArgumentException("REST connection no longer exists.")
                val connection = stored.connection
                if (change is RestApiChange.Delete && change.toolId == null) {
                    catalog.copy(restConnections = catalog.restConnections.filterNot { it.connection.id == id })
                } else {
                    val updated = when (change) {
                        is RestApiChange.SaveTool -> {
                            require(change.revision == connection.revision) { "REST connection changed. Reopen the editor." }
                            validateRestTool(change.tool)
                            val token = stored.secret?.let(::decrypt).orEmpty()
                            require(token.isEmpty() || !json.encodeToString(change.tool).contains(token)) { "Keep credentials only in the Token field." }
                            require(connection.tools.any { it.id == change.tool.id } || connection.tools.size < 20) { "At most 20 tools per connection are supported." }
                            connection.copy(tools = connection.tools.filterNot { it.id == change.tool.id } + change.tool)
                        }
                        is RestApiChange.SetEnabled -> {
                            require(!change.enabled || connection.auth == RestAuth.NONE || stored.secret != null) { "Configure a Token before enabling this connection." }
                            require(change.toolId == null || connection.tools.any { it.id == change.toolId }) { "REST tool no longer exists." }
                            if (change.toolId == null) connection.copy(enabled = change.enabled)
                            else connection.copy(tools = connection.tools.map {
                                if (it.id == change.toolId) it.copy(enabled = change.enabled) else it
                            })
                        }
                        is RestApiChange.Delete -> {
                            require(connection.tools.any { it.id == change.toolId }) { "REST tool no longer exists." }
                            connection.copy(tools = connection.tools.filterNot { it.id == change.toolId })
                        }
                        is RestApiChange.SaveConnection -> error("Handled above")
                    }.copy(revision = UUID.randomUUID().toString())
                    catalog.copy(restConnections = catalog.restConnections.map {
                        if (it.connection.id == id) it.copy(connection = updated) else it
                    })
                }
            }
        }
        return loadSummary()
    }

    private fun resolveRestSecret(input: RestConnectionInput, stored: PersistedRestConnection?): String {
        if (input.connection.auth == RestAuth.NONE) return ""
        val replacement = input.secret.trim()
        require(replacement.length <= 8_192 && replacement.all { it.code in 32..126 }) { "Token must contain printable ASCII without line breaks." }
        if (replacement.isNotEmpty()) return replacement
        require(stored != null && stored.connection.baseUrl == validateRestConnection(input.connection).toString() &&
            stored.connection.auth == input.connection.auth && stored.connection.headerName == input.connection.headerName
        ) { "Enter a new Token when changing the service address or authentication." }
        return stored.secret?.let(::decrypt) ?: throw IllegalArgumentException("Enter an API Token.")
    }

    override suspend fun testRestApi(
        input: RestConnectionInput,
        tool: RestToolDefinition,
        arguments: kotlinx.serialization.json.JsonObject,
    ): RestTestResult {
        val stored = loadCatalog().restConnections.firstOrNull { it.connection.id == input.connection.id }
        require(stored != null || input.connection.revision.isEmpty()) { "REST connection no longer exists." }
        require(stored == null || stored.connection.revision == input.connection.revision) { "REST connection changed. Reopen the editor." }
        val request = prepareRestRequest(input.connection, tool, arguments)
        val secret = resolveRestSecret(input, stored)
        val response = restTransport.execute(request, input.connection.auth, input.connection.headerName, secret)
        require(loadCatalog().restConnections.firstOrNull { it.connection.id == input.connection.id }?.connection?.revision == stored?.connection?.revision) {
            "REST connection changed during the request; its result was discarded."
        }
        val body = redactRestResponse(response.body, secret)
        val output = selectRestOutput(tool, body)
        return RestTestResult(response.status, restResponseFields(body), output.takeIf { tool.outputs.isNotEmpty() })
    }

    override suspend fun loadEnabledRestTools(): List<AgentTool> =
        loadCatalog().restConnections.filter { it.connection.enabled }.flatMap { stored ->
            val connection = stored.connection
            connection.tools.filter { it.enabled }.map { tool ->
                RestAgentTool(connection, tool) { arguments ->
                    suspend fun checkCurrent() {
                        val current = loadCatalog().restConnections.firstOrNull { it.connection.id == connection.id }
                        if (current?.connection?.revision != connection.revision ||
                            !current.connection.enabled || current.connection.tools.none { it.id == tool.id && it.enabled }
                        ) throw RestApiException(com.example.mochi_pet.core.agent.tool.ToolErrorCode.PERMISSION_DENIED, "REST connection changed or was disabled. Start a new request.")
                    }
                    checkCurrent()
                    val request = prepareRestRequest(connection, tool, arguments)
                    val secret = resolveRestSecret(RestConnectionInput(connection), stored)
                    val response = restTransport.execute(request, connection.auth, connection.headerName, secret)
                    checkCurrent()
                    selectRestOutput(tool, redactRestResponse(response.body, secret))
                }
            }
        }

    override suspend fun loadSummary(): ToolCatalogSummary {
        val refreshFailed = refreshTencentDocsCatalog()
        updateCatalog { it }
        val catalog = loadCatalog()
        val termux = termuxClient.snapshot()
        val webdav = webdavClient.snapshot()
        val homeAssistant = homeAssistantClient.snapshot()
        val buddy = workBuddyClient.snapshot()
        val buddyEnabled = buddy.connected && catalog.workBuddyConnection != null &&
            catalog.workBuddyConnection == buddy.connectionState.accountLabel
        val summary = catalog.toSummary(extensionClient.snapshot())
        val recallEnabled = journalEnabled()
        return summary.copy(
            builtInTools = summary.builtInTools.map {
                if (it.name == "recall_memory") it.copy(enabled = recallEnabled) else it
            },
            feedback = if (refreshFailed) TENCENT_CATALOG_REFRESH_ERROR else null,
            agentLink = agentLinkClient?.refresh() ?: AgentLinkState(),
            termux = ExtensionProviderSummary(
                installed = termux.installed,
                trusted = termux.trusted,
                connected = termux.connected,
                enabled = catalog.termuxEnabled && termux.connected,
                status = termux.connectionState.status,
                detail = termux.detail ?: termux.connectionState.detail,
                versionName = termux.metadata?.versionName,
                configurationPackage = termux.configurationTarget?.packageName,
                configurationActivity = termux.configurationTarget?.className,
                tools = termux.tools.map {
                    ExtensionToolSummary(it.name, it.description, it.riskLevel,
                        catalog.termuxToolsEnabled[it.name] ?: it.defaultEnabled)
                },
            ),
            webdav = ExtensionProviderSummary(
                installed = webdav.installed, trusted = webdav.trusted, connected = webdav.connected,
                enabled = catalog.webdavEnabled && webdav.connected,
                status = webdav.connectionState.status, detail = webdav.detail ?: webdav.connectionState.detail,
                versionName = webdav.metadata?.versionName,
                configurationPackage = webdav.configurationTarget?.packageName,
                configurationActivity = webdav.configurationTarget?.className,
                tools = webdav.tools.map {
                    ExtensionToolSummary(it.name, it.description, it.riskLevel,
                        catalog.webdavToolsEnabled[it.name] ?: it.defaultEnabled)
                },
            ),
            workBuddy = ExtensionProviderSummary(
                installed = buddy.installed, trusted = buddy.trusted, connected = buddy.connected,
                enabled = buddyEnabled, status = buddy.connectionState.status,
                detail = buddy.detail ?: buddy.connectionState.detail, versionName = buddy.metadata?.versionName,
                configurationPackage = buddy.configurationTarget?.packageName,
                configurationActivity = buddy.configurationTarget?.className,
                tools = buddy.tools.filter { it.name in setOf("workbuddy_chat", "workbuddy_files") }.map {
                    ExtensionToolSummary(it.name, it.description, it.riskLevel,
                        buddyEnabled && (it.name == "workbuddy_chat" || catalog.workBuddyFilesEnabled))
                },
            ),
            homeAssistant = ExtensionProviderSummary(
                installed = homeAssistant.installed, trusted = homeAssistant.trusted, connected = homeAssistant.connected,
                enabled = catalog.homeAssistantEnabled && homeAssistant.connected,
                status = homeAssistant.connectionState.status,
                detail = homeAssistant.detail ?: homeAssistant.connectionState.detail,
                versionName = homeAssistant.metadata?.versionName,
                configurationPackage = homeAssistant.configurationTarget?.packageName,
                configurationActivity = homeAssistant.configurationTarget?.className,
                tools = homeAssistant.tools.map {
                    ExtensionToolSummary(it.name, it.description, it.riskLevel,
                        catalog.homeAssistantToolsEnabled[it.name] ?: it.defaultEnabled)
                },
            ),
        )
    }

    override suspend fun setBuiltInEnabled(
        name: String,
        enabled: Boolean,
    ): ToolCatalogSummary {
        require(name != "recall_memory") { "Memory Recall is managed by Daily journal in Settings" }
        require(BUILT_IN_TOOLS.any { it.name == name }) {
            "Unknown built-in tool"
        }
        updateCatalog { catalog ->
            catalog.copy(
                builtInEnabled = catalog.builtInEnabled + (name to enabled),
            )
        }
        return loadSummary()
    }

    override suspend fun authorizeFeishu(
        credentials: FeishuAppCredentials,
        openAuthorization: suspend (String) -> Unit,
    ): ToolCatalogSummary {
        check(feishuAuthorizationMutex.tryLock()) { "Feishu authorization is already running." }
        try {
            val revision = UUID.randomUUID().toString()
            updateCatalog { catalog ->
                catalog.copy(servers = catalog.servers.map {
                    if (it.id == FEISHU_SERVER_ID) it.disconnectedFeishu(revision) else it
                })
            }
            val tokens = feishuOAuthClient.authorize(credentials, openAuthorization)
            validateFeishuToken(tokens)
            val receivedAt = nowMillis()
            val definitions = mcpClient.listTools(feishuRuntime(tokens.accessToken, FEISHU_DOCUMENT_TOOLS))
                .filter { it.name in FEISHU_DOCUMENT_TOOLS }
                .distinctBy { it.name }
                .map { it.withBundledEnglishDescription(AgentResources.catalog.feishuDescriptions) }
            if (definitions.map { it.name }.toSet() != FEISHU_DOCUMENT_TOOLS) {
                throw McpAuthenticationException(
                    "Feishu document tools are missing. Check user permissions and app publication, then reconnect.",
                )
            }
            currentCoroutineContext().ensureActive()
            updateCatalog { catalog ->
                catalog.copy(servers = catalog.servers.map { server ->
                    if (server.id == FEISHU_SERVER_ID && server.connectionRevision == revision) {
                        server.withFeishuTokens(tokens, receivedAt).copy(
                            enabled = true,
                            oauthClientId = credentials.appId,
                            oauthClientSecret = encrypt(credentials.appSecret),
                            tools = definitions.map { PersistedMcpTool(it, enabled = true) },
                        )
                    } else server
                })
            }
            val current = loadCatalog().servers.first { it.id == FEISHU_SERVER_ID }
            check(current.connectionRevision == revision && current.isConnected()) {
                "Feishu connection changed. Return to Tools and authorize again."
            }
            return loadSummary()
        } finally {
            feishuAuthorizationMutex.unlock()
        }
    }

    override suspend fun disconnectFeishu(): ToolCatalogSummary {
        updateCatalog { catalog ->
            catalog.copy(servers = catalog.servers.map {
                if (it.id == FEISHU_SERVER_ID) it.disconnectedFeishu() else it
            })
        }
        return loadSummary()
    }

    private fun PersistedMcpServer.disconnectedFeishu(
        revision: String = UUID.randomUUID().toString(),
    ): PersistedMcpServer = copy(
        enabled = false, accessToken = null, refreshToken = null,
        oauthClientId = null, oauthClientSecret = null, oauthTokenEndpoint = null,
        tokenExpiresAtEpochMillis = null, refreshExpiresAtEpochMillis = null,
        grantedScopes = emptySet(), tools = emptyList(),
        connectionRevision = revision, registryRevision = revision,
    )

    private fun PersistedMcpServer.withFeishuTokens(
        tokens: FeishuTokenResponse,
        receivedAt: Long,
    ): PersistedMcpServer = copy(
        accessToken = encrypt(tokens.accessToken),
        refreshToken = encrypt(tokens.refreshToken),
        tokenExpiresAtEpochMillis = receivedAt + tokens.expiresIn * 1_000,
        refreshExpiresAtEpochMillis = receivedAt + tokens.refreshExpiresIn * 1_000,
        grantedScopes = tokens.scope.split(' ').toSet(),
    )

    private fun feishuRuntime(token: String, tools: Set<String>): McpServerRuntime =
        McpServerRuntime(
            id = FEISHU_SERVER_ID, name = "Feishu MCP", endpoint = FEISHU_MCP_ENDPOINT,
            accessToken = token, authorizationHeader = null, feishuAllowedTools = tools,
        )

    private suspend fun runtimeFeishu(
        revision: String,
        registryRevision: String,
        toolName: String,
    ): McpServerRuntime? = feishuRefreshMutex.withLock {
        var server = loadCatalog().servers.first { it.id == FEISHU_SERVER_ID }
        if (!server.enabled || server.connectionRevision != revision || server.registryRevision != registryRevision ||
            server.tools.none { it.enabled && it.definition.name == toolName } ||
            toolName !in FEISHU_DOCUMENT_TOOLS
        ) return@withLock null
        if (!server.isConnected() || !server.grantedScopes.containsAll(FEISHU_SCOPES)) {
            throw McpAuthenticationException(FEISHU_RECONNECT)
        }
        if ((server.tokenExpiresAtEpochMillis ?: 0) <= nowMillis() + TOKEN_REFRESH_WINDOW_MS) {
            val old = server
            val refresh = old.refreshToken
            val appId = old.oauthClientId
            val secret = old.oauthClientSecret
            if (refresh == null || appId == null || secret == null ||
                (old.refreshExpiresAtEpochMillis ?: 0) <= nowMillis()
            ) {
                clearFeishuRevision(revision)
                throw McpAuthenticationException(FEISHU_RECONNECT)
            }
            // Reserve the single-use refresh token before sending it. A crash or ambiguous network
            // outcome must require authorization, never replay a possibly consumed token.
            updateCatalog { catalog ->
                catalog.copy(servers = catalog.servers.map {
                    if (it.id == FEISHU_SERVER_ID && it.connectionRevision == revision) {
                        it.copy(refreshToken = null, accessToken = null)
                    } else it
                })
            }
            var committed = false
            try {
                val tokens = feishuOAuthClient.refresh(
                    FeishuAppCredentials(appId, decrypt(secret)), decrypt(refresh),
                )
                validateFeishuToken(tokens)
                withContext(NonCancellable) {
                    updateCatalog { catalog ->
                        catalog.copy(servers = catalog.servers.map {
                            if (it.id == FEISHU_SERVER_ID && it.connectionRevision == revision) {
                                it.withFeishuTokens(tokens, nowMillis())
                            } else it
                        })
                    }
                    committed = true
                }
            } finally {
                if (!committed) withContext(NonCancellable) { clearFeishuRevision(revision) }
            }
            server = loadCatalog().servers.first { it.id == FEISHU_SERVER_ID }
        }
        if (!server.enabled || server.connectionRevision != revision || server.registryRevision != registryRevision ||
            server.tools.none { it.enabled && it.definition.name == toolName }
        ) return@withLock null
        val token = server.accessToken ?: throw McpAuthenticationException(FEISHU_RECONNECT)
        feishuRuntime(decrypt(token), setOf(toolName))
    }

    private suspend fun clearFeishuRevision(revision: String) {
        updateCatalog { catalog ->
            catalog.copy(servers = catalog.servers.map {
                if (it.id == FEISHU_SERVER_ID && it.connectionRevision == revision) {
                    it.disconnectedFeishu()
                } else it
            })
        }
    }

    override suspend fun beginNotionAuthorization(): String {
        val metadata = oauthClient.discover(NOTION_MCP_ENDPOINT)
        val client = oauthClient.register(
            metadata = metadata,
            redirectUri = NOTION_REDIRECT_URI,
        )
        val verifier = randomUrlSafe(32)
        val state = randomUrlSafe(32)
        val pending = PendingOAuthRecord(
            state = state,
            verifier = encrypt(verifier),
            clientId = client.clientId,
            clientSecret = client.clientSecret?.let(::encrypt),
            authorizationEndpoint = metadata.authorizationEndpoint,
            tokenEndpoint = metadata.tokenEndpoint,
            createdAtEpochMillis = nowMillis(),
        )
        updateCatalog { catalog ->
            catalog.withBuiltInServers().copy(pendingNotionOAuth = pending)
        }
        return oauthClient.authorizationUrl(
            authorizationEndpoint = metadata.authorizationEndpoint,
            clientId = client.clientId,
            redirectUri = NOTION_REDIRECT_URI,
            state = state,
            codeChallenge = sha256UrlSafe(verifier),
            resource = NOTION_MCP_RESOURCE,
            scope = metadata.scopes.firstOrNull() ?: "default",
        )
    }

    override suspend fun completeNotionAuthorization(
        callbackUri: String,
    ): ToolCatalogSummary {
        val uri = callbackUri.toUri()
        require(
            uri.scheme == "mochi" &&
                uri.host == "oauth" &&
                uri.path == "/notion",
        ) {
            "Notion authorization callback is invalid"
        }
        val error = uri.getQueryParameter("error")
        if (error != null) {
            throw IllegalArgumentException(
                uri.getQueryParameter("error_description")
                    ?: "Notion authorization was cancelled",
            )
        }
        val code = uri.getQueryParameter("code")
            ?: throw IllegalArgumentException(
                "Notion authorization code is missing",
            )
        val state = uri.getQueryParameter("state")
            ?: throw IllegalArgumentException(
                "Notion authorization state is missing",
            )
        val catalog = loadCatalog().withBuiltInServers()
        val pending = catalog.pendingNotionOAuth
            ?: throw IllegalArgumentException(
                "No Notion authorization request is pending",
            )
        require(pending.state == state) {
            "Notion authorization state did not match"
        }
        require(
            nowMillis() - pending.createdAtEpochMillis <= OAUTH_PENDING_MAX_AGE_MS,
        ) {
            "Notion authorization request expired"
        }
        val tokens = oauthClient.exchange(
            tokenEndpoint = pending.tokenEndpoint,
            code = code,
            codeVerifier = decrypt(pending.verifier),
            clientId = pending.clientId,
            clientSecret = pending.clientSecret?.let(::decrypt),
            redirectUri = NOTION_REDIRECT_URI,
            resource = NOTION_MCP_RESOURCE,
        )
        val runtime = McpServerRuntime(
            id = NOTION_SERVER_ID,
            name = "Notion",
            endpoint = NOTION_MCP_ENDPOINT,
            accessToken = tokens.accessToken,
        )
        val tools = mcpClient.listTools(runtime)
        val record = catalog.servers.first { it.id == NOTION_SERVER_ID }
        val enabledNames = tools.map(McpRemoteTool::name)
            .filter { it in DEFAULT_NOTION_TOOLS }
            .toSet()
        updateCatalog {
            catalog.copy(
                pendingNotionOAuth = null,
                servers = catalog.servers.map { server ->
                    if (server.id == NOTION_SERVER_ID) {
                        record.copy(
                            enabled = true,
                            accessToken = encrypt(tokens.accessToken),
                            refreshToken =
                                tokens.refreshToken?.let(::encrypt),
                            tokenExpiresAtEpochMillis =
                                tokens.expiresInSeconds?.let {
                                    nowMillis() + it * 1_000L
                                },
                            oauthClientId = pending.clientId,
                            oauthClientSecret = pending.clientSecret,
                            oauthTokenEndpoint = pending.tokenEndpoint,
                            toolDefaultsVersion =
                                BUILT_IN_TOOL_DEFAULTS_VERSION,
                            tools = tools.map { tool ->
                                PersistedMcpTool(
                                    definition = tool,
                                    enabled = tool.name in enabledNames,
                                )
                            },
                        )
                    } else {
                        server
                    }
                },
            )
        }
        return loadSummary()
    }

    override suspend fun disconnectNotion(): ToolCatalogSummary {
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            catalog.copy(
                pendingNotionOAuth = null,
                servers = catalog.servers.map { server ->
                    if (server.id == NOTION_SERVER_ID) {
                        server.copy(
                            enabled = false,
                            accessToken = null,
                            refreshToken = null,
                            tokenExpiresAtEpochMillis = null,
                            oauthClientId = null,
                            oauthClientSecret = null,
                            oauthTokenEndpoint = null,
                            tools = emptyList(),
                        )
                    } else {
                        server
                    }
                },
            )
        }
        return loadSummary()
    }

    override suspend fun configureTencentDocs(
        token: String,
    ): ToolCatalogSummary {
        val normalized = token.trim()
        require(normalized.isNotEmpty()) {
            "Tencent Docs token is required"
        }
        require(normalized.length <= MAX_MCP_TOKEN_CHARS) {
            "Tencent Docs token is too long"
        }
        val runtime = McpServerRuntime(
            id = TENCENT_DOCS_SERVER_ID,
            name = "Tencent Docs",
            endpoint = TENCENT_DOCS_MCP_ENDPOINT,
            accessToken = normalized,
            authorizationHeader = normalized,
        )
        val tools = selectTencentDocsTools(mcpClient.listTools(runtime))
        val enabledNames = tools.map(McpRemoteTool::name)
            .filter { it in DEFAULT_TENCENT_DOCS_TOOLS }
            .toSet()
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            catalog.copy(
                servers = catalog.servers.map { server ->
                    if (server.id == TENCENT_DOCS_SERVER_ID) {
                        server.copy(
                            enabled = true,
                            accessToken = encrypt(normalized),
                            toolSelectionVersion = TENCENT_DOCS_CATALOG_VERSION,
                            toolDefaultsVersion =
                                BUILT_IN_TOOL_DEFAULTS_VERSION,
                            tools = tools.map { tool ->
                                PersistedMcpTool(
                                    definition =
                                        tool.withTencentEnglishDescription(),
                                    enabled =
                                        tool.name in DEFAULT_TENCENT_DOCS_TOOLS,
                                )
                            },
                        )
                    } else {
                        server
                    }
                },
            )
        }
        return loadSummary()
    }

    override suspend fun disconnectTencentDocs(): ToolCatalogSummary {
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            catalog.copy(
                servers = catalog.servers.map { server ->
                    if (server.id == TENCENT_DOCS_SERVER_ID) {
                        server.copy(
                            enabled = false,
                            accessToken = null,
                            tools = emptyList(),
                        )
                    } else {
                        server
                    }
                },
            )
        }
        return loadSummary()
    }

    override suspend fun connectDingTalk(openAuthorization: suspend (String) -> Unit): ToolCatalogSummary {
        val revision = UUID.randomUUID().toString()
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            catalog.copy(servers = catalog.servers.map {
                if (it.id == DINGTALK_SERVER_ID) it.copy(connectionRevision = revision, registryRevision = revision) else it
            })
        }
        val tokens = dingTalkOAuthClient.authorize(openAuthorization)
        val expiresAt = nowMillis() + tokens.expiresIn * 1000
        val tools = mcpClient.listTools(McpServerRuntime(
            DINGTALK_SERVER_ID, "DingTalk", DINGTALK_MCP_ORIGIN, tokens.accessToken, "Bearer ${tokens.accessToken}",
        )).filter { tool ->
            DingTalkService.forTool(tool.name)?.let { it.accepts(tool.name.removePrefix(it.toolPrefix)) } == true
        }.map { tool ->
            val service = requireNotNull(DingTalkService.forTool(tool.name))
            val remoteName = tool.name.removePrefix(service.toolPrefix)
            val descriptions = if (service == DingTalkService.DOCUMENTS) AgentResources.catalog.dingTalkDocumentDescriptions
                else AgentResources.catalog.dingTalkChatDescriptions
            tool.copy(name = remoteName).withBundledEnglishDescription(descriptions).copy(name = tool.name)
        }
        require(DingTalkService.entries.all { service -> tools.any { it.name.startsWith(service.toolPrefix) } }) {
            DINGTALK_DOCUMENTS_UNAVAILABLE
        }
        currentCoroutineContext().ensureActive()
        val access = encrypt(tokens.accessToken)
        val refresh = encrypt(tokens.refreshToken)
        val identity = tokens.identity?.let(::encrypt)
        updateCatalog { existing ->
            val current = existing.servers.single { it.id == DINGTALK_SERVER_ID }
            check(current.connectionRevision == revision && current.registryRevision == revision) { DINGTALK_ACCESS_CHANGED }
            val previous = current.tools.associateBy { it.definition.name }
            existing.copy(servers = existing.servers.filter { DingTalkService.forId(it.id) == null }.map {
                if (it.id != DINGTALK_SERVER_ID) it else it.copy(
                    enabled = true, accessToken = access, refreshToken = refresh,
                    oauthClientId = tokens.clientId, oauthIdentity = identity, tokenExpiresAtEpochMillis = expiresAt,
                    dingTalkAccessCheckPending = false,
                    tools = tools.map { tool -> PersistedMcpTool(
                        definition = tool,
                        enabled = previous[tool.name]?.enabled ?: (
                            tool.name.startsWith(DingTalkService.DOCUMENTS.toolPrefix) &&
                                tool.name != "dingtalk_docs_delete_document_block"),
                    ) },
                )
            })
        }
        return loadSummary()
    }

    override suspend fun disconnectDingTalk(): ToolCatalogSummary {
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            catalog.copy(servers = catalog.servers.filter { DingTalkService.forId(it.id) == null }.map {
                if (it.id != DINGTALK_SERVER_ID) it else it.copy(
                    enabled = false, accessToken = null, refreshToken = null, oauthIdentity = null,
                    oauthClientId = null, tokenExpiresAtEpochMillis = null, tools = emptyList(),
                    dingTalkAccessCheckPending = false,
                    connectionRevision = UUID.randomUUID().toString(),
                    registryRevision = UUID.randomUUID().toString(),
                )
            })
        }
        return loadSummary()
    }

    override suspend fun configureAmap(
        webServiceKey: String,
        securityKey: String,
    ): ToolCatalogSummary {
        val credentials = AmapCredentials(
            webServiceKey = webServiceKey.trim(),
            securityKey = securityKey.trim().ifEmpty { null },
        )
        require(credentials.webServiceKey.isNotEmpty()) {
            "Amap Web Service Key is required"
        }
        require(
            credentials.webServiceKey.length <= MAX_MAP_CREDENTIAL_CHARS &&
                (
                    credentials.securityKey?.length
                        ?: 0
                ) <= MAX_MAP_CREDENTIAL_CHARS,
        ) {
            "Amap credentials are too long"
        }
        updateCatalog { catalog ->
            catalog.copy(
                amapCredentials = encrypt(json.encodeToString(credentials)),
                amapEnabled = true,
            )
        }
        return loadSummary()
    }

    override suspend fun disconnectAmap(): ToolCatalogSummary {
        updateCatalog { catalog ->
            catalog.copy(
                amapCredentials = null,
                amapEnabled = false,
            )
        }
        return loadSummary()
    }

    override suspend fun setAmapEnabled(
        enabled: Boolean,
    ): ToolCatalogSummary {
        updateCatalog { catalog ->
            if (enabled) {
                require(catalog.amapCredentials != null) {
                    "Configure Amap before enabling it"
                }
            }
            catalog.copy(amapEnabled = enabled)
        }
        return loadSummary()
    }

    override suspend fun loadAmapCredentials(): AmapCredentials? {
        val catalog = loadCatalog()
        if (!catalog.amapEnabled) {
            return null
        }
        val raw = catalog.amapCredentials?.let(::decrypt) ?: return null
        return try {
            json.decodeFromString<AmapCredentials>(raw)
        } catch (error: SerializationException) {
            throw IllegalStateException("Stored Amap credentials are invalid", error)
        }
    }

    override suspend fun exportSharedTools(
        selection: ToolShareSelection,
    ): SharedToolProviders {
        val catalog = loadCatalog().withBuiltInServers()
        val manualServers = catalog.servers.filter {
            it.id in selection.manualMcpServerIds
        }
        require(
            manualServers.size == selection.manualMcpServerIds.size &&
                manualServers.none(PersistedMcpServer::builtIn),
        ) {
            "A selected MCP server is not available"
        }
        val amap = if (selection.includeAmap) {
            val raw = catalog.amapCredentials?.let(::decrypt)
                ?: throw IllegalArgumentException(
                    "Configure Amap before sharing it",
                )
            val credentials = try {
                json.decodeFromString<AmapCredentials>(raw)
            } catch (error: SerializationException) {
                throw IllegalStateException(
                    "Stored Amap credentials are invalid",
                    error,
                )
            }
            SharedAmapProvider(
                credentials = credentials,
                enabledToolNames = BUILT_IN_TOOLS
                    .filter(BuiltInToolDescriptor::isAmapTool)
                    .filter {
                        catalog.builtInEnabled[it.name] ?: it.defaultEnabled
                    }
                    .mapTo(mutableSetOf(), BuiltInToolDescriptor::name),
            )
        } else {
            null
        }
        val tencentDocs = if (selection.includeTencentDocs) {
            val server = catalog.servers.first {
                it.id == TENCENT_DOCS_SERVER_ID
            }
            val token = server.accessToken?.let(::decrypt)
                ?: throw IllegalArgumentException(
                    "Configure Tencent Docs before sharing it",
                )
            SharedTencentDocsProvider(
                token = token,
                enabledToolNames = server.tools
                    .filter(PersistedMcpTool::enabled)
                    .mapTo(mutableSetOf()) { it.definition.name },
            )
        } else {
            null
        }
        return SharedToolProviders(
            amap = amap,
            tencentDocs = tencentDocs,
            manualMcpServers = manualServers.map { server ->
                SharedManualMcpServer(
                    name = server.name,
                    endpoint = server.endpoint,
                    bearerToken = server.accessToken?.let(::decrypt),
                    enabledToolNames = server.tools
                        .filter(PersistedMcpTool::enabled)
                        .mapTo(mutableSetOf()) { it.definition.name },
                )
            },
        )
    }

    override suspend fun prepareSharedTools(
        providers: SharedToolProviders,
    ): PreparedSharedToolImport {
        require(providers.manualMcpServers.size <= MAX_SHARED_MCP_SERVERS) {
            "Too many shared MCP servers"
        }
        providers.amap?.credentials?.let(::validateAmapCredentials)
        val normalizedTencent = providers.tencentDocs?.let { shared ->
            val token = shared.token.trim()
            require(token.isNotEmpty()) {
                "Shared Tencent Docs token is required"
            }
            require(token.length <= MAX_MCP_TOKEN_CHARS) {
                "Shared Tencent Docs token is too long"
            }
            val runtime = McpServerRuntime(
                id = TENCENT_DOCS_SERVER_ID,
                name = "Tencent Docs",
                endpoint = TENCENT_DOCS_MCP_ENDPOINT,
                accessToken = token,
                authorizationHeader = token,
            )
            shared.copy(token = token) to
                selectTencentDocsTools(mcpClient.listTools(runtime))
        }
        val preparedManual = providers.manualMcpServers.map { shared ->
            val name = shared.name.trim()
            require(name.isNotEmpty() && name.length <= MAX_SERVER_NAME_CHARS) {
                "Shared MCP server name is invalid"
            }
            val endpoint = manualMcpEndpoint(shared.endpoint)
            val token = shared.bearerToken?.trim()?.takeIf(String::isNotEmpty)
            require((token?.length ?: 0) <= MAX_MCP_TOKEN_CHARS) {
                "Shared MCP token is too long"
            }
            val runtime = McpServerRuntime(
                id = "manual-${UUID.randomUUID()}",
                name = name,
                endpoint = endpoint,
                accessToken = token,
            )
            val tools = mcpClient.listTools(runtime)
            PreparedSharedManualMcpServer(
                id = runtime.id,
                name = name,
                endpoint = endpoint,
                bearerToken = token,
                enabledToolNames = shared.enabledToolNames,
                tools = tools,
            )
        }
        require(
            preparedManual.map { it.endpoint }.distinct().size ==
                preparedManual.size,
        ) {
            "Shared MCP servers contain duplicate endpoints"
        }
        val normalizedAmap = providers.amap?.let { shared ->
            shared.copy(
                credentials = AmapCredentials(
                    webServiceKey =
                        shared.credentials.webServiceKey.trim(),
                    securityKey = shared.credentials.securityKey
                        ?.trim()
                        ?.takeIf(String::isNotEmpty),
                ),
            )
        }
        return PreparedSharedToolImport(
            providers = providers.copy(
                amap = normalizedAmap,
                tencentDocs = normalizedTencent?.first,
                manualMcpServers = preparedManual.map { server ->
                    SharedManualMcpServer(
                        name = server.name,
                        endpoint = server.endpoint,
                        bearerToken = server.bearerToken,
                        enabledToolNames = server.enabledToolNames,
                    )
                },
            ),
            tencentTools = normalizedTencent?.second,
            manualServers = preparedManual,
        )
    }

    override suspend fun applySharedTools(
        prepared: PreparedSharedToolImport,
    ): ToolCatalogSummary {
        val providers = prepared.providers
        val importedTencent = prepared.tencentTools?.map { tool ->
            PersistedMcpTool(
                definition = tool.withTencentEnglishDescription(),
                enabled = tool.name in
                    providers.tencentDocs.orEmptyEnabledToolNames(),
            )
        }
        val importedManual = prepared.manualServers.map { shared ->
            PersistedMcpServer(
                id = shared.id,
                name = shared.name,
                endpoint = shared.endpoint,
                builtIn = false,
                enabled = true,
                authMode = if (shared.bearerToken == null) {
                    McpAuthMode.NONE
                } else {
                    McpAuthMode.BEARER
                },
                accessToken = shared.bearerToken?.let(::encrypt),
                tools = shared.tools.map { tool ->
                    PersistedMcpTool(
                        definition = tool,
                        enabled = tool.name in shared.enabledToolNames,
                    )
                },
            )
        }
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            val importedEndpoints = importedManual.mapTo(mutableSetOf()) {
                it.endpoint
            }
            val servers = catalog.servers
                .filter { it.builtIn || it.endpoint !in importedEndpoints }
                .map { server ->
                    if (
                        server.id == TENCENT_DOCS_SERVER_ID &&
                        providers.tencentDocs != null &&
                        importedTencent != null
                    ) {
                        server.copy(
                            enabled = true,
                            accessToken = encrypt(providers.tencentDocs.token),
                            toolSelectionVersion = TENCENT_DOCS_CATALOG_VERSION,
                            toolDefaultsVersion =
                                BUILT_IN_TOOL_DEFAULTS_VERSION,
                            tools = importedTencent,
                        )
                    } else {
                        server
                    }
                } + importedManual
            val amapEnabled = providers.amap != null || catalog.amapEnabled
            val amapCredentials = providers.amap?.credentials?.let {
                encrypt(json.encodeToString(it))
            } ?: catalog.amapCredentials
            val builtInEnabled = providers.amap?.let { shared ->
                catalog.builtInEnabled + BUILT_IN_TOOLS
                    .filter(BuiltInToolDescriptor::isAmapTool)
                    .associate { descriptor ->
                        descriptor.name to
                            (descriptor.name in shared.enabledToolNames)
                    }
            } ?: catalog.builtInEnabled
            catalog.copy(
                builtInEnabled = builtInEnabled,
                amapCredentials = amapCredentials,
                amapEnabled = amapEnabled,
                servers = servers,
            )
        }
        return loadSummary()
    }

    private fun SharedTencentDocsProvider?.orEmptyEnabledToolNames():
        Set<String> = this?.enabledToolNames.orEmpty()

    private fun validateAmapCredentials(credentials: AmapCredentials) {
        require(credentials.webServiceKey.isNotBlank()) {
            "Shared Amap Web Service Key is required"
        }
        require(
            credentials.webServiceKey.length <= MAX_MAP_CREDENTIAL_CHARS &&
                (credentials.securityKey?.length ?: 0) <=
                MAX_MAP_CREDENTIAL_CHARS,
        ) {
            "Shared Amap credentials are too long"
        }
    }

    override suspend fun setAgentBrowserEnabled(
        enabled: Boolean,
    ): ToolCatalogSummary {
        updateCatalog { catalog ->
            catalog.copy(agentBrowserEnabled = enabled)
        }
        return loadSummary()
    }

    override suspend fun setMediaEnabled(enabled: Boolean): ToolCatalogSummary {
        updateCatalog { it.copy(mediaEnabled = enabled) }
        return loadSummary()
    }

    override suspend fun setAppControlEnabled(enabled: Boolean): ToolCatalogSummary {
        updateCatalog { it.copy(appControlEnabled = enabled) }
        return loadSummary()
    }

    override suspend fun mediaAppPackages(): Set<String>? = loadCatalog().mediaAppPackages

    override suspend fun setMediaAppPackages(packages: Set<String>): ToolCatalogSummary {
        require(packages.size <= 200 && packages.all { it.length <= 200 && it.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) })
        updateCatalog { it.copy(mediaAppPackages = packages) }
        return loadSummary()
    }

    override suspend fun setMijiaEnabled(enabled: Boolean): ToolCatalogSummary {
        if (enabled) {
            require(extensionClient.snapshot().connected) {
                "Connect Mi Home before enabling its Tools"
            }
        }
        updateCatalog { catalog ->
            catalog.copy(mijiaEnabled = enabled)
        }
        return loadSummary()
    }

    override suspend fun setMijiaToolEnabled(
        name: String,
        enabled: Boolean,
    ): ToolCatalogSummary {
        val snapshot = extensionClient.snapshot()
        require(snapshot.tools.any { it.name == name }) {
            "Unknown Mi Home Tool"
        }
        updateCatalog { catalog ->
            catalog.copy(
                mijiaToolsEnabled = catalog.mijiaToolsEnabled +
                    (name to enabled),
            )
        }
        return loadSummary()
    }

    override suspend fun disconnectMijia(): ToolCatalogSummary {
        extensionClient.disconnect()
        updateCatalog { catalog ->
            catalog.copy(mijiaEnabled = false)
        }
        return loadSummary()
    }

    override suspend fun addManualServer(
        input: ManualMcpServerInput,
    ): ToolCatalogSummary {
        val name = input.name.trim()
        require(name.isNotEmpty()) { "MCP server name is required" }
        require(name.length <= MAX_SERVER_NAME_CHARS) {
            "MCP server name is too long"
        }
        val endpoint = manualMcpEndpoint(input.endpoint)
        val token = input.bearerToken?.trim()?.takeIf(String::isNotEmpty)
        val id = "manual-${UUID.randomUUID()}"
        val runtime = McpServerRuntime(
            id = id,
            name = name,
            endpoint = endpoint,
            accessToken = token,
        )
        val tools = mcpClient.listTools(runtime)
        updateCatalog { catalog ->
            catalog.copy(
                servers = catalog.withBuiltInServers().servers +
                    PersistedMcpServer(
                        id = id,
                        name = name,
                        endpoint = endpoint,
                        builtIn = false,
                        enabled = false,
                        authMode = if (token == null) {
                            McpAuthMode.NONE
                        } else {
                            McpAuthMode.BEARER
                        },
                        accessToken = token?.let(::encrypt),
                        tools = tools.map {
                            PersistedMcpTool(
                                definition = it,
                                enabled = false,
                            )
                        },
                    ),
            )
        }
        return loadSummary()
    }

    override suspend fun removeManualServer(id: String): ToolCatalogSummary {
        require(
            id != NOTION_SERVER_ID &&
                id != TENCENT_DOCS_SERVER_ID &&
                id != FEISHU_SERVER_ID && id != DINGTALK_SERVER_ID && DingTalkService.forId(id) == null,
        ) {
            "Built-in MCP servers cannot be removed"
        }
        updateCatalog { catalog ->
            catalog.copy(servers = catalog.servers.filterNot { it.id == id })
        }
        return loadSummary()
    }

    override suspend fun setServerEnabled(
        id: String,
        enabled: Boolean,
    ): ToolCatalogSummary {
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            catalog.copy(
                servers = catalog.servers.map { server ->
                    if (server.id == id) {
                        if (enabled) {
                            require(server.isConnected()) {
                                "Configure authorization before enabling this server"
                            }
                        }
                        server.copy(
                            enabled = enabled,
                            registryRevision = if (id == FEISHU_SERVER_ID || id == DINGTALK_SERVER_ID) {
                                UUID.randomUUID().toString()
                            } else server.registryRevision,
                        )
                    } else {
                        server
                    }
                },
            )
        }
        return loadSummary()
    }

    override suspend fun setMcpToolEnabled(
        serverId: String,
        remoteName: String,
        enabled: Boolean,
    ): ToolCatalogSummary {
        updateCatalog { existing ->
            val catalog = existing.withBuiltInServers()
            catalog.copy(
                servers = catalog.servers.map { server ->
                    if (server.id == serverId) {
                        server.copy(
                            registryRevision = if (serverId == FEISHU_SERVER_ID || serverId == DINGTALK_SERVER_ID) {
                                UUID.randomUUID().toString()
                            } else server.registryRevision,
                            tools = server.tools.map { tool ->
                                if (tool.definition.name == remoteName) {
                                    tool.copy(enabled = enabled)
                                } else {
                                    tool
                                }
                            },
                        )
                    } else {
                        server
                    }
                },
            )
        }
        return loadSummary()
    }

    override suspend fun isBuiltInEnabled(name: String): Boolean {
        if (name == "recall_memory") return journalEnabled()
        val descriptor = BUILT_IN_TOOLS.firstOrNull { it.name == name }
            ?: return false
        return loadCatalog().isBuiltInEnabled(descriptor)
    }

    private fun PersistedToolCatalog.isBuiltInEnabled(descriptor: BuiltInToolDescriptor): Boolean {
        if (descriptor.isAgentBrowserTool() && !agentBrowserEnabled) {
            return false
        }
        if (descriptor.isMediaTool() && !mediaEnabled) {
            return false
        }
        if (descriptor.isAppControlTool() && appControlEnabled != true) {
            return false
        }
        return builtInEnabled[descriptor.name] ?: descriptor.defaultEnabled
    }

    override suspend fun loadEnabledMcpTools(): List<AgentTool> {
        val catalog = loadCatalog().withBuiltInServers()
        return catalog.loadEnabledMcpTools { _, _ ->
            true
        }
    }

    override suspend fun isToolAvailable(name: String): Boolean =
        name in availableToolNames(setOf(name))

    override suspend fun availableToolNames(names: Set<String>): Set<String> {
        currentCoroutineContext().ensureActive()
        if (names.isEmpty()) return emptySet()
        val catalog = loadCatalog()
        val remaining = names.toMutableSet()
        val available = mutableSetOf<String>()
        for (descriptor in BUILT_IN_TOOLS) {
            if (!remaining.remove(descriptor.name)) continue
            val enabled = if (descriptor.name == "recall_memory") journalEnabled() else catalog.isBuiltInEnabled(descriptor)
            if (enabled && (!descriptor.isAmapTool() || catalog.amapEnabled && catalog.amapCredentials != null)) {
                available += descriptor.name
            }
        }
        val agentLinkNames = remaining.intersect(com.example.mochi_pet.core.agentlink.AGENTLINK_TOOLS.toSet())
        if (agentLinkNames.isNotEmpty()) {
            remaining -= agentLinkNames
            val state = agentLinkClient?.refresh()
            if (state != null && state.enabled && state.authorized && state.connected) {
                available += agentLinkNames.intersect(state.enabledTools)
            }
        }
        suspend fun includeExtension(
            prefix: String,
            enabled: Boolean,
            client: MochiExtensionClient,
            switches: Map<String, Boolean>,
        ) {
            if (!enabled) return
            val requested = remaining.filterTo(mutableSetOf()) { it.startsWith(prefix) }
            if (requested.isEmpty()) return
            remaining -= requested
            val snapshot = client.snapshot()
            if (snapshot.connected) {
                available += snapshot.tools.filter { it.name in requested && (switches[it.name] ?: it.defaultEnabled) }
                    .map { it.name }
            }
        }
        includeExtension("termux_", catalog.termuxEnabled, termuxClient, catalog.termuxToolsEnabled)
        includeExtension("webdav_", catalog.webdavEnabled, webdavClient, catalog.webdavToolsEnabled)
        includeExtension("ha_", catalog.homeAssistantEnabled, homeAssistantClient, catalog.homeAssistantToolsEnabled)
        if (remaining.remove("workbuddy_chat") && workBuddyUpdates.definition(catalog.workBuddyConnection) != null) {
            available += "workbuddy_chat"
        }
        if (remaining.remove("workbuddy_files") && catalog.workBuddyFilesEnabled &&
            workBuddyUpdates.definition(catalog.workBuddyConnection, "workbuddy_files") != null) {
            available += "workbuddy_files"
        }
        includeExtension("mijia_", catalog.mijiaEnabled, extensionClient, catalog.mijiaToolsEnabled)
        for (server in catalog.servers) {
            if (!server.enabled || !server.isConnected()) continue
            for (tool in server.tools) {
                if (!tool.enabled) continue
                val name = mcpToolAlias(server.id, tool.definition.name)
                if (name in remaining) available += name
            }
        }
        for (stored in catalog.restConnections) {
            if (!stored.connection.enabled) continue
            for (tool in stored.connection.tools) {
                if (!tool.enabled) continue
                val name = com.example.mochi_pet.core.rest.restToolAlias(stored.connection.id, tool.id)
                if (name in remaining) available += name
            }
        }
        currentCoroutineContext().ensureActive()
        return available
    }

    override suspend fun loadEnabledReadOnlyMcpTools(): List<AgentTool> {
        val catalog = loadCatalog().withBuiltInServers()
        return catalog.loadEnabledMcpTools { server, tool ->
            tool.definition.name in when (server.id) {
                NOTION_SERVER_ID -> READ_ONLY_NOTION_TOOLS
                TENCENT_DOCS_SERVER_ID -> READ_ONLY_TENCENT_DOCS_TOOLS
                FEISHU_SERVER_ID -> FEISHU_READ_ONLY_TOOLS
                DINGTALK_SERVER_ID -> DINGTALK_READ_ONLY_TOOLS.map { DingTalkService.DOCUMENTS.toolPrefix + it }.toSet()
                else -> emptySet()
            }
        }
    }

    override suspend fun loadEnabledExtensionTools(scope: ExtensionToolScope): List<AgentTool> {
        val catalog = loadCatalog()
        val foreground = scope == ExtensionToolScope.FOREGROUND_MAIN
        val termuxTools = if (catalog.termuxEnabled) {
            val snapshot = termuxClient.snapshot()
            val session = com.example.mochi_pet.core.extensions.TermuxToolSession(
                termuxRuntime,
            ) { name ->
                val current = loadCatalog()
                current.termuxEnabled &&
                    (current.termuxToolsEnabled[name] ?: snapshot.tools.first { it.name == name }.defaultEnabled)
            }
            if (snapshot.connected) snapshot.tools.filter {
                catalog.termuxToolsEnabled[it.name] ?: it.defaultEnabled
            }.map { session.wrap(termuxClient.agentTool(it, scope)) } else emptyList()
        } else {
            emptyList()
        }
        val webdavTools = if (foreground && catalog.webdavEnabled) {
            val snapshot = webdavClient.snapshot()
            if (snapshot.connected) snapshot.tools.filter {
                catalog.webdavToolsEnabled[it.name] ?: it.defaultEnabled
            }.map {
                val parameters = AgentToolJson.format.parseToJsonElement(it.inputSchemaJson).jsonObject
                val connection = parameters["x-webdav-connection"]?.jsonPrimitive?.content
                check(!connection.isNullOrBlank()) { "WebDAV connection identity is unavailable." }
                val definition = it.copy(inputSchemaJson = JsonObject(parameters - "x-webdav-connection").toString())
                revocableExtensionTool(webdavClient.agentTool(definition, scope), "WebDAV", "_connection_id", connection) {
                    val current = loadCatalog()
                    current.webdavEnabled && current.webdavRevision == catalog.webdavRevision
                }
            } else emptyList()
        } else emptyList()
        val homeAssistantTools = if (foreground && catalog.homeAssistantEnabled) {
            val snapshot = homeAssistantClient.snapshot()
            if (snapshot.connected) snapshot.tools.filter {
                catalog.homeAssistantToolsEnabled[it.name] ?: it.defaultEnabled
            }.map {
                val parameters = AgentToolJson.format.parseToJsonElement(it.inputSchemaJson).jsonObject
                val revision = parameters["x-ha-revision"]?.jsonPrimitive?.content
                check(!revision.isNullOrBlank()) { "Home Assistant connection identity is unavailable." }
                val definition = it.copy(inputSchemaJson = JsonObject(parameters - "x-ha-revision").toString())
                revocableExtensionTool(homeAssistantClient.agentTool(definition, scope), "Home Assistant", "_ha_revision", revision) {
                    val current = loadCatalog()
                    current.homeAssistantEnabled && current.homeAssistantRevision == catalog.homeAssistantRevision
                }
            } else emptyList()
        } else emptyList()
        val buddy = catalog.workBuddyConnection?.takeIf { foreground }?.let { connection ->
            val definition = workBuddyUpdates.definition(connection) ?: return@let null
            val delegate = workBuddyClient.agentTool(definition, scope)
            val chat = object : AgentTool by delegate {
                override suspend fun execute(
                    arguments: JsonObject,
                    context: com.example.mochi_pet.core.agent.tool.ToolExecutionContext,
                ): com.example.mochi_pet.core.agent.tool.ToolResultEnvelope {
                    val action = (arguments["action"] as? JsonPrimitive)?.content
                    if (action !in setOf("status", "list", "create", "read", "send", "cancel")) {
                        return com.example.mochi_pet.core.agent.tool.ToolResultEnvelope.error(
                            com.example.mochi_pet.core.agent.tool.ToolErrorCode.INVALID_ARGS, "Unknown WorkBuddy action.")
                    }
                    return try { delegate.execute(arguments, context) } finally {
                        if (action == "send") workBuddyUpdates.changed(enabled = true)
                    }
                }
            }
            revocableExtensionTool(chat, "WorkBuddy", "_connection", connection) {
                val current = loadCatalog()
                current.workBuddyConnection == connection && current.workBuddyRevision == catalog.workBuddyRevision
            }
        }
        val buddyFiles = catalog.workBuddyConnection?.takeIf { foreground && catalog.workBuddyFilesEnabled }?.let { connection ->
            val definition = workBuddyUpdates.definition(connection, "workbuddy_files") ?: return@let null
            val authorized: suspend () -> Boolean = {
                val current = loadCatalog()
                current.workBuddyFilesEnabled && current.workBuddyConnection == connection &&
                    current.workBuddyRevision == catalog.workBuddyRevision &&
                    current.workBuddyFilesRevision == catalog.workBuddyFilesRevision
            }
            val files = com.example.mochi_pet.core.extensions.WorkBuddyFileTool(
                workBuddyClient.agentTool(definition, scope), workBuddyClient, workBuddyWorkspace, connection, authorized)
            revocableExtensionTool(files, "WorkBuddy files", "_connection", connection, authorized)
        }
        val otherTools = termuxTools + webdavTools + homeAssistantTools + listOfNotNull(buddy, buddyFiles)
        if (!foreground || !catalog.mijiaEnabled) return otherTools
        val snapshot = extensionClient.snapshot()
        if (!snapshot.connected) return otherTools
        return otherTools + snapshot.tools
            .filter { definition ->
                catalog.mijiaToolsEnabled[definition.name]
                    ?: definition.defaultEnabled
            }
            .map { extensionClient.agentTool(it, scope) }
    }

    override suspend fun setTermuxEnabled(enabled: Boolean): ToolCatalogSummary {
        if (enabled) require(termuxClient.snapshot().connected) { "Connect Termux first." }
        termuxRuntime.invalidateSessions()
        updateCatalog {
            it.copy(termuxEnabled = enabled)
        }
        return loadSummary()
    }

    override suspend fun setTermuxToolEnabled(name: String, enabled: Boolean): ToolCatalogSummary {
        require(name in setOf("termux_exec", "termux_task")) { "Unknown Termux tool." }
        termuxRuntime.invalidateSessions()
        updateCatalog { it.copy(termuxToolsEnabled = it.termuxToolsEnabled + (name to enabled)) }
        return loadSummary()
    }

    override suspend fun disconnectTermux(): ToolCatalogSummary {
        termuxRuntime.invalidateSessions()
        updateCatalog { it.copy(termuxEnabled = false) }
        termuxClient.disconnect()
        return loadSummary()
    }

    override suspend fun setWebdavEnabled(enabled: Boolean): ToolCatalogSummary {
        if (enabled) require(webdavClient.snapshot().connected) { "Connect WebDAV first." }
        updateCatalog { it.copy(webdavEnabled = enabled, webdavRevision = UUID.randomUUID().toString()) }
        return loadSummary()
    }

    override suspend fun setWebdavToolEnabled(name: String, enabled: Boolean): ToolCatalogSummary {
        require(name in setOf("webdav_list", "webdav_read", "webdav_write", "webdav_manage", "webdav_transfer")) {
            "Unknown WebDAV tool."
        }
        updateCatalog { it.copy(webdavToolsEnabled = it.webdavToolsEnabled + (name to enabled),
            webdavRevision = UUID.randomUUID().toString()) }
        return loadSummary()
    }

    override suspend fun disconnectWebdav(): ToolCatalogSummary {
        updateCatalog { it.copy(webdavEnabled = false, webdavRevision = UUID.randomUUID().toString()) }
        webdavClient.disconnect()
        return loadSummary()
    }

    override suspend fun setWorkBuddyEnabled(enabled: Boolean): ToolCatalogSummary {
        val connection = if (enabled) {
            val snapshot = workBuddyClient.snapshot()
            require(snapshot.connected && snapshot.tools.any { it.name == "workbuddy_chat" }) { "Connect WorkBuddy first." }
            requireNotNull(snapshot.connectionState.accountLabel?.takeIf(String::isNotBlank))
        } else null
        updateCatalog { it.copy(workBuddyConnection = connection, workBuddyRevision = UUID.randomUUID().toString(),
            workBuddyFilesEnabled = it.workBuddyFilesEnabled && connection != null && connection == it.workBuddyConnection) }
        workBuddyUpdates.changed(enabled)
        return loadSummary()
    }

    override suspend fun disconnectWorkBuddy(): ToolCatalogSummary {
        setWorkBuddyEnabled(false)
        workBuddyClient.disconnect()
        return loadSummary()
    }

    override suspend fun setWorkBuddyFilesEnabled(enabled: Boolean): ToolCatalogSummary {
        if (enabled) require(workBuddyUpdates.definition(loadCatalog().workBuddyConnection, "workbuddy_files") != null) {
            "Connect and enable WorkBuddy first."
        }
        updateCatalog { it.copy(workBuddyFilesEnabled = enabled, workBuddyFilesRevision = UUID.randomUUID().toString()) }
        return loadSummary()
    }

    override suspend fun setHomeAssistantEnabled(enabled: Boolean): ToolCatalogSummary {
        if (enabled) require(homeAssistantClient.snapshot().connected) { "Connect Home Assistant first." }
        updateCatalog { it.copy(homeAssistantEnabled = enabled, homeAssistantRevision = UUID.randomUUID().toString()) }
        return loadSummary()
    }

    override suspend fun setHomeAssistantToolEnabled(name: String, enabled: Boolean): ToolCatalogSummary {
        require(homeAssistantClient.snapshot().tools.any { it.name == name }) { "Unknown Home Assistant tool." }
        updateCatalog { it.copy(homeAssistantToolsEnabled = it.homeAssistantToolsEnabled + (name to enabled),
            homeAssistantRevision = UUID.randomUUID().toString()) }
        return loadSummary()
    }

    override suspend fun disconnectHomeAssistant(): ToolCatalogSummary {
        updateCatalog { it.copy(homeAssistantEnabled = false, homeAssistantToolsEnabled = emptyMap(),
            homeAssistantRevision = UUID.randomUUID().toString()) }
        homeAssistantClient.disconnect()
        return loadSummary()
    }

    private fun revocableExtensionTool(
        delegate: AgentTool,
        provider: String,
        connectionArgument: String,
        connection: String,
        authorized: suspend () -> Boolean,
    ): AgentTool = object : AgentTool {
        override val name = delegate.name
        override val schema = delegate.schema

        override suspend fun execute(
            arguments: kotlinx.serialization.json.JsonObject,
            context: com.example.mochi_pet.core.agent.tool.ToolExecutionContext,
        ): com.example.mochi_pet.core.agent.tool.ToolResultEnvelope = kotlinx.coroutines.coroutineScope {
            fun denied() = com.example.mochi_pet.core.agent.tool.ToolResultEnvelope.error(
                com.example.mochi_pet.core.agent.tool.ToolErrorCode.PERMISSION_DENIED,
                "$provider tools were disabled or changed. Inspect any already dispatched write before retrying.",
            )
            if (!authorized()) return@coroutineScope denied()
            val operation = async {
                delegate.execute(JsonObject(arguments + (connectionArgument to JsonPrimitive(connection))), context)
            }
            val monitor = launch {
                dataStore.data.first { !authorized() }
                operation.cancel()
            }
            try {
                val result = operation.await()
                if (authorized()) result else denied()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                currentCoroutineContext().ensureActive()
                if (!authorized()) denied() else throw cancelled
            } finally {
                monitor.cancel()
            }
        }
    }

    private fun PersistedToolCatalog.loadEnabledMcpTools(
        include: (PersistedMcpServer, PersistedMcpTool) -> Boolean,
    ): List<AgentTool> =
        servers
            .filter { it.enabled && it.isConnected() }
            .flatMap { server ->
                server.tools
                    .filter(PersistedMcpTool::enabled)
                    .filter { tool -> include(server, tool) }
                    .map { tool ->
                    McpAgentTool(
                        name = mcpToolAlias(
                            serverId = server.id,
                            remoteName = tool.definition.name,
                        ),
                        remoteTool = tool.definition,
                        server = {
                            if (server.id == FEISHU_SERVER_ID) {
                                runtimeFeishu(server.connectionRevision, server.registryRevision, tool.definition.name)
                            } else if (server.id == DINGTALK_SERVER_ID) {
                                runtimeDingTalk(server.connectionRevision, server.registryRevision, tool.definition.name)
                            } else runtimeServer(server.id)
                        },
                        client = mcpClient,
                    )
                }
            }

    private suspend fun refreshTencentDocsCatalog(): Boolean = tencentCatalogMutex.withLock {
        val catalog = loadCatalog().withBuiltInServers()
        val server = catalog.servers.firstOrNull {
                it.id == TENCENT_DOCS_SERVER_ID
            } ?: return@withLock false
        if (
            !server.enabled || !server.isConnected() ||
                server.toolSelectionVersion >= TENCENT_DOCS_CATALOG_VERSION
        ) {
            return@withLock false
        }
        val token = server.accessToken?.let(::decrypt) ?: return@withLock false
        val discovered = try {
            mcpClient.listTools(
                McpServerRuntime(
                    id = server.id,
                    name = server.name,
                    endpoint = server.endpoint,
                    accessToken = token,
                    authorizationHeader = token,
                ),
            ).let(::selectTencentDocsTools)
        } catch (error: McpException) {
            return@withLock true
        } catch (error: IOException) {
            return@withLock true
        }
        updateCatalog { existing ->
            val current = existing.withBuiltInServers()
            current.copy(
                servers = current.servers.map { item ->
                    if (item.id == TENCENT_DOCS_SERVER_ID && item.enabled &&
                        item.accessToken == server.accessToken &&
                        item.toolSelectionVersion < TENCENT_DOCS_CATALOG_VERSION
                    ) {
                        val previous = item.tools.associateBy { it.definition.name }
                        item.copy(
                            toolSelectionVersion = TENCENT_DOCS_CATALOG_VERSION,
                            tools = discovered.map { tool ->
                                PersistedMcpTool(
                                    definition =
                                        tool.withTencentEnglishDescription(),
                                    enabled = previous[tool.name]?.enabled
                                        ?: (tool.name in DEFAULT_TENCENT_DOCS_TOOLS),
                                )
                            },
                        )
                    } else {
                        item
                    }
                },
            )
        }
        false
    }

    private suspend fun runtimeDingTalk(connection: String, registry: String, tool: String): McpServerRuntime? =
        dingTalkRefreshMutex.withLock {
            fun PersistedMcpServer.available() = enabled && connectionRevision == connection &&
                registryRevision == registry && tools.any { it.enabled && it.definition.name == tool }
            var server = loadCatalog().servers.firstOrNull { it.id == DINGTALK_SERVER_ID }
                ?: return@withLock null
            if (!server.available()) return@withLock null
            if ((server.tokenExpiresAtEpochMillis ?: 0) <= nowMillis() + TOKEN_REFRESH_WINDOW_MS) {
                val tokens = dingTalkOAuthClient.refresh(
                    server.oauthClientId ?: throw McpAuthenticationException(DINGTALK_RECONNECT),
                    server.refreshToken?.let(::decrypt) ?: throw McpAuthenticationException(DINGTALK_RECONNECT),
                    server.oauthIdentity?.let(::decrypt),
                )
                currentCoroutineContext().ensureActive()
                val access = encrypt(tokens.accessToken)
                val refresh = encrypt(tokens.refreshToken)
                val identity = tokens.identity?.let(::encrypt)
                updateCatalog { catalog ->
                    catalog.copy(servers = catalog.servers.map {
                        if (it.id != DINGTALK_SERVER_ID || it.connectionRevision != connection) it
                        else it.copy(accessToken = access, refreshToken = refresh, oauthIdentity = identity ?: it.oauthIdentity,
                            tokenExpiresAtEpochMillis = nowMillis() + tokens.expiresIn * 1000,
                            dingTalkAccessCheckPending = true)
                    })
                }
                server = loadCatalog().servers.first { it.id == DINGTALK_SERVER_ID }
                if (!server.available()) return@withLock null
            }
            val token = server.accessToken?.let(::decrypt) ?: throw McpAuthenticationException(DINGTALK_RECONNECT)
            if (server.dingTalkAccessCheckPending) {
                dingTalkOAuthClient.checkAccess(token)
                currentCoroutineContext().ensureActive()
                updateCatalog { catalog ->
                    catalog.copy(servers = catalog.servers.map {
                        if (it.id == DINGTALK_SERVER_ID && it.connectionRevision == connection)
                            it.copy(dingTalkAccessCheckPending = false) else it
                    })
                }
                server = loadCatalog().servers.first { it.id == DINGTALK_SERVER_ID }
                if (!server.available()) return@withLock null
            }
            McpServerRuntime(DINGTALK_SERVER_ID, server.name, DINGTALK_MCP_ORIGIN, token, "Bearer $token")
        }

    private suspend fun runtimeServer(id: String): McpServerRuntime? {
        var catalog = loadCatalog().withBuiltInServers()
        var server = catalog.servers.firstOrNull { it.id == id }
            ?: return null
        if (!server.enabled || !server.isConnected()) {
            return null
        }
        if (
            server.authMode == McpAuthMode.OAUTH &&
            server.tokenExpiresAtEpochMillis != null &&
            server.tokenExpiresAtEpochMillis <=
                nowMillis() + TOKEN_REFRESH_WINDOW_MS
        ) {
            val refreshToken = server.refreshToken?.let(::decrypt)
                ?: return null
            val refreshed = try {
                oauthClient.refresh(
                    tokenEndpoint = server.oauthTokenEndpoint
                        ?: return null,
                    refreshToken = refreshToken,
                    clientId = server.oauthClientId ?: return null,
                    clientSecret = server.oauthClientSecret?.let(::decrypt),
                    resource = NOTION_MCP_RESOURCE,
                )
            } catch (error: OAuthRequestException) {
                if (error.oauthError != "invalid_grant") {
                    throw error
                }
                clearExpiredOAuthServer(id)
                return null
            }
            updateCatalog { current ->
                current.copy(
                    servers = current.servers.map {
                        if (it.id == id) {
                            it.copy(
                                accessToken = encrypt(refreshed.accessToken),
                                refreshToken = refreshed.refreshToken
                                    ?.let(::encrypt)
                                    ?: it.refreshToken,
                                tokenExpiresAtEpochMillis =
                                    refreshed.expiresInSeconds?.let { seconds ->
                                        nowMillis() + seconds * 1_000L
                                    },
                            )
                        } else {
                            it
                        }
                    },
                )
            }
            catalog = loadCatalog().withBuiltInServers()
            server = catalog.servers.first { it.id == id }
        }
        val token = server.accessToken?.let(::decrypt)
        return McpServerRuntime(
            id = server.id,
            name = server.name,
            endpoint = server.endpoint,
            accessToken = token,
            authorizationHeader = token
                ?.let { value ->
                    if (server.authMode == McpAuthMode.TOKEN) {
                        value
                    } else {
                        "Bearer $value"
                    }
                },
        )
    }

    private suspend fun clearExpiredOAuthServer(id: String) {
        updateCatalog { current ->
            current.copy(
                servers = current.servers.map { server ->
                    if (server.id == id) {
                        server.copy(
                            enabled = false,
                            accessToken = null,
                            refreshToken = null,
                            tokenExpiresAtEpochMillis = null,
                            oauthClientId = null,
                            oauthClientSecret = null,
                            oauthTokenEndpoint = null,
                        )
                    } else {
                        server
                    }
                },
            )
        }
    }

    private suspend fun loadCatalog(): PersistedToolCatalog {
        val raw = dataStore.data.first()[CATALOG]
        if (raw.isNullOrBlank()) {
            return PersistedToolCatalog().withBuiltInServers()
        }
        return try {
            json.decodeFromString<PersistedToolCatalog>(raw)
                .withBuiltInServers()
        } catch (error: SerializationException) {
            throw IllegalStateException("Stored Tool configuration is invalid", error)
        }
    }

    private suspend fun updateCatalog(
        transform: (PersistedToolCatalog) -> PersistedToolCatalog,
    ) {
        var changedSchemas = emptyList<JsonObject>()
        dataStore.edit { preferences ->
            val raw = preferences[CATALOG]
            val current = if (raw.isNullOrBlank()) PersistedToolCatalog().withBuiltInServers()
            else try {
                json.decodeFromString<PersistedToolCatalog>(raw).withBuiltInServers()
            } catch (error: SerializationException) {
                throw IllegalStateException("Stored Tool configuration is invalid", error)
            }
            val updated = transform(current)
            val previousSchemas = current.modelSchemas().toSet()
            changedSchemas = updated.modelSchemas().filter { it !in previousSchemas }
            preferences[CATALOG] = json.encodeToString(updated)
        }
        // Translation is cancellable network work, never part of a DataStore transaction.
        prepareModelSchemas(changedSchemas)
    }

    private fun PersistedToolCatalog.modelSchemas(): List<JsonObject> =
        servers.flatMap { server ->
            server.tools.map { tool ->
                com.example.mochi_pet.core.mcp.mcpToolSchema(mcpToolAlias(server.id, tool.definition.name), tool.definition)
            }
        } + restConnections.flatMap { stored ->
            stored.connection.tools.map { com.example.mochi_pet.core.rest.restToolSchema(stored.connection, it) }
        }

    private fun PersistedToolCatalog.toSummary(
        extension: MochiExtensionSnapshot,
    ): ToolCatalogSummary =
        ToolCatalogSummary(
            restConnections = restConnections.map { RestConnectionSummary(it.connection, it.secret != null) },
            builtInTools = BUILT_IN_TOOLS
                .filterNot {
                    it.isAmapTool() || it.isAgentBrowserTool() || it.isMediaTool() || it.isAppControlTool()
                }
                .map { descriptor ->
                    toBuiltInToolSummary(descriptor)
                },
            amap = AmapProviderSummary(
                connected = amapCredentials != null,
                enabled = amapEnabled && amapCredentials != null,
                tools = BUILT_IN_TOOLS
                    .filter(BuiltInToolDescriptor::isAmapTool)
                    .map { descriptor ->
                        toBuiltInToolSummary(descriptor)
                    },
            ),
            agentBrowser = AgentBrowserProviderSummary(
                enabled = agentBrowserEnabled,
                tools = BUILT_IN_TOOLS
                    .filter(BuiltInToolDescriptor::isAgentBrowserTool)
                    .map { descriptor ->
                        toBuiltInToolSummary(descriptor)
                    },
            ),
            media = MediaProviderSummary(
                enabled = mediaEnabled,
                tools = BUILT_IN_TOOLS.filter(BuiltInToolDescriptor::isMediaTool)
                    .map { toBuiltInToolSummary(it) },
            ),
            appControl = AppControlProviderSummary(
                enabled = appControlEnabled == true,
                appPackages = mediaAppPackages,
                tools = BUILT_IN_TOOLS.filter(BuiltInToolDescriptor::isAppControlTool)
                    .map { toBuiltInToolSummary(it) },
            ),
            mijia = ExtensionProviderSummary(
                installed = extension.installed,
                trusted = extension.trusted,
                connected = extension.connected,
                enabled = mijiaEnabled && extension.connected,
                status = extension.connectionState.status,
                detail = extension.detail ?: extension.connectionState.detail,
                versionName = extension.metadata?.versionName,
                accountLabel = extension.connectionState.accountLabel,
                selectedHomeCount =
                    extension.connectionState.selectedHomeCount,
                selectedDeviceCount =
                    extension.connectionState.selectedDeviceCount,
                configurationPackage =
                    extension.configurationTarget?.packageName,
                configurationActivity =
                    extension.configurationTarget?.className,
                tools = extension.tools.map { definition ->
                    ExtensionToolSummary(
                        name = definition.name,
                        description = definition.description,
                        riskLevel = definition.riskLevel,
                        enabled = mijiaToolsEnabled[definition.name]
                            ?: definition.defaultEnabled,
                        displayName = mijiaToolDisplayName(definition.name),
                    )
                },
            ),
            servers = withBuiltInServers().servers.filter { DingTalkService.forId(it.id) == null }.map { server ->
                McpServerSummary(
                    id = server.id,
                    name = server.name,
                    endpoint = server.endpoint,
                    builtIn = server.builtIn,
                    enabled = server.enabled,
                    connected = server.isConnected(),
                    authMode = server.authMode,
                    tools = server.tools.map { tool ->
                        McpToolSummary(
                            remoteName = tool.definition.name,
                            alias = mcpToolAlias(
                                serverId = server.id,
                                remoteName = tool.definition.name,
                            ),
                            description = tool.definition.description,
                            enabled = tool.enabled,
                        )
                    },
                )
            },
        )

    private fun PersistedToolCatalog.withBuiltInServers(): PersistedToolCatalog {
        val retainedServers = servers.filterNot {
            it.id == LEGACY_DIANPING_SERVER_ID
        }
        val migratedBuiltIns = builtInEnabled.toMutableMap()
        migratedBuiltIns.remove("browser_follow_up")?.let { previous ->
            migratedBuiltIns["follow_up"] = previous && migratedBuiltIns["follow_up"] != false
        }
        if ("manage_mochi_todo" in migratedBuiltIns) {
            migratedBuiltIns["manage_mochi_calendar"] = migratedBuiltIns["manage_mochi_calendar"] != false &&
                migratedBuiltIns["manage_mochi_todo"] != false
            migratedBuiltIns.remove("manage_mochi_todo")
        }
        if (appControlEnabled == null) {
            val uiEnabled = builtInEnabled["app_ui"] ?: true
            com.example.mochi_pet.core.apps.APP_TOOL_NAMES.forEach { name ->
                migratedBuiltIns.putIfAbsent(name, uiEnabled && (name != "app_navigate" || builtInEnabled["media_open"] != false))
            }
        }
        val retainedBuiltIns = migratedBuiltIns.filterKeys { name ->
            !name.startsWith("baidu_map_") &&
                !name.startsWith("dianping_") && name != "app_ui" && name != "media_open"
        }
        val existingIds = retainedServers.mapTo(
            mutableSetOf(),
            PersistedMcpServer::id,
        )
        val missing = listOf(
            PersistedMcpServer(
                id = FEISHU_SERVER_ID,
                name = "Feishu MCP",
                endpoint = FEISHU_MCP_ENDPOINT,
                builtIn = true,
                enabled = false,
                authMode = McpAuthMode.OAUTH,
            ),
            PersistedMcpServer(
                id = NOTION_SERVER_ID,
                name = "Notion MCP",
                endpoint = NOTION_MCP_ENDPOINT,
                builtIn = true,
                enabled = false,
                authMode = McpAuthMode.OAUTH,
            ),
            PersistedMcpServer(
                id = TENCENT_DOCS_SERVER_ID,
                name = "Tencent Docs MCP",
                endpoint = TENCENT_DOCS_MCP_ENDPOINT,
                builtIn = true,
                enabled = false,
                authMode = McpAuthMode.TOKEN,
            ),
        ).plus(
            PersistedMcpServer(
                id = DINGTALK_SERVER_ID, name = "DingTalk", endpoint = DINGTALK_MCP_ORIGIN,
                builtIn = true, enabled = false, authMode = McpAuthMode.OAUTH,
            )
        ).filterNot { it.id in existingIds }
        val normalizedServers = retainedServers.map { server ->
            if (DingTalkService.forId(server.id) != null) server.copy(enabled = false)
            else server.withBuiltInToolDefaults()
        }
        if (
            missing.isEmpty() &&
            normalizedServers == servers &&
            retainedBuiltIns == builtInEnabled &&
            appControlEnabled != null
        ) {
            return this
        }
        return copy(
            builtInEnabled = retainedBuiltIns,
            appControlEnabled = appControlEnabled ?: mediaEnabled,
            servers = missing + normalizedServers,
        )
    }

    private fun PersistedMcpServer.withBuiltInToolDefaults():
        PersistedMcpServer {
        val defaults = when (id) {
            NOTION_SERVER_ID -> DEFAULT_NOTION_TOOLS
            TENCENT_DOCS_SERVER_ID -> DEFAULT_TENCENT_DOCS_TOOLS
            else -> return this
        }
        val shouldApplyDefaults =
            isConnected() &&
                toolDefaultsVersion < BUILT_IN_TOOL_DEFAULTS_VERSION
        val normalizedTools = tools.map { tool ->
            tool.copy(
                definition = if (id == TENCENT_DOCS_SERVER_ID) {
                    tool.definition.withTencentEnglishDescription()
                } else {
                    tool.definition
                },
                enabled = if (shouldApplyDefaults) {
                    tool.definition.name in defaults
                } else {
                    tool.enabled
                },
            )
        }
        return copy(
            tools = normalizedTools,
            toolDefaultsVersion = if (shouldApplyDefaults) {
                BUILT_IN_TOOL_DEFAULTS_VERSION
            } else {
                toolDefaultsVersion
            },
        )
    }

    private fun PersistedMcpServer.isConnected(): Boolean =
        when (authMode) {
            McpAuthMode.NONE -> true
            McpAuthMode.BEARER,
            McpAuthMode.TOKEN,
            McpAuthMode.OAUTH,
            -> accessToken != null
        }

    private fun encrypt(value: String): StoredSecret =
        secretCipher.encrypt(value).let {
            StoredSecret(ciphertext = it.ciphertext, iv = it.iv)
        }

    private fun decrypt(value: StoredSecret): String =
        secretCipher.decrypt(
            EncryptedSecret(
                ciphertext = value.ciphertext,
                iv = value.iv,
            ),
        )

    private fun mijiaToolDisplayName(name: String): String =
        when (name) {
            "mijia_list_devices" -> "List Mi Home Devices"
            "mijia_get_device_state" -> "Read Mi Home Device State"
            "mijia_control_device" -> "Control Mi Home Device"
            "mijia_control_television" -> "Control Mi Home Television"
            "mijia_configure_camera" -> "Configure Mi Home Camera"
            "mijia_get_latest_camera_event_image" ->
                "Get Latest Camera Event Image"
            "mijia_list_scenes" -> "List Mi Home Scenes"
            "mijia_run_scene" -> "Run Mi Home Scene"
            else -> name
        }

    private fun PersistedToolCatalog.toBuiltInToolSummary(
        descriptor: BuiltInToolDescriptor,
    ): BuiltInToolSummary =
        BuiltInToolSummary(
            name = descriptor.name,
            displayName = descriptor.displayName,
            description = descriptor.description,
            enabled = builtInEnabled[descriptor.name]
                ?: descriptor.defaultEnabled,
        )

    private companion object {
        val CATALOG = stringPreferencesKey("tools.catalog")
    }
}

class McpOAuthClient(
    client: OkHttpClient = OkHttpClient(),
) {
    private val client = client.newBuilder()
        .connectTimeout(OAUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(OAUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(OAUTH_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    suspend fun discover(resourceUrl: String): OAuthMetadata =
        withContext(Dispatchers.IO) {
            val resource = PublicWebUrlPolicy.validate(resourceUrl)
            val resourcePath = resource.encodedPath
                .takeUnless { it == "/" }
                .orEmpty()
            val resourceMetadataUrl = resource.newBuilder()
                .encodedPath(
                    "/.well-known/oauth-protected-resource$resourcePath",
                )
                .query(null)
                .build()
            val protectedResource = get<ProtectedResourceMetadata>(
                resourceMetadataUrl.toString(),
            )
            val authorizationServer =
                protectedResource.authorizationServers.firstOrNull()
                    ?: throw IllegalArgumentException(
                        "MCP server did not advertise an authorization server",
                    )
            val metadataUrl = PublicWebUrlPolicy.validate(authorizationServer)
                .newBuilder()
                .encodedPath("/.well-known/oauth-authorization-server")
                .query(null)
                .build()
            val metadata = get<AuthorizationServerMetadata>(
                metadataUrl.toString(),
            )
            OAuthMetadata(
                authorizationEndpoint = metadata.authorizationEndpoint,
                tokenEndpoint = metadata.tokenEndpoint,
                registrationEndpoint = metadata.registrationEndpoint
                    ?: throw IllegalArgumentException(
                        "MCP authorization server does not support registration",
                    ),
                scopes = metadata.scopesSupported,
            )
        }

    suspend fun register(
        metadata: OAuthMetadata,
        redirectUri: String,
    ): OAuthClientRegistration = withContext(Dispatchers.IO) {
        val payload = json.encodeToString(
            RegistrationRequest(
                clientName = "Mochi Android",
                clientUri = "https://github.com/gongpx20069/hi-mochi",
                redirectUris = listOf(redirectUri),
            ),
        )
        postJson<OAuthClientRegistration>(
            metadata.registrationEndpoint,
            payload,
        )
    }

    fun authorizationUrl(
        authorizationEndpoint: String,
        clientId: String,
        redirectUri: String,
        state: String,
        codeChallenge: String,
        resource: String,
        scope: String,
    ): String = authorizationEndpoint.toHttpUrl().newBuilder()
        .addQueryParameter("response_type", "code")
        .addQueryParameter("client_id", clientId)
        .addQueryParameter("redirect_uri", redirectUri)
        .addQueryParameter("scope", scope)
        .addQueryParameter("state", state)
        .addQueryParameter("code_challenge", codeChallenge)
        .addQueryParameter("code_challenge_method", "S256")
        .addQueryParameter("resource", resource)
        .addQueryParameter("prompt", "consent")
        .build()
        .toString()

    suspend fun exchange(
        tokenEndpoint: String,
        code: String,
        codeVerifier: String,
        clientId: String,
        clientSecret: String?,
        redirectUri: String,
        resource: String,
    ): OAuthTokenResponse = token(
        tokenEndpoint = tokenEndpoint,
        fields = mapOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "code_verifier" to codeVerifier,
            "resource" to resource,
        ) + clientSecretField(clientSecret),
    )

    suspend fun refresh(
        tokenEndpoint: String,
        refreshToken: String,
        clientId: String,
        clientSecret: String?,
        resource: String,
    ): OAuthTokenResponse = token(
        tokenEndpoint = tokenEndpoint,
        fields = mapOf(
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
            "client_id" to clientId,
            "resource" to resource,
        ) + clientSecretField(clientSecret),
    )

    private suspend fun token(
        tokenEndpoint: String,
        fields: Map<String, String>,
    ): OAuthTokenResponse = withContext(Dispatchers.IO) {
        val form = FormBody.Builder().apply {
            fields.forEach { (name, value) -> add(name, value) }
        }.build()
        val request = Request.Builder()
            .url(PublicWebUrlPolicy.validate(tokenEndpoint))
            .post(form)
            .header("Accept", "application/json")
            .header("User-Agent", "Mochi-Android/1.0")
            .build()
        execute<OAuthTokenResponse>(request)
    }

    private inline fun <reified T> get(url: String): T {
        val request = Request.Builder()
            .url(PublicWebUrlPolicy.validate(url))
            .get()
            .header("Accept", "application/json")
            .build()
        return execute(request)
    }

    private inline fun <reified T> postJson(
        url: String,
        payload: String,
    ): T {
        val request = Request.Builder()
            .url(PublicWebUrlPolicy.validate(url))
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", "application/json")
            .build()
        return execute(request)
    }

    private inline fun <reified T> execute(request: Request): T {
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val errorBody = response.body
                    if (errorBody.contentLength() > MAX_OAUTH_RESPONSE_BYTES) {
                        throw IllegalArgumentException(
                            "OAuth response was too large",
                        )
                    }
                    val source = errorBody.source()
                    source.request(MAX_OAUTH_RESPONSE_BYTES + 1)
                    require(source.buffer.size <= MAX_OAUTH_RESPONSE_BYTES) {
                        "OAuth response was too large"
                    }
                    val raw = source.readUtf8()
                    val oauthError = runCatching {
                        json.decodeFromString<OAuthErrorResponse>(raw)
                    }.getOrNull()
                    throw OAuthRequestException(
                        statusCode = response.code,
                        oauthError = oauthError?.error,
                        message = oauthError?.errorDescription
                            ?: "OAuth request failed with HTTP ${response.code}",
                    )
                }
                val body = response.body
                    ?: throw IllegalArgumentException(
                        "OAuth response body was empty",
                    )
                if (body.contentLength() > MAX_OAUTH_RESPONSE_BYTES) {
                    throw IllegalArgumentException(
                        "OAuth response was too large",
                    )
                }
                val source = body.source()
                source.request(MAX_OAUTH_RESPONSE_BYTES + 1)
                require(source.buffer.size <= MAX_OAUTH_RESPONSE_BYTES) {
                    "OAuth response was too large"
                }
                return json.decodeFromString(source.readUtf8())
            }
        } catch (error: IOException) {
            throw IllegalArgumentException(
                "OAuth network request failed",
                error,
            )
        }
    }

    private fun clientSecretField(secret: String?): Map<String, String> =
        secret?.let { mapOf("client_secret" to it) }.orEmpty()
}

@Serializable
private data class PersistedToolCatalog(
    val restConnections: List<PersistedRestConnection> = emptyList(),
    val builtInEnabled: Map<String, Boolean> = emptyMap(),
    val amapCredentials: StoredSecret? = null,
    val amapEnabled: Boolean = false,
    val agentBrowserEnabled: Boolean = true,
    val mediaEnabled: Boolean = true,
    val appControlEnabled: Boolean? = null,
    val mediaAppPackages: Set<String>? = null,
    val mijiaEnabled: Boolean = false,
    val mijiaToolsEnabled: Map<String, Boolean> = emptyMap(),
    val termuxEnabled: Boolean = false,
    val termuxToolsEnabled: Map<String, Boolean> = emptyMap(),
    val webdavEnabled: Boolean = false,
    val webdavToolsEnabled: Map<String, Boolean> = emptyMap(),
    val webdavRevision: String = "",
    val homeAssistantEnabled: Boolean = false,
    val homeAssistantToolsEnabled: Map<String, Boolean> = emptyMap(),
    val homeAssistantRevision: String = "",
    val workBuddyConnection: String? = null,
    val workBuddyRevision: String = "",
    val workBuddyFilesEnabled: Boolean = false,
    val workBuddyFilesRevision: String = "",
    val servers: List<PersistedMcpServer> = emptyList(),
    val pendingNotionOAuth: PendingOAuthRecord? = null,
)

@Serializable
private data class PersistedRestConnection(val connection: RestConnection, val secret: StoredSecret? = null)

@Serializable
private data class PersistedMcpServer(
    val id: String,
    val name: String,
    val endpoint: String,
    val builtIn: Boolean,
    val enabled: Boolean,
    val authMode: McpAuthMode,
    val accessToken: StoredSecret? = null,
    val credentialUrl: StoredSecret? = null, // Retained only until legacy DingTalk credentials are explicitly replaced or disconnected.
    val refreshToken: StoredSecret? = null,
    val tokenExpiresAtEpochMillis: Long? = null,
    val oauthClientId: String? = null,
    val oauthIdentity: StoredSecret? = null,
    val dingTalkAccessCheckPending: Boolean = false,
    val oauthClientSecret: StoredSecret? = null,
    val oauthTokenEndpoint: String? = null,
    val refreshExpiresAtEpochMillis: Long? = null,
    val grantedScopes: Set<String> = emptySet(),
    val connectionRevision: String = "",
    val registryRevision: String = "",
    val toolDefaultsVersion: Int = 0,
    val toolSelectionVersion: Int = 0,
    val tools: List<PersistedMcpTool> = emptyList(),
)

@Serializable
private data class PersistedMcpTool(
    val definition: McpRemoteTool,
    val enabled: Boolean,
)

@Serializable
private data class StoredSecret(
    val ciphertext: String,
    val iv: String,
)

@Serializable
private data class PendingOAuthRecord(
    val state: String,
    val verifier: StoredSecret,
    val clientId: String,
    val clientSecret: StoredSecret? = null,
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val createdAtEpochMillis: Long,
)

data class OAuthMetadata(
    val authorizationEndpoint: String,
    val tokenEndpoint: String,
    val registrationEndpoint: String,
    val scopes: List<String>,
)

@Serializable
data class OAuthClientRegistration(
    @kotlinx.serialization.SerialName("client_id")
    val clientId: String,
    @kotlinx.serialization.SerialName("client_secret")
    val clientSecret: String? = null,
)

@Serializable
data class OAuthTokenResponse(
    @kotlinx.serialization.SerialName("access_token")
    val accessToken: String,
    @kotlinx.serialization.SerialName("refresh_token")
    val refreshToken: String? = null,
    @kotlinx.serialization.SerialName("expires_in")
    val expiresInSeconds: Long? = null,
)

class OAuthRequestException(
    val statusCode: Int,
    val oauthError: String?,
    message: String,
) : IllegalArgumentException(message)

@Serializable
private data class OAuthErrorResponse(
    val error: String,
    @kotlinx.serialization.SerialName("error_description")
    val errorDescription: String? = null,
)

@Serializable
private data class ProtectedResourceMetadata(
    @kotlinx.serialization.SerialName("authorization_servers")
    val authorizationServers: List<String>,
)

@Serializable
private data class AuthorizationServerMetadata(
    @kotlinx.serialization.SerialName("authorization_endpoint")
    val authorizationEndpoint: String,
    @kotlinx.serialization.SerialName("token_endpoint")
    val tokenEndpoint: String,
    @kotlinx.serialization.SerialName("registration_endpoint")
    val registrationEndpoint: String? = null,
    @kotlinx.serialization.SerialName("scopes_supported")
    val scopesSupported: List<String> = emptyList(),
)

@Serializable
private data class RegistrationRequest(
    @kotlinx.serialization.SerialName("client_name")
    val clientName: String,
    @kotlinx.serialization.SerialName("client_uri")
    val clientUri: String,
    @kotlinx.serialization.SerialName("redirect_uris")
    val redirectUris: List<String>,
    @kotlinx.serialization.SerialName("grant_types")
    val grantTypes: List<String> =
        listOf("authorization_code", "refresh_token"),
    @kotlinx.serialization.SerialName("response_types")
    val responseTypes: List<String> = listOf("code"),
    @kotlinx.serialization.SerialName("token_endpoint_auth_method")
    val tokenEndpointAuthMethod: String = "none",
)

private fun randomUrlSafe(bytes: Int): String =
    ByteArray(bytes).also(SecureRandom()::nextBytes).let {
        Base64.encodeToString(
            it,
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
    }

private fun sha256UrlSafe(value: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.US_ASCII))
        .let {
            Base64.encodeToString(
                it,
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
            )
        }

val BUILT_IN_TOOLS = listOf(
    BuiltInToolDescriptor(
        name = "deliver_message_to_channel", displayName = "Send Channel Message",
        description = "Send text to an authorized WeChat, Feishu or DingTalk channel.", defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "list_files", displayName = "List Files",
        description = "Browse the private workspace and Android-accessible user directories.", defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "search_files", displayName = "Search Files",
        description = "Search user filenames or supported UTF-8 text contents.", defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "read_file", displayName = "Read File",
        description = "Read bounded UTF-8 windows; file contents may reach the selected model.", defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "write_file", displayName = "Write File",
        description = "Create or atomically modify version-checked user text files.", defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "deliver_file", displayName = "Deliver File",
        description = "Freeze a file version as a result attachment.", defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "recall_memory",
        displayName = "Memory Recall",
        description = "Search daily journals and saved conversations. Managed by Daily journal in Settings.",
        defaultEnabled = false,
    ),
    BuiltInToolDescriptor(
        name = "manage_mochi_calendar",
        displayName = "User schedules",
        description = "Create, edit and complete user schedules and their reminders.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "manage_mochi_schedule",
        displayName = "Mochi scheduled tasks",
        description = "Create and manage scheduled Mochi Agent prompts.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "get_current_location",
        displayName = "Current Location",
        description = "Read the device location after Android permission.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "camera_capture",
        displayName = "Phone Camera",
        description = "Automatically take a photo with Android permission and a camera service notification.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "get_current_weather",
        displayName = "Current Weather",
        description = "Read current local weather with device permission.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "browser_read",
        displayName = "Read Page",
        description = "Read the current page as a semantic snapshot.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "browser_navigate",
        displayName = "Navigate",
        description = "Open a public HTTPS page in Agent Browser.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "browser_click",
        displayName = "Click",
        description = "Activate an element from the latest snapshot.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "browser_input",
        displayName = "Input",
        description = "Enter text, select options, or send a key.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "browser_scroll",
        displayName = "Scroll",
        description = "Scroll the current browser page.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "follow_up",
        displayName = "Follow-up",
        description = "Resume a task when a website or public GitHub pull request meets a condition.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "navigate_mochi_ui",
        displayName = "Mochi Navigation",
        description = "Open Mochi pages, control Focus, or end continuous voice input.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "run_sandboxed_javascript",
        displayName = "JavaScript Sandbox",
        description = "Run bounded pure JavaScript calculations locally.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "amap_search_poi",
        displayName = "Amap Place Search",
        description = "Search Amap places and nearby merchants.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "media_read",
        displayName = "Read Media",
        description = "Find music apps, song-request support, tracks and media volume.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "media_play_from_search",
        displayName = "Request a Song",
        description = "Play a song by title and artist when the player supports it.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "media_control",
        displayName = "Control Playback",
        description = "Play, pause, skip or seek in an authorized media player.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "media_volume",
        displayName = "Media Volume",
        description = "Adjust the phone's shared media volume, including Mochi speech.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "app_read",
        displayName = "Read Apps",
        description = "Read selected apps and controls, or request one window image with consent.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "app_navigate",
        displayName = "Navigate Apps",
        description = "Open an app, go back or return to Mochi.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "app_click",
        displayName = "Click App Controls",
        description = "Tap or long-press an available app control.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "app_input",
        displayName = "App Text Input",
        description = "Fill ordinary text fields without sending or submitting.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "app_scroll",
        displayName = "Scroll Apps",
        description = "Scroll an app region or read several list pages.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "app_batch",
        displayName = "App Action Sequence",
        description = "Run conditional steps in one allowed app, stopping on uncertainty.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "amap_get_poi",
        displayName = "Amap Place Details",
        description = "Read merchant details, ratings, cost, hours, and photos.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "amap_direction",
        displayName = "Amap Route Planning",
        description = "Plan driving, walking, cycling, or transit routes.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "amap_geocoding",
        displayName = "Amap Geocoding",
        description = "Convert complete addresses to map coordinates.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "amap_reverse_geocoding",
        displayName = "Amap Reverse Geocoding",
        description = "Convert trusted coordinates to addresses.",
        defaultEnabled = true,
    ),
    BuiltInToolDescriptor(
        name = "amap_weather",
        displayName = "Amap Weather",
        description = "Read weather forecasts for an administrative region.",
        defaultEnabled = true,
    ),
)

private fun BuiltInToolDescriptor.isAmapTool(): Boolean =
    name.startsWith("amap_")

private fun BuiltInToolDescriptor.isAgentBrowserTool(): Boolean =
    name.startsWith("browser_")

private fun BuiltInToolDescriptor.isMediaTool(): Boolean =
    name in com.example.mochi_pet.core.media.MEDIA_TOOL_NAMES

private fun BuiltInToolDescriptor.isAppControlTool(): Boolean =
    name in com.example.mochi_pet.core.apps.APP_TOOL_NAMES

private val DEFAULT_NOTION_TOOLS = setOf(
    "notion-search",
    "notion-fetch",
    "notion-get-tool-access",
    "notion-create-pages",
    "notion-update-page",
    "notion-move-pages",
    "notion-duplicate-page",
    "notion-create-folder",
    "notion-create-database",
    "notion-update-data-source",
    "notion-create-view",
    "notion-update-view",
    "notion-query-data-sources",
    "notion-get-async-task",
)
private val READ_ONLY_NOTION_TOOLS = setOf(
    "notion-search",
    "notion-fetch",
)
private val DEFAULT_TENCENT_DOCS_TOOLS = setOf(
    "query_space_node",
    "search_space_file",
    "manage.search_file",
    "get_content",
    "manage.query_folder_meta",
    "manage.create_file",
    "create_space_node",
    "delete_space_node",
    "create_smartcanvas_by_mdx",
    "smartcanvas.read",
    "smartcanvas.edit",
    "create_smartcanvas_by_markdown",
    "create_word_by_markdown",
    "create_excel_by_markdown",
    "create_slide_by_markdown",
    "create_mind_by_markdown",
    "create_flowchart_by_mermaid",
    "smartcanvas.get_top_level_pages",
    "smartcanvas.get_page_info",
    "smartcanvas.get_element_info",
    "smartcanvas.find",
    "smartcanvas.create_smartcanvas_element",
    "smartcanvas.append_insert_smartcanvas_by_markdown",
    "smartcanvas.update_element",
    "smartcanvas.delete_element",
    "doc.resolve_document_structure",
    "doc.get_last_operable_pos",
    "doc.insert_paragraph_with_text",
    "doc.find_and_replace",
    "doc.insert_image",
    "doc.get_images",
    "doc.insert_code_block",
    "sheet.get_sheet_info",
    "sheet.get_cell_data",
    "sheet.operation_sheet",
    "batch_update_sheet_range",
    "smartsheet.list_tables",
    "smartsheet.list_fields",
    "smartsheet.list_records",
    "smartsheet.add_fields",
    "smartsheet.add_records",
    "smartsheet.update_records",
    "smartsheet.delete_records",
    "smartsheet.add_view",
    "slide_get_page_info",
    "slide_find_text",
    "slide_append_text",
)
private val READ_ONLY_TENCENT_DOCS_TOOLS = setOf(
    "query_space_node",
    "search_space_file",
    "manage.search_file",
    "get_content",
    "manage.query_folder_meta",
    "manage.get_privilege",
    "slide_get_page_info",
    "slide_find_text",
)
private val TENCENT_DOCS_TOOL_PRIORITY = DEFAULT_TENCENT_DOCS_TOOLS.toList() + listOf(
    "manage.export_file",
    "manage.get_privilege",
    "manage.set_privilege",
    "doc.get_comments",
    "doc.compare_documents",
    "sheet.set_link",
    "sheet.set_freeze",
)
private val TENCENT_DOCS_TOOL_PRIORITY_INDEX =
    TENCENT_DOCS_TOOL_PRIORITY.withIndex().associate { it.value to it.index }
private const val BUILT_IN_TOOL_DEFAULTS_VERSION = 3
private const val TENCENT_DOCS_CATALOG_VERSION = 2
private const val TENCENT_CATALOG_REFRESH_ERROR =
    "Tencent Docs tools could not be refreshed. Check the connection and reopen Tools."


private fun McpRemoteTool.withTencentEnglishDescription(): McpRemoteTool {
    val description = com.example.mochi_pet.core.resources.AgentResources.catalog.tencentDescriptions[name]
        ?: "Use the Tencent Docs ${name.toEnglishToolLabel()} operation."
    return copy(description = description)
}

private fun McpRemoteTool.withBundledEnglishDescription(descriptions: Map<String, String>): McpRemoteTool =
    if (com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage.isEnglishText(description)) this
    else descriptions[name]?.let { copy(description = it) } ?: this

private fun manualMcpEndpoint(value: String): String {
    require(value.toHttpUrlOrNull()?.host != "mcp-gw.dingtalk.com") {
        "Use the DingTalk card to authorize Workspace access. Marketplace credential URLs are no longer supported."
    }
    return PublicWebUrlPolicy.validate(value).toString()
}

private fun selectTencentDocsTools(
    tools: List<McpRemoteTool>,
): List<McpRemoteTool> =
    tools.distinctBy(McpRemoteTool::name)
        .filter { it.name in TENCENT_DOCS_TOOL_PRIORITY_INDEX }
        .sortedBy { TENCENT_DOCS_TOOL_PRIORITY_INDEX.getValue(it.name) }

private fun String.toEnglishToolLabel(): String =
    replace('.', ' ')
        .replace('_', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()
private const val NOTION_REDIRECT_URI = "mochi://oauth/notion"
private const val NOTION_MCP_RESOURCE = "https://mcp.notion.com/mcp"
private const val MAX_SERVER_NAME_CHARS = 64
private const val MAX_MCP_TOKEN_CHARS = 4_096
private const val MAX_SHARED_MCP_SERVERS = 32
private const val MAX_MAP_CREDENTIAL_CHARS = 512
private const val LEGACY_DIANPING_SERVER_ID = "dianping"
private const val OAUTH_TIMEOUT_SECONDS = 30L
private const val MAX_OAUTH_RESPONSE_BYTES = 256L * 1024L
private const val OAUTH_PENDING_MAX_AGE_MS = 10L * 60L * 1_000L
private const val TOKEN_REFRESH_WINDOW_MS = 5L * 60L * 1_000L
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
