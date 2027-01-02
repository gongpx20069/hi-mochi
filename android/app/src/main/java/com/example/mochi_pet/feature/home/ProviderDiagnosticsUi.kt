package com.example.mochi_pet.feature.home

import com.example.mochi_ui.mochiColor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.agent.context.ContextBudget
import com.example.mochi_pet.core.diagnostics.ConfigurationCheck
import com.example.mochi_pet.core.diagnostics.ModelTelemetryRepository
import com.example.mochi_pet.core.diagnostics.RepairTarget
import com.example.mochi_pet.core.diagnostics.TelemetryRecord
import com.example.mochi_pet.core.diagnostics.TelemetrySnapshot
import com.example.mochi_pet.core.diagnostics.providerFailureDescription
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
    LaunchedEffect(usage) {
        if (usage) {
            val t = state.telemetry
            onQuery(t.profileId, t.source, t.failures, 0)
        }
    }
    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!usage, { usage = false }, label = { Text("Connection checks") }, modifier = Modifier.weight(1f))
            FilterChip(usage, { usage = true }, label = { Text("Usage and debugging") }, modifier = Modifier.weight(1f))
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
    var budgetDetails by remember { mutableStateOf(false) }
    var method by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<TelemetryRecord?>(null) }
    val snapshot = state.snapshot
    val context = state.context
    val budget = context?.let { ContextBudget.from(it) }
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Last 30 days · this device", Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton({ onQuery(state.profileId, state.source, state.failures, 0) },
                    enabled = !state.loading) { Text("Refresh") }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.collectionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        item {
            TelemetryCard(color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Estimated input capacity", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text(capacitySource(context?.limits?.source), Modifier.weight(0.7f),
                        style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End,
                        color = MaterialTheme.colorScheme.secondary)
                }
                Text(budget?.input?.let(::tokenNumber) ?: localizeUiText("Not confirmed"),
                    style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.secondary)
                Text(budget?.trigger?.let {
                    localizeUiText("Compaction trigger: %s tokens").format(tokenNumber(it))
                } ?: localizeUiText("No applicable capacity information. This does not mean the connection is unavailable."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(context?.metadataState ?: "unknown", Modifier.align(Alignment.CenterVertically),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ budgetDetails = true }) { Text("How is the budget calculated?") }
                }
            }
        }
        if (snapshot != null) {
            item {
                UsageSummary(snapshot)
            }
            item {
                TextButton({ method = !method }) { Text("How are these numbers calculated?") }
                if (method) {
                    TokenLine("Reported totals", snapshot.requestInput.total, snapshot.requestOutput.total)
                    Text("Totals include reported usage from Main, Sub-agents, compaction and retries, without double counting. Checks are excluded. Missing usage is unknown, not zero. Task averages require an ended task with all requests and usage retained; cached and reasoning tokens are subsets.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            item {
                TelemetryCard {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Local debugging records", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Text("${tokenNumber(snapshot.bytes / 1048576.0)} / 20 MiB",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    LinearProgressIndicator(progress = {
                        (snapshot.bytes.toFloat() / ModelTelemetryRepository.SPACE_BUDGET).coerceIn(0f, 1f)
                    }, modifier = Modifier.fillMaxWidth())
                    Text("Retained locally for up to 30 days and 20,000 requests, subject to the storage budget. Failed requests include redacted exception details, which may contain diagnostic excerpts. Requests, replies and audio are not separately recorded. No upload or backup.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton({ clear = true }, enabled = !state.loading) { Text("Clear debugging data") }
                }
            }
        }
        item {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Recent requests", Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(state.failures, { onQuery(state.profileId, state.source, it, 0) }, enabled = !state.loading)
                    Text("Failures only", style = MaterialTheme.typography.labelMedium)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("all" to "All", "main" to "Main", "subagent" to "Sub-agent",
                    "compaction" to "Compaction", "diagnostic" to "Checks").forEach { (id, name) ->
                    FilterChip(state.source == id, { onQuery(state.profileId, id, state.failures, 0) },
                        label = { Text(name) }, enabled = !state.loading)
                }
            }
        }
        items(snapshot?.records.orEmpty(), key = { it.id }) { record ->
            RequestRow(record, onClick = { selected = record })
        }
        if (snapshot != null) item {
            if (snapshot.records.isEmpty()) Text("No matching requests")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton({ onQuery(state.profileId, state.source, state.failures,
                    (state.offset - ModelTelemetryRepository.PAGE_SIZE).coerceAtLeast(0)) },
                    enabled = state.offset > 0 && !state.loading) { Text("Previous page") }
                TextButton({ onQuery(state.profileId, state.source, state.failures, state.offset + ModelTelemetryRepository.PAGE_SIZE) },
                    enabled = snapshot.hasNext && !state.loading) { Text("Next page") }
            }
            Text("10 requests per page · loaded on demand", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (budgetDetails) DiagnosticDialog("How is the budget calculated?", { budgetDetails = false }) {
        DiagnosticLine("Context window", tokenNumber(context?.limits?.context))
        DiagnosticLine("Independent input limit", tokenNumber(context?.limits?.input))
        DiagnosticLine("Estimated input capacity", tokenNumber(budget?.input))
        DiagnosticLine("Compaction trigger", tokenNumber(budget?.trigger))
        DiagnosticLine("Summary soft target", "30% of selected old content")
        DiagnosticLine("Capacity source", capacitySource(context?.limits?.source))
        DiagnosticLine("Metadata freshness", context?.metadataState ?: "unknown")
        Text("Input capacity is the smaller known context window or independent input limit. Compaction starts at 90%. The summary aims for 30% of selected old content, not 30% of the window. The complete request must fit its input or recovery budget. Unknown capacity does not trigger proactive compaction. These are estimates, not provider guarantees.",
            style = MaterialTheme.typography.bodySmall)
    }
    if (clear) AlertDialog(
        onDismissRequest = { clear = false }, title = { Text("Clear debugging data?") },
        text = { Text("Clear local telemetry for all connections. Conversations, provider settings and model capacity calibration are kept. Running requests from before clearing will not restore old records.") },
        confirmButton = { TextButton({ clear = false; onClear() }) { Text("Clear") } },
        dismissButton = { TextButton({ clear = false }) { Text("Cancel") } },
    )
    selected?.let { record ->
        var showTrace by remember(record.id) { mutableStateOf(false) }
        DiagnosticDialog("Request details", { selected = null }) {
            DiagnosticLine("Request ID", record.id)
            DiagnosticLine("Root task", record.rootId ?: "—")
            DiagnosticLine("Purpose", requestLabel(record))
            DiagnosticLine("Request status", requestStatus(record))
            if (record.status == "failed") {
                record.failureReason?.let { DiagnosticLine("Failure reason", providerFailureDescription(it)) }
                record.providerCode?.let { DiagnosticLine("Provider error code", it) }
                record.errorTrace?.let { trace ->
                    TextButton({ showTrace = !showTrace }) { Text(if (showTrace) "Hide exception trace" else "Exception trace") }
                    if (showTrace) SelectionContainer {
                        Text(trace, Modifier.testTag("request-error-trace"), style = MaterialTheme.typography.bodySmall,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                    }
                }
            }
            record.compactionOutcome?.let { DiagnosticLine("Compaction outcome", it) }
            record.compactionReason?.let { DiagnosticLine("Compaction reason", it) }
            DiagnosticLine("Duration", "${record.durationMillis} ms")
            TokenLine("Reported usage", record.input, record.output)
            DiagnosticLine("Cached input subset", tokenNumber(record.cached))
            DiagnosticLine("Reasoning output subset", tokenNumber(record.reasoning))
            DiagnosticLine("Estimated input", tokenNumber(record.estimatedInput))
            DiagnosticLine("Input capacity at request", tokenNumber(record.inputBudget))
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
private fun UsageSummary(snapshot: TelemetrySnapshot) {
    val largeText = LocalDensity.current.fontScale > 1.3f
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Model usage", style = MaterialTheme.typography.titleMedium)
        Text(localizeUiText("%s business requests · %s ended tasks")
            .format(tokenNumber(snapshot.requests), tokenNumber(snapshot.tasks)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        snapshot.firstAt?.let {
            Text(localizeUiText("Retained since %s · not a complete monthly bill").format(diagnosticTime(it)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (snapshot.requests == 0L) {
            TelemetryCard { Text("No usage collected yet. Historical consumption cannot be reconstructed.") }
        } else {
            if (largeText) {
                UsageTotal("Reported input", snapshot.requestInput.total, MaterialTheme.colorScheme.secondary)
                UsageTotal("Reported output", snapshot.requestOutput.total, mochiColor(Color(0xFF9BD8C6), Color(0xFF236C57)))
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                UsageTotal("Reported input", snapshot.requestInput.total, MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
                UsageTotal("Reported output", snapshot.requestOutput.total, mochiColor(Color(0xFF9BD8C6), Color(0xFF236C57)), Modifier.weight(1f))
            }
            TelemetryCard(modifier = Modifier.testTag("telemetry-metrics")) {
                if (!largeText) MetricRow("Metric", "Input tokens", "Output tokens", header = true)
                listOf(
                    Triple("Per-task average", snapshot.taskInput.average, snapshot.taskOutput.average),
                    Triple("Per-task maximum", snapshot.taskInput.maximum, snapshot.taskOutput.maximum),
                    Triple("Per-request average", snapshot.requestInput.average, snapshot.requestOutput.average),
                    Triple("Per-request maximum", snapshot.requestInput.maximum, snapshot.requestOutput.maximum),
                ).forEach { (label, input, output) ->
                    if (largeText) TokenLine(label, input, output)
                    else MetricRow(label, tokenNumber(input), tokenNumber(output))
                }
            }
            Text(localizeUiText("Input usage: %s / %s · Output usage: %s / %s")
                .format(snapshot.requestInput.samples, snapshot.requests, snapshot.requestOutput.samples, snapshot.requests),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(localizeUiText("Complete task samples: input %s / %s · output %s / %s")
                .format(snapshot.taskInput.samples, snapshot.tasks, snapshot.taskOutput.samples, snapshot.tasks),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun UsageTotal(label: String, value: Long?, color: Color, modifier: Modifier = Modifier) {
    TelemetryCard(modifier.testTag("telemetry-total-$label")) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val total = when {
            value == null -> "—"
            value >= 1_000_000 -> tokenNumber(value / 1_000_000.0) + "M"
            value >= 10_000 -> tokenNumber(value / 1000.0) + "K"
            else -> tokenNumber(value)
        }
        Text(total, style = MaterialTheme.typography.headlineSmall, color = color)
        Text("Provider-reported tokens", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MetricRow(label: String, input: String, output: String, header: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1.2f), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        val style = if (header) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall
        Text(input, Modifier.weight(1f), style = style, textAlign = TextAlign.End)
        Text(output, Modifier.weight(1f), style = style, textAlign = TextAlign.End)
    }
    if (header) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun RequestRow(record: TelemetryRecord, onClick: () -> Unit) {
    val color = when {
        record.status != "success" || record.compactionOutcome == "failed" -> MaterialTheme.colorScheme.error
        record.purpose == "COMPACTION" && record.after == null -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> mochiColor(Color(0xFF9BD8C6), Color(0xFF236C57))
    }
    Surface(onClick = onClick, color = Color.Transparent, modifier = Modifier.fillMaxWidth().testTag("telemetry-request-${record.id}")) {
        Column {
            Row(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.padding(top = 6.dp).size(6.dp).background(color, CircleShape))
                Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(requestLabel(record), style = MaterialTheme.typography.labelLarge)
                    Text(diagnosticTime(record.startedAt), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(requestStatus(record), style = MaterialTheme.typography.labelSmall, color = color)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${tokenNumber(record.input)} / ${tokenNumber(record.output)}",
                        style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.End)
                    Text(localizeUiText("%s s · input / output").format(tokenNumber(record.durationMillis / 1000.0)),
                        style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
private fun TelemetryCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier, shape = MaterialTheme.shapes.large, color = color,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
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

private fun requestStatus(record: TelemetryRecord): String =
    if (record.compactionReason != null) record.compactionReason
    else if (record.purpose == "COMPACTION" && record.status == "success" && record.after == null) {
        "Response received · summary not committed"
    } else record.errorCode ?: record.status

private fun capacitySource(source: String?): String = when {
    source?.startsWith("catalog") == true -> "Model catalog estimate"
    source?.startsWith("provider") == true -> "Provider reported"
    else -> "Capacity unknown"
}

private fun tokenNumber(value: Number?): String = value?.let {
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(it)
} ?: "—"

private fun diagnosticTime(value: Long): String =
    DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(value))
