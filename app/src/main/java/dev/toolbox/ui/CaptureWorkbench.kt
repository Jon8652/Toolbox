package dev.toolbox.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.capture.AUDIO_CAPTURE
import dev.toolbox.capture.CAMERA_CAPTURE
import dev.toolbox.capture.CAMERA_FLAGS
import dev.toolbox.capture.CapturePhase
import dev.toolbox.capture.RecordingService
import dev.toolbox.capture.SCREEN_CAPTURE
import dev.toolbox.capture.cameraComponent
import dev.toolbox.capture.cameraRequest
import dev.toolbox.capture.cameraUri
import dev.toolbox.capture.captureFile
import dev.toolbox.capture.newCapture
import dev.toolbox.core.jobs.JobDao
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.jobs.JobSession
import dev.toolbox.core.jobs.LocalDocuments
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class CaptureDestination(private val mime: String) : ActivityResultContract<String, DocumentSelection?>() {
    override fun createIntent(context: Context, input: String) =
        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, input)
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            addFlags(CAMERA_FLAGS or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): DocumentSelection? {
        val uri = intent?.data ?: return null
        return if (resultCode == Activity.RESULT_OK) DocumentSelection(listOf(uri), intent.flags) else null
    }
}

@HiltViewModel
internal class CaptureModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val documents: LocalDocuments,
    private val jobs: JobDao,
    private val saved: SavedStateHandle,
) : ViewModel() {
    val destination = saved.getStateFlow<String?>("destination", null)
    val recordingId = saved.getStateFlow<String?>("recordingId", null)
    val filename = saved.getStateFlow("name", "")
    private val message = MutableStateFlow<String?>(null)
    val feedback = message.asStateFlow()
    private var startingMicrophone = false

    fun report(text: String?) { message.value = text }

    fun useDestination(selection: DocumentSelection) {
        val uri = selection.uris.single()
        saved["destination"] = null
        report("Checking destination…")
        viewModelScope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    require(selection.flags and CAMERA_FLAGS == CAMERA_FLAGS) { "The destination must allow reading and writing." }
                    documents.persist(uri, selection.flags)
                    val size = context.contentResolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
                        android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { it.channel.size() }
                    }
                    require(size == 0L) { "Choose a new, empty output file." }
                    context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "Selected document"
                }
                saved["destination"] = uri.toString()
                saved["name"] = name
                saved["recordingId"] = null
                report(null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { report(e.localizedMessage ?: "Could not open the output document.") }
        }
    }

    fun requestCamera(launch: (Intent) -> Unit) {
        if (destination.value == null) return
        var staged: String? = null
        try {
            val id = newCapture(context)
            staged = id
            saved["recordingId"] = id
            launch(cameraRequest(context, id))
        } catch (error: Exception) {
            staged?.let { captureFile(context, it).delete() }
            report(error.localizedMessage ?: "The system camera could not open.")
        }
    }

    fun cameraResult(ok: Boolean) {
        val id = recordingId.value ?: return
        context.revokeUriPermission(cameraUri(context, id), CAMERA_FLAGS)
        if (ok) submit(CAMERA_CAPTURE, id, null)
        else {
            captureFile(context, id).delete()
            report("Camera recording cancelled.")
        }
    }

    fun projectionResult(consent: Intent?) {
        if (consent == null) {
            report("Screen capture consent was declined.")
            return
        }
        try {
            val id = newCapture(context)
            saved["recordingId"] = id
            submit(SCREEN_CAPTURE, id, consent)
        } catch (e: Exception) { report(e.localizedMessage ?: "Could not prepare the recording.") }
    }

    fun microphoneResult(granted: Boolean) {
        if (!granted) {
            report("Microphone permission was declined. You can enable it in Android settings.")
            return
        }
        val output = destination.value ?: return
        if (startingMicrophone) return
        startingMicrophone = true
        val id = UUID.randomUUID().toString()
        viewModelScope.launch {
            try {
                // Register ownership before capture so process death can recover the job and its scratch file.
                jobs.insert(JobRecord(id, AUDIO_CAPTURE, "[]", output, 100, JobSession.id, status = "running"))
                saved["recordingId"] = id
                RecordingService.start(context, AUDIO_CAPTURE, id, Uri.parse(output))
                report(null)
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { jobs.cancel(id) }
                throw cancelled
            } catch (error: Exception) {
                val reason = error.localizedMessage ?: "Could not start audio recording."
                runCatching { jobs.fail(id, reason.take(320)) }
                report(reason)
            } finally { startingMicrophone = false }
        }
    }

    private fun submit(kind: String, id: String, consent: Intent?) {
        try {
            val destinationUri = Uri.parse(requireNotNull(destination.value) { "Choose an output document." })
            RecordingService.start(context, kind, id, destinationUri, consent)
            report(null)
        } catch (error: Exception) {
            captureFile(context, id).delete()
            report(error.localizedMessage ?: "Could not start the capture service.")
        }
    }
}

