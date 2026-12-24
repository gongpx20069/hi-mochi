package com.example.mochi_extension;

import android.os.ParcelFileDescriptor;

oneway interface IMochiFileCallback {
    void onSuccess(in ParcelFileDescriptor fileDescriptor);
    void onError(String errorCode, String errorMessage);
}
