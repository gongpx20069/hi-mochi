package com.example.mochi_pet.platform.execution

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.mochi_pet.core.tasks.ExecutionLease
import com.example.mochi_pet.core.tasks.ExecutionLeaseHost
import com.example.mochi_pet.core.tasks.ExecutionSessions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class AndroidExecutionHost(context: Context) : ExecutionLeaseHost {
    private val app = context.applicationContext
    val sessions = ExecutionSessions()
    private val mutableCompanion = MutableStateFlow(true)
    val companion = mutableCompanion.asStateFlow()

    override fun setCompanionMode(companion: Boolean) {
        mutableCompanion.value = companion
    }

    override suspend fun acquire(owner: Job): ExecutionLease = withContext(Dispatchers.Main.immediate) {
        val (lease, ready) = sessions.begin(owner)
        try {
            ContextCompat.startForegroundService(
                app,
                Intent(app, MochiForegroundService::class.java)
                    .setAction(MochiForegroundService.ACTION_EXECUTION_START),
            )
            withTimeout(5_000) { ready.await() }
            lease
        } catch (error: TimeoutCancellationException) {
            lease.fail()
            throw IllegalStateException("The foreground execution service did not start in time", error)
        } catch (error: Exception) {
            lease.fail()
            lease.close()
            throw error
        }
    }
}
