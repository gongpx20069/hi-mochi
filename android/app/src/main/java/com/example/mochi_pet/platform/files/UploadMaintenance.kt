package com.example.mochi_pet.platform.files

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.files.WorkspaceFiles
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class UploadMaintenance(
    private val preferences: DataStore<Preferences>,
    private val files: WorkspaceFiles,
    private val busy: suspend () -> Boolean,
    private val enqueue: suspend () -> Unit,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val mutex = Mutex()
    private val lastSuccess = longPreferencesKey("uploads.last_success")
    private val interval = Duration.ofDays(30).toMillis()

    suspend fun request() {
        if (due(clock.millis())) enqueue()
    }

    suspend fun clean(): Boolean = mutex.withLock {
        val now = clock.millis()
        if (!due(now)) return@withLock true
        if (busy() || !files.cleanUploads(Instant.ofEpochMilli(now)) { !busy() }) return@withLock false
        preferences.edit { it[lastSuccess] = now }
        true
    }

    private suspend fun due(now: Long): Boolean =
        preferences.data.first()[lastSuccess]?.let { now - it >= interval } ?: true
}

class UploadCleanupWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        if ((applicationContext as MochiApplication).uploadMaintenance.clean()) Result.success() else Result.retry()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        android.util.Log.w("MochiFiles", "Upload cleanup could not complete; it will be retried")
        Result.retry()
    }
}

suspend fun scheduleUploadCleanup(context: Context) {
    WorkManager.getInstance(context).enqueueUniqueWork(
        "workspace-upload-cleanup", ExistingWorkPolicy.KEEP,
        OneTimeWorkRequestBuilder<UploadCleanupWorker>()
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build(),
    ).await()
}
