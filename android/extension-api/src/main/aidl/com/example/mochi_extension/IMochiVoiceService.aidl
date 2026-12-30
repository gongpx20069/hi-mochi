package com.example.mochi_extension;

import com.example.mochi_extension.IMochiVoiceCallback;

oneway interface IMochiVoiceService {
    void request(int operation, String text, IMochiVoiceCallback callback);
    void close();
    void configure(int version, int outputDeviceId, in int[] inputDeviceTypes,
        boolean pauseOtherAudio, IMochiVoiceCallback callback);
}
