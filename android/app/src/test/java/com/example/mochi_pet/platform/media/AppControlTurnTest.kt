package com.example.mochi_pet.platform.media

import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Application
import android.app.NotificationManager
import android.view.accessibility.AccessibilityNodeInfo
import com.example.mochi_pet.core.apps.AppUiAction
import com.example.mochi_pet.core.media.MediaFailure
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [AppControlTurnTest.ConnectedService::class])
@OptIn(ExperimentalCoroutinesApi::class)
class AppControlTurnTest {
    @Implements(AccessibilityService::class)
    class ConnectedService : ShadowAccessibilityService() {
        private var info = AccessibilityServiceInfo()
        @Implementation fun getServiceInfo(): AccessibilityServiceInfo = info
        @Implementation fun setServiceInfo(value: AccessibilityServiceInfo) { info = value }
    }

    @Test fun `handoff revokes native handles and stopping prevents dispatch after resume`() = runTest {
        withTurn { turn, service, root, _ ->
            val old = service.snapshot(root, "fixture.reader", "owner").elements.single().ref
            val handoff = async(start = CoroutineStart.UNDISPATCHED) { turn.handoff() }
            turn.resume()
            handoff.await()
            assertThrows(MediaFailure::class.java) { turn.checkDispatch() }
            assertThrows(MediaFailure::class.java) {
                kotlinx.coroutines.runBlocking { service.execute("fixture.reader", AppUiAction.CLICK, old, null, "owner") }
            }
            val fresh = service.snapshot(root, "fixture.reader", "owner").elements.single().ref
            turn.observed()
            turn.checkDispatch()
            service.execute("fixture.reader", AppUiAction.CLICK, fresh, null, "owner")
            ReflectionHelpers.callInstanceMethod<Unit>(turn, "stop",
                ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType, false))
            turn.resume()
            turn.observed()
            assertThrows(CancellationException::class.java) { turn.checkDispatch() }
            assertEquals(listOf(AccessibilityNodeInfo.ACTION_CLICK), shadowOf(root).performedActions)
        }
    }

    @Test fun `unexpected foreground change cancels control without acting in the new app`() = runTest {
        withTurn { turn, service, root, _ ->
            runCurrent()
            shadowOf(service).setRootInActiveWindow(AccessibilityNodeInfo.obtain().apply {
                packageName = "fixture.other"
            })
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            advanceTimeBy(1_000)
            runCurrent()
            assertTrue(turn.interrupted)
            assertThrows(CancellationException::class.java) { turn.checkDispatch() }
            assertTrue(shadowOf(root).performedActions.isEmpty())
        }
    }

    @Test fun `blocked return posts a private notification and clears it only after activity resumes`() = runTest {
        withTurn { turn, service, _, platform ->
            val notifications = shadowOf(service.getSystemService(NotificationManager::class.java))
            assertFalse(turn.finish(platform))
            val notification = notifications.allNotifications.single()
            assertEquals(android.app.Notification.VISIBILITY_PRIVATE, notification.visibility)
            assertTrue(notification.contentIntent != null)
            val activity = Robolectric.buildActivity(Activity::class.java).setup()
            try {
                platform.onActivityResumed(activity.get())
                assertTrue(platform.isResumed.value)
                assertTrue(notifications.allNotifications.isEmpty())
                assertTrue(turn.finish(platform))
            } finally {
                platform.onActivityPaused(activity.get())
                activity.pause().stop().destroy()
            }
        }
    }

    private suspend fun TestScope.withTurn(
        block: suspend (AppControlTurn, AppAccessibilityService, AccessibilityNodeInfo, AndroidMediaPlatform) -> Unit,
    ) {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val owner = Job()
        val turn = AppControlTurn(owner)
        val controller = Robolectric.buildService(AppAccessibilityService::class.java).create()
        val service = controller.get()
        val platform = AndroidMediaPlatform(service)
        val root = AccessibilityNodeInfo.obtain().apply {
            packageName = "fixture.reader"
            className = "android.view.View"
            text = "Search"
            isVisibleToUser = true
            isEnabled = true
            isClickable = true
        }
        try {
            service.serviceInfo = AccessibilityServiceInfo()
            ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
            shadowOf(service).setRootInActiveWindow(root)
            shadowOf(root).setRefreshReturnValue(true)
            shadowOf(root).setOnPerformActionListener { _, _ -> true }
            turn.start(service, "fixture.reader", launching = false)
            assertTrue(turn.used)
            block(turn, service, root, platform)
        } finally {
            turn.finish(platform)
            owner.cancel()
            controller.destroy()
            Dispatchers.resetMain()
        }
    }
}
