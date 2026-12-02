package com.example.mochi_pet.feature.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.agent.context.ContextBudget
import com.example.mochi_pet.core.diagnostics.ConfigurationCheck
import com.example.mochi_pet.core.diagnostics.ModelTelemetryRepository
import com.example.mochi_pet.core.diagnostics.RepairTarget
import com.example.mochi_pet.core.diagnostics.TelemetryRecord
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ProviderDiagnosticsPanel(
    state: TaskCenterUiState, onCheck: () -> Unit, onCancel: () -> Unit, onRepair: (RepairTarget) -> Unit,
    onQuery: (String?, String, Boolean, Int) -> Unit, onClear: () -> Unit, modifier: Modifier,
) {
    var usage by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!usage, { usage = false }, label = { Text("Connection checks") }, modifier = Modifier.weight(1f))
            FilterChip(usage, {
                usage = true
                val t = state.telemetry
                onQuery(t.profileId, t.source, t.failures, 0)
            }, label = { Text("Usage and debugging") }, modifier = Modifier.weight(1f))
        }
        if (usage) TelemetryPanel(state.telemetry, onQuery, onClear, Modifier.weight(1f))
        else DiagnosticsPanel(state, onCheck, onCancel, onRepair, Modifier.weight(1f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TelemetryPanel(
    state: DiagnosticsTelemetryState,
    onQuery: (String?, String, Boolean, Int) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<TelemetryRecord?>(null) }
    val snapshot = state.snapshot
    LazyColumn(modifier.testTag("provider-telemetry-list"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Box {
                OutlinedButton({ menu = true }, Modifier.fillMaxWidth(), enabled = !state.loading) {
                    Text(state.connections.firstOrNull { it.id == state.profileId }?.name ?: "All connections")
                }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text("All connections") }, onClick = {
                        menu = false; onQuery(null, state.source, state.failures, 0)
                    })
                    state.connections.forEach { connection ->
                        DropdownMenuItem(text = { Text(connection.name) }, onClick = {
                            menu = false; onQuery(connection.id, state.source, state.failures, 0)
                        })
                    }
                }
            }
            Text("Last 30 days · this device", style = MaterialTheme.typography.labelMedium)
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.collectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            TextButton({ onQuery(state.profileId, state.source, state.failures, 0) }, enabled = !state.loading) { Text("Refresh") }
        }
        item {
            TelemetryCard {
                Text("Estimated usable input budget", style = MaterialTheme.typography.titleMedium)
                val context = state.context
                val budget = context?.let { ContextBudget.from(it) }
                Text(budget?.input?.let(::tokenNumber) ?: localizeUiText("Not confirmed"),
                    style = MaterialTheme.typography.headlineMedium)
                if (context != null) {
                    DiagnosticLine("Context window", tokenNumber(context.limits.context))
                    DiagnosticLine("Independent input limit", tokenNumber(context.limits.input))
                    DiagnosticLine("Reserved output", tokenNumber(budget?.output))
                    DiagnosticLine("Compaction trigger", tokenNumber(budget?.trigger))
                    DiagnosticLine("Capacity source", when {
                        context.limits.source.startsWith("catalog") -> "Model catalog estimate"
                        context.limits.source.startsWith("provider") -> "Provider reported"
                        else -> "Not confirmed"
                    })
                    DiagnosticLine("Metadata freshness", context.metadataState)
                }
                Text("The input budget subtracts reserved output and a safety margin from detected limits. Unknown capacity stays unknown; 8,192 trajectory tokens are not a model limit.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
        if (snapshot != null) {
            item {
                TelemetryCard {
                    Text("Model usage", style = MaterialTheme.typography.titleMedium)
                    DiagnosticLine("Business requests", tokenNumber(snapshot.requests))
                    DiagnosticLine("Ended tasks", tokenNumber(snapshot.tasks))
                    snapshot.firstAt?.let { DiagnosticLine("Earliest retained request", diagnosticTime(it)) }
                    TokenLine("Reported totals", snapshot.requestInput.total, snapshot.requestOutput.total)
                    TokenLine("Per-task average", snapshot.taskInput.average, snapshot.taskOutput.average)
                    TokenLine("Per-task maximum", snapshot.taskInput.maximum, snapshot.taskOutput.maximum)
                    TokenLine("Per-request average", snapshot.requestInput.average, snapshot.requestOutput.average)
                    TokenLine("Per-request maximum", snapshot.requestInput.maximum, snapshot.requestOutput.maximum)
                    DiagnosticLine("Input usage coverage", "${snapshot.requestInput.samples} / ${snapshot.requests}")
                    DiagnosticLine("Output usage coverage", "${snapshot.requestOutput.samples} / ${snapshot.requests}")
                    DiagnosticLine("Complete task input samples", "${snapshot.taskInput.samples} / ${snapshot.tasks}")
                    DiagnosticLine("Complete task output samples", "${snapshot.taskOutput.samples} / ${snapshot.tasks}")
                    Text("Totals include reported usage from Main, Sub-agents, compaction and retries, without double counting. Checks are excluded. Missing usage is unknown, not zero. Task averages require an ended task with all requests and usage retained; cached and reasoning tokens are subsets.",
                        style = MaterialTheme.typography.bodySmall)
                    if (snapshot.requests == 0L) Text("No usage collected yet. Historical consumption cannot be reconstructed.")
                }
            }
            item {
                TelemetryCard {
                    Text("Local debugging records", style = MaterialTheme.typography.titleMedium)
                    Text("${tokenNumber(snapshot.bytes / 1048576.0)} / 20 MiB")
                    LinearProgressIndicator(progress = {
                        (snapshot.bytes.toFloat() / ModelTelemetryRepository.SPACE_BUDGET).coerceIn(0f, 1f)
                    }, modifier = Modifier.fillMaxWidth())
                    Text("Retained for up to 30 days and 20,000 requests. Older records may be removed early to stay within the storage budget. Only technical metadata is stored, never conversations, audio or credentials. No upload or backup.")
                    TextButton({ clear = true }, enabled = !state.loading) { Text("Clear debugging data") }
                }
            }
        }
        item {
            Text("Recent requests", style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("all" to "All", "main" to "Main", "subagent" to "Sub-agent",
                    "compaction" to "Compaction", "diagnostic" to "Checks").forEach { (id, name) ->
                    FilterChip(state.source == id, { onQuery(state.profileId, id, state.failures, 0) },
                        label = { Text(name) }, enabled = !state.loading)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state.failures, { onQuery(state.profileId, state.source, it, 0) }, enabled = !state.loading)
                Text("Failures only")
            }
        }
        items(snapshot?.records.orEmpty(), key = { it.id }) { record ->
            OutlinedButton({ selected = record }, Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(requestLabel(record))
                    Text(diagnosticTime(record.startedAt))
                    Text("${tokenNumber(record.input)} / ${tokenNumber(record.output)} tokens")
                    Text(record.errorCode ?: record.status, color = if (record.status == "success")
                        MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error)
                }
            }
        }
        if (snapshot != null) item {
            if (snapshot.records.isEmpty()) Text("No matching requests")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ onQuery(state.profileId, state.source, state.failures, (state.offset - 50).coerceAtLeast(0)) },
                    enabled = state.offset > 0 && !state.loading) { Text("Previous page") }
                TextButton({ onQuery(state.profileId, state.source, state.failures, state.offset + 50) },
                    enabled = snapshot.hasNext && !state.loading) { Text("Next page") }
            }
        }
    }
    if (clear) AlertDialog(
        onDismissRequest = { clear = false }, title = { Text("Clear debugging data?") },
        text = { Text("Clear local telemetry for all connections. Conversations, provider settings and model capacity calibration are kept. Running requests from before clearing will not restore old records.") },
        confirmButton = { TextButton({ clear = false; onClear() }) { Text("Clear") } },
        dismissButton = { TextButton({ clear = false }) { Text("Cancel") } },
    )
    selected?.let { record ->
        DiagnosticDialog("Request details", { selected = null }) {
            DiagnosticLine("Request ID", record.id)
            DiagnosticLine("Root task", record.rootId ?: "—")
            DiagnosticLine("Purpose", requestLabel(record))
            DiagnosticLine("Duration", "${record.durationMillis} ms")
            TokenLine("Reported usage", record.input, record.output)
            DiagnosticLine("Cached input subset", tokenNumber(record.cached))
            DiagnosticLine("Reasoning output subset", tokenNumber(record.reasoning))
            DiagnosticLine("Estimated input", tokenNumber(record.estimatedInput))
            DiagnosticLine("Input budget at request", tokenNumber(record.inputBudget))
            DiagnosticLine("Capacity source", record.capacitySource)
            if (record.uncertain) Text("Image or opaque content makes this estimate uncertain.")
            DiagnosticLine("Retry attempt", record.attempt.toString())
            if (record.before != null) {
                DiagnosticLine("Before compaction", tokenNumber(record.before))
                DiagnosticLine("After committed compaction", tokenNumber(record.after))
            }
            record.httpStatus?.let { DiagnosticLine("HTTP status", it.toString()) }
            record.errorCode?.let { DiagnosticLine("Error category", it) }
            Text("Missing usage does not mean the request consumed no tokens.")
        }
    }
}

