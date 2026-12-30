package com.example.mochi_pet.feature.home

import android.content.pm.PackageManager
import androidx.compose.material3.Text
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
import com.example.mochi_ui.ExtensionCard
import com.example.mochi_ui.ExtensionHeading

@Composable
internal fun HeadsetExtensionCard(disabled: Boolean, onInstall: () -> Unit, onOpen: () -> Unit) {
    val context = LocalContext.current
    fun signature() = context.packageManager.checkSignatures(context.packageName, HeadsetContract.PACKAGE)
    var installation by remember(context) { mutableIntStateOf(signature()) }
    LifecycleResumeEffect(context) {
        installation = signature()
        onPauseOrDispose { }
    }
    val trusted = installation == PackageManager.SIGNATURE_MATCH
    val missing = installation == PackageManager.SIGNATURE_UNKNOWN_PACKAGE
    val status = when {
        missing -> "Optional extension · not installed"
        trusted -> "Installed"
        else -> "Installed package could not be trusted"
    }
    ExtensionCard(Modifier.testTag("headset-extension")) {
        ExtensionHeading(
            stringResource(R.string.headset_title),
            localizeUiText(status),
        )
        CapabilityAction(
            modifier = Modifier.testTag("headset-extension-action"),
            enabled = !disabled,
            onClick = {
                installation = signature()
                if (installation == PackageManager.SIGNATURE_MATCH) onOpen() else onInstall()
            },
        ) {
            Text(localizeUiText(if (trusted) "Open extension" else if (missing) "Install extension" else "Get trusted extension"))
        }
    }
}
