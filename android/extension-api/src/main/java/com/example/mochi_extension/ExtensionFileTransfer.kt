package com.example.mochi_extension

object ExtensionFileTransfer {
    const val CAPABILITY = "file_stream_v1"
    const val MAX_BYTES = 20L * 1024 * 1024
    fun validId(value: String) = value.matches(Regex("[a-f0-9-]{36}"))
}
