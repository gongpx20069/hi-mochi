package com.example.mochi_pet.core.files

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WorkspaceFilesDeviceTest {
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
