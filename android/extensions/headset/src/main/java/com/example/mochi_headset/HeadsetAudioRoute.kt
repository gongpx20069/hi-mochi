package com.example.mochi_headset

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_extension.VoiceSessionOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

internal interface HeadsetRoute {
    fun canPlay(): Boolean
    suspend fun acquireInput(): Boolean
    fun releaseInput()
}

internal class HeadsetAudioRoute(
    private val context: Context,
    private val lost: () -> Unit,
) : HeadsetRoute, AutoCloseable {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val output = currentOutput()
    private val communicationOutput: AudioDeviceInfo? by lazy {
        val playback = output ?: return@lazy null
        if (!HeadsetContract.isBluetooth(playback.type)) return@lazy null
        val devices = if (Build.VERSION.SDK_INT >= 31) audio.availableCommunicationDevices
            else audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        devices.singleOrNull {
            (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)) &&
                (Build.VERSION.SDK_INT < 28 || it.id == playback.id || it.address.isUnknownBluetoothAddress() ||
                    playback.address.isUnknownBluetoothAddress() || it.address.equals(playback.address, ignoreCase = true))
        }
    }
    private var requested = false
    private var inputId: Int? = null
    val options: VoiceSessionOptions get() {
        val device = checkNotNull(output)
        val inputs = if (HeadsetContract.isBluetooth(device.type)) {
            buildList {
                add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
                if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
            }
        } else listOf(device.type)
        return VoiceSessionOptions(device.id, inputs, pauseOtherAudio = true, cueOutputDeviceId = communicationOutput?.id)
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) {
            if (removedDevices.any { it.id == output?.id || it.id == inputId }) lost()
        }
    }
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = lost()
    }

    init {
        audio.registerAudioDeviceCallback(devices, null)
        ContextCompat.registerReceiver(context, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun currentOutput(): AudioDeviceInfo? = selectedHeadsetOutput(audio)

    override fun canPlay(): Boolean {
        val current = currentOutput()
        val available = output != null && current?.id == output.id && audio.mode == AudioManager.MODE_NORMAL
        if (!available) Log.w("MochiHeadset",
            "Playback route unavailable: originalType=${output?.type}, currentType=${current?.type}, mode=${audio.mode}")
        return available
    }

    @Suppress("DEPRECATION")
    override suspend fun acquireInput(): Boolean {
        if (!canPlay()) return false
        val playback = output ?: return false
        val type = playback.type
        if (!HeadsetContract.isBluetooth(type)) {
            inputId = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).singleOrNull { it.type == type }?.id
            return inputId != null
        }
        val target = communicationOutput
        if (target == null) {
            Log.w("MochiHeadset", "No unambiguous headset communication route")
            return false
        }
        if (Build.VERSION.SDK_INT >= 31) {
            if (!audio.setCommunicationDevice(target)) {
                Log.w("MochiHeadset", "Communication route rejected")
                return false
            }
            requested = true
            inputId = target.id
        } else {
            if (!audio.isBluetoothScoAvailableOffCall) return false
            audio.startBluetoothSco()
            requested = true
            inputId = target.id
        }
        // Route changes are asynchronous; do not capture from the phone while SCO connects.
        return withTimeoutOrNull(10_000) {
            while (if (Build.VERSION.SDK_INT >= 31) audio.communicationDevice?.id != inputId else !audio.isBluetoothScoOn) {
                delay(80)
            }
            true
        } ?: false.also { Log.w("MochiHeadset", "Communication route timed out") }
    }

    @Suppress("DEPRECATION")
    override fun releaseInput() {
        inputId = null
        if (!requested) return
        requested = false
        if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else audio.stopBluetoothSco()
    }

    override fun close() {
        audio.unregisterAudioDeviceCallback(devices)
        context.unregisterReceiver(noisy)
        releaseInput()
    }
}

// Some Android audio HALs expose the SCO endpoint with an all-zero placeholder.
private fun String.isUnknownBluetoothAddress(): Boolean = isBlank() || this == "00:00:00:00:00:00"

internal fun headsetPlaybackAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

internal fun selectedHeadsetOutput(audio: AudioManager): AudioDeviceInfo? {
    val outputs = if (Build.VERSION.SDK_INT >= 33) {
        audio.getAudioDevicesForAttributes(headsetPlaybackAttributes())
    } else {
        HeadsetContract.outputs(audio).filterNot { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
    }
    return outputs.singleOrNull()?.takeIf { HeadsetContract.isHeadset(it.type) }
}
