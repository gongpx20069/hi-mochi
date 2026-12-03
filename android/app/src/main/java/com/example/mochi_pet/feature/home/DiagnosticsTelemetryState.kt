package com.example.mochi_pet.feature.home

import com.example.mochi_pet.core.agent.context.ContextSnapshot
import com.example.mochi_pet.core.diagnostics.TelemetrySnapshot

data class DiagnosticsConnection(val id: String, val name: String)

data class DiagnosticsTelemetryState(
    val loading: Boolean = false,
    val connections: List<DiagnosticsConnection> = emptyList(),
    val profileId: String? = "active",
    val context: ContextSnapshot? = null,
    val snapshot: TelemetrySnapshot? = null,
    val source: String = "all",
    val failures: Boolean = false,
    val offset: Int = 0,
    val asOf: Long = 0,
    val error: String? = null,
    val collectionError: String? = null,
)
