package dev.toolbox.core.jobs

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.ConvertOperation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@AndroidEntryPoint
class JobService : Service() {
    @Inject lateinit var jobs: JobRepository
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pending = mutableSetOf<String>()
    private var promoted = false
    private var latestStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        val id = intent?.getStringExtra(JOB_ID)
        if (id == null) {
            finishIfIdle()
            return START_NOT_STICKY
        }
        if (intent.action == CANCEL) {
            scope.launch {
                try { jobs.cancel(id) } finally { finishIfIdle() }
            }
            return START_NOT_STICKY
        }
        if (!pending.add(id)) return START_NOT_STICKY
        if (!promoted) {
            try {
                val preparing = notification(id, null, 0)
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIFICATION_ID, preparing, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                } else {
                    startForeground(NOTIFICATION_ID, preparing)
                }
                promoted = true
            } catch (failure: RuntimeException) {
                scope.launch {
                    try { jobs.fail(id, "Android blocked foreground processing. Reopen Toolbox and retry.") }
                    finally { pending.remove(id); finishIfIdle() }
                }
                return START_NOT_STICKY
            }
        }
        scope.launch {
            try {
                jobs.execute(id) { record, progress ->
                    withContext(Dispatchers.Main.immediate) {
                        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
                        if (Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            throw IllegalStateException("Processing stopped because notification permission was revoked.")
                        }
                        check(manager.areNotificationsEnabled() &&
                            (manager.getNotificationChannel(CHANNEL_ID)?.importance ?: 0) > NotificationManager.IMPORTANCE_NONE
                        ) { "Processing stopped because its notification was disabled." }
                        manager.notify(NOTIFICATION_ID, notification(id, record.kind, progress))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                jobs.fail(id, "The job could not be completed. Check local storage and retry.")
            } finally {
                pending.remove(id)
                finishIfIdle()
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(id: String, kind: String?, percent: Int): Notification {
        val cancel = Intent(this, JobService::class.java)
            .setAction(CANCEL)
            .setData(Uri.fromParts("toolbox-job", id, null))
            .putExtra(JOB_ID, id)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val title = when (kind) {
            dev.toolbox.core.processing.APK_ANALYZE -> R.string.job_apk_analyze
            dev.toolbox.core.processing.APK_EXTRACT -> R.string.job_apk_extract
            "pdf" -> R.string.job_merge
            "image" -> R.string.job_compress
            else -> R.string.job_preparing
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_processing)
            .setContentTitle(kind?.let(PdfOperation::fromKind)?.title ?: kind?.let(ImageOperation::fromKind)?.title
                ?: kind?.let(TextOperation::fromKind)?.title ?: kind?.let(VideoOperation::fromKind)?.title
                ?: kind?.let(ConvertOperation::fromKind)?.title ?: getString(title))
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setProgress(100, percent, kind == null)
            .addAction(0, getString(R.string.job_cancel), PendingIntent.getService(this, 0, cancel, flags))
        if (kind != null) builder.setContentText(getString(R.string.job_progress, percent))
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            builder.setContentIntent(PendingIntent.getActivity(this, 0, launch, flags))
        }
        return builder.build()
    }

    private fun finishIfIdle() {
        if (pending.isEmpty() && stopSelfResult(latestStart)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            promoted = false
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "toolbox_processing"
        internal const val JOB_ID = "job_id"
        private const val NOTIFICATION_ID = 301
        private const val CANCEL = "dev.toolbox.action.CANCEL_JOB"

        internal fun createChannel(context: Context) {
            requireNotNull(context.getSystemService(NotificationManager::class.java)).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.job_channel), NotificationManager.IMPORTANCE_LOW),
            )
        }
    }
}
