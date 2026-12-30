package com.example.mochi_extension

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.service.voice.VoiceInteractionService

object HeadsetContract {
    const val HOST = "com.example.mochi_pet"
    const val PACKAGE = "$HOST.extension.headset"
    val setup = ComponentName(PACKAGE, "com.example.mochi_headset.HeadsetSetupActivity")
    val turn = ComponentName(PACKAGE, "com.example.mochi_headset.HeadsetTurnActivity")
    val assistant = ComponentName(PACKAGE, if (Build.VERSION.SDK_INT >= 31)
        "com.example.mochi_headset.HeadsetAssistant" else "com.example.mochi_headset.LegacyAssistActivity")

    fun trusted(context: Context): Boolean =
        context.packageManager.checkSignatures(HOST, PACKAGE) == PackageManager.SIGNATURE_MATCH

    fun selected(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 31) return VoiceInteractionService.isActiveService(context, assistant)
        val current = Settings.Secure.getString(context.contentResolver, "assistant") ?: return false
        return ComponentName.unflattenFromString(current) == assistant
    }

    fun isBluetooth(type: Int) = type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || (Build.VERSION.SDK_INT >= 31 && type == AudioDeviceInfo.TYPE_BLE_HEADSET)

    fun isHeadset(type: Int) = isBluetooth(type) || type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
        type == AudioDeviceInfo.TYPE_USB_HEADSET

    fun outputs(audio: AudioManager) =
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { isHeadset(it.type) }
}
