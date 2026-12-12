package dev.toolbox.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.toolbox.core.jobs.JobService
import dev.toolbox.core.media.nativeMediaUnavailableReason
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions

internal class ConversionPicker(
    private val action: String,
    private val types: List<String> = emptyList(),
    private val multiple: Boolean = false,
) : ActivityResultContract<String, DocumentSelection?>() {
    override fun createIntent(context: Context, input: String) = Intent(action).apply {
        putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (action != Intent.ACTION_OPEN_DOCUMENT) addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (action != Intent.ACTION_OPEN_DOCUMENT_TREE) {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = types.singleOrNull() ?: "*/*"
            if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
        }
        if (action == Intent.ACTION_CREATE_DOCUMENT) putExtra(Intent.EXTRA_TITLE, input)
        if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
    }

    override fun parseResult(resultCode: Int, intent: Intent?): DocumentSelection? =
        if (resultCode == Activity.RESULT_OK) DocumentPicker(false).parseResult(resultCode, intent) else null
}

private fun allowedConversion(op: ConvertOperation): Boolean =
    !op.needsNativeMedia || nativeMediaUnavailableReason() == null

private fun sourceTypes(options: ConvertOptions): List<String> {
    if (options.operation != ConvertOperation.STRUCTURED) return options.operation.inputMimes
    val types = when (options.from) {
        "csv" -> listOf("text/csv", "application/csv", "text/comma-separated-values")
        "json" -> listOf("application/json", "text/json")
        "xml" -> listOf("application/xml", "text/xml")
        else -> listOf("application/yaml", "application/x-yaml", "text/yaml", "text/x-yaml")
    }
    return types + listOf("text/plain", "application/octet-stream")
}

