package com.example.mochi_pet.core.browser

import com.example.mochi_pet.core.resources.AgentResources
import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.core.agent.tool.AgentTool
import com.example.mochi_pet.core.agent.tool.ToolErrorCode
import com.example.mochi_pet.core.agent.tool.ToolErrorReason
import com.example.mochi_pet.core.agent.tool.ToolExecutionContext
import com.example.mochi_pet.core.agent.tool.ToolResultEnvelope
import com.example.mochi_pet.core.agent.tool.optionalBoolean
import com.example.mochi_pet.core.agent.tool.optionalString
import com.example.mochi_pet.core.agent.tool.requiredString
import com.example.mochi_pet.platform.browser.AgentBrowserException
import com.example.mochi_pet.platform.browser.AgentBrowserRuntime
import com.example.mochi_pet.platform.browser.StaleBrowserReferenceException
import com.example.mochi_pet.core.web.WebAccessDeniedException
import com.example.mochi_pet.core.web.WebContentException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class BrowserReadTool(
    private val runtime: AgentBrowserRuntime,
) : AgentTool {
    override val name = "browser_read"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope = browserResult { runtime.read(arguments.waitSeconds()) }
}

class BrowserNavigateTool(
    private val runtime: AgentBrowserRuntime,
) : AgentTool {
    override val name = "browser_navigate"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope = browserResult {
        runtime.navigate(
            operation = arguments.requiredString("operation"),
            url = arguments.optionalString("url"),
            mode = arguments.optionalString("mode") ?: "auto",
            waitSeconds = arguments.waitSeconds(),
        )
    }
}

class BrowserClickTool(
    private val runtime: AgentBrowserRuntime,
) : AgentTool {
    override val name = "browser_click"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope = browserResult {
        runtime.click(arguments.requiredString("ref"), arguments.waitSeconds())
    }
}

class BrowserInputTool(
    private val runtime: AgentBrowserRuntime,
) : AgentTool {
    override val name = "browser_input"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope = browserResult {
        runtime.input(
            operation = arguments.requiredString("operation"),
            ref = arguments.optionalString("ref"),
            text = arguments.optionalString("text"),
            value = arguments.optionalString("value"),
            key = arguments.optionalString("key"),
            clear = arguments.optionalBoolean("clear") ?: true,
            waitSeconds = arguments.waitSeconds(),
        )
    }
}

class BrowserScrollTool(
    private val runtime: AgentBrowserRuntime,
) : AgentTool {
    override val name = "browser_scroll"
    override val schema = AgentResources.toolDefinition(name)

    override suspend fun execute(
        arguments: JsonObject,
        context: ToolExecutionContext,
    ): ToolResultEnvelope = browserResult {
        runtime.scroll(
            direction = arguments.requiredString("direction"),
            amount = arguments.optionalString("amount") ?: "half_page",
            ref = arguments.optionalString("ref"),
            waitSeconds = arguments.waitSeconds(),
        )
    }
}

fun agentBrowserTools(runtime: AgentBrowserRuntime): List<AgentTool> =
    listOf(
        BrowserReadTool(runtime),
        BrowserNavigateTool(runtime),
        BrowserClickTool(runtime),
        BrowserInputTool(runtime),
        BrowserScrollTool(runtime),
    )

fun readOnlyAgentBrowserTools(runtime: AgentBrowserRuntime): List<AgentTool> =
    listOf(
        BrowserReadTool(runtime),
        BrowserNavigateTool(runtime),
        BrowserScrollTool(runtime),
    )

internal fun assistanceSchema(mode: AssistanceMode): JsonObject {
    val schema = AgentResources.toolDefinition("request_user_assistance")
    if (mode == AssistanceMode.SCREEN) return schema
    val function = schema.getValue("function").jsonObject
    val parameters = function.getValue("parameters").jsonObject
    val properties = parameters.getValue("properties").jsonObject
    val description = if (mode == AssistanceMode.EXTERNAL) AgentPromptMessage.ASSISTANCE_VOICE
        else AgentPromptMessage.ASSISTANCE_COMPANION
    val message = JsonObject(properties.getValue("message").jsonObject + ("description" to JsonPrimitive(description.text)))
    val fields = if (mode == AssistanceMode.EXTERNAL) properties - "options" else properties
    val body = JsonObject(parameters + ("properties" to JsonObject(fields + ("message" to message))))
    return JsonObject(schema + ("function" to JsonObject(function + ("parameters" to body))))
}