@Composable
internal fun ProviderErrorDialog(check: ConfigurationCheck, onDismiss: () -> Unit) {
    DiagnosticDialog("Error details", onDismiss) {
        Text(check.title, style = MaterialTheme.typography.titleMedium)
        check.stage?.let { DiagnosticLine("Check stage", it) }
        DiagnosticLine("Duration", check.durationMillis?.let { "$it ms" } ?: "—")
        val failure = check.failure
        DiagnosticLine("HTTP status", failure?.httpStatus?.toString() ?: "—")
        DiagnosticLine("Provider error code", failure?.serviceCode ?: "Not available")
        DiagnosticLine("Error category", failure?.code ?: "—")
        failure?.message?.let { SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall) } }
        failure?.advice?.let { Text(it, color = MaterialTheme.colorScheme.secondary) }
        Text("Only a redacted error excerpt is shown. No credentials, authorization headers or full response bodies are retained.")
    }
}

@Composable
private fun DiagnosticDialog(title: String, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp), content = content) },
        confirmButton = { TextButton(onDismiss) { Text("Close") } })
}

@Composable
private fun TelemetryCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun DiagnosticLine(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun TokenLine(label: String, input: Number?, output: Number?) {
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Text("Input tokens"); Text(tokenNumber(input)) }
            Column(Modifier.weight(1f)) { Text("Output tokens"); Text(tokenNumber(output)) }
        }
    }
}

private fun requestLabel(record: TelemetryRecord): String = when (record.purpose) {
    "COMPACTION" -> localizeUiText("Compaction") + " · " + record.actor
    "DIAGNOSTIC" -> localizeUiText("Checks")
    "JOURNAL" -> localizeUiText("Journal")
    else -> if (record.actor == "main") "Main" else if (record.actor == "subagent") localizeUiText("Sub-agent") else localizeUiText("Other")
}

private fun tokenNumber(value: Number?): String = value?.let {
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(it)
} ?: "—"

private fun diagnosticTime(value: Long): String =
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))
