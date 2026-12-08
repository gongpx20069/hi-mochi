package com.example.mochi_pet.platform.images

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.images.CameraFacing
import com.example.mochi_pet.core.images.CameraFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CameraRuntimeTest {
    private lateinit var application: Application
    private lateinit var database: MochiDatabase
    private lateinit var camera: CameraRuntime
    private var serviceAttempts = 0

    @Before fun setup() {
        application = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(application, MochiDatabase::class.java).build()
        val context = object : ContextWrapper(application) {
            override fun startForegroundService(service: Intent): ComponentName? {
                serviceAttempts++
                throw SecurityException("Synthetic Android camera service rejection")
            }
        }
        camera = CameraRuntime(context, ChatImageStore(context, database.agentMemoryDao()))
    }

    @After fun close() { database.close() }

    @Test fun `background and locked automatic captures reach Android admission instead of app visibility gate`() = runBlocking {
        shadowOf(application).grantPermissions(Manifest.permission.CAMERA)
        shadowOf(application.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).setKeyguardLocked(true)
        val result = async { runCatching { camera.capture(CameraFacing.FRONT, automatic = true) } }
        kotlinx.coroutines.yield()
        shadowOf(Looper.getMainLooper()).idle()
        val failure = result.await().exceptionOrNull()
        assertTrue(failure is CameraFailure)
        assertEquals("Android blocked camera access. Open Mochi and try again.", failure?.message)
        assertEquals(1, serviceAttempts)
        assertNull(camera.request.value)
    }

    @Test fun `missing camera permission does not launch a background prompt or service`() = runBlocking {
        shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        val result = async { runCatching { camera.capture(CameraFacing.BACK, automatic = true) } }
        kotlinx.coroutines.yield()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Open Mochi to grant camera permission first.", result.await().exceptionOrNull()?.message)
        assertEquals(0, serviceAttempts)
        assertNull(camera.request.value)
    }

    @Test fun `stale cancellation cannot cancel current permission request and stop does not depend on activity`() = runBlocking {
        shadowOf(application).denyPermissions(Manifest.permission.CAMERA)
        camera.resumed()
        val result = async { runCatching { camera.capture(CameraFacing.BACK, automatic = true) } }
        kotlinx.coroutines.yield()
        shadowOf(Looper.getMainLooper()).idle()
        val pending = requireNotNull(camera.request.value)
        camera.paused()
        camera.stopped()
        camera.cancelRequest("stale-request")
        assertEquals(pending, camera.request.value)
        camera.cancelRequest(pending.id)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Camera capture was cancelled.", result.await().exceptionOrNull()?.message)
        assertNull(camera.request.value)
        assertEquals(0, serviceAttempts)
    }
}
