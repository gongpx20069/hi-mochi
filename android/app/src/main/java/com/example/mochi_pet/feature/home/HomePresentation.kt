package com.example.mochi_pet.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text as MaterialText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.mochi_pet.core.model.MochiSurface
import com.example.mochi_pet.core.navigation.MochiNavigationIntent
import com.example.mochi_pet.core.presentation.CardAction
import com.example.mochi_pet.core.presentation.CardActionType
import com.example.mochi_pet.core.presentation.CardPresentation
import com.example.mochi_pet.core.presentation.CardType
import com.example.mochi_pet.core.wake.WakeRuntimeState

@Composable
internal fun HomePresentationSurface(
    surface: MochiSurface,
    pipelineState: ChatPipelineUiState,
    wakeState: WakeRuntimeState,
    focusMode: Boolean,
    weatherState: WeatherUiState,
    card: CardPresentation?,
    cameraSnapshot: CameraSnapshotUiState?,
    onNavigate: (MochiNavigationIntent) -> Unit,
    onCardAction: (CardPresentation, CardAction) -> Unit,
    onDismissCameraSnapshot: () -> Unit,
    onFocus: () -> Unit,
) {
    AnimatedContent(
        targetState = surface,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            (
                fadeIn(tween(360)) +
                    scaleIn(
                        initialScale = 0.88f,
                        animationSpec = tween(
                            durationMillis = 420,
                            easing = FastOutSlowInEasing,
                        ),
                    )
                ).togetherWith(
                fadeOut(tween(220)) +
                    scaleOut(
                        targetScale = 1.08f,
                        animationSpec = tween(280),
                    ),
            )
        },
        contentKey = { it::class },
        label = "home-presentation-morph",
    ) { target ->
        when (target) {
            MochiSurface.Face -> MochiFace(
                pipelineState = pipelineState,
                wakeState = wakeState,
                focusMode = focusMode,
                onFocus = onFocus,
            )
            MochiSurface.DateTime -> MochiDateTime(
                onRestoreFace = {
                    onNavigate(MochiNavigationIntent.ShowFace)
                },
            )
            MochiSurface.Weather -> MochiWeather(
                state = weatherState,
                onRestoreFace = {
                    onNavigate(MochiNavigationIntent.ShowFace)
                },
                onRetry = {
                    onNavigate(MochiNavigationIntent.ShowWeather)
                },
            )
            MochiSurface.Card -> {
                if (cameraSnapshot != null) {
                    CameraSnapshotCard(
                        snapshot = cameraSnapshot,
                        onDismiss = onDismissCameraSnapshot,
                    )
                } else {
                    card?.let {
                        MochiGeneratedCard(
                            card = it,
                            onAction = { action -> onCardAction(it, action) },
                            onRestoreFace = {
                                onNavigate(MochiNavigationIntent.ShowFace)
                            },
                        )
                    }
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun CameraSnapshotCard(
    snapshot: CameraSnapshotUiState,
    onDismiss: () -> Unit,
) {
    val imageAspectRatio = (
        snapshot.bitmap.width.toFloat() /
            snapshot.bitmap.height.toFloat()
        ).coerceIn(0.55f, 2.2f)
    val location = listOfNotNull(snapshot.home, snapshot.room)
        .joinToString(" · ")

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 16.dp),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black,
            shape = RoundedCornerShape(24.dp),
        ) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .aspectRatio(imageAspectRatio)
                        .clip(RoundedCornerShape(18.dp)),
                ) {
                    Image(
                        bitmap = snapshot.bitmap.asImageBitmap(),
                        contentDescription = localizeUiText(
                            "Latest Mi Home camera event",
                        ),
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CameraSnapshotOverlayChip("LATEST EVENT · NOT LIVE")
                        Spacer(modifier = Modifier.weight(1f))
                        Surface(
                            modifier = Modifier.clickable(onClick = onDismiss),
                            color = Color.Black.copy(alpha = 0.68f),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Text(
                                text = "Dismiss",
                                modifier = Modifier.padding(
                                    horizontal = 12.dp,
                                    vertical = 7.dp,
                                ),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.Black.copy(alpha = 0.88f),
                                    ),
                                ),
                            )
                            .padding(
                                start = 16.dp,
                                top = 56.dp,
                                end = 16.dp,
                                bottom = 16.dp,
                            ),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = snapshot.cameraName,
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        if (location.isNotBlank()) {
                            Text(
                                text = location,
                                color = Color.White.copy(alpha = 0.78f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        snapshot.eventType?.let {
                            Text(
                                text = "Event: $it",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        snapshot.capturedAt?.let {
                            Text(
                                text = "Captured: $it",
                                color = Color.White.copy(alpha = 0.78f),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Text(
                            text = if (snapshot.readyForModel) {
                                "Mochi image analysis on · current run only"
                            } else {
                                "Device-only · model image input is off"
                            },
                            color = Color.White.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraSnapshotOverlayChip(label: String) {
    Surface(
        color = Color.Black.copy(alpha = 0.68f),
        shape = RoundedCornerShape(14.dp),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(
                horizontal = 10.dp,
                vertical = 6.dp,
            ),
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun MochiGeneratedCard(
    card: CardPresentation,
    onAction: (CardAction) -> Unit,
    onRestoreFace: () -> Unit,
) {
    val accent = card.type.accentColor()
    HomeInfoBackground(
        accent = accent,
        description = card.title,
    ) {
        HomeInfoHeader(
            eyebrow = card.type.displayName().uppercase(),
            accent = accent,
            onRestoreFace = onRestoreFace,
        )
        if (card.html != null) {
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MaterialText(card.title, color = Color(0xFF352832), style = MaterialTheme.typography.headlineSmall)
                Column(Modifier.fillMaxWidth().heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                    MaterialText(card.body.orEmpty(), color = Color(0xFF594650), style = MaterialTheme.typography.bodyMedium)
                }
                HtmlCardContent(card.html, accent, Modifier.fillMaxWidth().weight(1f))
                Column(Modifier.fillMaxWidth().heightIn(max = 144.dp).verticalScroll(rememberScrollState())) {
                    CardPresentationFooter(card, accent, compact = false, onAction = onAction)
                }
            }
            return@HomeInfoBackground
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(top = 18.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CardPresentationContent(
                card = card,
                accent = accent,
                compact = false,
                onAction = onAction,
            )
        }
    }
}

@Composable
internal fun InlineMochiCard(
    card: CardPresentation,
    onAction: (CardAction) -> Unit,
) {
    val accent = card.type.accentColor(compact = true)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = accent.copy(alpha = 0.10f),
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(
            width = 1.dp,
            color = accent.copy(alpha = 0.28f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = card.type.displayName().uppercase(),
                color = accent,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Black,
            )
            CardPresentationContent(
                card = card,
                accent = accent,
                compact = true,
                onAction = onAction,
            )
        }
    }
}

@Composable
private fun CardPresentationContent(
    card: CardPresentation,
    accent: Color,
    compact: Boolean,
    onAction: (CardAction) -> Unit,
) {
    MaterialText(
        text = card.title,
        color = if (compact) {
            MaterialTheme.colorScheme.onSurface
        } else {
            Color(0xFF352832)
        },
        style = if (compact) {
            MaterialTheme.typography.titleMedium
        } else {
            MaterialTheme.typography.headlineMedium
        },
        fontWeight = FontWeight.Black,
    )
    card.subtitle?.let {
        MaterialText(
            text = it,
            color = if (compact) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                Color(0xFF6F5964)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    card.hero?.let {
        MaterialText(
            text = it,
            color = if (compact) accent else Color(0xFF352832),
            style = if (compact) {
                MaterialTheme.typography.headlineSmall
            } else {
                MaterialTheme.typography.displayMedium
            },
            fontWeight = FontWeight.Black,
        )
    }
    card.body?.let {
        MaterialText(
            text = it,
            color = if (compact) {
                MaterialTheme.colorScheme.onSurface
            } else {
                Color(0xFF594650)
            },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = if (compact) 8 else Int.MAX_VALUE,
        )
    }
    if (card.metrics.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            card.metrics.take(3).forEach { metric ->
                Surface(
                    modifier = Modifier.weight(1f),
                    color = if (compact) {
                        MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
                    } else {
                        Color.White.copy(alpha = 0.42f)
                    },
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        MaterialText(
                            text = metric.value,
                            color = if (compact) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                Color(0xFF352832)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Black,
                        )
                        MaterialText(
                            text = metric.label,
                            color = if (compact) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                Color(0xFF6F5964)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
    card.items.take(if (compact) 4 else 8).forEach { item ->
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = if (compact) {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.62f)
            } else {
                Color.White.copy(alpha = 0.34f)
            },
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                MaterialText(
                    text = item.title,
                    color = if (compact) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        Color(0xFF352832)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                )
                item.detail?.let {
                    MaterialText(
                        text = it,
                        color = if (compact) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            Color(0xFF6F5964)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 2,
                    )
                }
            }
        }
    }
    CardPresentationFooter(card, accent, compact, onAction)
}

@Composable
private fun CardPresentationFooter(
    card: CardPresentation,
    accent: Color,
    compact: Boolean,
    onAction: (CardAction) -> Unit,
) {
    val context = LocalContext.current
    if (card.sources.isNotEmpty()) {
        Text(
            text = "Sources",
            color = accent,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Black,
        )
        card.sources.take(if (compact) 3 else 6).forEach { source ->
            MaterialText(
                text = "\u2022 ${source.title}",
                modifier = Modifier.clickable { openExternalPage(context, source.url) },
                color = if (compact) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    Color(0xFF594650)
                },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
            )
        }
    }
    val visibleActions = buildList {
        addAll(card.actions)
        if (
            compact &&
            card.actions.none { it.type == CardActionType.EXPAND }
        ) {
            add(
                CardAction(
                    type = CardActionType.EXPAND,
                    label = localizeUiText("Full screen"),
                ),
            )
        }
        if (
            !compact &&
            card.actions.none { it.type == CardActionType.DISMISS }
        ) {
            add(
                CardAction(
                    type = CardActionType.DISMISS,
                    label = localizeUiText("Dismiss"),
                ),
            )
        }
    }.distinctBy(CardAction::type)
    if (visibleActions.isNotEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            visibleActions.forEach { action ->
                OutlinedButton(
                    onClick = { onAction(action) },
                    shape = RoundedCornerShape(16.dp),
                ) {
                    MaterialText(
                        text = action.label,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun CardType.displayName(): String =
    when (this) {
        CardType.DAILY_BRIEFING -> "Daily briefing"
        CardType.AGENDA_TIMELINE -> "Agenda timeline"
        CardType.TODO_FOCUS -> "Todo focus"
        CardType.CONTENT -> "Content"
        CardType.RESEARCH_SUMMARY -> "Research summary"
        CardType.COMPARISON -> "Comparison"
        CardType.INSIGHT -> "Insight"
        CardType.PROGRESS -> "Progress"
    }

@Composable
private fun CardType.accentColor(compact: Boolean = false): Color {
    val dark = !compact || com.example.mochi_ui.LocalMochiDarkTheme.current
    return when (this) {
        CardType.DAILY_BRIEFING -> if (dark) Color(0xFFFFA56F) else Color(0xFF9E5025)
        CardType.AGENDA_TIMELINE -> if (dark) Color(0xFF8FAEFF) else Color(0xFF345FA7)
        CardType.TODO_FOCUS -> if (dark) Color(0xFF72D8C0) else Color(0xFF236C57)
        CardType.CONTENT -> if (dark) Color(0xFF8EA7FF) else Color(0xFF345FA7)
        CardType.RESEARCH_SUMMARY -> if (dark) Color(0xFFB399FF) else Color(0xFF70518D)
        CardType.COMPARISON -> if (dark) Color(0xFFFF8FB4) else Color(0xFFA54269)
        CardType.INSIGHT -> if (dark) Color(0xFFFFBD70) else Color(0xFF8E551B)
        CardType.PROGRESS -> if (dark) Color(0xFF73BFE6) else Color(0xFF23658E)
    }
}
