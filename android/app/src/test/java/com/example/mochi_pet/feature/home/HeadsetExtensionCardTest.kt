package com.example.mochi_pet.feature.home

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.R
import com.example.mochi_ui.MochiTheme
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadsetExtensionCardTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val locale = Locale.getDefault()
    @Before fun english() { Locale.setDefault(Locale.ENGLISH) }
    @After fun restoreLocale() { Locale.setDefault(locale) }

    @Test fun `uninstalled headset remains discoverable and offers installation`() {
        var installs = 0
        compose.setContent { MochiTheme { HeadsetExtensionCard(false) { installs++ } } }
        compose.onNodeWithText(compose.activity.getString(R.string.headset_title)).assertIsDisplayed()
        compose.onNodeWithText(compose.activity.getString(R.string.headset_not_installed)).assertIsDisplayed()
        compose.onNodeWithTag("headset-extension-action").performClick()
        assertEquals(1, installs)
        assertEquals(null, shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun `trusted extension opens its localized guide and refreshes assistant selection on return`() {
        install("host")
        val activity = compose.activity
        compose.setContent { MochiTheme { HeadsetExtensionCard(false) { error("Unexpected download") } } }
        compose.onNodeWithText(activity.getString(R.string.headset_setup_required)).assertIsDisplayed()
        compose.onNodeWithTag("headset-extension-action").performClick()
        val intent = shadowOf(activity).nextStartedActivity
        assertEquals(HeadsetContract.setup, intent.component)
        assertEquals(activity.resources.configuration.locales[0].toLanguageTag(), intent.getStringExtra("languageTag"))
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Settings.Secure.putString(activity.contentResolver, "voice_interaction_service",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.HeadsetAssistant")
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText(activity.getString(R.string.headset_selected)).assertIsDisplayed()
    }

    @Test fun `untrusted extension never opens setup`() {
        install("other")
        var installs = 0
        compose.setContent { MochiTheme { HeadsetExtensionCard(false) { installs++ } } }
        compose.onNodeWithText(compose.activity.getString(R.string.headset_untrusted)).assertIsDisplayed()
        compose.onNodeWithTag("headset-extension-action").performClick()
        assertEquals(1, installs)
        assertEquals(null, shadowOf(compose.activity).nextStartedActivity)
    }

    @Suppress("DEPRECATION")
    private fun install(signer: String) {
        val packages = compose.activity.packageManager
        val host = packages.getPackageInfo(HeadsetContract.HOST, 0)
        host.signatures = arrayOf(Signature("host".toByteArray()))
        shadowOf(packages).installPackage(host)
        shadowOf(packages).installPackage(PackageInfo().apply {
            packageName = HeadsetContract.PACKAGE
            applicationInfo = ApplicationInfo().apply { packageName = HeadsetContract.PACKAGE }
            signatures = arrayOf(Signature(signer.toByteArray()))
        })
    }
}
