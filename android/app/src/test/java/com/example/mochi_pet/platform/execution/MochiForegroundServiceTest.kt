package com.example.mochi_pet.platform.execution

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.ContentResolver
import android.view.KeyEvent
import android.content.pm.ServiceInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_extension.IMochiVoiceService
import com.example.mochi_extension.IMochiVoiceCallback
import com.example.mochi_extension.VoiceSessionContract as VoiceContract
import android.os.Binder
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.R
import com.example.mochi_pet.core.settings.AppLanguage
import com.example.mochi_pet.core.tasks.ExecutionStatus
import com.example.mochi_pet.core.wake.WakeCaptureStatus
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Job
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowApplication
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowBinder
import com.example.mochi_pet.platform.voice.VoiceSessionService
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import com.example.mochi_pet.platform.wake.MediaButtonReceiver

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [29, 35],
    application = MochiApplication::class,
    shadows = [MochiForegroundServiceTest.ServiceApplication::class],
)
class MochiForegroundServiceTest {
    @Implements(MochiApplication::class)
    class ServiceApplication : ShadowApplication() {
        // Service fixtures need the real host/wake dependencies, not process-wide startup jobs.
        @Implementation fun onCreate() = Unit
    }

    @Implements(Settings.Secure::class)
    class CountAssistantQueries : ShadowSettings.ShadowSecure() {
        companion object {
            var queries = 0
            @JvmStatic @Implementation(methodName = "getString")
            fun countGetString(resolver: ContentResolver, name: String): String? {
                if (name == "assistant" || name == "voice_interaction_service") queries++
                return ReflectionHelpers.callStaticMethod(ShadowSettings.ShadowSecure::class.java, "getString",
                    ClassParameter.from(ContentResolver::class.java, resolver), ClassParameter.from(String::class.java, name))
            }
        }
    }

    @Test
    @Config(sdk = [29, 35], shadows = [ServiceApplication::class, CountAssistantQueries::class])
    fun `without extension media keys keep their original path without assistant queries or package listeners`() {
        CountAssistantQueries.queries = 0
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        val service = Robolectric.buildService(MochiForegroundService::class.java).create()
        try {
            val application = shadowOf(app)
            while (application.nextStartedService != null) { }
            val receiver = MediaButtonReceiver()
            repeat(3) {
                receiver.onReceive(app, Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT,
                    KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
                assertEquals(MochiForegroundService.ACTION_MEDIA_TRIGGER, application.nextStartedService.action)
            }
            val activity = Robolectric.buildActivity(com.example.mochi_pet.MainActivity::class.java).get()
            assertTrue(activity.onKeyDown(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)))
            assertEquals(0, CountAssistantQueries.queries)
            assertFalse(ReflectionHelpers.getField<Lazy<*>>(app, "wakeRuntimeDelegate").isInitialized())
            assertTrue(application.registeredReceivers.none { it.intentFilter.hasDataScheme("package") })
            assertTrue(shadowOf(app.contentResolver).getContentObservers(Settings.Secure.getUriFor("voice_interaction_service")).isEmpty())
            Settings.Secure.getString(app.contentResolver, if (Build.VERSION.SDK_INT >= 31) "voice_interaction_service" else "assistant")
            assertEquals(1, CountAssistantQueries.queries)
        } finally { service.destroy() }
    }

    @Before fun grantManifestSignaturePermission() {
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
    }

