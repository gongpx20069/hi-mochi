package com.example.mochi_pet.platform.browser

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import com.example.mochi_pet.MochiApplication
import com.example.mochi_pet.platform.channels.ConversationRuntime
import com.example.mochi_pet.platform.followup.FollowUps
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private const val WORK = "browser-reply-follow-ups"

internal suspend fun Context.scheduleReplyContinuation(id: String) {
    val request = OneTimeWorkRequestBuilder<ReplyContinuationWorker>()
        .setInputData(workDataOf("task" to id))
        .build()
    WorkManager.getInstance(this).enqueueUniqueWork("reply:$id", ExistingWorkPolicy.KEEP, request).await()
}

// Keep the process eligible for background execution without starting a foreground service.
class ReplyContinuationWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as MochiApplication
        val id = inputData.getString("task") ?: return Result.failure()
        app.conversationRuntime.resumeReplyEvent(id)
        app.conversationTasks.observeSummary(id).first { it?.status !in ConversationRuntime.unfinished }
        return Result.success()
    }
}

internal suspend fun Context.scheduleReplyChecks(enabled: Boolean) {
    val manager = WorkManager.getInstance(this)
    if (!enabled) {
        manager.cancelUniqueWork(WORK).await()
        return
    }
    val work = PeriodicWorkRequestBuilder<ReplyWatchWorker>(15, TimeUnit.MINUTES)
        .setInitialDelay(2, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, work).await()
}

internal suspend fun FollowUps.runForegroundChecks() {
    while (true) {
        runReplyCheck {
            watches.first { it.isNotEmpty() }
            refresh()
        }
        delay(120_000)
    }
}

internal suspend fun runReplyCheck(block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    android.util.Log.e("MochiFollowUp", "Reply check failed: ${error.javaClass.simpleName}")
    false
}

class ReplyWatchWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val manager = (applicationContext as MochiApplication).followUps
        return if (runReplyCheck { manager.refresh() }) Result.success() else Result.retry()
    }
}
