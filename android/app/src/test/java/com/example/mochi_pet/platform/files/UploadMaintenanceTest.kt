package com.example.mochi_pet.platform.files

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.mochi_pet.core.files.WorkspaceFiles
import java.io.File
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class UploadMaintenanceTest {
    private val directory = File("build/upload-maintenance-${UUID.randomUUID()}")
    private val job = SupervisorJob()
    private val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) {
        File(directory, "maintenance.preferences_pb")
    }
    private val files = WorkspaceFiles(File(directory, "workspace"))
    private var now = Instant.parse("2026-12-11T00:00:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = fixed(now, zone)
    }
    private var busy = false
    private var enqueued = 0
    private fun maintenance() = UploadMaintenance(store, files, { busy }, { enqueued++ }, clock)

    @Before fun setup() = runBlocking { files.initialize() }
    @After fun close() = runBlocking { job.cancelAndJoin(); directory.deleteRecursively(); Unit }

    @Test fun `startup and import requests are due only thirty days after successful cleanup`() = runBlocking {
        val maintenance = maintenance()
        maintenance.request()
        assertEquals(1, enqueued)
        busy = true
        assertFalse(maintenance.clean())
        busy = false
        assertTrue(maintenance.clean())
        val reopened = maintenance()
        reopened.request()
        now += Duration.ofDays(29)
        reopened.request()
        assertEquals(1, enqueued)
        now += Duration.ofDays(1)
        reopened.request()
        assertEquals(2, enqueued)
    }

    @Test fun `cleanup failures leave the request due for retry`() = runBlocking {
        val uploads = File(files.root, "upload")
        assertTrue(uploads.delete())
        uploads.writeText("not a directory")
        val maintenance = maintenance()
        try { maintenance.clean(); fail("Expected cleanup failure") }
        catch (_: java.io.IOException) { }
        maintenance.request()
        assertEquals(1, enqueued)
        assertTrue(uploads.delete())
        assertTrue(uploads.mkdir())
        assertTrue(maintenance.clean())
        maintenance.request()
        assertEquals(1, enqueued)
    }
}
