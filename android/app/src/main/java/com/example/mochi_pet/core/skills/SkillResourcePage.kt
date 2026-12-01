package com.example.mochi_pet.core.skills

import com.example.mochi_pet.core.agent.tool.ToolInputException
import com.example.mochi_pet.core.resources.AgentResourceCatalog

internal data class SkillResourcePage(val content: String, val nextCursor: String?) {
    companion object {
        private const val PAGE_BYTES = 12 * 1024
        private val cursorPattern = Regex("[a-f0-9]{64}:[1-9][0-9]{0,8}")

        fun read(skill: MochiSkill, path: String, text: String, cursor: String?): SkillResourcePage {
            val revision = AgentResourceCatalog.sha256("skill-resource-v1\n${skill.id}\n${skill.localDigest}\n$path\n$text")
            if (cursor != null && !cursorPattern.matches(cursor)) throw ToolInputException("Invalid resource_cursor")
            if (cursor != null && cursor.substringBefore(':') != revision) throw SkillResourceChangedException()
            val start = cursor?.substringAfter(':')?.toInt() ?: 0
            if (start !in 0..text.length || (cursor != null && start == text.length) ||
                (start < text.length && text[start].isLowSurrogate())
            ) throw ToolInputException("Invalid resource_cursor offset")
            var end = start
            var bytes = 0
            while (end < text.length) {
                val codePoint = text.codePointAt(end)
                val size = when {
                    codePoint <= 0x7f -> 1
                    codePoint <= 0x7ff -> 2
                    codePoint <= 0xffff -> 3
                    else -> 4
                }
                if (bytes + size > PAGE_BYTES) break
                bytes += size
                end += Character.charCount(codePoint)
            }
            return SkillResourcePage(text.substring(start, end), if (end < text.length) "$revision:$end" else null)
        }
    }
}

internal class SkillResourceChangedException : IllegalStateException()
