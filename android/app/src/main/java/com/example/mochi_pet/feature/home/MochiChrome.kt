package com.example.mochi_pet.feature.home

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import com.example.mochi_pet.core.update.AppUpdate
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.model.isHomePresentation
import com.example.mochi_pet.core.navigation.MochiNavigationIntent

@Composable
internal fun AppUpdateDialog(
    update: AppUpdate,
    onDismiss: () -> Unit,
    onOpen: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mochi ${update.version}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(if (update.apkUrl != null) {
                    "Download the APK for your device. Your browser handles the download; Android asks before installation."
                } else {
                    "No compatible APK was found in this release. Open the release page to choose a download."
                })
                if (update.notes.isNotBlank()) Text(update.notes)
            }
        },
        confirmButton = {
            TextButton(onClick = { onOpen(update.apkUrl ?: update.releaseUrl) }) {
                Text(if (update.apkUrl != null) "Download APK" else "Open release")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Later") } },
    )
}

@Composable
internal fun MochiTopBar(
    surface: MochiSurface,
    onTasks: () -> Unit,
    onSettings: () -> Unit,
    onBrowse: () -> Unit = {},
    onPlanner: () -> Unit = {},
    onReturn: () -> Unit = {},
) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().testTag("mochi-header"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Mochi",
            color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (surface.isHomePresentation() || surface == MochiSurface.Conversation) {
                MochiHeaderAction("Planner", ToolGlyph.CALENDAR, "mochi-planner", onPlanner)
                MochiHeaderAction("Browse", ToolGlyph.WEBSITES, "mochi-browse", onBrowse)
            } else if (surface.isPlanner()) {
                MochiHeaderAction("Back", ToolGlyph.RETURN, "planner-back", onReturn)
            }
            MochiHeaderAction("Tasks", ToolGlyph.TASKS, "mochi-tasks", onTasks)
            MochiHeaderAction(
                if (surface == MochiSurface.Settings) "Done" else "Settings",
                if (surface == MochiSurface.Settings) ToolGlyph.CHECK else ToolGlyph.SETTINGS,
                "mochi-settings",
                onSettings,
            )
        }
    }
}

internal fun MochiSurface.isPlanner() = this == MochiSurface.Today || this is MochiSurface.CalendarMonth ||
    this is MochiSurface.CalendarDay || this is MochiSurface.Todo

@Composable
private fun MochiHeaderAction(label: String, glyph: ToolGlyph, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick,
        modifier = Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp).testTag(tag),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ToolGlyphIcon(glyph, Modifier.size(18.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
        }
    }
}

@Composable
internal fun MochiModeSwitch(
    companion: Boolean,
    onNavigate: (MochiNavigationIntent) -> Unit,
    chatMuted: Boolean,
    muteEnabled: Boolean,
    onSetChatMuted: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().testTag("mochi-modes"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            modifier = Modifier.weight(1f, fill = false).padding(end = 12.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        ) {
            FlowRow(Modifier.padding(horizontal = 4.dp)) {
                SkillSectionTab("Chat", !companion, { onNavigate(MochiNavigationIntent.ShowConversation) })
                SkillSectionTab("Companion", companion, { onNavigate(MochiNavigationIntent.ShowFace) })
            }
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            if (!companion) {
                val muteLabel = localizeUiText(if (chatMuted) "Unmute chat replies" else "Mute chat replies")
                androidx.compose.material3.IconToggleButton(
                    checked = chatMuted,
                    onCheckedChange = onSetChatMuted,
                    enabled = muteEnabled,
                    modifier = Modifier.fillMaxSize().semantics { contentDescription = muteLabel },
                ) {
                    ToolGlyphIcon(if (chatMuted) ToolGlyph.MUTED else ToolGlyph.SPEAKER, Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
internal fun NavigationBar(
    surface: MochiSurface,
    onNavigate: (MochiNavigationIntent) -> Unit,
    onOpenMochi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.layout { measurable, constraints ->
        val rise = 8.dp.roundToPx()
        val bar = measurable.measure(constraints.offset(vertical = rise))
        // Draw into the existing canvas gap without increasing the bar's layout height.
        layout(bar.width, bar.height - rise) { bar.placeRelative(0, -rise) }
    }) {
        Box(
            Modifier.matchParentSize().padding(top = 8.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f), RoundedCornerShape(20.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(20.dp))
                .testTag("navigation-bar-background"),
        )
        Row(
            modifier = Modifier.padding(horizontal = 4.dp)
                .height(androidx.compose.foundation.layout.IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            MochiNavigationItem(
                label = "Lab",
                glyph = ToolGlyph.APPS,
                selected = surface == MochiSurface.Lab,
                onClick = { onNavigate(MochiNavigationIntent.ShowLab) },
                modifier = Modifier.weight(1f),
            )
            MochiNavigationItem(
                label = "Channels",
                glyph = ToolGlyph.CHANNELS,
                selected = surface == MochiSurface.Channels,
                onClick = { onNavigate(MochiNavigationIntent.ShowChannels) },
                modifier = Modifier.weight(1f),
            )
            MochiNavigationItem(
                label = "Mochi",
                glyph = ToolGlyph.MOCHI,
                selected =
                    surface == MochiSurface.Face ||
                        surface == MochiSurface.DateTime ||
                        surface == MochiSurface.Weather ||
                        surface == MochiSurface.Card ||
                        surface == MochiSurface.Conversation,
                onClick = onOpenMochi,
                modifier = Modifier.weight(1f),
            )
            MochiNavigationItem(
                label = "Skills",
                glyph = ToolGlyph.SKILLS,
                selected = surface == MochiSurface.Skills,
                onClick = { onNavigate(MochiNavigationIntent.ShowSkills) },
                modifier = Modifier.weight(1f),
            )
            MochiNavigationItem(
                label = "Tools",
                glyph = ToolGlyph.TOOLS,
                selected = surface == MochiSurface.Tools,
                onClick = { onNavigate(MochiNavigationIntent.ShowTools) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun MochiNavigationItem(
    label: String,
    glyph: ToolGlyph,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .padding(top = if (glyph == ToolGlyph.MOCHI) 0.dp else 8.dp)
            .heightIn(min = 48.dp)
            .fillMaxHeight()
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.BottomCenter,
    ) {
        if (selected && glyph != ToolGlyph.MOCHI) {
            Box(Modifier.matchParentSize().background(
                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f), RoundedCornerShape(16.dp),
            ))
        }
        Column(
            modifier = Modifier.padding(bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (glyph == ToolGlyph.MOCHI) 2.dp else 4.dp),
        ) {
            if (glyph == ToolGlyph.MOCHI) Box(
                Modifier.size(44.dp)
                    .background(if (selected) Color(0xFFFFC7B3) else Color(0xFFF2B9A9), CircleShape)
                    .border(2.dp, MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                    .testTag("mochi-navigation-circle"), contentAlignment = Alignment.Center,
            ) {
                MochiNavigationMark(Modifier.size(36.dp))
            }
            else ToolGlyphIcon(
                glyph,
                Modifier.size(18.dp).testTag("navigation-icon-$label"),
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = label,
                modifier = Modifier.fillMaxWidth().testTag("navigation-label-$label"),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                letterSpacing = 0.sp,
            )
        }
    }
}