@Composable
internal fun ConvertWorkbench(kind: String, sharedBatch: SharedMediaBatch? = null, back: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    val model: ConvertModel = viewModel(viewModelStoreOwner = activity, key = sharedBatch?.editorKey ?: kind)
    LaunchedEffect(kind) { model.open(sharedBatch?.fileOptions?.kind ?: kind) }
    val state by model.state.collectAsStateWithLifecycle()
    val options = state.options ?: return
    val operation = options.operation
    val batch = sharedBatch != null || kind in setOf("convert_batch", "audio_batch", "audio_batch_tags")
    val compressVideo = sharedBatch == SharedMediaBatch.COMPRESS_VIDEOS
    var videoBitrate by rememberSaveable { mutableStateOf<Int?>(null) }
    val manager = kind == "convert_presets"
    val limit = if (batch) CONVERT_BATCH_LIMIT else operation.maxInputs
    val permitted = remember(kind,operation) {
        if (kind == "convert_batch" || manager) ConvertOperation.entries.filter {
            allowedConversion(it) && it.kind.startsWith("convert_")
        } else listOf(operation)
    }
    val presets by model.presets.collectAsStateWithLifecycle(initialValue = emptyList())
    val folder by model.folder.collectAsStateWithLifecycle(initialValue = null)
    val history by model.history.collectAsStateWithLifecycle(initialValue = emptyList())
    val records = history.filter { it.id in state.submitted }
    val enabled = !state.busy
    val input = rememberLauncherForActivityResult(remember(operation,options.from,limit) {
        ConversionPicker(Intent.ACTION_OPEN_DOCUMENT, sourceTypes(options), limit > 1)
    }) { if (it != null) model.select(it, limit) }
    val output = rememberLauncherForActivityResult(remember(options.outputMime) {
        ConversionPicker(Intent.ACTION_CREATE_DOCUMENT, listOf(options.outputMime))
    }) { if (it != null) model.submit(it, null, false, kind) }
    val directory = rememberLauncherForActivityResult(remember { ConversionPicker(Intent.ACTION_OPEN_DOCUMENT_TREE) }) {
        if (it != null) model.chooseFolder(it)
    }
    var useFolder by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    fun picker(launch: () -> Unit) {
        try { launch() } catch (_: ActivityNotFoundException) { model.report("The system file picker is unavailable.") }
    }
    fun save(inFolder: Boolean) {
        if (inFolder) folder?.let { model.submit(null, Uri.parse(it), batch, kind, videoBitrate) }
        else picker { output.launch(options.outputName) }
    }
    fun canNotify(): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java) ?: return false
        return notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(JobService.CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && canNotify()) save(useFolder) else showSettings = true
    }
    fun start(inFolder: Boolean) {
        useFolder = inFolder
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else if (canNotify()) save(inFolder) else showSettings = true
    }
    val invalid = runCatching { options.validate() }.exceptionOrNull()?.message
    val ready = enabled && invalid == null && allowedConversion(operation) && state.files.size in operation.minInputs..limit
    var presetName by rememberSaveable { mutableStateOf("") }
    Page {
        item { Heading(sharedBatch?.title ?: when (kind) {
            "audio_batch" -> "Batch audio conversion"
            "audio_batch_tags" -> "Batch MP3 tags"
            "convert_batch" -> "Batch conversion queue"
            "convert_presets" -> "Conversion presets"
            else -> operation.title
        }, back = back) }
        if (permitted.size > 1) item {
            ConversionChoice("Conversion", operation, permitted, enabled, { it.title }) { model.change(ConvertOptions(it)) }
        }
        if (compressVideo) item {
            ConversionChoice("Video bitrate", videoBitrate, listOf(null, 256, 512, 1000, 2000, 4000), enabled,
                { it?.let { rate -> "$rate kb/s" } ?: "Automatic per clip" }) { videoBitrate = it }
            Supporting("Each clip is saved as an MP4.")
        } else item { ConversionSettings(options, enabled, model::change) }
        if (operation.privateDraft) item {
            AudioCompanionSettings(options, enabled, model::change, state.files.singleOrNull()?.uri)
        }
        if (invalid != null) item { Supporting(invalid, MaterialTheme.colorScheme.error) }
        item { SectionTitle("Source files") }
        if (operation == ConvertOperation.PDF_PORTFOLIO) item {
            Supporting("Choose up to 16 files in index order. The PDF includes the original files as attachments. Open it in a PDF reader that supports attachments to retrieve them.")
        }
        if (batch) item { Supporting("Choose up to $CONVERT_BATCH_LIMIT files. Each file becomes one job with its own output.") }
        itemsIndexed(state.files, key = { _, file -> file.uri.toString() }) { i, file ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(file.name, Modifier.weight(1f))
                if (state.files.size > 1) {
                    LabeledIconButton("Move ${file.name} up", Symbol.UP, enabled && i > 0) { model.move(i,-1) }
                    LabeledIconButton("Move ${file.name} down", Symbol.DOWN, enabled && i < state.files.lastIndex) { model.move(i,1) }
                }
                LabeledIconButton("Remove ${file.name}", Symbol.REMOVE, enabled) { model.remove(file.uri) }
            }
        }
        item {
            OutlinedButton({ picker { input.launch("") } }, enabled = enabled && (limit == 1 || state.files.size < limit)) {
                Text(when { state.files.isEmpty() -> "Choose files…"; limit == 1 -> "Replace file…"; else -> "Add files…" })
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionTitle("Output")
                if (!batch) Button({ start(false) }, enabled = ready) { Text("Save as…") }
                folder?.let { selected ->
                    Supporting("Folder · ${Uri.parse(selected).lastPathSegment?.substringAfterLast(':')?.ifEmpty { "Device storage" }}")
                }
                OutlinedButton({ picker { directory.launch("") } }, enabled = enabled) {
                    Text(if (folder == null) "Choose output folder…" else "Change output folder…")
                }
                if (folder != null) {
                    Button({ start(true) }, enabled = ready) {
                        Text(when { sharedBatch != null -> "Save files separately"; batch -> "Queue conversions"; else -> "Save in folder" })
                    }
                    TextButton(model::forgetFolder, enabled = enabled) { Text("Forget folder") }
                }
            }
        }
        if (records.isNotEmpty()) item {
            SectionTitle("Submitted jobs")
            for (job in records) {
                val uri = remember(job.output) { Uri.parse(job.output) }
                val fallback = uri.lastPathSegment.orEmpty().substringAfterLast('/').substringAfterLast(':').ifBlank { "Output document" }
                val name by produceState(fallback, job.output) {
                    value = resolveDocumentName(context, uri) ?: fallback
                }
                Text("$name · ${job.status}")
                if (job.status == "running" || job.status == "queued") {
                    LinearProgressIndicator(progress = { job.progress / 100f }, modifier = Modifier.fillMaxWidth())
                    TextButton({ model.cancel(job.id) }) { Text("Cancel $name") }
                }
                if (job.kind == ConvertOperation.AUDIO_WAVEFORM.kind && job.status == "succeeded") AudioWaveformPreview(uri)
                job.error?.let { Supporting(it, MaterialTheme.colorScheme.error) }
            }
        }
        state.message?.let { message -> item { Supporting(message) } }
        if (!operation.privateDraft && !compressVideo) item {
            SectionTitle("Presets")
            OutlinedTextField(presetName, { if (it.length <= 64) presetName = it }, Modifier.fillMaxWidth(),
                enabled = enabled, label = { Text("Preset name") }, singleLine = true)
            TextButton({ model.savePreset(presetName) }, enabled = enabled && presetName.isNotBlank() && invalid == null) {
                Text("Save preset")
            }
        }
        val compatible = presets.filter { p -> runCatching {
            org.json.JSONObject(p.settingsJson).getString("kind") in permitted.map { it.kind }
        }.getOrDefault(false) }
        itemsIndexed(if (compressVideo) emptyList() else compatible, key = { _, preset -> preset.id }) { _, preset ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(preset.name, Modifier.weight(1f))
                TextButton(
                    onClick = { model.loadPreset(preset, permitted) },
                    modifier = Modifier.semantics { contentDescription = "Load preset ${preset.name}" },
                    enabled = enabled,
                ) { Text("Load") }
                LabeledIconButton("Delete preset ${preset.name}", Symbol.REMOVE, enabled) { model.deletePreset(preset) }
            }
        }
    }
    if (showSettings) AlertDialog(onDismissRequest = { showSettings = false },
        title = { Text("Enable processing notifications") },
        text = { Text("Allow notifications to see conversion progress and cancel jobs.") },
        confirmButton = { TextButton({
            showSettings = false
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text("Settings") } },
        dismissButton = { TextButton({ showSettings = false }) { Text("Close") } })
}

