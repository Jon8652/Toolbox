package dev.toolbox.ui

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal fun JobRecord.hasReadableReport(): Boolean =
    status == "succeeded" && (kind == APK_ANALYZE || ImageOperation.fromKind(kind)?.mime == "text/plain")

@Composable
internal fun HistoryPage(
    jobs: List<JobRecord>,
    resolveName: suspend (Uri) -> String?,
    readReport: suspend (JobRecord) -> String,
    cancel: (String) -> Unit,
    openTool: (String) -> Unit,
    openTools: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<Pair<String, String>?>(null) }
    Page {
        item { Heading("History", "Progress and results from jobs on this device.") }
        if (jobs.isEmpty()) {
            item {
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Mark(Symbol.HISTORY)
                        Text("No jobs yet", style = MaterialTheme.typography.titleLarge)
                        Supporting("Choose a tool and save an output file to start your first job.")
                        Button(onClick = openTools) { Text("Browse tools") }
                    }
                }
            }
        }
        items(jobs, key = { it.id }) { job ->
            val active = job.status == "running" || job.status == "queued"
            val uri = remember(job.output) { Uri.parse(job.output) }
            val destination by produceState<String?>(null, uri) { value = resolveName(uri) }
            val time = remember(job.createdAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(job.createdAt)) }
            val status = when (job.status) {
                "succeeded" -> "Completed"
                "running" -> "Processing · ${job.progress}%"
                "queued" -> "Queued"
                "failed" -> "Failed"
                "cancelled" -> "Cancelled"
                else -> job.status
            }
            val tool = ToolCatalog.availableByKind[job.originTool] ?: ToolCatalog.availableByKind[job.kind]
            val openCard = if (tool?.kind != null) Modifier.clickable(onClickLabel = "Open ${tool.title}") {
                openTool(requireNotNull(tool.kind))
            } else Modifier
            Surface(modifier = openCard, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val imageTool = ImageOperation.fromKind(job.kind)
                        Mark(if (job.kind == "image" || imageTool != null) Symbol.PICTURE else Symbol.PAPERS)
                        val title = when (job.kind) {
                            "pdf" -> "PDF merge"
                            "image" -> "Image compression"
                            "audio_record" -> "Record audio"
                            APK_ANALYZE -> "APK analyzer"
                            APK_EXTRACT -> "APK extractor"
                            "video_camera_record" -> "Record camera video"
                            "video_screen_record" -> "Record the screen"
                            else -> PdfOperation.fromKind(job.kind)?.title ?: imageTool?.title
                                ?: TextOperation.fromKind(job.kind)?.title ?: VideoOperation.fromKind(job.kind)?.title
                                ?: ConvertOperation.fromKind(job.kind)?.title ?: "File processing"
                        }
                        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (tool != null) Mark(Symbol.RIGHT, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (tool != null && tool.kind != job.kind) Supporting(tool.title)
                    Supporting(time)
                    Text(status, color = if (job.status == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    if (job.status == "running") LinearProgressIndicator(progress = { job.progress.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
                    Supporting(destination?.let { "Destination · $it" } ?: unavailableDestination(uri))
                    job.error?.let { Supporting(it, MaterialTheme.colorScheme.error) }
                    if (active) TextButton(onClick = {
                        if (job.kind == "audio_record") dev.toolbox.capture.RecordingService.stop(context, job.id, false)
                        else cancel(job.id)
                    }) { Text("Cancel job") }
                    if (job.hasReadableReport()) {
                        TextButton(enabled = !reading, onClick = {
                            reading = true
                            scope.launch {
                                try {
                                    val title = ImageOperation.fromKind(job.kind)?.title ?: "APK report"
                                    val text = try {
                                        readReport(job).ifEmpty { "The report is empty." }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        "The saved report is unavailable. Check the file and its access permission."
                                    }
                                    report = title to text
                                } finally {
                                    reading = false
                                }
                            }
                        }) { Text("Read report") }
                    }
                }
            }
        }
    }
    report?.let { (title, text) ->
        AlertDialog(onDismissRequest = { report = null }, title = { Text(title) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { SelectionContainer { Text(text) } } },
            confirmButton = { TextButton({ report = null }) { Text("Close") } })
    }
}

private fun unavailableDestination(uri: Uri): String =
    if (uri.authority == "com.android.providers.downloads.documents") "Destination · File in Downloads"
    else "Destination · Selected local file"
