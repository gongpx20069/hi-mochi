package com.example.mochi_pet.feature.home

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.example.mochi_pet.core.settings.AppLanguage
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun uiDateFormatter(
    englishPattern: String,
    chinesePattern: String,
): DateTimeFormatter {
    val locale = AppLanguage.resolveContentLocale()
    return DateTimeFormatter.ofPattern(
        if (locale.language == Locale.CHINESE.language) {
            chinesePattern
        } else {
            englishPattern
        },
        locale,
    )
}

@Composable
internal fun SurfaceHeader(
    title: String,
    subtitle: String,
) {
    Text(
        text = title,
        color = MaterialTheme.colorScheme.onSurface,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
    )
    if (subtitle.isNotEmpty()) {
        Text(
            text = subtitle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
    }
    Spacer(modifier = Modifier.height(8.dp))
}

@Composable
private fun SectionTitle(title: String) {
    Text(
        text = title,
        color = Color.LightGray,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp),
    )
}

@Composable
internal fun EmptyRow(message: String) {
    Text(
        text = message,
        color = Color.Gray,
        modifier = Modifier.padding(vertical = 20.dp),
    )
}

internal fun openExternalPage(
    context: android.content.Context,
    url: String,
) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(
            context,
            localizeUiText("No browser is available"),
            Toast.LENGTH_SHORT,
        ).show()
    }
}
