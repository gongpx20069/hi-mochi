package com.example.mochi_pet.platform.voice

import com.example.mochi_pet.core.text.markdownSpeechText

internal fun speechText(text: String, codeBlockCue: String = "View code on screen."): String =
    markdownSpeechText(text, codeBlockCue)
