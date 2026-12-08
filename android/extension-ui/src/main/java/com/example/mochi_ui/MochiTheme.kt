package com.example.mochi_ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val MochiDarkColors = darkColorScheme(
    primary = Color(0xFFFFB7A5),
    onPrimary = Color(0xFF3B1810),
    secondary = Color(0xFFD6C2FF),
    onSecondary = Color(0xFF24143D),
    background = Color(0xFF0E0D12),
    onBackground = Color(0xFFF7F1F2),
    surface = Color(0xFF1A1820),
    onSurface = Color(0xFFF7F1F2),
    surfaceVariant = Color(0xFF27242E),
    onSurfaceVariant = Color(0xFFD4CDD6),
    outline = Color(0xFF57515F),
    error = Color(0xFFFF8A8A),
)

private val MochiLightColors = lightColorScheme(
    primary = Color(0xFFA64E38),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDAD0),
    onPrimaryContainer = Color(0xFF3B1810),
    secondary = Color(0xFF70518D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEEE5F6),
    onSecondaryContainer = Color(0xFF28143B),
    tertiary = Color(0xFF326B5C),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD4ECE3),
    onTertiaryContainer = Color(0xFF163C32),
    background = Color(0xFFFAF6F2),
    onBackground = Color(0xFF302724),
    surface = Color.White,
    onSurface = Color(0xFF302724),
    surfaceVariant = Color(0xFFF1E9E5),
    onSurfaceVariant = Color(0xFF71635F),
    surfaceTint = Color(0xFFA64E38),
    surfaceBright = Color.White,
    surfaceDim = Color(0xFFE6DCD6),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFCF8F5),
    surfaceContainer = Color(0xFFF7F0EB),
    surfaceContainerHigh = Color(0xFFF1E9E5),
    surfaceContainerHighest = Color(0xFFECE2DC),
    outline = Color(0xFF8A7971),
    outlineVariant = Color(0xFFDFD3CD),
    error = Color(0xFFB3261E),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    inverseSurface = Color(0xFF302724),
    inverseOnSurface = Color(0xFFF7F1F2),
    inversePrimary = Color(0xFFFFB7A5),
)

val LocalMochiDarkTheme = staticCompositionLocalOf { true }

@Composable
fun mochiColor(dark: Color, light: Color): Color = if (LocalMochiDarkTheme.current) dark else light

@Composable
fun MochiTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalMochiDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) MochiDarkColors else MochiLightColors,
            content = content,
        )
    }
}
