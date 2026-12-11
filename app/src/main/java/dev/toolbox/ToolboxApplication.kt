package dev.toolbox

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import dev.toolbox.core.jobs.JobRepository
import javax.inject.Inject

@HiltAndroidApp
class ToolboxApplication : Application() {
    @Inject lateinit var jobs: JobRepository

    override fun onCreate() {
        super.onCreate()
        jobs.initialize()
    }
}
