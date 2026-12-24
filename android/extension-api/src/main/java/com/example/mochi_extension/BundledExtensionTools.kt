package com.example.mochi_extension

import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

object BundledExtensionTools {
    private const val MAX_RESOURCE_BYTES = 256 * 1_024
    private val extensionIds = setOf(
        MochiExtensionProtocol.MIJIA_EXTENSION_ID,
        MochiExtensionProtocol.TERMUX_EXTENSION_ID,
        MochiExtensionProtocol.WEBDAV_EXTENSION_ID,
        MochiExtensionProtocol.WORKBUDDY_EXTENSION_ID,
    )
    private val cache = ConcurrentHashMap<String, List<ExtensionToolDefinition>>()
    private val definitionFields = setOf(
        "name", "description", "inputSchema", "riskLevel", "defaultEnabled",
    )
    private val annotationFields = setOf("description", "title", "\$comment")
    private val literalFields = setOf("enum", "const", "default", "example", "examples")
    private val schemaMaps = setOf(
        "properties", "patternProperties", "\$defs", "definitions", "dependentSchemas",
    )

    fun load(extensionId: String): List<ExtensionToolDefinition> {
        require(extensionId in extensionIds) { "Unknown bundled extension." }
        return cache.computeIfAbsent(extensionId) {
            val path = "/assets/extension_tools/$extensionId/definitions.json"
            val bytes = requireNotNull(BundledExtensionTools::class.java.getResourceAsStream(path)) {
                "Missing bundled extension Tool definitions: $extensionId"
            }.use { stream ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8 * 1_024)
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_RESOURCE_BYTES) {
                        "Bundled extension Tool definitions exceed the size limit."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            parse(bytes.toString(Charsets.UTF_8))
        }
    }

    internal fun parse(source: String): List<ExtensionToolDefinition> {
        require(source.toByteArray(Charsets.UTF_8).size <= MAX_RESOURCE_BYTES) {
            "Bundled extension Tool definitions exceed the size limit."
        }
        val root = Json.parseToJsonElement(source) as? JsonObject
        require(root != null && root.keys == setOf("tools")) { "Invalid extension Tool resource." }
        val tools = root["tools"] as? JsonArray
        require(tools != null && tools.isNotEmpty() && tools.size <= ExtensionApiLimits.MAX_TOOLS) {
            "Invalid bundled extension Tool count."
        }
        val definitions = tools.map { element ->
            val tool = element as? JsonObject
            require(tool != null && tool.keys == definitionFields) { "Invalid extension Tool fields." }
            val schema = tool["inputSchema"] as? JsonObject
            requireNotNull(schema) { "Extension Tool schema must be an object." }
            val description = tool.string("description")
            requireEnglishAnnotation(description)
            validateSchemaAnnotations(schema)
            val enabled = tool["defaultEnabled"] as? JsonPrimitive
            require(enabled != null && !enabled.isString && enabled.booleanOrNull != null) {
                "Extension Tool defaultEnabled must be a boolean."
            }
            ExtensionToolDefinition(
                name = tool.string("name"),
                description = description,
                inputSchemaJson = schema.toString(),
                riskLevel = tool.string("riskLevel"),
                defaultEnabled = enabled.booleanOrNull == true,
            )
        }
        val error = ExtensionApiValidator.toolDefinitionsError(definitions)
        require(error == null) { requireNotNull(error) }
        return Collections.unmodifiableList(definitions)
    }

    private fun validateSchemaAnnotations(element: JsonElement) {
        when (element) {
            is JsonObject -> element.forEach { (key, value) ->
                when {
                    key in literalFields -> Unit
                    key in schemaMaps && value is JsonObject ->
                        value.values.forEach(::validateSchemaAnnotations)
                    key in annotationFields && value is JsonPrimitive && value.isString ->
                        requireEnglishAnnotation(value.content)
                    else -> validateSchemaAnnotations(value)
                }
            }
            is JsonArray -> element.forEach(::validateSchemaAnnotations)
            else -> Unit
        }
    }

    private fun requireEnglishAnnotation(value: String) {
        require(value.none { it.isLetter() && it !in 'a'..'z' && it !in 'A'..'Z' }) {
            "Bundled extension Tool annotations must use English prose."
        }
    }

    private fun JsonObject.string(key: String): String {
        val value = this[key] as? JsonPrimitive
        require(value != null && value.isString) { "Extension Tool $key must be a string." }
        return value.content
    }
}
