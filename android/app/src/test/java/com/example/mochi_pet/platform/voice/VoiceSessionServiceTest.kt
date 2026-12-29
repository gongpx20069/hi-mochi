package com.example.mochi_pet.platform.voice

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_extension.IMochiVoiceService
import com.example.mochi_extension.VoiceSessionContract as Contract
import com.example.mochi_pet.feature.home.VoiceRuntimeFake
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBinder
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class VoiceSessionServiceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    @Suppress("DEPRECATION")
    fun `voice endpoint checks caller UID and signing identity on every call`() {
        val packages = shadowOf(context.packageManager)
        fun install(name: String, signer: String) {
            packages.installPackage(PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply { packageName = name }
                signatures = arrayOf(Signature(signer.toByteArray()))
            })
        }
        install(HeadsetContract.HOST, "host")
        install(HeadsetContract.PACKAGE, "host")
        val controller = Robolectric.buildService(VoiceSessionService::class.java).create()
        try {
            val remote = IMochiVoiceService.Stub.asInterface(controller.get().onBind(Intent()))
            ShadowBinder.setCallingUid(12345)
            packages.setPackagesForUid(12345, "other.app")
            assertThrows(SecurityException::class.java) { remote.close() }
            packages.setPackagesForUid(12345, HeadsetContract.PACKAGE)
            remote.close()
            install(HeadsetContract.PACKAGE, "other")
            assertThrows(SecurityException::class.java) { remote.close() }
        } finally {
            controller.destroy()
        }
    }

    @Test fun `unbinding immediately disposes shared audio and releases the input lease`() = runTest {
        var reserved = false
        var disposed = 0
        val session = ExtensionVoiceSession(VoiceRuntimeFake("weather"), prepare = { Contract.OK },
            reserve = { reserved = true; AutoCloseable { reserved = false } },
            submit = { error("No submitted work") }, reply = { error("No reply") }, dispose = { disposed++ })
        session.request(Contract.PREPARE, "")
        val controller = Robolectric.buildService(VoiceSessionService::class.java).create()
        try {
            controller.get().onBind(Intent())
            ReflectionHelpers.setField(controller.get(), "session", session)
            controller.get().onUnbind(Intent())
            assertFalse(reserved)
            assertEquals(1, disposed)
        } finally {
            controller.destroy()
        }
        assertEquals(1, disposed)
    }
}
