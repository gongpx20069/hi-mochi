package com.example.mochi_pet.core.resources

enum class AgentPrompt(fileName: String) {
    MAIN("agent/main.md"),
    CHAT_RESPONSE("agent/chat-response.md"),
    COMPANION_RESPONSE("agent/companion-response.md"),
    PENDING_UPDATES("agent/pending-updates.md"),
    RESEARCHER("agent/researcher.md"),
    ANALYST("agent/analyst.md"),
    JOURNAL_RULES("journal/rules.md"),
    JOURNAL_FINAL_WRITING("journal/final.md"),
    JOURNAL_INTERMEDIATE_WRITING("journal/intermediate.md"),
    JOURNAL_OUTPUT_RULES("journal/output.md"),
    TOOL_TRANSLATION("translation/tool-schema.md"),
    SKILL_TRANSLATION("translation/skill.md"),
    SUMMARY("context/summary.md"),
    ;

    val path: String = "prompts/$fileName"
    val text: String by lazy { AgentResources.catalog.readText(path).removeSuffix("\n") }
}

enum class AgentPromptMessage {
    SKILL_CATALOG,
    FINAL_REPLY_REPAIR,
    INPUT_IMAGE,
    TOOL_IMAGE,
    IMAGE_DELEGATION,
    IMAGE_NO_DELEGATION,
    IMAGE_ANALYSIS,
    IMAGE_OBSERVATIONS,
    TRANSLATION_REPAIR,
    SUMMARY_BUDGET,
    SUMMARY_REPAIR,
    SUMMARY_NOTICE,
    RESUME_NOTICE,
    DIAGNOSTIC_REPLY,
    PENDING_UPDATES_REQUEST,
    ASSISTANCE_COMPANION,
    ASSISTANCE_VOICE,
    FOLLOW_UP_EVENT,
    FOLLOW_UP_BROWSER,
    FOLLOW_UP_REPLY,
    PENDING_UPDATES_REMAINING,
    CONNECTION_CHECK,
    ;

    val text: String get() = AgentResources.catalog.promptMessages.getValue(name)
}

fun pendingUpdatesPolicy(remainingCount: Int): String =
    AgentPrompt.PENDING_UPDATES.text + if (remainingCount > 0) {
        "\n" + AgentPromptMessage.PENDING_UPDATES_REMAINING.text.replace("{count}", remainingCount.toString())
    } else ""
