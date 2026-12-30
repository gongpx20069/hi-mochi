package com.example.mochi_headset

import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import java.util.Locale

internal enum class PermissionState { GRANTED, DENIED, UNKNOWN, NOT_REQUIRED }
internal enum class GestureTestState { IDLE, WAITING, RECEIVED, TIMED_OUT }
internal enum class SetupAction { CONNECT, ASSISTANT, MICROPHONE, LOCKSCREEN, TEST }

internal data class HeadsetSetupState(
    val deviceName: String? = null,
    val selected: Boolean = false,
    val microphone: Boolean = false,
    val lockscreen: PermissionState = PermissionState.NOT_REQUIRED,
) {
    val next: SetupAction
        get() = when {
            deviceName == null -> SetupAction.CONNECT
            !selected -> SetupAction.ASSISTANT
            !microphone -> SetupAction.MICROPHONE
            lockscreen == PermissionState.DENIED -> SetupAction.LOCKSCREEN
            else -> SetupAction.TEST
        }
    val missing: Int
        get() = listOf(deviceName == null, !selected, !microphone, lockscreen == PermissionState.DENIED).count { it }
}

internal fun readLockscreenPermission(context: Context): PermissionState {
    if (Build.MANUFACTURER.lowercase(Locale.ROOT) !in setOf("xiaomi", "redmi", "poco")) return PermissionState.NOT_REQUIRED
    return try {
        val manager = context.getSystemService(AppOpsManager::class.java)
        // MIUI exposes this own-UID permission as a numeric operation, not a public Android permission.
        val method = manager.javaClass.getMethod("checkOpNoThrow", Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType, String::class.java)
        when (method.invoke(manager, 10020, Process.myUid(), context.packageName) as? Int) {
            AppOpsManager.MODE_ALLOWED -> PermissionState.GRANTED
            AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> PermissionState.DENIED
            else -> PermissionState.UNKNOWN
        }
    } catch (_: ReflectiveOperationException) {
        PermissionState.UNKNOWN
    } catch (_: SecurityException) {
        PermissionState.UNKNOWN
    }
}
