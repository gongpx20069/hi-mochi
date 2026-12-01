package com.example.mochi_pet.platform.execution

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.tasks.ExecutionLease
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ForegroundExecutionSmokeTest {
    @Test fun conversationLeaseContinuesAcrossScreenOffWithoutModelCalls() = runBlocking<Unit>(Dispatchers.Default) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("mochiExecutionSleepDiagnostic") == "true")
        val app = instrumentation.targetContext.applicationContext as MochiApplication
        val power = app.getSystemService(PowerManager::class.java)
        check(power.isInteractive && !app.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            "Unlock the phone before this explicitly authorized screen-off fixture"
        }
        fun stage(name: String) = instrumentation.sendStatus(0, Bundle().apply {
            putString("mochiExecutionStage", name)
        })
        fun keyEvent(key: String) {
            ParcelFileDescriptor.AutoCloseInputStream(
                instrumentation.uiAutomation.executeShellCommand("input keyevent $key"),
            ).use { it.readBytes() }
        }
        val before = app.providerSettingsRepository.loadProfiles()
        val settings = app.agentSettingsRepository.load()
        val host = app.executionHost
        var lease: ExecutionLease? = null
        stage("starting_activity")
        try {
            withTimeout(90_000) {
                withContext(Dispatchers.Main) {
                    app.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                delay(1_000)
                host.setCompanionMode(false)
                val activeLease = host.acquire(checkNotNull(currentCoroutineContext()[Job]))
                lease = activeLease
                activeLease.progress("Researcher fixture")
                delay(500)
                val manager = app.getSystemService(NotificationManager::class.java)
                val running = manager.activeNotifications.single { it.id == 1002 }.notification
                assertEquals(Notification.VISIBILITY_PRIVATE, running.visibility)
                assertTrue(running.flags and Notification.FLAG_ONGOING_EVENT != 0)
                stage("foreground_ready")
                keyEvent("KEYCODE_SLEEP")
                val started = SystemClock.elapsedRealtime()
                repeat(6) { index ->
                    delay(10_000)
                    assertFalse("The screen must remain off throughout this arm", power.isInteractive)
                    activeLease.progress("Researcher fixture ${index + 1}")
                    stage("screen_off_step_${index + 1}")
                }
                assertTrue("Background work was suspended", SystemClock.elapsedRealtime() - started < 75_000)
                activeLease.complete("Synthetic reply preview")
                delay(500)
                val completed = manager.activeNotifications.single { it.id == 1002 }.notification
                assertEquals(0, completed.flags and Notification.FLAG_ONGOING_EVENT)
                assertEquals("Synthetic reply preview", completed.extras.getString(Notification.EXTRA_TEXT))
                manager.cancel(1002)
                stage("completed")
            }
        } finally {
            withContext(NonCancellable) {
                lease?.close()
                host.setCompanionMode(settings.companionMode)
                keyEvent("KEYCODE_WAKEUP")
                assertTrue("Provider settings must remain unchanged", before == app.providerSettingsRepository.loadProfiles())
                assertTrue("Agent settings must remain unchanged", settings == app.agentSettingsRepository.load())
            }
        }
    }
}
