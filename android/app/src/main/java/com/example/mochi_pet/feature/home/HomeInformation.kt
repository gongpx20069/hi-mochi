package com.example.mochi_pet.feature.home

import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
internal fun MochiDateTime(onRestoreFace: () -> Unit) {
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    val isLandscape =
        LocalConfiguration.current.orientation ==
            Configuration.ORIENTATION_LANDSCAPE
    LaunchedEffect(Unit) {
        while (true) {
            now = ZonedDateTime.now()
            delay(1_000)
        }
    }
    val accent = Color(0xFFFFA56F)
    HomeInfoBackground(
        accent = accent,
        description = "Current date and time",
    ) {
        HomeInfoHeader(
            eyebrow = "LOCAL TIME",
            accent = accent,
            onRestoreFace = onRestoreFace,
        )
        if (isLandscape) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1.35f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MochiClockValue(now)
                    Text(
                        text = now.format(
                            uiDateFormatter(
                                "EEEE, MMMM d",
                                "M月d日 EEEE",
                            ),
                        ),
                        color = Color(0xFF594650),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }
                Column(
                    modifier = Modifier.weight(0.65f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    TimeZonePill(now)
                    Text(
                        text = "Mochi will keep this clock live for you.",
                        color = Color(0xFF6F5964),
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            Spacer(modifier = Modifier.weight(0.65f))
            MochiClockValue(now)
            Text(
                text = now.format(
                    uiDateFormatter("EEEE, MMMM d", "M月d日 EEEE"),
                ),
                color = Color(0xFF594650),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(14.dp))
            TimeZonePill(now)
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = "Mochi will keep this clock live for you.",
                color = Color(0xFF6F5964),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun MochiClockValue(now: ZonedDateTime) {
    AnimatedContent(
        targetState = now.format(
            uiDateFormatter("h:mm a", "HH:mm"),
        ),
        transitionSpec = {
            (
                slideInVertically(tween(260)) { it / 2 } +
                    fadeIn(tween(220))
                ).togetherWith(
                slideOutVertically(tween(220)) { -it / 2 } +
                    fadeOut(tween(180)),
            )
        },
        label = "clock-minute",
    ) { time ->
        Text(
            text = time,
            color = Color(0xFF352832),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun TimeZonePill(now: ZonedDateTime) {
    Surface(
        color = Color.White.copy(alpha = 0.36f),
        shape = CircleShape,
    ) {
        Text(
            text = now.zone.id.replace('_', ' '),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            color = Color(0xFF6F5964),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun MochiWeather(
    state: WeatherUiState,
    onRestoreFace: () -> Unit,
    onRetry: () -> Unit,
) {
    val weather = state.weather
    val isLandscape =
        LocalConfiguration.current.orientation ==
            Configuration.ORIENTATION_LANDSCAPE
    val accent = when (weather?.weatherCode) {
        0, 1 -> Color(0xFFFFBD70)
        2, 3, 45, 48 -> Color(0xFF91A9C7)
        51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 ->
            Color(0xFF73BFE6)
        71, 73, 75, 77, 85, 86 -> Color(0xFFB8DDF0)
        95, 96, 99 -> Color(0xFFA58BE8)
        else -> Color(0xFF72D8C0)
    }
    HomeInfoBackground(
        accent = accent,
        description = "Current local weather",
    ) {
        HomeInfoHeader(
            eyebrow = "RIGHT NOW",
            accent = accent,
            onRestoreFace = onRestoreFace,
        )
        Spacer(modifier = Modifier.weight(0.5f))
        when {
            state.isLoading -> {
                PipelinePulse(accent = accent)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Reading the sky",
                    color = Color(0xFF352832),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "Using your approximate location",
                    color = Color(0xFF6F5964),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            weather != null && isLandscape -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WeatherSummary(
                        temperature = weather.temperatureC.roundToInt(),
                        condition = weather.condition,
                        modifier = Modifier.weight(1f),
                    )
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        WeatherMetric(
                            label = "Feels like",
                            value =
                                "${weather.apparentTemperatureC.roundToInt()}\u00B0",
                            modifier = Modifier.weight(1f),
                        )
                        WeatherMetric(
                            label = "Humidity",
                            value = "${weather.humidityPercent}%",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            weather != null -> {
                WeatherSummary(
                    temperature = weather.temperatureC.roundToInt(),
                    condition = weather.condition,
                )
                Spacer(modifier = Modifier.height(24.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    WeatherMetric(
                        label = "Feels like",
                        value =
                            "${weather.apparentTemperatureC.roundToInt()}\u00B0",
                        modifier = Modifier.weight(1f),
                    )
                    WeatherMetric(
                        label = "Humidity",
                        value = "${weather.humidityPercent}%",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            else -> {
                Text(
                    text = "Weather unavailable",
                    color = Color(0xFF352832),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = state.errorMessage
                        ?: "Mochi could not read the local weather.",
                    color = Color(0xFF6F5964),
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                )
            }
        }
        Spacer(
            modifier = if (isLandscape) {
                Modifier.height(4.dp)
            } else {
                Modifier.weight(1f)
            },
        )
        if (weather == null && !state.isLoading) {
            TextButton(onClick = onRetry) {
                Text("Try again")
            }
        } else {
            Text(
                text = "Updated for your approximate location.",
                color = Color(0xFF6F5964),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun WeatherSummary(
    temperature: Int,
    condition: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "$temperature\u00B0",
            color = Color(0xFF352832),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.Black,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column {
            Text(
                text = condition,
                color = Color(0xFF352832),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Current location",
                color = Color(0xFF6F5964),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun WeatherMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = Color.White.copy(alpha = 0.42f),
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                color = Color(0xFF352832),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Black,
            )
            Text(
                text = label,
                color = Color(0xFF6F5964),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
internal fun HomeInfoBackground(
    accent: Color,
    description: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isLandscape =
        LocalConfiguration.current.orientation ==
            Configuration.ORIENTATION_LANDSCAPE
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFFFFFBF8),
                        accent.copy(alpha = 0.54f),
                    ),
                ),
            )
            .semantics {
                contentDescription = localizeUiText(description)
            },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                color = Color.White.copy(alpha = 0.20f),
                radius = size.minDimension * 0.52f,
                center = center.copy(
                    x = size.width * 0.88f,
                    y = size.height * 0.14f,
                ),
            )
            drawCircle(
                color = accent.copy(alpha = 0.16f),
                radius = size.minDimension * 0.43f,
                center = center.copy(
                    x = size.width * 0.08f,
                    y = size.height * 0.82f,
                ),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = 28.dp,
                    vertical = if (isLandscape) 18.dp else 26.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            content()
        }
    }
}

@Composable
internal fun HomeInfoHeader(
    eyebrow: String,
    accent: Color,
    onRestoreFace: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = eyebrow,
            color = Color(0xFF6F5964),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
        Box(
            modifier = Modifier
                .size(width = 66.dp, height = 50.dp)
                .shadow(
                    elevation = 10.dp,
                    shape = RoundedCornerShape(22.dp),
                    ambientColor = accent.copy(alpha = 0.28f),
                    spotColor = accent.copy(alpha = 0.34f),
                )
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        listOf(
                            Color(0xFFFFFAF7),
                            accent.copy(alpha = 0.88f),
                        ),
                    ),
                )
                .clickable(onClick = onRestoreFace)
                .semantics {
                    contentDescription =
                        localizeUiText("Restore Mochi's face")
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(38.dp, 24.dp)) {
                val ink = Color(0xFF352832)
                drawCircle(
                    color = ink,
                    radius = 3.dp.toPx(),
                    center = center.copy(x = center.x - 9.dp.toPx()),
                )
                drawCircle(
                    color = ink,
                    radius = 3.dp.toPx(),
                    center = center.copy(x = center.x + 9.dp.toPx()),
                )
                drawArc(
                    color = ink,
                    startAngle = 15f,
                    sweepAngle = 150f,
                    useCenter = false,
                    topLeft = center.copy(
                        x = center.x - 8.dp.toPx(),
                        y = center.y + 2.dp.toPx(),
                    ),
                    size = androidx.compose.ui.geometry.Size(
                        16.dp.toPx(),
                        9.dp.toPx(),
                    ),
                    style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        }
    }
}