class RequestUserAssistanceTool(
    private val runtime: AgentBrowserRuntime,
    private val mode: AssistanceMode = AssistanceMode.SCREEN,
    private val taskId: String? = null,
) : AgentTool {
    override val name = "request_user_assistance"
    override val schema = assistanceSchema(mode)

    override suspend fun execute(arguments: JsonObject, context: ToolExecutionContext): ToolResultEnvelope {
        val kind = arguments.requiredString("kind")
        require(kind == "question" || kind == "browser") { "Unknown assistance kind." }
        val options = arguments["options"]?.let { element ->
            require(element is JsonArray) { "options must be an array." }
            element.map {
                require(it is JsonPrimitive && it.isString) { "Choices must be text." }
                it.content
            }
        }.orEmpty()
        return browserResult {
            val message = arguments.requiredString("message")
            val browser = kind == "browser"
            val shownOptions = if (mode == AssistanceMode.EXTERNAL || browser) emptyList() else options
            val answer = runtime.requestAssistance(message, browser, shownOptions, mode, taskId)
            if (answer.outcome == "timed_out" && taskId != null) throw AssistanceExpired(message, browser, shownOptions)
            buildJsonObject {
                put("outcome", answer.outcome)
                put("answer", answer.answer)
                put("notice", "User input is not proof that login or a remote action succeeded. Re-read the page before continuing. " +
                    "A blank or unreadable page is not proof of login failure; verify the requested destination in the same session " +
                    "without resubmitting login or clearing site data.")
            }
        }
    }
}

private suspend fun browserResult(
    operation: suspend () -> JsonObject,
): ToolResultEnvelope =
    try {
        ToolResultEnvelope.success(operation())
    } catch (error: WebAccessDeniedException) {
        ToolResultEnvelope.error(
            ToolErrorCode.PERMISSION_DENIED,
            error.message ?: "Browser navigation was blocked",
            ToolErrorReason.BROWSER_URL_BLOCKED,
        )
    } catch (error: WebContentException) {
        ToolResultEnvelope.error(
            ToolErrorCode.PROVIDER_ERROR,
            error.message ?: "Browser navigation failed",
            ToolErrorReason.BROWSER_NAVIGATION_FAILED,
        )
    } catch (error: StaleBrowserReferenceException) {
        ToolResultEnvelope.error(
            ToolErrorCode.STALE_REF,
            error.message ?: "Browser element reference is stale",
            ToolErrorReason.BROWSER_STALE_REFERENCE,
        )
    } catch (error: AgentBrowserException) {
        ToolResultEnvelope.error(
            error.reason.code,
            error.message ?: "Browser action failed",
            error.reason,
        )
    } catch (error: IllegalArgumentException) {
        ToolResultEnvelope.error(
            ToolErrorCode.INVALID_ARGS,
            error.message ?: "Browser input is invalid",
            ToolErrorReason.BROWSER_INVALID_ARGUMENTS,
        )
    } catch (error: IllegalStateException) {
        if (error is kotlinx.coroutines.CancellationException) throw error
        ToolResultEnvelope.error(
            ToolErrorCode.CONFLICT,
            error.message ?: "Browser state changed",
            ToolErrorReason.BROWSER_STATE_CONFLICT,
        )
    }

private fun JsonObject.waitSeconds(): Long {
    val value = this["wait_seconds"] ?: return 30
    require(value is JsonPrimitive && !value.isString) { "wait_seconds must be a non-negative integer." }
    return requireNotNull(value.longOrNull?.takeIf { it in 0..Long.MAX_VALUE / 1_000 }) {
        "wait_seconds must be a non-negative integer representable in milliseconds."
    }
}