@Composable
internal fun CaptureWorkbench(kind: String, back: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    val model: CaptureModel = viewModel(viewModelStoreOwner = activity, key = kind)
    val dest by model.destination.collectAsStateWithLifecycle()
    val filename by model.filename.collectAsStateWithLifecycle()
    val feedback by model.feedback.collectAsStateWithLifecycle()
    val id by model.recordingId.collectAsStateWithLifecycle()
    val current by RecordingService.state.collectAsStateWithLifecycle()
    val status = current?.takeIf { it.kind == kind && (it.id == id || it.active) }
    val camera = kind == CAMERA_CAPTURE
    val audio = kind == AUDIO_CAPTURE
    val ready = remember(kind) {
        when (kind) {
            AUDIO_CAPTURE -> context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
            CAMERA_CAPTURE -> cameraComponent(context) != null
            else -> kind == SCREEN_CAPTURE
        }
    }
    val picker = rememberLauncherForActivityResult(remember(audio) { CaptureDestination(if (audio) "audio/mp4" else "video/mp4") }) {
        it?.let(model::useDestination)
    }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.cameraResult(it.resultCode == Activity.RESULT_OK)
    }
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.projectionResult(it.data.takeIf { _ -> it.resultCode == Activity.RESULT_OK })
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), model::microphoneResult)
    val start = {
        model.report(null)
        try {
            if (!RecordingService.notificationsEnabled(context)) model.report("Enable recording notifications in Android settings.")
            else if (camera) model.requestCamera { cameraLauncher.launch(it) }
            else if (audio) {
                if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) model.microphoneResult(true)
                else microphone.launch(Manifest.permission.RECORD_AUDIO)
            }
            else screen.launch(requireNotNull(context.getSystemService(MediaProjectionManager::class.java)).createScreenCaptureIntent())
        } catch (error: Exception) { model.report(error.localizedMessage ?: "The recording control is unavailable.") }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) start() else model.report("Enable notifications to show recording controls.")
    }
    Page {
        item {
            when (kind) {
                AUDIO_CAPTURE -> Heading("Record audio", "Record microphone audio as a mono AAC file (.m4a).", back)
                CAMERA_CAPTURE -> Heading("Record camera video", "Capture a local MP4 with the device’s system camera. Audio and quality follow the camera settings.", back)
                else -> Heading("Record the screen", "Record a silent MP4 of the screen or app you select in Android’s sharing dialog.", back)
            }
        }
        item { Supporting(if (!ready && audio) "This device has no microphone."
            else if (!ready) "A system video camera app is unavailable on this device."
            else "Record up to five minutes and under 4 GiB. Choose a new output document before starting.") }
        item {
            OutlinedButton({
                try { picker.launch(when (kind) {
                    AUDIO_CAPTURE -> "audio-recording.m4a"
                    CAMERA_CAPTURE -> "camera-recording.mp4"
                    else -> "screen-recording.mp4"
                }) }
                catch (e: Exception) { model.report("The Android document picker is unavailable.") }
            }, enabled = current?.active != true && ready) { Text(if (audio) "Choose output M4A…" else "Choose output MP4…") }
            if (dest != null) Supporting("Destination · $filename")
        }
        item {
            val finishedHere = status?.phase == CapturePhase.FINISHED
            Button({
                if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else start()
            }, enabled = ready && dest != null && !finishedHere && current?.active != true) {
                Text(when (kind) {
                    AUDIO_CAPTURE -> "Start audio recording"
                    CAMERA_CAPTURE -> "Open system camera"
                    else -> "Start screen recording"
                })
            }
        }
        status?.let { capture ->
            item {
                when (capture.phase) {
                    CapturePhase.RECORDING -> {
                        val seconds by produceState(0L, capture.started) {
                            while (true) { value = (SystemClock.elapsedRealtime() - capture.started) / 1000; delay(500) }
                        }
                        Text("Recording · ${seconds / 60}m ${seconds % 60}s")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ RecordingService.stop(context, capture.id, true) }) { Text("Stop and save") }
                            OutlinedButton({ RecordingService.stop(context, capture.id, false) }) { Text("Discard") }
                        }
                    }
                    CapturePhase.SAVING -> {
                        Text("Saving · ${capture.progress}%")
                        LinearProgressIndicator(progress = { capture.progress / 100f })
                        OutlinedButton({ RecordingService.stop(context, capture.id, false) }) { Text("Cancel export") }
                    }
                    CapturePhase.STARTING -> Text("Preparing recording…")
                    CapturePhase.FINISHED -> Text("Recording saved.")
                    CapturePhase.CANCELLED -> Text("Recording discarded.")
                    CapturePhase.FAILED -> Text(capture.message ?: "Recording failed.")
                }
            }
        }
        feedback?.let { item { Supporting(it) } }
    }
}
