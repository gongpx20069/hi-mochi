package com.example.mochi_pet.feature.home

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.R
import com.example.mochi_ui.ExtensionCard
import com.example.mochi_ui.ExtensionHeading

private enum class HeadsetInstallation { MISSING, UNTRUSTED, SETUP_REQUIRED, SELECTED }

private fun headsetInstallation(context: Context): HeadsetInstallation {
    try {
        context.packageManager.getApplicationInfo(HeadsetContract.PACKAGE, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        return HeadsetInstallation.MISSING
    }
    return when {
        !HeadsetContract.trusted(context) -> HeadsetInstallation.UNTRUSTED
        !HeadsetContract.selected(context) -> HeadsetInstallation.SETUP_REQUIRED
        else -> HeadsetInstallation.SELECTED
    }
}

@Composable
internal fun HeadsetExtensionCard(disabled: Boolean, onInstall: () -> Unit) {
    val context = LocalContext.current
    val languageTag = LocalConfiguration.current.locales[0].toLanguageTag()
    var installation by remember(context) { mutableStateOf(headsetInstallation(context)) }
    LifecycleResumeEffect(context) {
        installation = headsetInstallation(context)
        onPauseOrDispose { }
    }
    val trusted = installation == HeadsetInstallation.SETUP_REQUIRED || installation == HeadsetInstallation.SELECTED
    ExtensionCard(Modifier.testTag("headset-extension")) {
        ExtensionHeading(
            stringResource(R.string.headset_title),
            stringResource(when (installation) {
                HeadsetInstallation.MISSING -> R.string.headset_not_installed
                HeadsetInstallation.UNTRUSTED -> R.string.headset_untrusted
                HeadsetInstallation.SETUP_REQUIRED -> R.string.headset_setup_required
                HeadsetInstallation.SELECTED -> R.string.headset_selected
            }),
        )
        CapabilitySummary(stringResource(R.string.headset_description))
        OutlinedButton(
            modifier = Modifier.fillMaxWidth().testTag("headset-extension-action"),
            enabled = !disabled,
            onClick = {
                if (!trusted) {
                    onInstall()
                } else {
                    try {
                        context.startActivity(Intent().setComponent(HeadsetContract.setup).putExtra("languageTag", languageTag))
                    } catch (_: ActivityNotFoundException) {
                        installation = headsetInstallation(context)
                        Toast.makeText(context, R.string.headset_unavailable, Toast.LENGTH_SHORT).show()
                    } catch (_: SecurityException) {
                        installation = HeadsetInstallation.UNTRUSTED
                        Toast.makeText(context, R.string.headset_unavailable, Toast.LENGTH_SHORT).show()
                    }
                }
            },
        ) {
            if (trusted) Text(stringResource(R.string.headset_setup))
            else Text(if (installation == HeadsetInstallation.MISSING) "Install extension" else "Get trusted extension")
        }
    }
}
