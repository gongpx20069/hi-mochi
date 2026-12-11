package com.example.mochi_pet.feature.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.text.stripMarkdownFrontmatter
import com.example.mochi_pet.ui.text.MarkdownContent
import com.example.mochi_pet.core.skills.MarketSkillSummary
import com.example.mochi_pet.core.skills.MochiSkill
import com.example.mochi_pet.core.skills.DownloadedSkill
import com.example.mochi_pet.core.skills.InstallWindow
import com.example.mochi_pet.core.skills.SkillOrigin
import com.example.mochi_pet.core.skills.SkillReadiness

@Composable
internal fun SkillsSurface(
    state: SkillsUiState,
    onSearch: (String) -> Unit,
    onLoadPopular: () -> Unit,
    onPreview: (MarketSkillSummary) -> Unit,
    onClearPreview: () -> Unit,
    onInstall: (MarketSkillSummary) -> Unit,
    onEdit: (String, String) -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onDelete: (String) -> Unit,
    onCheckUpdates: () -> Unit,
    onApplyUpdate: (String) -> Unit,
    onOpenJournalSettings: () -> Unit = {},
) {
    var explore by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var selectedSkill by remember { mutableStateOf<MochiSkill?>(null) }
    var pendingDelete by remember { mutableStateOf<MochiSkill?>(null) }
    var pendingUpdate by remember { mutableStateOf<MochiSkill?>(null) }
    val installedIds = state.skills.mapTo(mutableSetOf(), MochiSkill::id)

    LaunchedEffect(explore) {
        if (explore && state.searchResults.isEmpty()) {
            onLoadPopular()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SurfaceHeader(
            title = "Skills",
            subtitle = if (explore) {
                "Explore skills.sh"
            } else {
                "Built-in and installed capabilities"
            },
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SkillSectionTab(
                    label = "Installed",
                    selected = !explore,
                    onClick = { explore = false },
                )
                SkillSectionTab(
                    label = "Explore",
                    selected = explore,
                    onClick = { explore = true },
                )
            }
            if (!explore) TextButton(
                onClick = onCheckUpdates,
                enabled = !state.isLoading,
            ) {
                Text("Check for updates")
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        if (explore) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search skills.sh") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { onSearch(query) },
                    enabled = query.isNotBlank() && !state.isSearching,
                ) {
                    Text("Search")
                }
            }
        }
        state.feedback?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }
        if (state.isLoading || state.isSearching) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (explore) {
                item {
                    Text(
                        text = state.marketHeading,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
                itemsIndexed(
                    items = state.searchResults,
                    key = { _, skill -> skill.id },
                ) { index, skill ->
                    MarketSkillCard(
                        skill = skill,
                        rank = index + 1,
                        installed = skill.id in installedIds,
                        onView = { onPreview(skill) },
                        onInstall = { onInstall(skill) },
                    )
                }
            } else {
                items(state.skills, key = MochiSkill::id) { skill ->
                    InstalledSkillCard(
                        onOpenJournalSettings = onOpenJournalSettings,
                        skill = skill,
                        readiness = state.readinessById[skill.id],
                        onView = { selectedSkill = skill },
                        onSetEnabled = onSetEnabled,
                        onDelete = { pendingDelete = skill },
                        onApplyUpdate = { pendingUpdate = skill },
                    )
                }
            }
        }
    }

    state.preview?.let { preview ->
        MarketSkillPreviewDialog(
            skill = preview,
            installed = preview.marketId in installedIds,
            onDismiss = onClearPreview,
            onInstall = {
                state.searchResults.firstOrNull {
                    it.id == preview.marketId
                }?.let(onInstall)
                onClearPreview()
            },
        )
    }
    selectedSkill?.let { skill ->
        SkillContentDialog(
            skill = skill,
            readiness = state.readinessById[skill.id],
            onDismiss = { selectedSkill = null },
            onSave = { content ->
                onEdit(skill.id, content)
                selectedSkill = null
            },
        )
    }
    pendingDelete?.let { skill ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Remove ${skill.name}?") },
            text = { Text("This removes the locally installed market skill.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete(skill.id)
                        pendingDelete = null
                    },
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }
    pendingUpdate?.let { skill ->
        AlertDialog(
            onDismissRequest = { pendingUpdate = null },
            title = { Text("Update ${skill.name}?") },
            text = {
                Text(
                    if (skill.modified) {
                        "This skill has local edits. Updating will replace " +
                            "them with the latest skills.sh version."
                    } else {
                        "Replace the installed content with the latest " +
                            "skills.sh version."
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onApplyUpdate(skill.id)
                        pendingUpdate = null
                    },
                ) {
                    Text("Update")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUpdate = null }) {
                    Text("Keep local")
                }
            },
        )
    }
}

