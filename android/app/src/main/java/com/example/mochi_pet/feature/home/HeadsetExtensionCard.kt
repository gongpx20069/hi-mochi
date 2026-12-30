package com.example.mochi_pet.feature.home

import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.R
import com.example.mochi_pet.core.extensions.ExtensionActivityTarget
import com.example.mochi_pet.core.update.ExtensionApk
import com.example.mochi_ui.ExtensionCard

@Composable
internal fun HeadsetExtensionCard(disabled: Boolean, onInstall: (ExtensionApk) -> Unit, onOpen: (ExtensionActivityTarget) -> Unit) {
    val context = LocalContext.current
    fun signature() = context.packageManager.checkSignatures(context.packageName, HeadsetContract.PACKAGE)
    var installation by remember(context) { mutableIntStateOf(signature()) }
    LifecycleResumeEffect(context) {
        installation = signature()
        onPauseOrDispose { }
    }
    val trusted = installation == PackageManager.SIGNATURE_MATCH
    val status = when (installation) {
        PackageManager.SIGNATURE_UNKNOWN_PACKAGE -> "Optional extension · not installed"
        PackageManager.SIGNATURE_MATCH -> "Installed"
        else -> "Installed package could not be trusted"
    }
    ExtensionCard(Modifier.testTag("headset-extension")) {
        CapabilityTitle(stringResource(R.string.headset_title), localize = false)
        ToolSettingsRow(
            title = if (trusted) "Open extension" else "Install extension",
            detail = status,
            icon = ToolGlyph.WEBSITES,
            tag = "headset-extension-action",
            enabled = !disabled,
            onClick = {
                installation = signature()
                if (installation == PackageManager.SIGNATURE_MATCH) {
                    val target = HeadsetContract.setup
                    onOpen(ExtensionActivityTarget(target.packageName, target.className))
                } else onInstall(ExtensionApk.HEADSET)
            },
        )
    }
}
