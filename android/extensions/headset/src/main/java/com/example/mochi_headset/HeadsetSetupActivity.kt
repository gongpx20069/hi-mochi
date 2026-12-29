package com.example.mochi_headset

import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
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
            if (action == Settings.ACTION_VOICE_INPUT_SETTINGS && !selected && Build.VERSION.SDK_INT >= 29) {
                val roles = getSystemService(RoleManager::class.java)
                if (roles.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                    startActivity(roles.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                    return
                }
            }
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
            val bluetooth = device != null && HeadsetContract.isBluetooth(device.type)
            val ready = device != null && selected
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides localized) {
                MochiTheme(isSystemInDarkTheme()) {
                    ExtensionSetupScreen(
                        title = stringResource(R.string.app_name),
                        steps = listOf(R.string.headset, R.string.assistant, R.string.test).map { stringResource(it) },
                        step = if (device == null) 0 else if (!selected) 1 else 2,
                        backLabel = stringResource(R.string.back),
                        onBack = ::finish,
                        primaryLabel = stringResource(when {
                            device == null -> R.string.bluetooth
                            !selected -> R.string.choose
                            else -> R.string.done
                        }),
                        onPrimary = {
                            when {
                                device == null -> settings(Settings.ACTION_BLUETOOTH_SETTINGS)
                                !selected -> settings(Settings.ACTION_VOICE_INPUT_SETTINGS)
                                else -> finish()
                            }
                        },
                        footer = stringResource(R.string.privacy),
                    ) {
                        Image(painterResource(R.drawable.ic_headset), null,
                            Modifier.size(100.dp).align(Alignment.CenterHorizontally))
                        ExtensionHeading(device?.productName?.toString() ?: stringResource(R.string.connect),
                            stringResource(if (device == null) R.string.supported else if (bluetooth) R.string.wireless else R.string.wired))
                        Text(stringResource(if (bluetooth) R.string.bluetooth_hint else R.string.wired_hint))
                        ExtensionHeading(stringResource(R.string.assistant),
                            stringResource(if (selected) R.string.app_name else R.string.assistant_unset)) {
                            TextButton(onClick = { settings(Settings.ACTION_VOICE_INPUT_SETTINGS) }) {
                                Text(stringResource(R.string.change))
                            }
                        }
                        if (ready) Text(stringResource(if (received) R.string.success else R.string.try_gesture),
                            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
