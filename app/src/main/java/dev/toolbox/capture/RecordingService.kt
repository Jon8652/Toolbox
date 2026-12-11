package dev.toolbox.capture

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
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.toolbox.MainActivity
import dev.toolbox.R
import dev.toolbox.core.jobs.JobDao
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.jobs.LocalDocuments
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal enum class CapturePhase { STARTING, RECORDING, SAVING, FINISHED, CANCELLED, FAILED }

internal data class CaptureStatus(
    val id: String,
    val kind: String,
    val destination: Uri,
    val phase: CapturePhase,
    val started: Long = SystemClock.elapsedRealtime(),
    val progress: Int = 0,
    val message: String? = null,
) {
    val active: Boolean get() = phase == CapturePhase.STARTING || phase == CapturePhase.RECORDING || phase == CapturePhase.SAVING
}

@AndroidEntryPoint
class RecordingService : Service() {
    @Inject lateinit var documents: LocalDocuments
    @Inject lateinit var jobs: JobDao
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var encoder: CaptureEncoder? = null
    private var publishing: Job? = null
    private var session: CaptureStatus? = null
    private var completing = false
    private var latestStart = 0
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel(this)
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStart = startId
        val id = intent?.getStringExtra(ID)
        if (intent == null || id == null) {
            if (session == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val existing = session
        if (intent.action == SAVE || intent.action == DISCARD) {
            if (existing?.id == id && !completing) {
                if (intent.action == DISCARD) {
                    val job = publishing
                    if (job == null) finish(CapturePhase.CANCELLED) else job.cancel()
                } else if (existing.phase == CapturePhase.RECORDING) save()
            }
            if (existing == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (session != null) return START_NOT_STICKY
        val destination = intent.data
        val kind = intent.action
        if (destination == null || kind !in setOf(CAMERA_CAPTURE, SCREEN_CAPTURE, AUDIO_CAPTURE)) {
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val status = CaptureStatus(id, requireNotNull(kind), destination, CapturePhase.STARTING)
        update(status)
        try {
            promote(status)
            check(notificationsEnabled(this)) { "Enable recording notifications in Android settings." }
            documents.requireLocal(destination)
            val file = captureFile(this, id, status.kind)
            if (kind != CAMERA_CAPTURE) {
                if (kind == AUDIO_CAPTURE) {
                    val mic = MicrophoneRecorder(this, ::save) { finish(CapturePhase.FAILED, "The audio recorder stopped unexpectedly.") }
                    encoder = mic
                    mic.start(file)
                } else {
                    val consent = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(CONSENT, Intent::class.java)
                        else intent.getParcelableExtra<Intent>(CONSENT)
                    val screen = ScreenRecorder(this, ::save) { finish(CapturePhase.FAILED, "The screen encoder stopped unexpectedly.") }
                    encoder = screen
                    screen.start(requireNotNull(consent) { "Request screen capture consent again." }, file)
                }
                update(status.copy(phase = CapturePhase.RECORDING))
                notifyStatus()
                scope.launch {
                    while (session?.phase == CapturePhase.RECORDING && !completing) {
                        delay(1_000)
                        if (session?.phase == CapturePhase.RECORDING && !notificationsEnabled(this@RecordingService)) {
                            finish(CapturePhase.FAILED, "Android disabled the recording notification.")
                        }
                    }
                }
            } else save()
        } catch (error: Exception) {
            finish(CapturePhase.FAILED, error.localizedMessage ?: "Could not start the recording.")
        }
        return START_NOT_STICKY
    }

    private fun update(status: CaptureStatus) {
        session = status
        mutable.value = status
    }

    private fun save() {
        val current = session ?: return
        if (completing || current.phase == CapturePhase.SAVING) return
        val next = current.copy(phase = CapturePhase.SAVING)
        update(next)
        // MediaRecorder can already have finalized a file at the time/size limit.
        // Validate the finished container before publishing it, including in that case.
        runCatching { encoder?.close(true) }
        encoder = null
        try {
            promote(next)
        } catch (error: Exception) {
            finish(CapturePhase.FAILED, error.localizedMessage ?: "Could not start the export.")
            return
        }
        publishing = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val file = captureFile(this@RecordingService, current.id, current.kind)
                    validateRecording(file, current.kind)
                    documents.publish(file, current.destination) { percent ->
                        withContext(Dispatchers.Main.immediate) {
                            check(notificationsEnabled(this@RecordingService)) { "Android disabled the recording notification." }
                            update(next.copy(progress = percent))
                            notifyStatus()
                        }
                    }
                }
                finish(CapturePhase.FINISHED)
            } catch (cancelled: CancellationException) {
                finish(CapturePhase.CANCELLED)
                throw cancelled
            } catch (failure: Exception) {
                finish(CapturePhase.FAILED, failure.localizedMessage ?: "The recording could not be saved.")
            }
        }
    }

    private fun finish(phase: CapturePhase, reason: String? = null) {
        val current = session ?: return
        if (completing) return
        completing = true
        runCatching { encoder?.close(false) }
        encoder = null
        val terminal = current.copy(phase = phase, message = reason)
        // A service destruction during export still needs to clean its staging file
        // and report the terminal state after the cancellable publisher rolls back.
        scope.launch(NonCancellable) {
            withContext(NonCancellable + Dispatchers.IO) {
                runCatching { captureFile(this@RecordingService, current.id, current.kind).delete() }
                val status = when (phase) {
                    CapturePhase.FINISHED -> "succeeded"
                    CapturePhase.CANCELLED -> "cancelled"
                    else -> "failed"
                }
                runCatching {
                    if (current.kind == AUDIO_CAPTURE) {
                        when (phase) {
                            CapturePhase.FINISHED -> jobs.succeed(current.id)
                            CapturePhase.CANCELLED -> jobs.cancel(current.id)
                            else -> jobs.fail(current.id, reason?.take(320) ?: "Recording failed.")
                        }
                    } else {
                        jobs.insert(JobRecord(current.id, current.kind, "[]", current.destination.toString(), 100,
                            "capture", status = status, progress = if (phase == CapturePhase.FINISHED) 100 else current.progress,
                            error = reason?.take(320)))
                    }
                }
            }
            mutable.value = terminal
            session = null
            publishing = null
            completing = false
            if (!destroyed) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelfResult(latestStart)
            }
        }
    }

