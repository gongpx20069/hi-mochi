package com.example.mochi_extension

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BundledExtensionToolsTest {
    @Test
    fun loadsAndValidatesEveryPackagedEnglishDescriptorOnce() {
        val expectedNames = mapOf(
            "mijia" to listOf(
                "mijia_list_devices", "mijia_get_device_state", "mijia_control_device",
                "mijia_control_television", "mijia_configure_camera",
                "mijia_get_latest_camera_event_image", "mijia_list_scenes", "mijia_run_scene",
            ),
            "termux" to listOf("termux_exec", "termux_task"),
            "workbuddy" to listOf("workbuddy_chat", "workbuddy_files"),
            "webdav" to listOf(
                "webdav_list", "webdav_read", "webdav_write", "webdav_manage", "webdav_transfer",
            ),
        )
        expectedNames.forEach { (id, names) ->
            val definitions = BundledExtensionTools.load(id)
            assertEquals(names, definitions.map { it.name })
            assertNull(ExtensionApiValidator.toolDefinitionsError(definitions))
            assertSame(definitions, BundledExtensionTools.load(id))
            assertThrows(UnsupportedOperationException::class.java) {
                (definitions as MutableList<ExtensionToolDefinition>).clear()
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            BundledExtensionTools.load("../termux")
        }
    }

    @Test
    fun workBuddyExposesOnlyPublicChatActions() {
        val properties = BundledExtensionTools.load("workbuddy").single { it.name == "workbuddy_chat" }.schema().getValue("properties").jsonObject
        assertEquals(setOf("action", "content", "conversation_id", "request_id", "message_id", "page",
            "before_request_id", "limit", "offset", "version"), properties.keys)
        assertEquals(listOf("status", "list", "create", "read", "send", "cancel"),
            properties.getValue("action").jsonObject.getValue("enum").jsonArray.map { it.jsonPrimitive.content })
        val files = BundledExtensionTools.load("workbuddy").single { it.name == "workbuddy_files" }
        assertFalse(files.defaultEnabled)
        assertEquals(listOf("action", "conversation_id"), files.schema().strings("required"))
        assertEquals(listOf("list", "read", "download"), files.schema().property("action").strings("enum"))
    }

    @Test
    fun preservesMiHomeConfirmationAndControlContracts() {
        val tools = BundledExtensionTools.load("mijia").associateBy { it.name }
        assertTrue(tools.values.all { it.defaultEnabled })
        assertEquals(
            listOf("read", "read", "write", "write", "sensitive", "sensitive", "read", "sensitive"),
            tools.values.map { it.riskLevel },
        )
        val camera = tools.getValue("mijia_configure_camera").schema()
        assertEquals(listOf("device_id", "setting", "value", "confirmed"), camera.strings("required"))
        assertTrue(camera.property("confirmed").getValue("const").jsonPrimitive.boolean)
        assertEquals(
            listOf(
                "power", "indicator_light", "night_shot", "image_rollover", "wdr_mode",
                "motion_detection", "motion_tracking", "recording_mode",
            ),
            camera.property("setting").strings("enum"),
        )
        val control = tools.getValue("mijia_control_device").schema()
        assertEquals(listOf("device_id", "operation"), control.strings("required"))
        assertEquals(
            listOf(
                "power", "brightness", "color_temperature", "mode", "fan_level",
                "target_temperature", "target_humidity", "position", "open", "close", "stop",
            ),
            control.property("operation").strings("enum"),
        )
        val scene = tools.getValue("mijia_run_scene").schema()
        assertEquals(listOf("scene_id", "confirmed"), scene.strings("required"))
        assertTrue(scene.property("confirmed").getValue("const").jsonPrimitive.boolean)
    }

    @Test
    fun preservesTermuxUnrestrictedExecutionAndTimeoutDefaults() {
        val tools = BundledExtensionTools.load("termux")
        assertTrue(tools.all { it.defaultEnabled && it.riskLevel == ExtensionRiskLevel.SENSITIVE })
        val execution = tools.single { it.name == "termux_exec" }
        assertTrue(execution.description.contains("scheduled agents and subagents without per-call approval"))
        val schema = execution.schema()
        assertEquals(listOf("command"), schema.strings("required"))
        assertEquals(16_384, schema.property("command").getValue("maxLength").jsonPrimitive.int)
        val timeout = schema.property("timeout_seconds")
        assertEquals(1, timeout.getValue("minimum").jsonPrimitive.int)
        assertEquals(1_800, timeout.getValue("maximum").jsonPrimitive.int)
        assertEquals(120, timeout.getValue("default").jsonPrimitive.int)
        assertEquals(
            listOf("list", "read", "stop", "forget"),
            tools.single { it.name == "termux_task" }.schema().property("action").strings("enum"),
        )
    }

    @Test
    fun preservesWebdavWriteOptInAndLeavesLiveRevisionToTheService() {
        val tools = BundledExtensionTools.load("webdav").associateBy { it.name }
        assertEquals(listOf(true, true, false, false, false), tools.values.map { it.defaultEnabled })
        assertEquals(
            listOf("read", "read", "write", "sensitive", "sensitive"),
            tools.values.map { it.riskLevel },
        )
        tools.values.forEach {
            assertFalse("Live connection state must not be bundled.", "x-webdav-connection" in it.schema())
            assertFalse(it.schema().getValue("additionalProperties").jsonPrimitive.boolean)
        }
        val write = tools.getValue("webdav_write").schema()
        assertEquals(listOf("path", "content", "confirmed"), write.strings("required"))
        assertEquals(32_768, write.property("content").getValue("maxLength").jsonPrimitive.int)
        assertFalse("const" in write.property("confirmed"))
        assertEquals(
            listOf("mkdir", "copy", "move", "delete"),
            tools.getValue("webdav_manage").schema().property("action").strings("enum"),
        )
        assertEquals(
            listOf("list", "download", "upload", "forget"),
            tools.getValue("webdav_transfer").schema().property("action").strings("enum"),
        )
    }

    @Test
    fun rejectsNonEnglishProseAtEverySchemaAnnotationLevel() {
        assertThrows(IllegalArgumentException::class.java) {
            BundledExtensionTools.parse(resource(description = "读取文件"))
        }
        listOf(
            """{"description":"读取文件"}""",
            """{"properties":{"title":{"type":"string","description":"文件标题"}}}""",
            """{"${'$'}defs":{"choice":{"title":"选择"}}}""",
            """{"allOf":[{"properties":{"mode":{"${'$'}comment":"模式"}}}]}""",
            """{"properties":{"enum":{"description":"业务字段"}}}""",
        ).forEach { fields ->
            assertThrows(IllegalArgumentException::class.java) {
                BundledExtensionTools.parse(resource(schemaFields = fields))
            }
        }
    }

    @Test
    fun preservesNonEnglishBusinessLiteralsIncludingObjectsWithAnnotationNamedKeys() {
        val fields = """
            {
              "description":"Read a selected business value.",
              "properties":{
                "标题":{
                  "title":"Business title",
                  "description":"A literal user title.",
                  "enum":["开启",{"description":"中文数据"}],
                  "const":{"title":"固定值"},
                  "default":{"description":"默认值"},
                  "example":{"title":"示例"},
                  "examples":[{"description":"示例内容"}]
                }
              }
            }
        """.trimIndent()
        val definition = BundledExtensionTools.parse(resource(schemaFields = fields)).single()
        val expected = Json.parseToJsonElement(fields).jsonObject
        assertEquals(expected["properties"], definition.schema()["properties"])
    }

    @Test
    fun rejectsMalformedDefinitionsBeforeCaching() {
        val valid = Json.parseToJsonElement(resource()).jsonObject
        val tool = valid.getValue("tools").jsonArray.single().jsonObject
        listOf(
            tool + ("riskLevel" to JsonPrimitive("unrestricted")),
            tool + ("defaultEnabled" to JsonPrimitive("true")),
            tool + ("inputSchema" to JsonArray(emptyList())),
            tool + ("inputSchema" to JsonObject(mapOf("type" to JsonPrimitive("array")))),
        ).forEach { invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                BundledExtensionTools.parse(
                    JsonObject(mapOf("tools" to JsonArray(listOf(JsonObject(invalid))))).toString(),
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            BundledExtensionTools.parse(JsonObject(mapOf("tools" to JsonArray(listOf(tool, tool)))).toString())
        }
    }

    private fun resource(
        description: String = "Read a business value.",
        schemaFields: String = "{}",
    ): String {
        val schema = JsonObject(
            mapOf("type" to JsonPrimitive("object")) + Json.parseToJsonElement(schemaFields).jsonObject,
        )
        return JsonObject(mapOf(
            "tools" to JsonArray(listOf(JsonObject(mapOf(
                "name" to JsonPrimitive("example_read"),
                "description" to JsonPrimitive(description),
                "inputSchema" to schema,
                "riskLevel" to JsonPrimitive("read"),
                "defaultEnabled" to JsonPrimitive(true),
            )))),
        )).toString()
    }

    private fun ExtensionToolDefinition.schema() = Json.parseToJsonElement(inputSchemaJson).jsonObject
    private fun JsonObject.property(name: String) = getValue("properties").jsonObject.getValue(name).jsonObject
    private fun JsonObject.strings(name: String) = getValue(name).jsonArray.map { it.jsonPrimitive.content }
}
