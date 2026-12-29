package com.example.mochi_extension;

import com.example.mochi_extension.IMochiVoiceCallback;

interface IMochiVoiceService {
    void request(int operation, String text, IMochiVoiceCallback callback);
    void close();
}
