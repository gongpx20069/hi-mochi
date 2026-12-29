package com.example.mochi_headset

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import android.view.Gravity
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.HeadsetContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 33, 35], application = Application::class)
class HeadsetTurnActivityTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    @Suppress("DEPRECATION")
    fun setUp() {
        for (name in listOf(HeadsetContract.HOST, HeadsetContract.PACKAGE)) {
            val info = if (name == HeadsetContract.PACKAGE) {
                context.packageManager.getPackageInfo(name, PackageManager.GET_ACTIVITIES)
            } else PackageInfo()
            shadowOf(context.packageManager).installPackage(info.apply {
                packageName = name
                applicationInfo = (applicationInfo ?: ApplicationInfo()).apply { packageName = name }
                signatures = arrayOf(Signature("host".toByteArray()))
            })
        }
        val modern = Build.VERSION.SDK_INT >= 31
        Settings.Secure.putString(context.contentResolver, if (modern) "voice_interaction_service" else "assistant",
            "${HeadsetContract.PACKAGE}/com.example.mochi_headset.${if (modern) "HeadsetAssistant" else "LegacyAssistActivity"}")
        shadowOf(context.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
    }

    @Test
    @Suppress("DEPRECATION")
    fun `voice window can appear over keyguard without unlocking or allowing screenshots`() {
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            if (Build.VERSION.SDK_INT >= 27) {
                assertTrue(shadowOf(activity).showWhenLocked)
                assertTrue(shadowOf(activity).turnScreenOn)
            } else {
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED != 0)
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON != 0)
            }
            assertTrue(context.getSystemService(KeyguardManager::class.java).isDeviceLocked)
            assertEquals(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, activity.window.attributes.gravity)
            assertEquals(WindowManager.LayoutParams.WRAP_CONTENT, activity.window.attributes.height)
        }
    }

    @Test fun `unselected extension cannot open a private voice window`() {
        Settings.Secure.putString(context.contentResolver, "voice_interaction_service", "")
        Settings.Secure.putString(context.contentResolver, "assistant", "")
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            assertTrue(activity.isFinishing)
            assertEquals(null, shadowOf(activity).lastRequestedPermission)
        }
    }

    @Test fun `rotation keeps the current voice window instead of recreating and ending it`() {
        Robolectric.buildActivity(HeadsetTurnActivity::class.java).use { controller ->
            val activity = controller.create().get()
            val configuration = Configuration(activity.resources.configuration).apply {
                orientation = if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
                    Configuration.ORIENTATION_PORTRAIT
                } else {
                    Configuration.ORIENTATION_LANDSCAPE
                }
                val width = screenWidthDp
                screenWidthDp = screenHeightDp
                screenHeightDp = width
            }
            controller.configurationChange(configuration)
            assertSame(activity, controller.get())
            assertFalse(activity.isFinishing)
        }
    }
}
