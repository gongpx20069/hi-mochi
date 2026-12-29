package com.example.mochi_headset

import android.content.ActivityNotFoundException
import android.content.Intent
import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.os.Build
import androidx.core.net.toUri
import androidx.core.content.edit
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_ui.ExtensionHeading
import com.example.mochi_ui.ExtensionSetupScreen
import com.example.mochi_ui.MochiTheme
import com.example.mochi_ui.extensionUiContext

internal const val LOCKSCREEN_SETTINGS = "miui.intent.action.APP_PERM_EDITOR"

class HeadsetSetupActivity : ComponentActivity() {
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var headset by mutableStateOf<AudioDeviceInfo?>(null)
    private var selected by mutableStateOf(false)
    private var received by mutableStateOf(false)
    private var microphoneReady by mutableStateOf(false)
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
        microphoneReady = packageManager.checkPermission(Manifest.permission.RECORD_AUDIO, HeadsetContract.HOST) ==
            PackageManager.PERMISSION_GRANTED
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
        val intents = when (action) {
            LOCKSCREEN_SETTINGS -> listOf(
                Intent(action).setPackage("com.miui.securitycenter").putExtra("extra_pkgname", packageName),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData("package:$packageName".toUri()),
            )
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS -> listOf(
                Intent(action).setData("package:${HeadsetContract.HOST}".toUri()),
            )
            else -> listOf(Intent(action))
        }
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // OEM editors can disappear after a system update; use app details instead.
            } catch (_: SecurityException) {
                // Some ROMs expose the editor but deny third-party launches.
            }
        }
        Toast.makeText(this, R.string.settings_failed, Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val localized = extensionUiContext(intent.getStringExtra("languageTag"))
        getSharedPreferences("headset", MODE_PRIVATE).edit {
            putString("languageTag", localized.resources.configuration.locales[0].toLanguageTag())
        }
        setContent {
            val device = headset
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides localized) {
                MochiTheme {
                    HeadsetSetup(
                        deviceName = device?.productName?.toString(),
                        bluetooth = device != null && HeadsetContract.isBluetooth(device.type),
                        selected = selected,
                        received = received,
                        onSettings = ::settings,
                        onClose = ::finish,
                        showLockScreenSettings = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco"),
                        microphoneReady = microphoneReady,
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
    showLockScreenSettings: Boolean = false,
    microphoneReady: Boolean = true,
) {
    val ready = deviceName != null && selected
    var help by rememberSaveable { mutableStateOf(false) }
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
        ExtensionHeading(stringResource(R.string.headset), deviceName ?: stringResource(R.string.connect))
        if (deviceName == null) {
            Text(stringResource(R.string.supported))
        } else {
            ExtensionHeading(stringResource(R.string.assistant),
                stringResource(if (selected) R.string.app_name else R.string.assistant_unset)) {
                if (selected) TextButton(onClick = { onSettings(Settings.ACTION_VOICE_INPUT_SETTINGS) }) {
                    Text(stringResource(R.string.change))
                }
            }
            if (!selected) {
                Text(stringResource(R.string.assistant_hint))
                Text(stringResource(R.string.assistant_scope))
            }
        }
        if (!microphoneReady) {
            ExtensionHeading(stringResource(R.string.microphone_permission), stringResource(R.string.microphone_hint)) {
                TextButton(onClick = { onSettings(Settings.ACTION_APPLICATION_DETAILS_SETTINGS) }) {
                    Text(stringResource(R.string.allow_permission))
                }
            }
        }
        if (showLockScreenSettings) {
            ExtensionHeading(stringResource(R.string.lockscreen_permission), stringResource(R.string.lockscreen_hint)) {
                TextButton(onClick = { onSettings(LOCKSCREEN_SETTINGS) }) {
                    Text(stringResource(R.string.permission_settings))
                }
            }
        }
        if (ready) {
            if (!received) Text(stringResource(if (bluetooth) R.string.bluetooth_hint else R.string.wired_hint))
            Text(stringResource(if (received) R.string.success else R.string.try_gesture),
                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            if (received) Text(stringResource(R.string.talk_hint))
        }
        TextButton(onClick = { help = !help }) {
            Text(stringResource(if (help) R.string.hide_help else R.string.help))
        }
        if (help) {
            if (!ready || !received) Text(stringResource(R.string.talk_hint))
            Text(stringResource(R.string.troubleshoot_hint))
            if (selected || deviceName == null) Text(stringResource(R.string.assistant_scope))
        }
    }

}
