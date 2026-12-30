package com.example.mochi_headset

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_extension.MochiExtensionProtocol
import com.example.mochi_ui.MochiTheme
import com.example.mochi_ui.extensionUiContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal const val LOCKSCREEN_SETTINGS = "miui.intent.action.APP_PERM_EDITOR"

class HeadsetSetupActivity : ComponentActivity() {
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var state by mutableStateOf(HeadsetSetupState())
    private var testState by mutableStateOf(GestureTestState.IDLE)
    private var timeout: Job? = null
    private var entryUpdate: Job? = null
    private var deviceId: Int? = null
    private val test: () -> Unit = {
        if (testState == GestureTestState.WAITING) {
            timeout?.cancel()
            testState = GestureTestState.RECEIVED
        } else {
            Toast.makeText(this, R.string.test_first, Toast.LENGTH_SHORT).show()
        }
    }
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = refresh()
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) = refresh()
    }

    private fun refresh() {
        val device = selectedHeadsetOutput(audio)
        val fresh = HeadsetSetupState(
            deviceName = device?.productName?.toString(),
            selected = HeadsetContract.selected(this),
            microphone = packageManager.checkPermission(Manifest.permission.RECORD_AUDIO, HeadsetContract.HOST) ==
                PackageManager.PERMISSION_GRANTED,
            lockscreen = readLockscreenPermission(this),
        )
        if (fresh != state || deviceId != device?.id) cancelTest()
        deviceId = device?.id
        state = fresh
        Log.d("MochiHeadset", "Setup microphone=${fresh.microphone} lockscreen=${fresh.lockscreen}")
    }

    override fun onStart() {
        super.onStart()
        GestureTest.onGesture = test
        audio.registerAudioDeviceCallback(devices, null)
    }

    override fun onResume() {
        super.onResume()
        refresh()
        entryUpdate?.cancel()
        entryUpdate = lifecycleScope.launch { refreshHostVoiceEntry(this@HeadsetSetupActivity) }
    }

    override fun onStop() {
        entryUpdate?.cancel()
        entryUpdate = null
        if (GestureTest.onGesture === test) GestureTest.onGesture = null
        if (testState == GestureTestState.WAITING) cancelTest()
        audio.unregisterAudioDeviceCallback(devices)
        super.onStop()
    }

    private fun cancelTest() {
        timeout?.cancel()
        timeout = null
        testState = GestureTestState.IDLE
    }

    private fun startTest() {
        refresh()
        if (state.next != SetupAction.TEST) return
        timeout?.cancel()
        testState = GestureTestState.WAITING
        timeout = lifecycleScope.launch {
            delay(20_000)
            if (testState == GestureTestState.WAITING) testState = GestureTestState.TIMED_OUT
        }
    }

    private fun open(action: SetupAction) {
        val intents = when (action) {
            SetupAction.CONNECT -> listOf(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            SetupAction.ASSISTANT -> listOf(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            SetupAction.MICROPHONE -> listOf(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData("package:${HeadsetContract.HOST}".toUri()),
            )
            SetupAction.LOCKSCREEN -> listOf(
                Intent(LOCKSCREEN_SETTINGS).setPackage("com.miui.securitycenter").putExtra("extra_pkgname", packageName),
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData("package:$packageName".toUri()),
            )
            SetupAction.TEST -> { startTest(); return }
        }
        for (intent in intents) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // OEM editors are optional; fall back to the application's settings.
            } catch (_: SecurityException) {
                // Some ROMs expose an editor that third-party applications cannot open.
            }
        }
        Toast.makeText(this, R.string.settings_failed, Toast.LENGTH_SHORT).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val localized = extensionUiContext(intent.getStringExtra(MochiExtensionProtocol.EXTRA_UI_LANGUAGE_TAG))
        getSharedPreferences("headset", MODE_PRIVATE).edit {
            putString("languageTag", localized.resources.configuration.locales[0].toLanguageTag())
        }
        setContent {
            CompositionLocalProvider(LocalContext provides localized) {
                MochiTheme {
                    HeadsetSetup(
                        state = state,
                        testState = testState,
                        onAction = ::open,
                        onCancelTest = ::cancelTest,
                        onClose = ::finish,
                    )
                }
            }
        }
    }
}
