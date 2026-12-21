package com.example.mochi_pet.platform.browser

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.workDataOf
import androidx.work.NetworkType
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
import kotlinx.coroutines.withTimeoutOrNull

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

internal suspend fun Context.scheduleReplyChecks(dueAt: Long?) {
    val manager = WorkManager.getInstance(this)
    if (dueAt == null) {
        manager.cancelAllWorkByTag(WORK).await()
        return
    }
    // A due-time key lets a running check enqueue its successor without replacing itself.
    val work = OneTimeWorkRequestBuilder<ReplyWatchWorker>()
        .addTag(WORK)
        .setInitialDelay((dueAt - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .build()
    manager.enqueueUniqueWork("$WORK:$dueAt", ExistingWorkPolicy.KEEP, work).await()
}

internal suspend fun Context.reconcileReplyChecks(manager: FollowUps) {
    manager.reconcile()
    WorkManager.getInstance(this).cancelUniqueWork(WORK).await()
}

internal suspend fun FollowUps.runForegroundChecks() {
    while (true) {
        val success = runReplyCheck {
            val current = watches.first { it.isNotEmpty() }
            val wait = current.minOf { it.dueAt } - System.currentTimeMillis()
            if (withTimeoutOrNull(wait) { watches.first { it != current } } == null) {
                refresh()
                if (watches.first() == current) delay(60_000)
            }
        }
        if (!success) delay(60_000)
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
        var stillDue = false
        val success = runReplyCheck {
            manager.refresh()
            val next = manager.watches.first().minOfOrNull { it.dueAt }
            stillDue = next != null && next <= System.currentTimeMillis()
            if (next != null && !stillDue) applicationContext.scheduleReplyChecks(next)
        }
        return if (success && !stillDue) Result.success() else Result.retry()
    }
}