    @Test
    @Suppress("DEPRECATION")
    fun `assistant observation starts on extension registration and ends on removal`() {
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        val settings = shadowOf(app.contentResolver)
        val uri = Settings.Secure.getUriFor(if (Build.VERSION.SDK_INT >= 31) "voice_interaction_service" else "assistant")
        val packages = shadowOf(app.packageManager)
        val service = Robolectric.buildService(MochiForegroundService::class.java).create()
        val wake = app.wakeRuntime
        val bridge = Robolectric.buildService(VoiceSessionService::class.java).create()
        try {
            assertTrue(settings.getContentObservers(uri).isEmpty())
            assertTrue(shadowOf(app).registeredReceivers.none { it.intentFilter.hasDataScheme("package") })
            for (name in listOf(HeadsetContract.HOST, HeadsetContract.PACKAGE)) {
                packages.installPackage(PackageInfo().apply {
                    packageName = name
                    applicationInfo = ApplicationInfo().apply { packageName = name }
                    signatures = arrayOf(Signature("fixture".toByteArray()))
                })
            }
            app.sendBroadcast(Intent(Intent.ACTION_PACKAGE_ADDED, Uri.parse("package:${HeadsetContract.PACKAGE}")))
            ShadowLooper.idleMainLooper()
            assertTrue(settings.getContentObservers(uri).isEmpty())
            ShadowBinder.setCallingUid(12345)
            packages.setPackagesForUid(12345, HeadsetContract.PACKAGE)
            val remote = IMochiVoiceService.Stub.asInterface(bridge.get().onBind(Intent()))
            val client = Binder()
            remote.request(client, VoiceContract.ENTRY_CHANGED, "", object : IMochiVoiceCallback.Stub() {
                override fun onResult(status: Int, text: String) { assertEquals(VoiceContract.OK, status) }
            })
            ShadowLooper.idleMainLooper()
            assertEquals(null, ReflectionHelpers.getField<Any?>(bridge.get(), "session"))
            remote.close(client)
            ShadowLooper.idleMainLooper()
            assertEquals(1, settings.getContentObservers(uri).size)
            assertTrue(wake.acceptsMediaKeys)
            Settings.Secure.putString(app.contentResolver, if (Build.VERSION.SDK_INT >= 31)
                "voice_interaction_service" else "assistant", HeadsetContract.assistant.flattenToString())
            ShadowLooper.idleMainLooper()
            assertFalse(wake.acceptsMediaKeys)
            assertFalse(app.acceptsMediaKeys)
            assertFalse(ReflectionHelpers.callInstanceMethod<Boolean>(service.get(), "handleMediaKey",
                ClassParameter.from(KeyEvent::class.java, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))))
            ReflectionHelpers.callInstanceMethod<Unit>(service.get(), "handleVoiceTrigger",
                ClassParameter.from(String::class.java, "media_session_play"))
            assertEquals(null, ReflectionHelpers.getField<String?>(service.get(), "currentTriggerSource"))
            com.example.mochi_pet.platform.wake.AndroidWakeRuntime(app).use { restored ->
                assertFalse(restored.acceptsMediaKeys)
                assertFalse(restored.state.value.enabled)
            }
            packages.removePackage(HeadsetContract.PACKAGE)
            app.sendBroadcast(Intent(Intent.ACTION_PACKAGE_REMOVED, Uri.parse("package:${HeadsetContract.PACKAGE}")))
            ShadowLooper.idleMainLooper()
            assertTrue(settings.getContentObservers(uri).isEmpty())
            assertTrue(shadowOf(app).registeredReceivers.none { it.intentFilter.hasDataScheme("package") })
            assertTrue(wake.acceptsMediaKeys)
            assertTrue(app.acceptsMediaKeys)
            assertFalse(com.example.mochi_pet.platform.wake.hasExternalVoiceEntry(app))
        } finally { bridge.destroy(); service.destroy(); wake.close() }
    }

    @Test fun `chat uses data sync without microphone and leaves a private dismissible result`() {
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        val host = app.executionHost
        host.setCompanionMode(false)
        val owner = Job()
        val (lease, ready) = host.sessions.begin(owner)
        val service = Robolectric.buildService(MochiForegroundService::class.java).create()
        try {
            service.get().onStartCommand(Intent(app, MochiForegroundService::class.java)
                .setAction(MochiForegroundService.ACTION_EXECUTION_START), 0, 2)
            ShadowLooper.idleMainLooper()
            assertTrue(ready.isCompleted)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, service.get().foregroundServiceType)
            lease.progress("Researcher is reading")
            ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
            val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
            val active = notifications.getNotification(1002)
            assertEquals("Researcher is reading", active.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(Notification.VISIBILITY_PRIVATE, active.visibility)
            assertFalse(active.publicVersion.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("Researcher"))
            lease.complete("Answer preview")
            ShadowLooper.idleMainLooper()
            val completed = notifications.getNotification(1002)
            assertEquals("Answer preview", completed.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(0, completed.flags and Notification.FLAG_ONGOING_EVENT)
            assertTrue(owner.isActive)
        } finally {
            service.destroy()
            owner.cancel()
        }
    }

    @Test fun `system timeout cancels the exact request and does not restart it`() {
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        app.executionHost.setCompanionMode(false)
        val owner = Job()
        app.executionHost.sessions.begin(owner)
        val service = Robolectric.buildService(MochiForegroundService::class.java).create()
        try {
            service.get().onStartCommand(Intent(app, MochiForegroundService::class.java)
                .setAction(MochiForegroundService.ACTION_EXECUTION_START), 0, 1)
            service.get().onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            assertTrue(owner.isCancelled)
            assertEquals(ExecutionStatus.FAILED, app.executionHost.sessions.notice.value!!.status)
        } finally {
            service.destroy()
        }
    }

    @Test fun `recreated idle wake service acknowledges microphone handoff without cancelling execution`() {
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        val wake = app.wakeRuntime
        val host = app.executionHost
        host.setCompanionMode(false)
        val owner = Job()
        host.sessions.begin(owner)
        val service = Robolectric.buildService(MochiForegroundService::class.java).create()
        try {
            service.get().onStartCommand(Intent(app, MochiForegroundService::class.java)
                .setAction(MochiForegroundService.ACTION_EXECUTION_START), 0, 1)
            wake.setCaptureAllowed(true)
            wake.enable()
            app.sendBroadcast(Intent(MochiForegroundService.ACTION_STATE_CHANGED).setPackage(app.packageName)
                .putExtra(MochiForegroundService.EXTRA_KEYWORD, wake.state.value.keyword.name)
                .putExtra(MochiForegroundService.EXTRA_STATUS, WakeCaptureStatus.LISTENING.name))
            ShadowLooper.idleMainLooper()
            wake.setCaptureAllowed(false)
            assertEquals(WakeCaptureStatus.LISTENING, wake.state.value.status)
            var handoffs = 0
            wake.pause { handoffs++ }
            assertEquals(0, handoffs)

            service.get().onStartCommand(Intent(app, MochiForegroundService::class.java)
                .setAction(MochiForegroundService.ACTION_PAUSE), 0, 2)
            ShadowLooper.idleMainLooper()

            assertEquals(1, handoffs)
            assertEquals(WakeCaptureStatus.DISABLED, wake.state.value.status)
            assertTrue(wake.shouldBeEnabled)
            assertTrue(owner.isActive)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, service.get().foregroundServiceType)
            wake.pause { handoffs++ }
            assertEquals(2, handoffs)
        } finally {
            service.destroy()
            owner.cancel()
        }
    }

    @Test fun `destroying an old host cannot cancel a replacement awaiting service startup`() {
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        val host = app.executionHost
        host.setCompanionMode(false)
        val oldOwner = Job()
        val (oldLease, _) = host.sessions.begin(oldOwner)
        val service = Robolectric.buildService(MochiForegroundService::class.java).create()
        service.get().onStartCommand(Intent(app, MochiForegroundService::class.java)
            .setAction(MochiForegroundService.ACTION_EXECUTION_START), 0, 1)
        oldLease.complete("First result")
        val newOwner = Job()
        val (_, ready) = host.sessions.begin(newOwner)
        try {
            service.destroy()
            assertTrue(newOwner.isActive)
            assertFalse(ready.isCompleted)
            assertEquals(ExecutionStatus.RUNNING, host.sessions.notice.value!!.status)
        } finally {
            oldOwner.cancel()
            newOwner.cancel()
        }
    }

    @Test fun `companion controls and media entry survive mode switching without cancelling execution`() {
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val host = app.executionHost
        host.setCompanionMode(true)
        app.wakeRuntime.setCaptureAllowed(false)
        val owner = Job()
        host.sessions.begin(owner)
        val service = Robolectric.buildService(MochiForegroundService::class.java).create()
        fun command(action: String) = service.get().onStartCommand(Intent(app, MochiForegroundService::class.java)
            .setAction(action), 0, 1)
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        try {
            command(MochiForegroundService.ACTION_EXECUTION_START)
            command(MochiForegroundService.ACTION_START)
            ShadowLooper.idleMainLooper()
            val companion = notifications.getNotification(1002)
            assertEquals(AppLanguage.localizedContext(app).getString(R.string.wake_notification_title),
                companion.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(2, companion.actions.size)

            host.setCompanionMode(false)
            ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
            assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC, service.get().foregroundServiceType)
            val stopRequest = shadowOf(notifications.getNotification(1002).actions.single().actionIntent).savedIntent
            command(MochiForegroundService.ACTION_STOP)
            assertTrue(owner.isActive)

            command(MochiForegroundService.ACTION_MEDIA_TRIGGER)
            assertTrue(shadowOf(app).broadcastIntents.any { it.action == MochiForegroundService.ACTION_VOICE_TRIGGERED })
            assertTrue(owner.isActive)
            service.get().onStartCommand(stopRequest, 0, 2)
            assertTrue(owner.isCancelled)
            assertEquals(ExecutionStatus.CANCELLED, host.sessions.notice.value!!.status)
        } finally {
            service.destroy()
            owner.cancel()
        }
    }
}
