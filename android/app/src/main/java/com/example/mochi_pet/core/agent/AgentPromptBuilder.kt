package com.example.mochi_pet.core.agent

import com.example.mochi_pet.core.resources.AgentPrompt
import com.example.mochi_pet.core.resources.AgentPromptMessage
import com.example.mochi_pet.core.skills.AgentSkillMetadata
import java.time.Clock

class AgentPromptBuilder(
    private val clock: Clock = Clock.systemDefaultZone(),
) {
    fun pendingUpdates(request: AgentRunRequest): com.example.mochi_pet.core.agent.llm.OpenAiChatMessage? =
        request.pendingReport?.takeIf { it.tasks.isNotEmpty() }?.let {
            com.example.mochi_pet.core.agent.llm.OpenAiChatMessage(
                role = "developer",
                content = it.contextData(),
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
                appendLine("NOTE:${clock.zone.id}")
                appendLine(AgentPromptMessage.MEMORY_CONTEXT.text)
                request.recalledMemories
                    .take(MAX_RECALLED_MEMORY_LINES)
                    .forEach { appendLine(it.take(MAX_MEMORY_LINE_CHARS)) }
                appendLine()
            }
            appendLine("# Runtime context")
            appendLine("Local date: ${request.context.currentDate}")
            appendLine("Current instant: ${clock.instant()}")
            appendLine("Timezone: ${clock.zone.id}")
            appendLine()
            appendSkillCatalog(request.availableSkills)
            appendLine(AgentPrompt.MAIN.text)
            if (request.pendingReport?.tasks?.isNotEmpty() == true) {
                appendLine()
                appendLine(AgentPrompt.PENDING_UPDATES.text)
            }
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
