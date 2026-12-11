package dev.toolbox.core.jobs

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.IOException

@EntryPoint
@InstallIn(SingletonComponent::class)
interface MaintenanceDependencies {
    fun jobs(): JobRepository
}

class ScratchCleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        EntryPointAccessors.fromApplication(applicationContext, MaintenanceDependencies::class.java)
            .jobs().maintain()
        Result.success()
    } catch (_: IOException) {
        Result.retry()
    }
}