@Composable
private fun ConversionSettings(options: ConvertOptions, enabled: Boolean, change: (ConvertOptions) -> Unit) {
    val structured = ConvertOptions.dataFormats
    val upper: (String) -> String = { it.uppercase(java.util.Locale.ROOT) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (options.operation) {
            ConvertOperation.STRUCTURED -> {
                ConversionChoice("From", options.from, structured, enabled, upper) { value ->
                    change(options.copy(from = value, to = if (value == options.to) options.from else options.to))
                }
                ConversionChoice("To", options.to, structured - options.from, enabled, upper) { change(options.copy(to = it)) }
            }
            ConvertOperation.IMAGE_FORMAT -> ConversionChoice("Image format",options.imageFormat,ConvertOptions.imageFormats,enabled,upper) {
                change(options.copy(imageFormat = it))
            }
            ConvertOperation.VIDEO_FORMAT -> ConversionChoice("Video format",options.videoFormat,ConvertOptions.videoFormats,enabled,upper) {
                change(options.copy(videoFormat = it))
            }
            ConvertOperation.AUDIO_TRIM, ConvertOperation.AUDIO_RINGTONE -> {
                ConversionMilliseconds("Start (ms)",options.startMs,enabled) { change(options.copy(startMs = it)) }
                ConversionMilliseconds("End (ms)",options.endMs,enabled) { change(options.copy(endMs = it)) }
            }
            else -> Unit
        }
        if (options.operation.hasAudioEncoder) {
            val formats = if (options.operation == ConvertOperation.AUDIO_COMPRESS) listOf("m4a", "flac") else ConvertOptions.audioFormats
            ConversionChoice("Audio format",options.audioFormat,formats,enabled,upper) { change(options.copy(audioFormat = it)) }
            AudioDspSettings(options, enabled, change)
        }
    }
}

@Composable
internal fun ConversionMilliseconds(label: String, value: Long, enabled: Boolean, change: (Long) -> Unit) {
    OutlinedTextField(value.takeIf { it >= 0 }?.toString().orEmpty(),
        { if (it.length <= 8 && it.all(Char::isDigit)) change(it.toLongOrNull() ?: -1) },
        Modifier.fillMaxWidth(), enabled = enabled, singleLine = true, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
}

@Composable
internal fun <T> ConversionChoice(label: String, value: T, choices: List<T>, enabled: Boolean,
                                 title: (T) -> String, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }, enabled = enabled) { Text("$label · ${title(value)}") }
        DropdownMenu(expanded, { expanded = false }) {
            for (choice in choices) DropdownMenuItem(text = { Text(title(choice)) }, onClick = {
                expanded = false
                change(choice)
            })
        }
    }
}
