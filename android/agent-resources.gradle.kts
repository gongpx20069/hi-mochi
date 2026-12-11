import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest

val resourceSource = rootProject.layout.projectDirectory.dir("../agent_resource")
val resourceAssets = layout.buildDirectory.dir("generated/agentResources/assets")

tasks.register("generateAgentResources") {
    group = "verification"
    description = "Validates and packages the single-source Agent resources and their content-addressed index."
    inputs.dir(resourceSource)
    outputs.dir(resourceAssets)

    doLast {
        val source = resourceSource.asFile
        val files = source.walkTopDown().onEnter {
            check(!Files.isSymbolicLink(it.toPath())) { "Agent resource directories must not be symbolic links: $it" }
            true
        }.filter { it.isFile }.sortedBy { it.relativeTo(source).invariantSeparatorsPath }.toList()
        val json = JsonSlurper()
        fun objectFile(file: File): Map<*, *> =
            json.parse(file, "UTF-8") as? Map<*, *> ?: error("Expected JSON object: $file")
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
        fun requireEnglish(text: String, path: String) {
            check(text.codePoints().noneMatch {
                Character.isLetter(it) && Character.UnicodeScript.of(it) != Character.UnicodeScript.LATIN
            }) { "Bundled model instructions must be English: $path" }
        }
        val entries = linkedMapOf<String, Any>()
        val annotationPaths = linkedMapOf<String, String>()
        files.forEach { file ->
            val path = file.relativeTo(source).invariantSeparatorsPath
            check(!Files.isSymbolicLink(file.toPath())) { "Agent resources must not be symbolic links: $path" }
            check(path.split('/').all { Regex("[A-Za-z0-9][A-Za-z0-9_.-]*").matches(it) }) {
                "Invalid Agent resource path: $path"
            }
            check(path.startsWith("skills/") || path.startsWith("tools/") || path.startsWith("prompts/")) {
                "Unexpected Agent resource: $path"
            }
            val bytes = file.readBytes()
            check(bytes.size in 1..524_288) { "Agent resource is empty or exceeds 512 KiB: $path" }
            val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            check('\r' !in text && text.lines().none { it.trimEnd() != it }) { "Use LF and no trailing whitespace: $path" }
            if (path.startsWith("skills/") && file.extension == "md") requireEnglish(text, path)
            if (path.startsWith("prompts/")) {
                check(file.extension == "md" || path == "prompts/messages.json") { "Unexpected prompt resource: $path" }
                check(text.endsWith("\n") && !text.endsWith("\n\n")) { "Prompts must end with one LF: $path" }
                if (file.extension == "md") requireEnglish(text, path)
            }
            if (file.extension == "json") {
                val value = objectFile(file)
                if (path == "prompts/messages.json") {
                    check(value.isNotEmpty())
                    value.forEach { (name, message) ->
                        check(name is String && Regex("[A-Z][A-Z_]*").matches(name))
                        check(message is String && message.isNotBlank())
                        requireEnglish(message, "$path:$name")
                    }
                }
                if (file.name == "descriptions.en.json") {
                    check(value.isNotEmpty())
                    value.forEach { (name, description) ->
                        check(name is String && Regex("[A-Za-z0-9_.-]+").matches(name))
                        check(description is String && description.isNotBlank())
                        requireEnglish(description, path)
                    }
                }
                if (path.startsWith("tools/builtin/") && file.name == "definition.json") {
                    check(value["type"] == "function") { "Expected function Tool definition: $path" }
                    val function = value["function"] as? Map<*, *> ?: error("Missing function: $path")
                    check(function["name"] == file.parentFile.name) { "Tool name must match its directory: $path" }
                    requireEnglish(function["description"] as? String ?: error("Missing Tool description: $path"), path)
                    val parameters = function["parameters"] as? Map<*, *> ?: error("Missing parameters: $path")
                    check(parameters["type"] == "object")
                    val properties = parameters["properties"] as? Map<*, *> ?: error("Missing properties: $path")
                    val required = parameters["required"] as? List<*> ?: error("Missing required list: $path")
                    check(required.distinct().size == required.size && properties.keys.containsAll(required)) {
                        "Invalid required Tool parameters: $path"
                    }
                }
                if (file.name == "annotations.en.json") {
                    val name = value["name"] as? String ?: error("Missing Tool identity: $path")
                    check(value["version"] == 1 && Regex("[A-Za-z0-9_.-]+").matches(name))
                    check(annotationPaths.put(name, path) == null) { "Duplicate bundled Tool translation: $name" }
                    check(Regex("[a-f0-9]{64}").matches(value["source_sha256"] as? String ?: ""))
                    val translations = value["translations"] as? Map<*, *> ?: error("Missing translations: $path")
                    check(translations.isNotEmpty())
                    translations.forEach { (pointer, translation) ->
                        check(pointer is String && pointer.startsWith("/function/"))
                        requireEnglish(translation as? String ?: error("Invalid annotation: $path"), path)
                    }
                }
            }
            if (!path.startsWith("tools/extensions/")) {
                entries[path] = mapOf("sha256" to sha256(bytes), "bytes" to bytes.size)
            }
        }
        val skills = files.filter { it.name == "SKILL.md" }.map { document ->
            val slug = document.parentFile.name
            check(Regex("[a-z0-9]+(?:-[a-z0-9]+)*").matches(slug) && slug.length <= 64)
            val text = document.readText(Charsets.UTF_8)
            check(text.startsWith("---\n")) { "Missing Skill frontmatter: $slug" }
            check("\n---\n" in text.substring(4)) { "Unclosed Skill frontmatter: $slug" }
            val header = text.substringAfter("---\n").substringBefore("\n---")
            check(header.lines().count { it == "metadata:" } == 1) { "Expected one metadata mapping in $slug" }
            val metadataKeys = setOf("version", "id", "display-name", "order", "default-enabled",
                "legacy-ids", "required-tools", "optional-tools", "provider-label", "provider-prefix", "provider-prefixes")
            header.lines().filter { it.trimStart().startsWith("mochi-") }.forEach {
                check(it.startsWith("  mochi-") && it.substringAfter("mochi-").substringBefore(':') in metadataKeys) {
                    "Unknown or incorrectly indented Mochi metadata in $slug: $it"
                }
            }
            fun field(name: String): String {
                val values = header.lines().filter { it.startsWith("$name: ") }.map { it.substringAfter(": ").trim() }
                check(values.size == 1) { "Expected one $name in $slug" }
                return values.single().let {
                    if (it.startsWith('"')) json.parseText(it) as String else it
                }
            }
            check(field("name") == slug) { "Skill name must match its directory: $slug" }
            val description = field("description")
            check(description.length in 1..1024)
            fun metadata(key: String): String {
                val values = header.lines().filter { it.startsWith("  mochi-$key: ") }
                check(values.size == 1 || (key.startsWith("provider-") && values.isEmpty())) {
                    "Missing or duplicate metadata $key in $slug"
                }
                return values.singleOrNull()?.substringAfter(": ")?.let {
                    json.parseText(it) as? String ?: error("Metadata must be a quoted string: $slug/$key")
                }.orEmpty()
            }
            val config = linkedMapOf<String, Any>(
                "version" to metadata("version").toInt(),
                "id" to metadata("id"),
                "display_name" to metadata("display-name"),
                "order" to metadata("order").toInt(),
                "default_enabled" to metadata("default-enabled").toBooleanStrict(),
            )
            for (key in listOf("required_tools", "optional_tools", "legacy_ids")) {
                config[key] = metadata(key.replace('_', '-')).split(' ').filter(String::isNotEmpty)
            }
            val providerPrefix = metadata("provider-prefix")
            val providerPrefixes = metadata("provider-prefixes")
            check(providerPrefix.isEmpty() || providerPrefixes.isEmpty()) { "Ambiguous provider prefixes in $slug" }
            val prefixes = (providerPrefixes.ifEmpty { providerPrefix }).split(' ').filter(String::isNotEmpty)
            val providerLabel = metadata("provider-label")
            check(prefixes.isEmpty() == providerLabel.isBlank()) { "Incomplete provider requirement in $slug" }
            if (prefixes.isNotEmpty()) {
                check(prefixes.distinct().size == prefixes.size && prefixes.all { Regex("[A-Za-z0-9_.-]+").matches(it) })
                config["provider_requirement"] = mapOf(
                    "label" to providerLabel,
                    "tool_prefixes" to prefixes,
                )
            }
            check(config["version"] == 1 && config["id"] == "builtin:$slug") { "Invalid Skill identity: $slug" }
            check((config["display_name"] as String).isNotBlank() && (config["order"] as Int) >= 0)
            for (key in listOf("required_tools", "optional_tools", "legacy_ids")) {
                val values = config[key] as? List<*> ?: error("Missing $key in $slug")
                check(values.all { it is String } && values.distinct().size == values.size)
                if (key != "legacy_ids") check(values.all { Regex("[A-Za-z0-9_.-]+").matches(it as String) })
            }
            check(description.trim().endsWith(".")) { "Skill descriptions must be complete sentences: $slug" }
            val skillRoot = "skills/$slug/"
            val resources = entries.keys.filter { it.startsWith("${skillRoot}references/") || it.startsWith("${skillRoot}assets/") }
            for (file in files.filter { it.extension == "md" && it.toPath().startsWith(document.parentFile.toPath()) }) {
                Regex("""\]\(([^)]+)\)""").findAll(file.readText()).forEach { link ->
                    val target = link.groupValues[1]
                    if (!target.contains("://") && !target.startsWith("#")) {
                        check(skillRoot + target.substringBefore('#') in entries) { "Missing Skill reference in $slug: $target" }
                    }
                }
            }
            mapOf(
                "name" to slug, "description" to description,
                "document" to "${skillRoot}SKILL.md", "config" to config,
                "resources" to resources.map { it.removePrefix(skillRoot) },
            )
        }.sortedBy { ((it.getValue("config") as Map<*, *>)["order"] as Number).toInt() }
        check(skills.isNotEmpty())
        val ids = skills.flatMap {
            val config = it.getValue("config") as Map<*, *>
            listOf(checkNotNull(config["id"])) + (config["legacy_ids"] as List<*>)
        }
        check(ids.distinct().size == ids.size) { "Duplicate Skill or legacy ID" }
        val output = resourceAssets.get().asFile
        project.sync {
            from(source)
            exclude("tools/extensions/**")
            into(File(output, "agent_resource"))
        }
        File(output, "agent_resource/index.json").writeText(
            JsonOutput.toJson(mapOf("version" to 1, "files" to entries, "skills" to skills, "annotations" to annotationPaths)) + "\n",
            Charsets.UTF_8,
        )
    }
}
