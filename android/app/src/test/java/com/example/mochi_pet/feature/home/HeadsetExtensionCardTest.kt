package com.example.mochi_pet.feature.home

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_pet.R
import com.example.mochi_pet.core.tools.ExtensionProviderSummary
import com.example.mochi_pet.core.extensions.ExtensionActivityTarget
import com.example.mochi_pet.core.update.ExtensionApk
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
        val installs = mutableListOf<ExtensionApk>()
        compose.setContent { MochiTheme { HeadsetExtensionCard(false, { installs += it }, { error("Not installed") }) } }
        compose.onNodeWithText(compose.activity.getString(R.string.headset_title)).assertIsDisplayed()
        compose.onNodeWithTag("headset-extension-action").assertTextContains("Optional extension · not installed")
        compose.onAllNodesWithText("Optional extension · not installed", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag("headset-extension-action").performClick()
        assertEquals(listOf(ExtensionApk.HEADSET), installs)
        assertEquals(null, shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun `trusted extension delegates opening and does not expose assistant settings on return`() {
        install("host")
        val activity = compose.activity
        val opens = mutableListOf<ExtensionActivityTarget>()
        compose.setContent { MochiTheme { HeadsetExtensionCard(false, { error("Unexpected download") }, { opens += it }) } }
        compose.onNodeWithText("Open extension").assertIsDisplayed()
        compose.onAllNodesWithText("Installed", useUnmergedTree = true).assertCountEquals(1)
        compose.onNodeWithTag("headset-extension-action").performClick()
        assertEquals(listOf(ExtensionActivityTarget(HeadsetContract.setup.packageName, HeadsetContract.setup.className)), opens)
        assertEquals(null, shadowOf(activity).nextStartedActivity)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        Settings.Secure.putString(activity.contentResolver, "voice_interaction_service",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.HeadsetAssistant")
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.onNodeWithText("Open extension").assertIsDisplayed()
        compose.onNodeWithText("Selected as the default assistant").assertDoesNotExist()
        compose.onNodeWithText("Default assistant and gesture test").assertDoesNotExist()
    }

    @Test fun `headset opening uses the same full width status row as other extensions`() {
        install("host")
        compose.setContent {
            MochiTheme {
                Column {
                    HeadsetExtensionCard(false, {}, {})
                    TermuxProviderCard(ExtensionProviderSummary(installed = true, trusted = true), false) {}
                }
            }
        }
        val headset = compose.onNodeWithTag("headset-extension-action")
        headset.assertTextContains("Open extension").assertTextContains("Installed")
        val expected = compose.onNodeWithTag("termux-connection").getUnclippedBoundsInRoot()
        val actual = headset.getUnclippedBoundsInRoot()
        assertEquals((expected.right - expected.left).value, (actual.right - actual.left).value, 0.5f)
        assertEquals((expected.bottom - expected.top).value, (actual.bottom - actual.top).value, 0.5f)
    }

    @Test fun `untrusted extension never opens setup`() {
        install("other")
        var installs = 0
        compose.setContent { MochiTheme { HeadsetExtensionCard(false, { installs++ }, { error("Untrusted") }) } }
        compose.onNodeWithTag("headset-extension-action").assertTextContains("Installed package could not be trusted")
        compose.onNodeWithTag("headset-extension-action").performClick()
        assertEquals(1, installs)
        assertEquals(null, shadowOf(compose.activity).nextStartedActivity)
    }

    @Test fun `a replaced signer is rechecked on click before any opening request`() {
        install("host")
        val installs = mutableListOf<ExtensionApk>()
        compose.setContent {
            MochiTheme { HeadsetExtensionCard(false, { installs += it }, { error("Untrusted package must not open") }) }
        }
        compose.onNodeWithText("Open extension").assertIsDisplayed()
        install("other")
        compose.onNodeWithTag("headset-extension-action").performClick()
        assertEquals(listOf(ExtensionApk.HEADSET), installs)
        compose.onNodeWithText("Open extension").assertDoesNotExist()
        compose.onNodeWithTag("headset-extension-action").assertTextContains("Installed package could not be trusted")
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
