package com.example.mochi_pet.platform.images

import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.mochi_pet.MainActivity
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.images.CameraFacing
import com.example.mochi_pet.core.images.CameraFailure
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in hardware acceptance: no model calls, history publication or retained photos. */
@RunWith(AndroidJUnit4::class)
class CameraCaptureAcceptanceTest {
    @Test fun frontBackAndBackgroundCaptureReleaseTheirResources() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("allowCameraCapture") == "true")
        val app = ApplicationProvider.getApplicationContext<MochiApplication>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            for (facing in CameraFacing.entries) {
                val image = withTimeout(30_000) { app.cameraRuntime.capture(facing, automatic = true) }
                try {
                    assertTrue(image.width in 1..2048 && image.height in 1..2048)
                    assertTrue(image.byteCount in 1..2 * 1024 * 1024)
                    assertNull(app.cameraRuntime.request.value)
                    Log.i("MochiCameraAcceptance", "${facing.name}: ${image.width}x${image.height}, ${image.byteCount} bytes")
                } finally {
                    assertTrue(File(app.noBackupFilesDir, "chat-images/${image.id}.image").delete())
                }
            }
            scenario.moveToState(Lifecycle.State.CREATED)
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            val background = runCatching {
                withTimeout(30_000) { app.cameraRuntime.capture(CameraFacing.BACK, automatic = true) }
            }
            background.getOrNull()?.let { image ->
                try {
                    assertTrue(image.width > 0 && image.byteCount > 0)
                    Log.i("MochiCameraAcceptance", "Background capture succeeded under instrumentation.")
                } finally {
                    assertTrue(File(app.noBackupFilesDir, "chat-images/${image.id}.image").delete())
                }
            }
            background.exceptionOrNull()?.let { error ->
                assertTrue("Unexpected background failure: ${error.javaClass.simpleName}", error is CameraFailure)
                assertTrue(error.message != "Camera requires Mochi in the unlocked foreground.")
                Log.i("MochiCameraAcceptance", "Background capture returned ${(error as CameraFailure).code}: ${error.message}")
            }
            assertNull(app.cameraRuntime.request.value)
        }
    }
}
