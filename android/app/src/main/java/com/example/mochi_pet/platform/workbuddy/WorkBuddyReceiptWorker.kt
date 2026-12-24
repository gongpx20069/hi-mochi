package com.example.mochi_pet.platform.workbuddy

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.core.extensions.ExtensionToolScope
import java.util.concurrent.TimeUnit

class WorkBuddyReceiptWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val updates = (applicationContext as MochiApplication).workBuddyUpdates
        return if (updates.refresh(ExtensionToolScope.SCHEDULED) && runAttemptCount < 24) Result.retry()
        else Result.success()
    }

    companion object {
        private const val NAME = "workbuddy-receipt"

        fun schedule(context: Context, enabled: Boolean) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(NAME)
                return
            }
            val request = OneTimeWorkRequestBuilder<WorkBuddyReceiptWorker>()
                .setInitialDelay(15, TimeUnit.MINUTES)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            manager.enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
