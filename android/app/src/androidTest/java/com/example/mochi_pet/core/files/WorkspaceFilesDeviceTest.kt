package com.example.mochi_pet.core.files

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.mochi_pet.core.extensions.validateExtensionFileStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceFilesDeviceTest {
    @Test fun extensionFileStreamsRequireReadOnlyRegularFilesAndImportOriginals() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = File(context.noBackupFilesDir, "workbuddy-device-test-${UUID.randomUUID()}")
        val source = File(root, "original.txt")
        val files = WorkspaceFiles(File(root, "workspace"))
        try {
            assertTrue(root.mkdirs())
            source.writeText("WorkBuddy original")
            files.initialize()
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_WRITE).use { descriptor ->
                assertTrue(runCatching { validateExtensionFileStream(descriptor) }.isFailure)
            }
            assertEquals("WorkBuddy original", source.readText())
            val pipe = ParcelFileDescriptor.createPipe()
            pipe[0].use { reader ->
                pipe[1].use { assertTrue(runCatching { validateExtensionFileStream(reader) }.isFailure) }
            }
            val descriptor = ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                validateExtensionFileStream(descriptor)
                assertTrue(source.delete())
                val saved = files.importWorkBuddyFile("original.txt", { true }) { input.copyTo(it) }
                assertTrue(saved.path.startsWith(File(root, "workspace/workbuddy_ws").canonicalPath + File.separator))
                assertEquals("WorkBuddy original", files.read(saved.path).text)
            }
        } finally {
            assertTrue("Temporary device workspace cleanup failed", root.deleteRecursively())
        }
    }

    @Test fun privateWorkspaceCreatesImportsEditsAndCopiesWithoutHardLinks() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val root = File(context.noBackupFilesDir, "workspace-device-test-${UUID.randomUUID()}")
        val files = WorkspaceFiles(root)
        try {
            files.initialize()
            val imported = files.import("inbound.txt", "downloaded".toByteArray())
            assertEquals("downloaded", files.read(imported.path).text)
            val created = files.write("outputs/report.html", "create", "<p>before</p>")
            assertEquals("<p>before</p>", files.read(created.path).text)
            val edited = files.write(created.path, "edit", version = created.version,
                oldText = "before", newText = "after")
            val copy = java.io.ByteArrayOutputStream()
            files.copyVersioned(edited.path, edited.version, copy)
            assertEquals("<p>after</p>", copy.toString(Charsets.UTF_8.name()))
            assertEquals(listOf("report.html"), File(root, "outputs").list()!!.toList())
        } finally {
            assertTrue("Temporary device workspace cleanup failed", root.deleteRecursively())
        }
    }
}
