package com.example.mochi_pet.feature.home

import com.example.mochi_ui.mochiColor
import androidx.compose.ui.platform.testTag
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun ChatPipelineIndicator(state: ChatPipelineUiState) {
    AnimatedVisibility(
        visible = state.isActive,
        enter = fadeIn(tween(220)) + expandVertically(tween(260)),
        exit = fadeOut(tween(160)) + shrinkVertically(tween(220)),
    ) {
        PipelineCard(state)
    }
}

@Composable
private fun PipelineCard(state: ChatPipelineUiState) {
    val accent by animateColorAsState(
        targetValue = state.stage.accentColor(),
        animationSpec = tween(320),
        label = "pipeline-accent",
    )
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat-pipeline")
            .semantics {
                contentDescription =
                    "${localizeUiText(state.stage.displayText())}. " +
                    localizeUiText(state.stage.supportingText())
            },
        color = mochiColor(Color(0xFF211C28), MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PipelinePulse(accent = accent)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.stage.displayText(),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    val detail = state.detail
                        ?.take(120)
                        ?.takeIf(String::isNotBlank)
                    if (detail == null) {
                        Text(
                            text = state.stage.supportingText(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                        )
                    } else {
                        MaterialText(
                            text = if (state.stage == ChatPipelineStage.QUEUED) localizeUiText(detail) else detail,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                        )
                    }
                }
            }
            PipelineTrack(
                stage = state.stage,
                accent = accent,
            )
        }
    }
}

@Composable
internal fun PipelinePulse(accent: Color) {
    val transition = rememberInfiniteTransition(label = "pipeline-pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.82f,
        targetValue = 1.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pipeline-pulse-scale",
    )
    Box(
        modifier = Modifier.size(30.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(26.dp)
                .graphicsLayer {
                    scaleX = pulse
                    scaleY = pulse
                    alpha = 1.3f - pulse
                }
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.24f)),
        )
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(accent),
        )
    }
}

@Composable
private fun PipelineTrack(
    stage: ChatPipelineStage,
    accent: Color,
) {
    val stages = remember {
        listOf(
            ChatPipelineStage.LISTENING,
            ChatPipelineStage.QUEUED,
            ChatPipelineStage.SKILLING,
            ChatPipelineStage.THINKING,
            ChatPipelineStage.SUBAGENT,
            ChatPipelineStage.TOOL,
            ChatPipelineStage.SUMMARY,
            ChatPipelineStage.COMPACTING,
            ChatPipelineStage.SPEAKING,
        )
    }
    val activeIndex = stages.indexOf(stage)
    Row(
        modifier = Modifier.fillMaxWidth().testTag("chat-pipeline-track"),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        stages.forEachIndexed { index, _ ->
            val completed = index < activeIndex
            val selected = index == activeIndex
            Box(
                modifier = Modifier
                    .weight(if (selected) 1.65f else 1f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            selected -> accent
                            completed -> accent.copy(alpha = 0.38f)
                            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                        },
                    ),
            )
        }
    }
}

internal fun ChatPipelineStage.displayText(): String =
    when (this) {
        ChatPipelineStage.IDLE -> ""
        ChatPipelineStage.LISTENING -> "Listening"
        ChatPipelineStage.QUEUED -> "Queued"
        ChatPipelineStage.SKILLING -> "Choosing skills"
        ChatPipelineStage.THINKING -> "Thinking"
        ChatPipelineStage.SUBAGENT -> "Delegating"
        ChatPipelineStage.TOOL -> "Working"
        ChatPipelineStage.SUMMARY -> "Composing"
        ChatPipelineStage.COMPACTING -> "Organizing task context"
        ChatPipelineStage.SPEAKING -> "Speaking"
    }

private fun ChatPipelineStage.supportingText(): String =
    when (this) {
        ChatPipelineStage.IDLE -> ""
        ChatPipelineStage.LISTENING -> "I'm here. Say what you need."
        ChatPipelineStage.QUEUED -> "Waiting to start or resume."
        ChatPipelineStage.SKILLING -> "Finding the best way to help."
        ChatPipelineStage.THINKING -> "Making sense of your request."
        ChatPipelineStage.SUBAGENT ->
            "Waiting for Mochi's specialist to finish."
        ChatPipelineStage.TOOL -> "Using Mochi's local tools."
        ChatPipelineStage.SUMMARY -> "Turning the result into a clear answer."
        ChatPipelineStage.COMPACTING -> "Keeping key findings so this task can continue."
        ChatPipelineStage.SPEAKING -> "Reading the answer aloud."
    }

private fun ChatPipelineStage.accessibilityText(): String =
    "${displayText()}. ${supportingText()}"

@Composable
private fun ChatPipelineStage.accentColor(): Color =
    when (this) {
        ChatPipelineStage.LISTENING -> mochiColor(Color(0xFF62DFC3), Color(0xFF147D68))
        ChatPipelineStage.QUEUED -> mochiColor(Color(0xFFB8C2CE), Color(0xFF5C6470))
        ChatPipelineStage.SKILLING -> mochiColor(Color(0xFFB399FF), Color(0xFF70518D))
        ChatPipelineStage.THINKING -> mochiColor(Color(0xFFFFBD70), Color(0xFF8E551B))
        ChatPipelineStage.SUBAGENT -> mochiColor(Color(0xFF68C7FF), Color(0xFF23658E))
        ChatPipelineStage.TOOL -> mochiColor(Color(0xFF8FAEFF), Color(0xFF345FA7))
        ChatPipelineStage.SUMMARY -> mochiColor(Color(0xFFFFA76C), Color(0xFF9E5025))
        ChatPipelineStage.COMPACTING -> mochiColor(Color(0xFFB399FF), Color(0xFF70518D))
        ChatPipelineStage.SPEAKING -> mochiColor(Color(0xFFFF8FB4), Color(0xFFA54269))
        ChatPipelineStage.IDLE -> MaterialTheme.colorScheme.primary
    }
