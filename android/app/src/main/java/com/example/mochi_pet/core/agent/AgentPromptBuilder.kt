package com.example.mochi_pet.core.agent

import com.example.mochi_pet.core.resources.AgentPrompt
import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.core.resources.pendingUpdatesPolicy
import com.example.mochi_pet.core.skills.AgentSkillMetadata
import java.time.Clock
import java.time.format.DateTimeFormatter

class AgentPromptBuilder(
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    fun pendingUpdates(request: AgentRunRequest): com.example.mochi_pet.core.agent.llm.OpenAiChatMessage? =
        pendingUpdates(request.pendingReport)

    fun pendingUpdates(report: com.example.mochi_pet.core.agentlink.AgentLinkReport?): com.example.mochi_pet.core.agent.llm.OpenAiChatMessage? =
        report?.takeIf { it.tasks.isNotEmpty() || it.remainingCount > 0 }?.let {
            com.example.mochi_pet.core.agent.llm.OpenAiChatMessage(
                role = "developer",
                content = pendingUpdatesPolicy(it.remainingCount) + "\n\nPending updates:\n" + it.contextData(),
            )
        }

    fun build(request: AgentRunRequest): String {
        return buildString {
            request.personaSections.forEach { section ->
                appendLine(section.trim().take(MAX_PERSONA_SECTION_CHARS))
                appendLine()
            }
            if (request.recalledMemories.isNotEmpty()) {
                appendLine("# Relevant memories")
                request.recalledMemories
                    .take(MAX_RECALLED_MEMORY_LINES)
                    .forEach { appendLine(it.take(MAX_MEMORY_LINE_CHARS)) }
                appendLine()
            }
            appendLine("# Runtime context")
            appendLine("Current local time: ${clock.instant().atZone(clock.zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))}")
            appendLine("Timezone: ${clock.zone.id}")
            appendLine()
            appendSkillCatalog(request.availableSkills)
            appendLine(AgentPrompt.MAIN.text)
            appendLine()
            appendLine(if (request.presentCard != null) AgentPrompt.COMPANION_RESPONSE.text else AgentPrompt.CHAT_RESPONSE.text)
        }.trim()
    }

    private fun StringBuilder.appendSkillCatalog(
        skills: List<AgentSkillMetadata>,
    ) {
        if (skills.isEmpty()) {
            return
        }
        appendLine("# Available Skills")
        appendLine("<available_skills>")
        skills.take(MAX_AVAILABLE_SKILLS).forEach { skill ->
            com.example.mochi_pet.core.agent.tool.ToolSchemaLanguage.requireEnglishText(skill.description)
            appendLine("  <skill>")
            appendLine("    <name>${skill.name.xmlEscape()}</name>")
            appendLine(
                "    <description>${skill.description.xmlEscape()}</description>",
            )
            appendLine("    <location>${skill.location.xmlEscape()}</location>")
            appendLine("  </skill>")
        }
        appendLine("</available_skills>")
        appendLine(AgentPromptMessage.SKILL_CATALOG.text)
        appendLine()
    }

    private fun String.xmlEscape(): String =
        replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    companion object {
        internal const val MAX_AVAILABLE_SKILLS = 100
        private const val MAX_PERSONA_SECTION_CHARS = 50_000
        private const val MAX_RECALLED_MEMORY_LINES = 64
        private const val MAX_MEMORY_LINE_CHARS = 20_000
    }
}
