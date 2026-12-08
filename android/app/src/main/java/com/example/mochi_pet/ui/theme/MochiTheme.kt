package com.example.mochi_pet.ui.theme

import androidx.compose.runtime.Composable

@Composable
fun MochiTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    com.example.mochi_ui.MochiTheme(darkTheme = darkTheme, content = content)
}
