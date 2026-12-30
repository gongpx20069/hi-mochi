package com.example.mochi_extension;

import com.example.mochi_extension.IMochiVoiceCallback;

oneway interface IMochiVoiceService {
    void request(IBinder client, int operation, String text, IMochiVoiceCallback callback);
    void close(IBinder client);
    void configure(IBinder client, int version, int outputDeviceId, int cueOutputDeviceId, in int[] inputDeviceTypes,
        boolean pauseOtherAudio, IMochiVoiceCallback callback);
}
