package com.example.mochi_pet.core.agent

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

interface PendingUpdate {
    val source: String
    val key: String
    val revision: Long
    val title: String
    val state: String
    val result: String
    val updatedAt: Long
    val version get() = UpdateVersion(key, revision)
}

data class UpdateVersion(val key: String, val revision: Long)

data class PendingReport(val tasks: List<PendingUpdate>, val remainingCount: Int = 0) {
    val versions get() = tasks.map { it.version }

    fun contextData() = buildJsonArray {
        for (task in tasks) add(buildJsonObject {
            put("source", task.source)
            put("title", task.title)
            put("state", task.state)
            put("result", task.result)
        })
    }.toString()

    companion object {
        fun snapshot(updates: List<PendingUpdate>): PendingReport? {
            if (updates.isEmpty()) return null
            return PendingReport(updates.sortedWith(compareBy<PendingUpdate> {
                if (it.state in urgent) 0 else 1
            }.thenByDescending { it.updatedAt }))
        }

        private val urgent = setOf("waitingApproval", "failed", "interrupted", "unavailable", "disabled", "expired")
    }
}
