package com.example.mochi_headset

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_ui.ExtensionHeading
import com.example.mochi_ui.ExtensionSetupScreen
import com.example.mochi_ui.MochiTheme
import com.example.mochi_ui.extensionUiContext

class HeadsetSetupActivity : ComponentActivity() {
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var headset by mutableStateOf<AudioDeviceInfo?>(null)
    private var selected by mutableStateOf(false)
    private var received by mutableStateOf(false)
    private val test: () -> Unit = { received = true }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = refresh()
    }

    private fun refresh() {
        val output = HeadsetContract.outputs(audio).firstOrNull()
        val active = HeadsetContract.selected(this)
        if (output?.id != headset?.id || active != selected) received = false
        headset = output
        selected = active
    }

    override fun onStart() {
        super.onStart()
        GestureTest.onGesture = test
        audio.registerAudioDeviceCallback(devices, null)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        if (GestureTest.onGesture === test) GestureTest.onGesture = null
        audio.unregisterAudioDeviceCallback(devices)
        super.onStop()
    }

    private fun settings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.settings_failed, Toast.LENGTH_LONG).show()
        } catch (_: SecurityException) {
            Toast.makeText(this, R.string.settings_failed, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val localized = extensionUiContext(intent.getStringExtra("languageTag"))
        setContent {
            val device = headset
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides localized) {
                MochiTheme(isSystemInDarkTheme()) {
                    HeadsetSetup(
                        deviceName = device?.productName?.toString(),
                        bluetooth = device != null && HeadsetContract.isBluetooth(device.type),
                        selected = selected,
                        received = received,
                        onSettings = ::settings,
                        onClose = ::finish,
                    )
                }
            }
        }
    }
}

@Composable
internal fun HeadsetSetup(
    deviceName: String?,
    bluetooth: Boolean,
    selected: Boolean,
    received: Boolean,
    onSettings: (String) -> Unit,
    onClose: () -> Unit,
) {
    val ready = deviceName != null && selected
    ExtensionSetupScreen(
        title = stringResource(R.string.app_name),
        steps = listOf(R.string.headset, R.string.assistant, R.string.test).map { stringResource(it) },
        step = if (deviceName == null) 0 else if (!selected) 1 else 2,
        backLabel = stringResource(R.string.back),
        onBack = onClose,
        primaryLabel = stringResource(when {
            deviceName == null -> R.string.bluetooth
            !selected -> R.string.choose
            received -> R.string.done
            else -> R.string.test_later
        }),
        onPrimary = {
            when {
                deviceName == null -> onSettings(Settings.ACTION_BLUETOOTH_SETTINGS)
                !selected -> onSettings(Settings.ACTION_VOICE_INPUT_SETTINGS)
                else -> onClose()
            }
        },
        footer = stringResource(R.string.privacy),
    ) {
        ExtensionHeading(stringResource(R.string.trigger_title), stringResource(R.string.trigger_summary))
        ExtensionHeading(deviceName ?: stringResource(R.string.connect),
            stringResource(if (deviceName == null) R.string.supported else if (bluetooth) R.string.wireless else R.string.wired))
        ExtensionHeading(stringResource(R.string.assistant),
            stringResource(if (selected) R.string.app_name else R.string.assistant_unset)) {
            TextButton(onClick = { onSettings(Settings.ACTION_VOICE_INPUT_SETTINGS) }) {
                Text(stringResource(R.string.change))
            }
        }
        if (!selected) Text(stringResource(R.string.assistant_hint))
        if (deviceName != null) {
            ExtensionHeading(stringResource(R.string.gesture_title),
                stringResource(if (bluetooth) R.string.bluetooth_hint else R.string.wired_hint))
        }
        if (ready) {
            Text(stringResource(if (received) R.string.success else R.string.try_gesture),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            ExtensionHeading(stringResource(R.string.talk_title), stringResource(R.string.talk_hint))
            ExtensionHeading(stringResource(R.string.troubleshoot_title), stringResource(R.string.troubleshoot_hint))
        }
    }
}