    private fun promote(status: CaptureStatus) {
        val notice = notification(status)
        if (Build.VERSION.SDK_INT >= 29) {
            val type = when {
                status.phase == CapturePhase.SAVING || status.kind == CAMERA_CAPTURE -> ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                status.kind == SCREEN_CAPTURE -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                Build.VERSION.SDK_INT >= 30 -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                else -> ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE
            }
            startForeground(NOTIFICATION, notice, type)
        } else startForeground(NOTIFICATION, notice)
    }

    private fun notifyStatus() {
        val status = session ?: return
        requireNotNull(getSystemService(NotificationManager::class.java)).notify(NOTIFICATION, notification(status))
    }

    private fun notification(status: CaptureStatus): Notification {
        val recording = status.phase == CapturePhase.RECORDING
        val title = when (status.phase) {
            CapturePhase.SAVING -> "Saving recording"
            CapturePhase.RECORDING -> if (status.kind == AUDIO_CAPTURE) "Recording microphone" else "Recording screen"
            else -> "Preparing recording"
        }
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun action(name: String) = PendingIntent.getService(this, status.id.hashCode(),
            Intent(this, RecordingService::class.java).setAction(name).putExtra(ID, status.id), immutable)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_toolbox)
            .setContentTitle(title)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), immutable))
            .apply {
                if (recording) {
                    setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - status.started))
                    setUsesChronometer(true)
                    addAction(0, "Stop and save", action(SAVE))
                } else setProgress(100, status.progress, status.phase == CapturePhase.STARTING)
                addAction(0, "Discard", action(DISCARD))
            }.build()
    }

    override fun onDestroy() {
        destroyed = true
        if (publishing == null) finish(CapturePhase.FAILED, "Android interrupted the recording.")
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = "id"
        private const val CONSENT = "consent"
        private const val SAVE = "capture.save"
        private const val DISCARD = "capture.discard"
        private const val CHANNEL = "local-recording"
        private const val NOTIFICATION = 4602
        private val mutable = MutableStateFlow<CaptureStatus?>(null)
        internal val state = mutable.asStateFlow()

        internal fun createChannel(context: Context) {
            requireNotNull(context.getSystemService(NotificationManager::class.java)).createNotificationChannel(
                NotificationChannel(CHANNEL, "Recording", NotificationManager.IMPORTANCE_LOW),
            )
        }

        internal fun notificationsEnabled(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            val channel = manager.getNotificationChannel(CHANNEL)
            return manager.areNotificationsEnabled() && (channel == null || channel.importance > NotificationManager.IMPORTANCE_NONE)
        }

        internal fun start(context: Context, kind: String, id: String, destination: Uri, consent: Intent? = null) {
            check(mutable.value?.active != true) { "Finish the current recording first." }
            if (kind == AUDIO_CAPTURE) {
                check(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    "Microphone permission is required to record audio."
                }
            }
            val intent = Intent(context, RecordingService::class.java).setAction(kind).setData(destination).putExtra(ID, id)
            if (consent != null) intent.putExtra(CONSENT, consent)
            val starting = CaptureStatus(id, kind, destination, CapturePhase.STARTING)
            mutable.value = starting
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (failure: Exception) {
                mutable.value = starting.copy(phase = CapturePhase.FAILED, message = failure.localizedMessage)
                throw failure
            }
        }

        internal fun stop(context: Context, id: String, save: Boolean) {
            context.startService(Intent(context, RecordingService::class.java).setAction(if (save) SAVE else DISCARD).putExtra(ID, id))
        }
    }
}
