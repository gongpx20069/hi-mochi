package com.example.mochi_pet.core.voice

data class SpeechVoice(
    val id: String,
    val name: String,
    val languageTag: String,
    val category: String = "",
)

const val DOUBAO_DEFAULT_VOICE = "zh_female_vv_uranus_bigtts"

val DOUBAO_VOICES = listOf(
    SpeechVoice(DOUBAO_DEFAULT_VOICE, "Vivi", "zh-CN", "Seed TTS 2.0"),
    SpeechVoice("zh_male_ruyayichen_uranus_bigtts", "Yichen", "zh-CN", "Seed TTS 2.0"),
    SpeechVoice("zh_female_wenroushunv_uranus_bigtts", "Gentle Lady", "zh-CN", "Seed TTS 2.0"),
)

val IFLYTEK_BASIC_VOICES = listOf(
    SpeechVoice("x4_xiaoyan", "Xiaoyan", "zh-CN", "Basic voice"),
    SpeechVoice("x4_yezi", "Yezi", "zh-CN", "Basic voice"),
    SpeechVoice("aisjiuxu", "Xu Jiu", "zh-CN", "Basic voice"),
    SpeechVoice("aisjinger", "Xiao Jing", "zh-CN", "Basic voice"),
    SpeechVoice("aisbabyxu", "Xu Xiaobao", "zh-CN", "Basic voice"),
)
