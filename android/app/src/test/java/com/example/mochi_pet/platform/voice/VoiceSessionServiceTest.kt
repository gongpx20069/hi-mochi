package com.example.mochi_pet.platform.voice

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.media.AudioDeviceInfo
import android.os.Binder
import android.os.IBinder
import android.os.RemoteException
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_extension.HeadsetContract
import com.example.mochi_extension.IMochiVoiceService
import com.example.mochi_extension.IMochiVoiceCallback
import com.example.mochi_extension.VoiceSessionOptions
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
            assertThrows(SecurityException::class.java) { remote.close(Binder()) }
            packages.setPackagesForUid(12345, HeadsetContract.PACKAGE)
            remote.close(Binder())
            install(HeadsetContract.PACKAGE, "other")
            assertThrows(SecurityException::class.java) { remote.close(Binder()) }
        } finally {
            controller.destroy()
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun `busy client close and failed callback cannot release the owner or overwrite its configuration`() {
        val packages = shadowOf(context.packageManager)
        for (name in listOf(HeadsetContract.HOST, HeadsetContract.PACKAGE)) {
            packages.installPackage(PackageInfo().apply {
                packageName = name
                applicationInfo = ApplicationInfo().apply { packageName = name }
                signatures = arrayOf(Signature("fixture".toByteArray()))
            })
        }
        ShadowBinder.setCallingUid(12345)
        packages.setPackagesForUid(12345, HeadsetContract.PACKAGE)
        val controller = Robolectric.buildService(VoiceSessionService::class.java).create()
        try {
            val service = controller.get()
            val remote = IMochiVoiceService.Stub.asInterface(service.onBind(Intent()))
            val first = DeathToken()
            val second = Binder()
            val results = mutableListOf<Int>()
            val callback = object : IMochiVoiceCallback.Stub() {
                override fun onResult(status: Int, text: String) { results += status }
            }
            fun configure(client: IBinder, response: IMochiVoiceCallback = callback) {
                remote.configure(client, VoiceSessionOptions.VERSION, 1, 0,
                    intArrayOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO), true, response)
                shadowOf(Looper.getMainLooper()).idle()
            }
            remote.configure(first, VoiceSessionOptions.VERSION - 1, 1, 0,
                intArrayOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO), true, callback)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(Contract.FAILED), results)
            assertEquals(null, ReflectionHelpers.getField<IBinder?>(service, "owner"))
            results.clear()
            configure(first)
            val staleDeath = first.death!!
            configure(second)
            assertEquals(listOf(Contract.OK, Contract.BUSY), results)
            var disposed = 0
            var reserved = false
            val session = ExtensionVoiceSession(VoiceRuntimeFake(""), prepare = { Contract.OK },
                reserve = { reserved = true; AutoCloseable { reserved = false } },
                submit = { error("No work") }, reply = { error("No reply") }, dispose = { disposed++ })
            ReflectionHelpers.setField(service, "session", session)
            remote.request(first, Contract.PREPARE, "", callback)
            shadowOf(Looper.getMainLooper()).idle()
            remote.close(second)
            remote.request(second, Contract.ACKNOWLEDGE, "", callback)
            configure(second, object : IMochiVoiceCallback.Stub() {
                override fun onResult(status: Int, text: String) { throw RemoteException("Dead rejected client") }
            })
            assertEquals(true, reserved)
            assertEquals(0, disposed)
            remote.close(first)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(reserved)
            assertEquals(1, disposed)
            configure(second)
            remote.close(first)
            staleDeath.binderDied()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(second, ReflectionHelpers.getField<IBinder>(service, "owner"))
            remote.close(second)
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            controller.destroy()
        }
    }

    private class DeathToken : Binder() {
        var death: IBinder.DeathRecipient? = null
        override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) { death = recipient }
        override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean { death = null; return true }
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
