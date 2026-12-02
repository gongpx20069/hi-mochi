package com.example.mochi_pet.platform.diagnostics

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.mochi_pet.MochiApplication
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class TelemetryMaintenance(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = try {
        (applicationContext as MochiApplication).modelTelemetry.maintain()
        Result.success()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        android.util.Log.w("MochiTelemetry", "Local telemetry maintenance could not complete")
        Result.retry()
    }
}

fun scheduleTelemetryMaintenance(context: Context) {
    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        "provider-telemetry-retention", ExistingPeriodicWorkPolicy.KEEP,
        PeriodicWorkRequestBuilder<TelemetryMaintenance>(1, TimeUnit.DAYS).build(),
    )
}
