package com.example.mochi_extension;

oneway interface IMochiVoiceCallback {
    void onResult(int status, String text);
}