@Composable
internal fun SkillSectionTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = if (selected) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
            } else {
                Color.Transparent
            },
            shape = RoundedCornerShape(10.dp),
        ) {
            Text(
                text = label,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
internal fun InstalledSkillCard(
    skill: MochiSkill,
    readiness: SkillReadiness?,
    onView: () -> Unit,
    onSetEnabled: (String, Boolean) -> Unit,
    onDelete: () -> Unit,
    onApplyUpdate: (String) -> Unit,
    onOpenJournalSettings: () -> Unit = {},
) {
    PlannerCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onView),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    CapabilityTitle(skill.name, localize = skill.origin == SkillOrigin.BUILT_IN)
                    if (skill.origin == SkillOrigin.BUILT_IN) {
                        Text(
                            text =
                            "Built-in · " +
                                when {
                                    !skill.enabled -> "Disabled"
                                    skill.id != "builtin:memory-recall" && readiness?.isReady != true -> "Suspended"
                                    else -> "Enabled"
                                },
                            color =
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    } else {
                        MaterialText(
                            text = "${skill.source}" +
                                if (skill.modified) " · Modified" else "",
                            color =
                                MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (skill.id == "builtin:memory-recall") {
                        com.example.mochi_pet.feature.journal.JournalManagedControl(skill.enabled, onOpenJournalSettings)
                    } else CapabilitySwitch(
                        checked = skill.enabled,
                        onCheckedChange = {
                            onSetEnabled(skill.id, it)
                        },
                        enabled = skill.enabled || readiness?.isReady == true,
                    )
                    if (skill.updateAvailable) {
                        Text(
                            text = "Update",
                            color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
            CapabilitySummary(skill.description, localize = skill.origin == SkillOrigin.BUILT_IN)
            if (skill.id != "builtin:memory-recall" && readiness?.isReady == false) {
                Text(
                    text = readiness.declarationError ?: (
                        if (readiness.anyToolRequirements.isNotEmpty()) "Enable at least one Tool in: "
                        else "Enable required Tool groups first: "
                    ) + readiness.missingRequirements.sorted().joinToString(),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CapabilityAction(onClick = onView) {
                Text("View")
            }
            if (skill.origin == SkillOrigin.MARKET) {
                if (skill.updateAvailable) {
                    CapabilityAction(onClick = { onApplyUpdate(skill.id) }, emphasized = true) {
                        Text("Update")
                    }
                }
                CapabilityAction(onClick = onDelete) {
                    Text("Remove")
                }
            }
        }
    }
}

@Composable
private fun MarketSkillCard(
    skill: MarketSkillSummary,
    rank: Int,
    installed: Boolean,
    onView: () -> Unit,
    onInstall: () -> Unit,
) {
    PlannerCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onView),
        ) {
            CapabilityTitle("#$rank  ${skill.name}", localize = false)
            MaterialText(
                text = skill.source,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
            )
            Text(
                text = skill.installMetricText(),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CapabilityAction(onClick = onView) {
                Text("View")
            }
            CapabilityAction(
                onClick = onInstall,
                enabled = !installed,
                emphasized = true,
            ) {
                Text(if (installed) "Installed" else "Install")
            }
        }
    }
}

private fun MarketSkillSummary.heatLabel(): String =
    when (installWindow) {
        InstallWindow.LAST_24_HOURS -> when {
            installs >= 20_000 -> "Very hot"
            installs >= 10_000 -> "Hot"
            installs >= 3_000 -> "Popular"
            installs >= 1_000 -> "Growing"
            else -> "New"
        }
        InstallWindow.ALL_TIME -> when {
            installs >= 500_000 -> "Very high popularity"
            installs >= 100_000 -> "High popularity"
            installs >= 10_000 -> "Popular"
            installs >= 1_000 -> "Growing"
            else -> "New"
        }
    }

private fun MarketSkillSummary.installMetricText(): String =
    when (installWindow) {
        InstallWindow.LAST_24_HOURS ->
            "${installs} installs in 24h · ${heatLabel()}"
        InstallWindow.ALL_TIME ->
            "${installs} total installs · ${heatLabel()}"
    }

@Composable
private fun SkillContentDialog(
    skill: MochiSkill,
    readiness: SkillReadiness?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var content by remember(skill.id) { mutableStateOf(skill.content) }
    val readOnly = skill.origin == SkillOrigin.BUILT_IN
    var editing by remember(skill.id) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            if (readOnly) {
                Text(skill.name)
            } else {
                MaterialText(skill.name)
            }
        },
        text = {
            Column {
                if (readOnly) {
                    Text(
                        text = skill.description,
                        color =
                            MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text =
                        "Built-in · " +
                            when {
                                !skill.enabled -> "Disabled"
                                readiness?.isReady != true -> "Suspended"
                                else -> "Enabled"
                            },
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "Instructions are managed by Mochi.",
                        style = MaterialTheme.typography.labelSmall,
                    )
                } else {
                    MaterialText(
                        text = skill.source,
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (skill.enabled) "Enabled" else "Disabled",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                if (!readOnly) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SkillSectionTab(
                            label = "Preview",
                            selected = !editing,
                            onClick = { editing = false },
                            modifier = Modifier.weight(1f),
                        )
                        SkillSectionTab(
                            label = "Edit",
                            selected = editing,
                            onClick = { editing = true },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                }
                if (editing) {
                    OutlinedTextField(
                        value = content,
                        onValueChange = { content = it },
                        minLines = 12,
                        maxLines = 18,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    SkillMarkdownContent(content)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (editing) {
                        onSave(content)
                    } else {
                        onDismiss()
                    }
                },
            ) {
                Text(if (editing) "Save" else "Done")
            }
        },
        dismissButton = if (editing) {
            {
                TextButton(onClick = { editing = false }) {
                    Text("Preview")
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun MarketSkillPreviewDialog(
    skill: DownloadedSkill,
    installed: Boolean,
    onDismiss: () -> Unit,
    onInstall: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(skill.name) },
        text = {
            Column {
                MaterialText(
                    text = skill.source,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
                Spacer(modifier = Modifier.height(8.dp))
                SkillMarkdownContent(skill.content)
            }
        },
        confirmButton = {
            TextButton(
                onClick = if (installed) onDismiss else onInstall,
            ) {
                Text(if (installed) "Installed" else "Install")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
    )
}

@Composable
private fun SkillMarkdownContent(content: String) {
    MarkdownContent(
        text = remember(content) { stripMarkdownFrontmatter(content) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState()),
    )
}
